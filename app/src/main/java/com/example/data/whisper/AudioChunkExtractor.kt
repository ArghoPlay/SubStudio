package com.example.data.whisper

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

data class ExtractedAudioChunk(
    val file: File,
    val actualStartMs: Long,
    val actualEndMs: Long,
    val mimeType: String,
    val reachedEndOfStream: Boolean
)

/**
 * Extracts compressed or 16 kHz mono WAV audio chunks directly from a local media URI
 * without copying the entire source file.
 */
class AudioChunkExtractor(private val context: Context) {

    suspend fun probeDurationMs(mediaUri: Uri): Long = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, mediaUri, null)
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

    /**
     * Extracts [requestedStartMs, requestedEndMs) into [outputDir].
     * Returns null when [requestedStartMs] is already past the end of the audio stream.
     */
    suspend fun extractChunkOrNull(
        videoUri: Uri,
        audioTrackIndex: Int,
        requestedStartMs: Long,
        requestedEndMs: Long,
        outputDir: File,
        chunkIndex: Int
    ): ExtractedAudioChunk? = withContext(Dispatchers.IO) {
        if (!outputDir.exists()) outputDir.mkdirs()

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, videoUri, null)
            var currentAudioIdx = 0
            var selectedTrackIndex = -1
            var selectedFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    if (currentAudioIdx == audioTrackIndex || selectedTrackIndex == -1) {
                        selectedTrackIndex = i
                        selectedFormat = format
                        if (currentAudioIdx == audioTrackIndex) break
                    }
                    currentAudioIdx++
                }
            }

            val format = selectedFormat ?: error("No audio track found in this media file.")
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            extractor.selectTrack(selectedTrackIndex)

            // Fast zero-transcode remux path for AAC, plus Opus/Vorbis on Android 10+
            val muxerOutput = when {
                mime == MediaFormat.MIMETYPE_AUDIO_AAC -> {
                    File(outputDir, "chunk_$chunkIndex.m4a") to MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    (mime == MediaFormat.MIMETYPE_AUDIO_OPUS || mime == MediaFormat.MIMETYPE_AUDIO_VORBIS) -> {
                    File(outputDir, "chunk_$chunkIndex.webm") to MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                }
                else -> null
            }

            if (muxerOutput != null) {
                val remuxed = runCatching {
                    remuxAudioSegment(
                        extractor = extractor,
                        format = format,
                        requestedStartMs = requestedStartMs,
                        requestedEndMs = requestedEndMs,
                        outFile = muxerOutput.first,
                        outputFormat = muxerOutput.second
                    )
                }
                if (remuxed.isSuccess) {
                    val chunk = remuxed.getOrThrow()
                    if (chunk != null) {
                        return@withContext chunk
                    } else {
                        muxerOutput.first.delete()
                        return@withContext null
                    }
                } else {
                    muxerOutput.first.delete()
                }
            }

            // Fallback: decode audio track with MediaCodec and stream compact 16kHz mono WAV
            val wavFile = File(outputDir, "chunk_$chunkIndex.wav")
            decodeSegmentTo16kMonoWav(
                extractor = extractor,
                format = format,
                mime = mime,
                requestedStartMs = requestedStartMs,
                requestedEndMs = requestedEndMs,
                outWavFile = wavFile
            )
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun remuxAudioSegment(
        extractor: MediaExtractor,
        format: MediaFormat,
        requestedStartMs: Long,
        requestedEndMs: Long,
        outFile: File,
        outputFormat: Int
    ): ExtractedAudioChunk? {
        val startUs = requestedStartMs * 1000L
        val endUs = requestedEndMs * 1000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val muxer = MediaMuxer(outFile.absolutePath, outputFormat)
        var muxerStarted = false
        var actualStartUs = -1L
        var lastWrittenUs = startUs
        var reachedEof = false

        try {
            val muxTrackIdx = muxer.addTrack(format)
            muxer.start()
            muxerStarted = true

            val maxInputSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(64 * 1024)
            } else {
                256 * 1024
            }
            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            while (true) {
                buffer.clear()
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) {
                    reachedEof = true
                    break
                }

                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) {
                    break
                }

                val toleranceUs = if (startUs == 0L) 0L else 40_000L
                if (sampleTimeUs >= (startUs - toleranceUs)) {
                    if (actualStartUs == -1L) {
                        actualStartUs = sampleTimeUs
                    }
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = (sampleTimeUs - actualStartUs).coerceAtLeast(0L)
                    val sampleFlags = extractor.sampleFlags
                    var codecFlags = 0
                    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    }
                    if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) {
                        codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    }
                    bufferInfo.flags = codecFlags
                    muxer.writeSampleData(muxTrackIdx, buffer, bufferInfo)
                    lastWrittenUs = sampleTimeUs
                }
                if (!extractor.advance()) {
                    reachedEof = true
                    break
                }
            }
        } finally {
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }

        if (actualStartUs == -1L) {
            outFile.delete()
            return if (reachedEof) null else error("Empty audio segment remuxed")
        }
        if (outFile.length() < 128L) {
            error("Invalid remuxed audio segment")
        }

        val mimeType = if (outFile.extension == "webm") "audio/webm" else "audio/mp4"
        return ExtractedAudioChunk(
            file = outFile,
            actualStartMs = actualStartUs / 1000L,
            actualEndMs = (lastWrittenUs / 1000L).coerceAtLeast(actualStartUs / 1000L + 500L),
            mimeType = mimeType,
            reachedEndOfStream = reachedEof
        )
    }

    private fun decodeSegmentTo16kMonoWav(
        extractor: MediaExtractor,
        format: MediaFormat,
        mime: String,
        requestedStartMs: Long,
        requestedEndMs: Long,
        outWavFile: File
    ): ExtractedAudioChunk? {
        val startUs = requestedStartMs * 1000L
        val endUs = requestedEndMs * 1000L
        extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val codec = runCatching { MediaCodec.createDecoderByType(mime) }
            .getOrElse {
                throw IllegalStateException(
                    "Audio codec $mime cannot be decoded on this device. Switch audio track or use AAC/MP3/WAV media."
                )
            }

        var actualStartUs = -1L
        var lastOutputUs = startUs
        var inputSampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        } else {
            48000
        }
        var inputChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        } else {
            2
        }

        var totalMonoSamples = 0L
        var reachedStreamEof = false
        var scratchOut = ByteArray(16 * 1024)

        try {
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            BufferedOutputStream(FileOutputStream(outWavFile), 32 * 1024).use { bos ->
                // Write 44-byte placeholder WAV header
                bos.write(ByteArray(44))

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                val sampleTime = extractor.sampleTime
                                if (sampleSize < 0) {
                                    reachedStreamEof = true
                                    codec.queueInputBuffer(
                                        inIdx, 0, 0, 0L,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    sawInputEos = true
                                } else if (sampleTime > endUs + 250_000L) {
                                    codec.queueInputBuffer(
                                        inIdx, 0, 0, 0L,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                    )
                                    sawInputEos = true
                                } else {
                                    codec.queueInputBuffer(inIdx, 0, sampleSize, sampleTime, 0)
                                    if (!extractor.advance()) {
                                        reachedStreamEof = true
                                    }
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFormat = codec.outputFormat
                            if (outFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                inputSampleRate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                inputChannels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0 && info.presentationTimeUs <= endUs) {
                                val toleranceUs = if (startUs == 0L) 0L else 40_000L
                                if (info.presentationTimeUs >= startUs - toleranceUs) {
                                    if (actualStartUs == -1L) {
                                        actualStartUs = info.presentationTimeUs
                                    }
                                    lastOutputUs = info.presentationTimeUs
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)

                                    val maxNeededBytes = estimateDownsampledBytes(
                                        inputByteCount = info.size,
                                        inputSampleRate = inputSampleRate,
                                        inputChannels = inputChannels
                                    )
                                    if (maxNeededBytes > scratchOut.size) {
                                        scratchOut = ByteArray(maxNeededBytes)
                                    }

                                    val writtenBytes = downsamplePcm16To16kMono(
                                        buffer = outBuf,
                                        inputSampleRate = inputSampleRate,
                                        inputChannels = inputChannels,
                                        outBytes = scratchOut
                                    )
                                    if (writtenBytes > 0) {
                                        bos.write(scratchOut, 0, writtenBytes)
                                        totalMonoSamples += (writtenBytes / 2)
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                    }
                }
                bos.flush()
            }

            if (totalMonoSamples == 0L || actualStartUs == -1L) {
                outWavFile.delete()
                return if (reachedStreamEof) null else error("No audio samples decoded for segment")
            }

            writeWavHeader(outWavFile, totalAudioBytes = totalMonoSamples * 2L, sampleRate = 16_000, channels = 1)
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }

        return ExtractedAudioChunk(
            file = outWavFile,
            actualStartMs = (actualStartUs / 1000L).coerceAtLeast(0L),
            actualEndMs = (lastOutputUs / 1000L).coerceAtLeast((actualStartUs / 1000L) + 500L),
            mimeType = "audio/wav",
            reachedEndOfStream = reachedStreamEof
        )
    }

    private fun estimateDownsampledBytes(
        inputByteCount: Int,
        inputSampleRate: Int,
        inputChannels: Int
    ): Int {
        val totalShorts = inputByteCount / 2
        val safeChannels = inputChannels.coerceAtLeast(1)
        val frameCount = (totalShorts / safeChannels).coerceAtLeast(1)
        val step = (inputSampleRate.coerceAtLeast(8_000)).toDouble() / 16_000.0
        val outCount = (frameCount / step).roundToInt().coerceAtLeast(1)
        return (outCount + 8) * 2
    }

    private fun downsamplePcm16To16kMono(
        buffer: ByteBuffer,
        inputSampleRate: Int,
        inputChannels: Int,
        outBytes: ByteArray
    ): Int {
        val shortBuffer = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val totalShorts = shortBuffer.remaining()
        val safeChannels = inputChannels.coerceAtLeast(1)
        val frameCount = totalShorts / safeChannels
        if (frameCount <= 0) return 0

        val step = inputSampleRate.coerceAtLeast(8_000).toDouble() / 16_000.0
        val outCount = (frameCount / step).roundToInt().coerceAtLeast(1)
        val byteLen = outCount * 2
        val outBuf = ByteBuffer.wrap(outBytes, 0, byteLen).order(ByteOrder.LITTLE_ENDIAN)

        for (i in 0 until outCount) {
            val srcFrame = (i * step).toInt().coerceIn(0, frameCount - 1)
            val baseIdx = srcFrame * safeChannels
            var sum = 0
            for (ch in 0 until safeChannels) {
                sum += shortBuffer.get(baseIdx + ch).toInt()
            }
            val monoSample = (sum / safeChannels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            outBuf.putShort(monoSample)
        }
        return byteLen
    }

    private fun writeWavHeader(file: File, totalAudioBytes: Long, sampleRate: Int, channels: Int) {
        val byteRate = sampleRate * channels * 2L
        val totalDataLen = totalAudioBytes + 36L
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen.toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate.toInt())
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(totalAudioBytes.toInt())
        }.array()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }
}
