package com.example.data.whisper

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import com.example.data.local.GenerationStatus
import com.example.data.local.SubtitleCueEntity
import com.example.data.local.SubtitleDao
import com.example.data.local.SubtitleSourceType
import com.example.data.local.SubtitleTrackEntity
import com.example.data.local.VideoDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

data class ActiveGenerationProgress(
    val trackId: Long,
    val videoUri: String,
    val videoTitle: String,
    val currentChunk: Int,
    val totalChunks: Int,
    val status: GenerationStatus,
    val stageLabel: String,
    val latestCuePreview: String = "",
    val errorMessage: String? = null
)

/**
 * Coordinates resumable chunk-by-chunk subtitle generation using on-device audio slicing
 * and the user's hosted faster-whisper server.
 */
class SubtitleGenerationManager(
    private val context: Context,
    private val videoDao: VideoDao,
    private val subtitleDao: SubtitleDao,
    private val chunkExtractor: AudioChunkExtractor,
    private val whisperClient: WhisperApiClient
) {
    companion object {
        const val CHUNK_DURATION_MS = 120_000L // 2 minutes per chunk
        private const val MAX_UNKNOWN_DURATION_CHUNKS = 360 // safeguard: 12 hours max
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private val activeJobToken = AtomicLong(0L)

    private val _progress = MutableStateFlow<ActiveGenerationProgress?>(null)
    val progress: StateFlow<ActiveGenerationProgress?> = _progress.asStateFlow()

    fun startOrResumeGeneration(
        videoUri: String,
        videoTitle: String,
        durationMs: Long,
        audioTrackIndex: Int,
        audioTrackHint: String? = null,
        serverUrl: String,
        authToken: String,
        model: String,
        language: String,
        task: String,
        existingTrackId: Long? = null
    ) {
        val jobToken = activeJobToken.incrementAndGet()
        val previousJob = activeJob

        _progress.value = ActiveGenerationProgress(
            trackId = existingTrackId ?: 0L,
            videoUri = videoUri,
            videoTitle = videoTitle,
            currentChunk = 0,
            totalChunks = 1,
            status = GenerationStatus.IN_PROGRESS,
            stageLabel = "Preparing audio transcription…"
        )
        runCatching { SubtitleTranscriptionService.start(context) }

        activeJob = scope.launch {
            previousJob?.cancelAndJoin()
            if (activeJobToken.get() != jobToken) return@launch

            val wakeLock = runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SubStudio:WhisperSubtitleJob").apply {
                    acquire(4 * 60 * 60 * 1000L)
                }
            }.getOrNull()

            var trackId = existingTrackId ?: 0L
            val tempDir = File(context.cacheDir, "whisper_chunks")

            try {
                val parsedUri = Uri.parse(videoUri)
                var resolvedDurationMs = durationMs
                if (resolvedDurationMs <= 0L) {
                    resolvedDurationMs = chunkExtractor.probeDurationMs(parsedUri)
                    if (resolvedDurationMs > 0L) {
                        videoDao.getVideo(videoUri)?.let { existingVideo ->
                            videoDao.upsertVideo(existingVideo.copy(durationMs = resolvedDurationMs))
                        }
                    }
                }

                val knownDuration = resolvedDurationMs > 0L
                var estimatedChunks = if (knownDuration) {
                    ceil(resolvedDurationMs.toDouble() / CHUNK_DURATION_MS.toDouble())
                        .toInt()
                        .coerceAtLeast(1)
                } else {
                    1
                }

                val existingTrack = if (trackId > 0L) subtitleDao.getTrackById(trackId) else null
                val effectiveAudioTrackIndex = existingTrack?.audioTrackIndex ?: audioTrackIndex

                val track: SubtitleTrackEntity = if (existingTrack != null) {
                    val targetTotal = maxOf(existingTrack.totalChunks, estimatedChunks)
                    estimatedChunks = targetTotal
                    val updated = existingTrack.copy(
                        status = GenerationStatus.IN_PROGRESS,
                        errorMessage = null,
                        totalChunks = targetTotal,
                        updatedAt = System.currentTimeMillis()
                    )
                    subtitleDao.updateTrack(updated)
                    updated
                } else {
                    createNewTrack(
                        videoUri = videoUri,
                        model = model,
                        language = language,
                        audioTrackIndex = effectiveAudioTrackIndex,
                        audioTrackHint = audioTrackHint,
                        totalChunks = estimatedChunks
                    )
                }

                trackId = track.id
                videoDao.updateActiveSubtitleTrack(videoUri, trackId)

                val completedChunks = subtitleDao.getCompletedChunkIndices(trackId).toMutableSet()
                val chunkLimit = if (knownDuration) estimatedChunks else MAX_UNKNOWN_DURATION_CHUNKS
                var chunkIdx = 0
                var processedChunkCount = completedChunks.size

                while (chunkIdx < chunkLimit) {
                    if (completedChunks.contains(chunkIdx)) {
                        chunkIdx++
                        continue
                    }

                    val requestedStartMs = chunkIdx * CHUNK_DURATION_MS
                    val requestedEndMs = if (knownDuration) {
                        ((chunkIdx + 1) * CHUNK_DURATION_MS).coerceAtMost(resolvedDurationMs)
                    } else {
                        (chunkIdx + 1) * CHUNK_DURATION_MS
                    }
                    if (requestedEndMs <= requestedStartMs) break

                    val displayTotal = if (knownDuration) estimatedChunks else maxOf(estimatedChunks, chunkIdx + 1)
                    val totalLabel = if (knownDuration) "$displayTotal" else "$displayTotal+"

                    if (activeJobToken.get() == jobToken) {
                        _progress.value = ActiveGenerationProgress(
                            trackId = trackId,
                            videoUri = videoUri,
                            videoTitle = videoTitle,
                            currentChunk = chunkIdx + 1,
                            totalChunks = displayTotal,
                            status = GenerationStatus.IN_PROGRESS,
                            stageLabel = "Extracting audio segment ${chunkIdx + 1} of $totalLabel…"
                        )
                    }

                    val extracted = chunkExtractor.extractChunkOrNull(
                        videoUri = parsedUri,
                        audioTrackIndex = effectiveAudioTrackIndex,
                        requestedStartMs = requestedStartMs,
                        requestedEndMs = requestedEndMs,
                        outputDir = tempDir,
                        chunkIndex = chunkIdx
                    ) ?: break

                    if (activeJobToken.get() == jobToken) {
                        _progress.value = _progress.value?.copy(
                            stageLabel = "Transcribing segment ${chunkIdx + 1} of $totalLabel…"
                        )
                    }

                    val cuesResult = try {
                        whisperClient.transcribeChunk(
                            rawServerUrl = serverUrl,
                            authToken = authToken,
                            audioFile = extracted.file,
                            mimeType = extracted.mimeType,
                            model = model,
                            language = language,
                            task = task
                        )
                    } finally {
                        extracted.file.delete()
                    }

                    val cues = cuesResult.getOrThrow()
                    val shiftedEntities = cues.map { cue ->
                        SubtitleCueEntity(
                            trackId = trackId,
                            chunkIndex = chunkIdx,
                            startMs = extracted.actualStartMs + cue.startMs,
                            endMs = extracted.actualStartMs + cue.endMs,
                            text = cue.text
                        )
                    }

                    subtitleDao.replaceChunkCues(trackId, chunkIdx, shiftedEntities)
                    completedChunks.add(chunkIdx)
                    processedChunkCount = completedChunks.size
                    if (!knownDuration && !extracted.reachedEndOfStream) {
                        estimatedChunks = maxOf(estimatedChunks, chunkIdx + 2)
                    } else if (!knownDuration) {
                        estimatedChunks = chunkIdx + 1
                    }

                    val latestTrack = subtitleDao.getTrackById(trackId) ?: track
                    subtitleDao.updateTrack(
                        latestTrack.copy(
                            totalChunks = estimatedChunks,
                            completedChunks = processedChunkCount.coerceAtMost(estimatedChunks),
                            status = GenerationStatus.IN_PROGRESS,
                            errorMessage = null,
                            updatedAt = System.currentTimeMillis()
                        )
                    )

                    if (activeJobToken.get() == jobToken) {
                        _progress.value = ActiveGenerationProgress(
                            trackId = trackId,
                            videoUri = videoUri,
                            videoTitle = videoTitle,
                            currentChunk = chunkIdx + 1,
                            totalChunks = estimatedChunks,
                            status = GenerationStatus.IN_PROGRESS,
                            stageLabel = "Saved segment ${chunkIdx + 1} of $estimatedChunks locally",
                            latestCuePreview = shiftedEntities.lastOrNull()?.text.orEmpty()
                        )
                    }

                    if (extracted.reachedEndOfStream) {
                        estimatedChunks = chunkIdx + 1
                        break
                    }
                    chunkIdx++
                }

                val finalTotal = maxOf(estimatedChunks, completedChunks.size, 1)
                val finishedTrack = subtitleDao.getTrackById(trackId)?.copy(
                    totalChunks = finalTotal,
                    completedChunks = finalTotal,
                    status = GenerationStatus.COMPLETED,
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
                if (finishedTrack != null) {
                    subtitleDao.updateTrack(finishedTrack)
                }

                if (activeJobToken.get() == jobToken) {
                    _progress.value = ActiveGenerationProgress(
                        trackId = trackId,
                        videoUri = videoUri,
                        videoTitle = videoTitle,
                        currentChunk = finalTotal,
                        totalChunks = finalTotal,
                        status = GenerationStatus.COMPLETED,
                        stageLabel = "Subtitles saved locally!"
                    )
                }
            } catch (e: CancellationException) {
                if (trackId > 0L) {
                    subtitleDao.getTrackById(trackId)?.let { existing ->
                        subtitleDao.updateTrack(
                            existing.copy(
                                status = GenerationStatus.PAUSED,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
                if (activeJobToken.get() == jobToken) {
                    _progress.value = _progress.value?.copy(
                        status = GenerationStatus.PAUSED,
                        stageLabel = "Paused — progress saved locally"
                    )
                }
                throw e
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Subtitle generation failed"
                if (trackId > 0L) {
                    subtitleDao.getTrackById(trackId)?.let { existing ->
                        subtitleDao.updateTrack(
                            existing.copy(
                                status = GenerationStatus.ERROR,
                                errorMessage = msg,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
                if (activeJobToken.get() == jobToken) {
                    _progress.value = _progress.value?.copy(
                        status = GenerationStatus.ERROR,
                        stageLabel = "Generation failed",
                        errorMessage = msg
                    )
                }
            } finally {
                if (activeJobToken.get() == jobToken) {
                    tempDir.listFiles()?.forEach { it.delete() }
                }
                if (wakeLock?.isHeld == true) {
                    runCatching { wakeLock.release() }
                }
            }
        }
    }

    fun pauseGeneration() {
        activeJob?.cancel()
    }

    fun clearFinishedBanner() {
        if (_progress.value?.status != GenerationStatus.IN_PROGRESS) {
            _progress.value = null
        }
    }

    private suspend fun createNewTrack(
        videoUri: String,
        model: String,
        language: String,
        audioTrackIndex: Int,
        audioTrackHint: String?,
        totalChunks: Int
    ): SubtitleTrackEntity {
        val langLabel = if (language == "auto" || language.isBlank()) "Auto" else language.uppercase()
        val audioSuffix = when {
            !audioTrackHint.isNullOrBlank() -> " · $audioTrackHint"
            audioTrackIndex > 0 -> " · Audio ${audioTrackIndex + 1}"
            else -> ""
        }
        val track = SubtitleTrackEntity(
            videoUri = videoUri,
            label = "Whisper $model ($langLabel)$audioSuffix",
            languageCode = language,
            sourceType = SubtitleSourceType.WHISPER_HOSTED,
            audioTrackIndex = audioTrackIndex,
            totalChunks = totalChunks,
            completedChunks = 0,
            status = GenerationStatus.IN_PROGRESS
        )
        val id = subtitleDao.insertTrack(track)
        return track.copy(id = id)
    }
}
