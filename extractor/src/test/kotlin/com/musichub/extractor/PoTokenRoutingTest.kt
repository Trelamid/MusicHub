package com.musichub.extractor

import com.musichub.core.AudioStream
import com.musichub.core.PoTokenFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PoTokenRoutingTest {
    @Test fun publicAndDisabledPersonalizationNeverCallAuthenticatedSource() {
        var public = 0
        var authenticated = 0
        val stream = AudioStream("https://example.test/audio", 100, 128)
        val router = AudioSourceRouter(
            NewPipeAudioSource { public++; stream },
            InnerTubeWebAudioSource { _, _ -> authenticated++; throw PoTokenFailure.RuntimeUnavailable() }
        )
        assertEquals(stream, router.resolve("abcdefghijk", AudioRequestContext(null, true)))
        assertEquals(stream, router.resolve("abcdefghijk", AudioRequestContext("fixture", false)))
        assertEquals(2, public)
        assertEquals(0, authenticated)
        val failure = assertFailsWith<AudioResolutionException> {
            router.resolve("abcdefghijk", AudioRequestContext("fixture", true))
        }
        assertEquals(AudioResolutionFailure.RUNTIME_UNAVAILABLE, failure.kind)
        assertEquals(2, public)
        assertEquals(1, authenticated)
    }

    @Test fun tokenErrorsDoNotTriggerBotRetryOrFallback() {
        val errors = listOf(
            PoTokenFailure.GenerationFailed() to AudioResolutionFailure.GENERATION_FAILED,
            PoTokenFailure.TokenRejected() to AudioResolutionFailure.TOKEN_REJECTED,
            PoTokenFailure.SessionExpired() to AudioResolutionFailure.SESSION_EXPIRED
        )
        for ((failure, expected) in errors) {
            var calls = 0
            val router = AudioSourceRouter(NewPipeAudioSource { error("Unexpected public fallback") },
                InnerTubeWebAudioSource { _, _ -> calls++; throw failure },
                wait = { error("Unexpected router retry") })
            assertEquals(expected, assertFailsWith<AudioResolutionException> {
                router.resolve("abcdefghijk", AudioRequestContext("fixture", true))
            }.kind)
            assertEquals(1, calls)
        }
    }
}
