package com.captionstudio.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormattersTest {

    @Test
    fun `formatDuration handles short and long videos`() {
        assertEquals("0:00", formatDuration(0L))
        assertEquals("0:00", formatDuration(-100L))
        assertEquals("0:09", formatDuration(9_999L))
        assertEquals("1:05", formatDuration(65_000L))
        assertEquals("1:01:01", formatDuration(3_661_000L))
    }

    @Test
    fun `formatFileSize uses readable units`() {
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("1.00 KB", formatFileSize(1024L))
        assertEquals("1.50 MB", formatFileSize(1_572_864L))
        assertEquals("12.5 MB", formatFileSize(13_107_200L))
        assertEquals("120 MB", formatFileSize(125_829_120L))
        assertNull(formatFileSize(null))
        assertNull(formatFileSize(-1L))
    }

    @Test
    fun `formatResolution ignores missing dimensions`() {
        assertEquals("1080 × 1920", formatResolution(1080, 1920))
        assertNull(formatResolution(null, 1920))
        assertNull(formatResolution(0, 1920))
    }

    @Test
    fun `default language follows device locale when supported`() {
        assertEquals(CaptionLanguage.HINDI, CaptionLanguage.defaultForLocale("hi"))
        assertEquals(CaptionLanguage.ENGLISH, CaptionLanguage.defaultForLocale("en"))
        assertEquals(CaptionLanguage.ENGLISH, CaptionLanguage.defaultForLocale("fr"))
        assertEquals(CaptionLanguage.ENGLISH, CaptionLanguage.defaultForLocale(null))
    }

    @Test
    fun `video info exposes formatted metadata`() {
        val video = VideoAssetInfo(
            uri = "content://example/video/1",
            displayName = "trip.mp4",
            durationMs = 125_000L,
            sizeBytes = 1_572_864L,
            width = 1920,
            height = 1080,
        )

        assertEquals("2:05", video.formattedDuration)
        assertEquals("1.50 MB", video.formattedSize)
        assertEquals("1920 × 1080", video.formattedResolution)
    }
}
