package com.example

import com.example.data.whisper.WhisperApiClient
import com.example.data.whisper.WhisperSegmentDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperApiClientTest {

    private val client = WhisperApiClient()

    @Test
    fun `normalizes local and remote server urls`() {
        assertEquals("http://192.168.1.45:8000", client.normalizeBaseUrl("192.168.1.45:8000/"))
        assertEquals("https://user-whisper.hf.space", client.normalizeBaseUrl("user-whisper.hf.space/"))
        assertEquals("https://example.trycloudflare.com", client.normalizeBaseUrl("https://example.trycloudflare.com"))
    }

    @Test
    fun `splits long whisper segments and resolves overlaps`() {
        val longText = "This is a very long movie dialogue sentence that definitely exceeds eighty four characters and should split cleanly into readable lines."
        val cues = client.refineSegmentsToReadableCues(
            listOf(
                WhisperSegmentDto(start = 1.0, end = 7.0, text = longText),
                WhisperSegmentDto(start = 6.5, end = 9.0, text = "Next speaker line.")
            )
        )
        assertTrue(cues.size >= 3)
        for (i in 1 until cues.size) {
            assertTrue("Expected monotonic non-overlapping cues", cues[i].startMs >= cues[i - 1].endMs)
        }
    }
}
