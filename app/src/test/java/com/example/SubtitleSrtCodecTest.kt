package com.example

import com.example.data.local.SubtitleCueEntity
import com.example.data.subtitles.SubtitleSrtCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSrtCodecTest {

    @Test
    fun `parses SRT and VTT blocks cleanly`() {
        val srt = """
            1
            00:00:01,500 --> 00:00:04,250
            Hello there, world.

            2
            01:45:10,000 --> 01:45:13,750
            <i>Later in the track!</i>
        """.trimIndent()

        val cues = SubtitleSrtCodec.parse(srt)
        assertEquals(2, cues.size)
        assertEquals(1_500L, cues[0].startMs)
        assertEquals(4_250L, cues[0].endMs)
        assertEquals("Hello there, world.", cues[0].text)
        assertEquals(6_310_000L, cues[1].startMs)
        assertEquals("Later in the track!", cues[1].text)
    }

    @Test
    fun `binary search finds active cue with sync offset`() {
        val cues = (0 until 3600).map { i ->
            val start = i * 3_000L
            SubtitleCueEntity(
                id = i.toLong(),
                trackId = 1L,
                chunkIndex = i / 40,
                startMs = start,
                endMs = start + 2_200L,
                text = "Line $i"
            )
        }

        val found = SubtitleSrtCodec.findActiveCue(cues, 9_000_500L, syncOffsetMs = 0L)
        assertEquals("Line 3000", found?.text)

        val delayedMiss = SubtitleSrtCodec.findActiveCue(cues, 9_000_500L, syncOffsetMs = 1_000L)
        assertNull(delayedMiss)

        val delayedHit = SubtitleSrtCodec.findActiveCue(cues, 9_001_500L, syncOffsetMs = 1_000L)
        assertEquals("Line 3000", delayedHit?.text)
    }

    @Test
    fun `exports SRT and VTT with sync offset baked`() {
        val cues = listOf(
            SubtitleCueEntity(1L, 1L, 0, 1_000L, 3_000L, "First line")
        )
        val srt = SubtitleSrtCodec.exportSrt(cues, syncOffsetMs = 500L)
        assertTrue(srt.contains("00:00:01,500 --> 00:00:03,500"))
        assertTrue(srt.contains("First line"))

        val vtt = SubtitleSrtCodec.exportVtt(cues, syncOffsetMs = 500L)
        assertTrue(vtt.startsWith("WEBVTT"))
        assertTrue(vtt.contains("00:00:01.500 --> 00:00:03.500"))
        assertTrue(vtt.contains("First line"))
    }

    @Test
    fun `parses WebVTT ignores notes and clamps negative shift on export`() {
        val vtt = """
            WEBVTT

            NOTE ignore this comment

            00:05.000 --> 00:07.500
            Opening line

            00:01.000 --> 00:02.000
            Out of order earlier line
        """.trimIndent()

        val parsed = SubtitleSrtCodec.parse(vtt)
        assertEquals(2, parsed.size)
        assertEquals(1_000L, parsed[0].startMs)
        assertEquals("Out of order earlier line", parsed[0].text)
        assertEquals(5_000L, parsed[1].startMs)

        val entities = parsed.mapIndexed { idx, cue ->
            SubtitleCueEntity(idx.toLong(), 1L, 0, cue.startMs, cue.endMs, cue.text)
        }
        val shiftedSrt = SubtitleSrtCodec.exportSrt(entities, syncOffsetMs = -2_000L)
        assertTrue(shiftedSrt.contains("00:00:00,000 --> 00:00:00,250"))
        assertTrue(shiftedSrt.contains("00:00:03,000 --> 00:00:05,500"))
    }

    @Test
    fun `formats multi-audio track labels cleanly`() {
        val hindiTrack = com.example.data.repository.ExtractedAudioTrackInfo(
            audioIndex = 0,
            extractorTrackIndex = 1,
            mimeType = "audio/mp4a-latm",
            language = "hin",
            channelCount = 6,
            sampleRate = 48000
        )
        assertEquals("Hindi", hindiTrack.shortLabel)
        assertEquals("Track 1 · Hindi · 5.1 (MP4A-LATM)", hindiTrack.displayLabel)

        val unknownTrack = com.example.data.repository.ExtractedAudioTrackInfo(
            audioIndex = 1,
            extractorTrackIndex = 2,
            mimeType = "audio/opus",
            language = "und",
            channelCount = 0,
            sampleRate = 48000
        )
        assertEquals("Audio 2", unknownTrack.shortLabel)
        assertEquals("Track 2 · Audio 2 · Audio (OPUS)", unknownTrack.displayLabel)
    }
}
