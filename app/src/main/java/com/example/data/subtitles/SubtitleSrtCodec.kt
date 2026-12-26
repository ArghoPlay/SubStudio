package com.example.data.subtitles

import com.example.data.local.SubtitleCueEntity
import java.util.Locale

data class ParsedCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

object SubtitleSrtCodec {

    private val TIMESTAMP_REGEX = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{3})"""
    )

    fun parse(rawContent: String): List<ParsedCue> {
        val normalized = rawContent
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val result = ArrayList<ParsedCue>(blocks.size)

        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            if (lines.first().startsWith("WEBVTT", ignoreCase = true) ||
                lines.first().startsWith("NOTE", ignoreCase = true)
            ) {
                continue
            }

            val timingIndex = lines.indexOfFirst { TIMESTAMP_REGEX.containsMatchIn(it) }
            if (timingIndex == -1) continue

            val match = TIMESTAMP_REGEX.find(lines[timingIndex]) ?: continue
            val startMs = parseTimestampParts(
                hoursGroup = match.groupValues[1],
                minutesGroup = match.groupValues[2],
                secondsGroup = match.groupValues[3],
                millisGroup = match.groupValues[4]
            )
            val endMs = parseTimestampParts(
                hoursGroup = match.groupValues[5],
                minutesGroup = match.groupValues[6],
                secondsGroup = match.groupValues[7],
                millisGroup = match.groupValues[8]
            )

            val cueText = lines.drop(timingIndex + 1)
                .joinToString("\n")
                .replace(Regex("""<[^>]+>"""), "")
                .trim()

            if (cueText.isNotEmpty() && endMs > startMs) {
                result.add(ParsedCue(startMs = startMs, endMs = endMs, text = cueText))
            }
        }
        return result.sortedBy { it.startMs }
    }

    fun exportSrt(cues: List<SubtitleCueEntity>, syncOffsetMs: Long = 0L): String {
        if (cues.isEmpty()) return ""
        val sb = StringBuilder(cues.size * 64)
        cues.sortedBy { it.startMs }.forEachIndexed { index, cue ->
            val adjustedStart = (cue.startMs + syncOffsetMs).coerceAtLeast(0L)
            val adjustedEnd = (cue.endMs + syncOffsetMs).coerceAtLeast(adjustedStart + 250L)
            sb.append(index + 1).append('\n')
            sb.append(formatSrtTimestamp(adjustedStart))
                .append(" --> ")
                .append(formatSrtTimestamp(adjustedEnd))
                .append('\n')
            sb.append(cue.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    fun exportVtt(cues: List<SubtitleCueEntity>, syncOffsetMs: Long = 0L): String {
        if (cues.isEmpty()) return "WEBVTT\n\n"
        val sb = StringBuilder(cues.size * 64 + 16)
        sb.append("WEBVTT\n\n")
        cues.sortedBy { it.startMs }.forEach { cue ->
            val adjustedStart = (cue.startMs + syncOffsetMs).coerceAtLeast(0L)
            val adjustedEnd = (cue.endMs + syncOffsetMs).coerceAtLeast(adjustedStart + 250L)
            sb.append(formatVttTimestamp(adjustedStart))
                .append(" --> ")
                .append(formatVttTimestamp(adjustedEnd))
                .append('\n')
            sb.append(cue.text.trim()).append("\n\n")
        }
        return sb.toString()
    }

    fun formatSrtTimestamp(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val hours = safeMs / 3_600_000L
        val minutes = (safeMs % 3_600_000L) / 60_000L
        val seconds = (safeMs % 60_000L) / 1_000L
        val millis = safeMs % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis)
    }

    fun formatVttTimestamp(ms: Long): String {
        val safeMs = ms.coerceAtLeast(0L)
        val hours = safeMs / 3_600_000L
        val minutes = (safeMs % 3_600_000L) / 60_000L
        val seconds = (safeMs % 60_000L) / 1_000L
        val millis = safeMs % 1_000L
        return String.format(Locale.US, "%02d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    }

    fun findActiveCue(
        sortedCues: List<SubtitleCueEntity>,
        playbackPositionMs: Long,
        syncOffsetMs: Long
    ): SubtitleCueEntity? {
        if (sortedCues.isEmpty()) return null
        // Positive syncOffsetMs delays subtitles (shows them later), so target cue time is earlier
        val cueTimeMs = playbackPositionMs - syncOffsetMs
        if (cueTimeMs < 0L) return null

        var low = 0
        var high = sortedCues.lastIndex
        var candidateIndex = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            val cue = sortedCues[mid]
            if (cue.startMs <= cueTimeMs) {
                candidateIndex = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }

        if (candidateIndex == -1) return null

        // Check candidate and a small window backwards in case of slight overlaps
        var idx = candidateIndex
        while (idx >= 0 && idx >= candidateIndex - 3) {
            val cue = sortedCues[idx]
            if (cueTimeMs in cue.startMs..cue.endMs) {
                return cue
            }
            idx--
        }
        return null
    }

    private fun parseTimestampParts(
        hoursGroup: String,
        minutesGroup: String,
        secondsGroup: String,
        millisGroup: String
    ): Long {
        val hours = hoursGroup.removeSuffix(":").toLongOrNull() ?: 0L
        val minutes = minutesGroup.toLongOrNull() ?: 0L
        val seconds = secondsGroup.toLongOrNull() ?: 0L
        val millis = millisGroup.toLongOrNull() ?: 0L
        return (hours * 3_600_000L) + (minutes * 60_000L) + (seconds * 1_000L) + millis
    }
}
