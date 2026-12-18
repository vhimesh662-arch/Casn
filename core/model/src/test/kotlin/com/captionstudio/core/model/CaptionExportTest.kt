package com.captionstudio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionExportTest {

    @Test
    fun `formatSrtTime pads and clamps negative values`() {
        assertEquals("00:00:00,000", formatSrtTime(0L))
        assertEquals("00:00:00,000", formatSrtTime(-50L))
        assertEquals("01:02:03,045", formatSrtTime(3_723_045L))
        assertEquals("00:09:05,999", formatSrtTime(545_999L))
    }

    @Test
    fun `document exports to srt and plain text`() {
        val document = CaptionDocument(
            title = "clip.mp4",
            language = CaptionLanguage.ENGLISH,
            cues = listOf(
                CaptionCue(1, 0L, 1_500L, "Hello there"),
                CaptionCue(2, 2_000L, 4_250L, "Welcome back"),
            ),
        )

        val srt = document.toSrt()
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:01,500\nHello there"))
        assertTrue(srt.contains("2\n00:00:02,000 --> 00:00:04,250\nWelcome back"))
        assertTrue(srt.endsWith("\n"))
        assertEquals("Hello there\nWelcome back", document.toPlainText())
    }

    @Test
    fun `words group into readable cues`() {
        val words = listOf(
            RecognizedWord("hello", 0L, 300L),
            RecognizedWord("everyone", 350L, 800L),
            RecognizedWord("welcome", 1_900L, 2_300L),
            RecognizedWord("back", 2_350L, 2_650L),
            RecognizedWord("to", 2_700L, 2_800L),
            RecognizedWord("the", 2_850L, 2_950L),
            RecognizedWord("show.", 3_000L, 3_500L),
            RecognizedWord("Today", 3_600L, 4_000L),
            RecognizedWord("we", 4_050L, 4_200L),
            RecognizedWord("begin.", 4_250L, 4_800L),
        )

        val cues = buildCuesFromWords(words)
        assertEquals(3, cues.size)
        assertEquals("hello everyone", cues[0].text)
        assertEquals(0L, cues[0].startMs)
        assertEquals(800L, cues[0].endMs)
        assertEquals("welcome back to the show.", cues[1].text)
        assertEquals(1_900L, cues[1].startMs)
        assertEquals("Today we begin.", cues[2].text)
        assertEquals(listOf(1, 2, 3), cues.map { it.index })
    }

    @Test
    fun `long word runs split at seven words`() {
        val words = (1..9).map { index ->
            RecognizedWord("word$index", index * 300L, index * 300L + 200L)
        }
        val cues = buildCuesFromWords(words)
        assertEquals(2, cues.size)
        assertEquals(7, cues[0].text.split(" ").size)
        assertEquals(2, cues[1].text.split(" ").size)
    }

    @Test
    fun `segments merge close fragments and reindex`() {
        val cues = buildCuesFromSegments(
            listOf(
                RecognizedSegment("first part", 0L, 1_000L),
                RecognizedSegment(" second part", 1_200L, 2_000L),
                RecognizedSegment("far away", 4_500L, 5_500L),
            ),
        )
        assertEquals(2, cues.size)
        assertEquals("first part second part", cues[0].text)
        assertEquals(2_000L, cues[0].endMs)
        assertEquals("far away", cues[1].text)
        assertEquals(2, cues[1].index)
    }
}
