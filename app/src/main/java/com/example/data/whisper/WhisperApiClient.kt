package com.example.data.whisper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

@Serializable
data class WhisperHealthResponse(
    val status: String = "ok",
    val model: String = "unknown",
    val device: String = "cpu",
    val vadEnabled: Boolean = true
)

@Serializable
data class WhisperSegmentDto(
    val start: Double,
    val end: Double,
    val text: String
)

@Serializable
data class WhisperTranscribeResponse(
    val text: String = "",
    val language: String = "auto",
    val segments: List<WhisperSegmentDto> = emptyList()
)

data class SubtitleChunkCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

private class RetryableServerException(message: String) : IOException(message)

class WhisperApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            val isLocal = trimmed.startsWith("192.168.") ||
                trimmed.startsWith("10.") ||
                trimmed.startsWith("172.") ||
                trimmed.startsWith("localhost") ||
                trimmed.startsWith("127.0.0.1")
            if (isLocal) "http://$trimmed" else "https://$trimmed"
        }
    }

    suspend fun checkHealth(rawServerUrl: String, authToken: String = ""): Result<WhisperHealthResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val baseUrl = normalizeBaseUrl(rawServerUrl)
                require(baseUrl.isNotBlank()) { "Enter your Whisper server URL first." }

                val healthReq = Request.Builder()
                    .url("$baseUrl/health")
                    .apply {
                        if (authToken.isNotBlank()) {
                            header("Authorization", "Bearer ${authToken.trim()}")
                        }
                    }
                    .get()
                    .build()

                client.newCall(healthReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error(friendlyHttpError(resp.code, resp.message))
                    }
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) {
                        WhisperHealthResponse(status = "ok")
                    } else {
                        runCatching { json.decodeFromString<WhisperHealthResponse>(body) }
                            .getOrDefault(WhisperHealthResponse(status = "ok"))
                    }
                }
            }
        }

    suspend fun transcribeChunk(
        rawServerUrl: String,
        authToken: String,
        audioFile: File,
        mimeType: String,
        model: String,
        language: String,
        task: String
    ): Result<List<SubtitleChunkCue>> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(rawServerUrl)
        if (baseUrl.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Whisper server URL is not configured."))
        }

        val isOpenAiCompat = baseUrl.endsWith("/v1")
        val endpoint = if (isOpenAiCompat) {
            "$baseUrl/audio/transcriptions"
        } else {
            "$baseUrl/transcribe"
        }

        val maxAttempts = 3
        var lastError: Throwable? = null

        for (attempt in 1..maxAttempts) {
            val result = runCatching {
                val bodyBuilder = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "file",
                        audioFile.name,
                        audioFile.asRequestBody(mimeType.toMediaType())
                    )
                    .addFormDataPart("model", model)

                if (isOpenAiCompat) {
                    bodyBuilder.addFormDataPart("response_format", "verbose_json")
                    bodyBuilder.addFormDataPart("timestamp_granularities[]", "segment")
                } else {
                    bodyBuilder.addFormDataPart("task", task)
                    bodyBuilder.addFormDataPart("word_timestamps", "true")
                }

                if (language.isNotBlank() && language != "auto") {
                    bodyBuilder.addFormDataPart("language", language)
                }

                val request = Request.Builder()
                    .url(endpoint)
                    .apply {
                        if (authToken.isNotBlank()) {
                            header("Authorization", "Bearer ${authToken.trim()}")
                        }
                    }
                    .post(bodyBuilder.build())
                    .build()

                client.newCall(request).execute().use { resp ->
                    val rawBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val message = friendlyHttpError(resp.code, rawBody.take(180))
                        if (resp.code in setOf(429, 502, 503, 504)) {
                            throw RetryableServerException(message)
                        }
                        error(message)
                    }
                    val parsed = json.decodeFromString<WhisperTranscribeResponse>(rawBody)
                    refineSegmentsToReadableCues(parsed.segments)
                }
            }

            if (result.isSuccess) {
                return@withContext result
            }

            val err = result.exceptionOrNull()!!
            lastError = err
            val isTransient = err is RetryableServerException || err is SocketTimeoutException
            if (!isTransient || attempt == maxAttempts) {
                return@withContext Result.failure(err)
            }
            delay(attempt * 1_500L)
        }

        Result.failure(lastError ?: IOException("Transcription request failed."))
    }

    private fun friendlyHttpError(code: Int, detail: String): String {
        return when (code) {
            401, 403 -> "Unauthorized ($code): Check your Whisper Access Token."
            404 -> "Endpoint not found (404): Verify your Whisper server URL."
            429 -> "Server busy (429): Retrying shortly."
            502, 503, 504 -> "Whisper server unavailable or waking up ($code). Retry in a moment."
            else -> "Server error ($code): ${detail.ifBlank { "Request failed" }}"
        }
    }

    /**
     * Converts Whisper segments into clean 1-2 line subtitle cues without overlaps.
     */
    fun refineSegmentsToReadableCues(segments: List<WhisperSegmentDto>): List<SubtitleChunkCue> {
        val rawCues = mutableListOf<SubtitleChunkCue>()
        for (seg in segments) {
            val cleanText = seg.text.replace(Regex("""\s+"""), " ").trim()
            if (cleanText.isEmpty()) continue

            val startMs = (seg.start * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = (seg.end * 1000.0).toLong().coerceAtLeast(startMs + 400L)

            if (cleanText.length <= 84) {
                rawCues.add(SubtitleChunkCue(startMs, endMs, wrapTwoLines(cleanText)))
            } else {
                val words = cleanText.split(' ')
                val mid = words.size / 2
                val firstHalf = words.take(mid).joinToString(" ")
                val secondHalf = words.drop(mid).joinToString(" ")
                val midMs = (startMs + ((endMs - startMs) * firstHalf.length / cleanText.length.coerceAtLeast(1)))
                    .coerceIn(startMs + 350L, endMs.coerceAtLeast(startMs + 700L))
                if (firstHalf.isNotBlank()) {
                    rawCues.add(SubtitleChunkCue(startMs, midMs, wrapTwoLines(firstHalf)))
                }
                if (secondHalf.isNotBlank()) {
                    val secondStart = midMs + 20L
                    val secondEnd = endMs.coerceAtLeast(secondStart + 350L)
                    rawCues.add(SubtitleChunkCue(secondStart, secondEnd, wrapTwoLines(secondHalf)))
                }
            }
        }

        val sorted = rawCues.sortedBy { it.startMs }
        val nonOverlapping = ArrayList<SubtitleCuePair>(sorted.size)
        for (cue in sorted) {
            if (nonOverlapping.isNotEmpty()) {
                val prev = nonOverlapping.last()
                if (cue.startMs < prev.endMs) {
                    val clampedPrevEnd = (cue.startMs - 20L).coerceAtLeast(prev.startMs + 200L)
                    nonOverlapping[nonOverlapping.lastIndex] = prev.copy(endMs = clampedPrevEnd)
                }
            }
            nonOverlapping.add(SubtitleCuePair(cue.startMs, cue.endMs, cue.text))
        }
        return nonOverlapping.map { SubtitleChunkCue(it.startMs, it.endMs, it.text) }
    }

    private data class SubtitleCuePair(val startMs: Long, val endMs: Long, val text: String)

    private fun wrapTwoLines(text: String): String {
        if (text.length <= 42) return text
        val target = text.length / 2
        val splitIndex = text.indices
            .filter { text[it] == ' ' }
            .minByOrNull { kotlin.math.abs(it - target) }
            ?: return text
        return text.substring(0, splitIndex).trim() + "\n" + text.substring(splitIndex + 1).trim()
    }
}
