package com.example.data.repository

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import com.example.data.local.GenerationStatus
import com.example.data.local.SubtitleCueEntity
import com.example.data.local.SubtitleDao
import com.example.data.local.SubtitleSourceType
import com.example.data.local.SubtitleTrackEntity
import com.example.data.local.VideoDao
import com.example.data.local.VideoEntity
import com.example.data.subtitles.SubtitleSrtCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader

@Immutable
data class ExtractedAudioTrackInfo(
    val audioIndex: Int,
    val extractorTrackIndex: Int,
    val mimeType: String,
    val language: String,
    val channelCount: Int,
    val sampleRate: Int
) {
    val shortLabel: String
        get() = formatTrackLanguage(language, audioIndex)

    val displayLabel: String
        get() {
            val lang = formatTrackLanguage(language, audioIndex)
            val channels = when (channelCount) {
                1 -> "Mono"
                2 -> "Stereo"
                6 -> "5.1"
                8 -> "7.1"
                in 3..16 -> "${channelCount}ch"
                else -> "Audio"
            }
            val codec = mimeType.substringAfter("audio/").ifBlank { "AUDIO" }.uppercase()
            return "Track ${audioIndex + 1} · $lang · $channels ($codec)"
        }

    private fun formatTrackLanguage(raw: String, index: Int): String {
        val code = raw.trim().lowercase()
        if (code.isBlank() || code == "und") return "Audio ${index + 1}"
        return when (code) {
            "en", "eng" -> "English"
            "hi", "hin" -> "Hindi"
            "ja", "jpn" -> "Japanese"
            "bn", "ben" -> "Bengali"
            "es", "spa" -> "Spanish"
            "fr", "fra", "fre" -> "French"
            "de", "deu", "ger" -> "German"
            "ko", "kor" -> "Korean"
            "zh", "zho", "chi" -> "Chinese"
            "ar", "ara" -> "Arabic"
            "pt", "por" -> "Portuguese"
            "ru", "rus" -> "Russian"
            "it", "ita" -> "Italian"
            "ta", "tam" -> "Tamil"
            "te", "tel" -> "Telugu"
            "ml", "mal" -> "Malayalam"
            "mr", "mar" -> "Marathi"
            "ur", "urd" -> "Urdu"
            "tr", "tur" -> "Turkish"
            "vi", "vie" -> "Vietnamese"
            "th", "tha" -> "Thai"
            "id", "ind" -> "Indonesian"
            else -> java.util.Locale.forLanguageTag(code).displayLanguage
                .takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
                ?: code.uppercase()
        }
    }
}

class VideoRepository(
    private val context: Context,
    private val videoDao: VideoDao,
    private val subtitleDao: SubtitleDao
) {
    val allVideos: Flow<List<VideoEntity>> = videoDao.observeAllVideos()
    val allSubtitleTracks: Flow<List<SubtitleTrackEntity>> = subtitleDao.observeAllTracks()

    fun observeTracksForVideo(videoUri: String): Flow<List<SubtitleTrackEntity>> =
        subtitleDao.observeTracksForVideo(videoUri)

    fun observeTrack(trackId: Long): Flow<SubtitleTrackEntity?> =
        subtitleDao.observeTrackById(trackId)

    fun observeCuesForTrack(trackId: Long): Flow<List<SubtitleCueEntity>> =
        subtitleDao.observeCuesForTrack(trackId)

    suspend fun getVideo(uri: String): VideoEntity? = videoDao.getVideo(uri)

    suspend fun getTrack(trackId: Long): SubtitleTrackEntity? = subtitleDao.getTrackById(trackId)

    suspend fun addOrOpenMediaFromUri(uri: Uri): VideoEntity = withContext(Dispatchers.IO) {
        val uriString = uri.toString()
        val existing = videoDao.getVideo(uriString)
        if (existing != null) {
            val updated = existing.copy(lastPlayedAt = System.currentTimeMillis())
            videoDao.upsertVideo(updated)
            return@withContext updated
        }

        var displayName = "Local Media"
        var fileSize = 0L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx != -1) {
                    displayName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: displayName
                }
                if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) {
                    fileSize = cursor.getLong(sizeIdx)
                }
            }
        }

        val mimeType = context.contentResolver.getType(uri) ?: guessMimeFromName(displayName)
        val durationMs = probeDurationMs(uri)

        val entity = VideoEntity(
            uri = uriString,
            title = displayName,
            durationMs = durationMs,
            fileSizeBytes = fileSize,
            mimeType = mimeType,
            lastPlayedAt = System.currentTimeMillis(),
            addedAt = System.currentTimeMillis()
        )
        videoDao.upsertVideo(entity)
        entity
    }

    suspend fun probeDurationMs(uri: Uri): Long = withContext(Dispatchers.IO) {
        var durationMs = 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L
        } catch (_: Exception) {
            durationMs = probeDurationWithExtractor(uri)
        } finally {
            runCatching { retriever.release() }
        }

        if (durationMs == 0L) {
            durationMs = probeDurationWithExtractor(uri)
        }
        durationMs
    }

    suspend fun updateSyncOffset(trackId: Long, offsetMs: Long) {
        subtitleDao.updateSyncOffset(trackId, offsetMs)
    }

    suspend fun renameTrack(trackId: Long, newLabel: String) {
        val clean = newLabel.trim()
        if (clean.isNotEmpty()) {
            subtitleDao.updateTrackLabel(trackId, clean)
        }
    }

    suspend fun deleteVideo(uri: String) {
        videoDao.deleteVideo(uri)
    }

    suspend fun deleteSubtitleTrack(trackId: Long) {
        subtitleDao.deleteTrack(trackId)
    }

    suspend fun updateCue(cue: SubtitleCueEntity) {
        subtitleDao.updateCue(cue)
    }

    suspend fun deleteCue(cueId: Long) {
        subtitleDao.deleteCue(cueId)
    }

    suspend fun importExternalSubtitle(videoUri: String, subtitleUri: Uri): Result<SubtitleTrackEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                var fileName = "Imported Subtitles"
                context.contentResolver.query(
                    subtitleUri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx != -1) {
                            fileName = cursor.getString(idx) ?: fileName
                        }
                    }
                }

                val content = context.contentResolver.openInputStream(subtitleUri)?.use { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
                } ?: error("Unable to open subtitle file")

                val parsed = SubtitleSrtCodec.parse(content)
                if (parsed.isEmpty()) {
                    error("No valid SRT or VTT subtitle cues found in $fileName")
                }

                val track = SubtitleTrackEntity(
                    videoUri = videoUri,
                    label = fileName,
                    languageCode = "ext",
                    sourceType = SubtitleSourceType.EXTERNAL_FILE,
                    totalChunks = 1,
                    completedChunks = 1,
                    status = GenerationStatus.COMPLETED
                )
                val trackId = subtitleDao.insertTrack(track)
                val entities = parsed.map { cue ->
                    SubtitleCueEntity(
                        trackId = trackId,
                        chunkIndex = 0,
                        startMs = cue.startMs,
                        endMs = cue.endMs,
                        text = cue.text
                    )
                }
                subtitleDao.insertCues(entities)
                videoDao.updateActiveSubtitleTrack(videoUri, trackId)
                track.copy(id = trackId)
            }
        }

    suspend fun exportTrackAsSrt(trackId: Long, targetUri: Uri, bakeSyncOffset: Boolean = true): Result<Int> =
        exportTrack(trackId, targetUri, bakeSyncOffset, isVtt = false)

    suspend fun exportTrackAsVtt(trackId: Long, targetUri: Uri, bakeSyncOffset: Boolean = true): Result<Int> =
        exportTrack(trackId, targetUri, bakeSyncOffset, isVtt = true)

    private suspend fun exportTrack(
        trackId: Long,
        targetUri: Uri,
        bakeSyncOffset: Boolean,
        isVtt: Boolean
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val track = subtitleDao.getTrackById(trackId) ?: error("Subtitle track not found")
            val cues = subtitleDao.getCuesForTrackSync(trackId)
            if (cues.isEmpty()) error("No subtitle cues to export")
            val offset = if (bakeSyncOffset) track.syncOffsetMs else 0L
            val serialized = if (isVtt) {
                SubtitleSrtCodec.exportVtt(cues = cues, syncOffsetMs = offset)
            } else {
                SubtitleSrtCodec.exportSrt(cues = cues, syncOffsetMs = offset)
            }
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                out.write(serialized.toByteArray(Charsets.UTF_8))
            } ?: error("Unable to write to destination file")
            cues.size
        }
    }

    suspend fun probeAudioTracks(mediaUri: Uri): List<ExtractedAudioTrackInfo> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<ExtractedAudioTrackInfo>()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, mediaUri, null)
            var audioIdx = 0
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    val lang = if (format.containsKey(MediaFormat.KEY_LANGUAGE)) {
                        format.getString(MediaFormat.KEY_LANGUAGE).orEmpty()
                    } else {
                        ""
                    }
                    val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    } else {
                        2
                    }
                    val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceAtLeast(8000)
                    } else {
                        48000
                    }
                    tracks.add(
                        ExtractedAudioTrackInfo(
                            audioIndex = audioIdx,
                            extractorTrackIndex = i,
                            mimeType = mime,
                            language = lang,
                            channelCount = channels,
                            sampleRate = sampleRate
                        )
                    )
                    audioIdx++
                }
            }
        } catch (_: Exception) {
            // Container tracks could not be enumerated directly
        } finally {
            runCatching { extractor.release() }
        }
        tracks
    }

    private fun probeDurationWithExtractor(uri: Uri): Long {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            var maxDurationUs = 0L
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    val d = format.getLong(MediaFormat.KEY_DURATION)
                    if (d > maxDurationUs) maxDurationUs = d
                }
            }
            (maxDurationUs / 1000L).coerceAtLeast(0L)
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun guessMimeFromName(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase()) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v" -> "video/mp4"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "ts", "m2ts" -> "video/mp2t"
            "flv" -> "video/x-flv"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "opus" -> "audio/ogg"
            else -> "application/octet-stream"
        }
    }
}
