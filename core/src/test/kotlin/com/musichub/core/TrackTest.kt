package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackTest {
    private val track = Track("abcdefghijk", "Title", "Channel", 180_000)

    @Test fun validIds() {
        assertTrue(isTrackId("AbCdEf012-_"))
        assertFalse(isTrackId("../escape00"))
        assertFalse(isTrackId("short"))
    }

    @Test fun estimates() {
        assertEquals(2_880_000L, estimateBytes(128, 180_000))
        assertNull(estimateBytes(-1, 180_000))
        assertNull(estimateBytes(128, 0))
        assertNull(estimateBytes(128, Long.MAX_VALUE))
        assertEquals(42L, AudioSource("https://example.org", 42, 128).estimatedBytes(180_000))
        assertEquals(2_880_000L, AudioSource("https://example.org", null, 128).estimatedBytes(180_000))
    }

    @Test fun sizes() {
        assertEquals("0,0 МБ", formatBytes(0))
        assertEquals("4,2 МБ", formatBytes(4_404_019))
        assertEquals("1023,0 МБ", formatBytes(1023L * 1024 * 1024))
        assertEquals("1024,0 МБ", formatBytes(1024L * 1024 * 1024))
        assertEquals("1,0 ГБ", formatBytes(1024L * 1024 * 1024, total = true))
        assertEquals("4.2 MB", formatBytes(4_404_019, locale = java.util.Locale.ENGLISH, megabytes = "MB", gigabytes = "GB"))
        assertEquals("1.0 GB", formatBytes(1024L * 1024 * 1024, total = true, locale = java.util.Locale.ENGLISH,
            megabytes = "MB", gigabytes = "GB"))
    }

    @Test fun durations() {
        assertEquals("0:00", formatTime(-1))
        assertEquals("3:00", formatTime(180_000))
        assertEquals("1:01:01", formatTime(3_661_000))
    }

    @Test fun restoreBounds() {
        assertEquals(PlaybackState(listOf(track), 0, 180_000, 2, true),
            PlaybackState(listOf(track), 99, 200_000, 7, true).normalized())
        assertEquals(PlaybackState(repeat = 1, shuffle = true),
            PlaybackState(emptyList(), 3, 10, 1, true).normalized())
    }
}
