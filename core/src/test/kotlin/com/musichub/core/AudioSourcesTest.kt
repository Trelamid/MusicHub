package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioSourcesTest {
    @Test fun metadataWins() {
        val url = "https://audio.example.test/play?clen=200"
        assertEquals(AudioStream(url, 100, 128), directAudioSource(url, 100, 128))
    }

    @Test fun queryLengthFallback() {
        val url = "https://audio.example.test/play?x=1&clen=4096&sig=a%2Bb"
        assertEquals(AudioStream(url, 4096, 128), directAudioSource(url, -1, 128))
    }

    @Test fun bitrateFallback() {
        val url = "https://audio.example.test/play?clen=invalid&clen=0"
        assertEquals(2_880_000L, directAudioSource(url, null, 128)?.estimatedBytes(180_000))
        assertNull(directAudioSource(url, null, -1)?.estimatedBytes(180_000))
    }

    @Test fun onlyValidHttps() {
        for (url in listOf("http://audio.example.test", "file:///audio", "https://", "https://a b.test",
            "https://user:pass@audio.example.test", "https:/audio", "not a URL")) {
            assertNull(directAudioSource(url, 100, 128), url)
        }
    }
}
