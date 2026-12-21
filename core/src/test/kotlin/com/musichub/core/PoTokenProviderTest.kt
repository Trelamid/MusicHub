package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PoTokenProviderTest {
    private val request = PoTokenRequest("abcdefghijk",
        PoTokenBinding(PoTokenBindingKind.VISITOR_DATA, "private-binding"),
        "private-visitor", null, "2.0.0", "0")

    @Test fun cacheIsScopedAndExpiresWithSixtySecondMargin() {
        var calls = 0
        var now = 1_000L
        val provider = PoTokenProvider(FakePoTokenGenerator {
            calls++
            PoTokenResult.Success(PoToken("fixture-$calls", it.binding, now + 120))
        }, clock = { now })
        val first = provider.get("session-a", request)
        assertEquals(first, provider.get("session-a", request))
        assertEquals(1, calls)
        now += 60
        assertEquals("fixture-2", provider.get("session-a", request).poToken)
        provider.get("session-b", request)
        provider.get("session-a", request.copy(videoId = "abcdefghij2"))
        provider.get("session-a", request.copy(binding = request.binding.copy(value = "another")))
        assertEquals(5, calls)
        provider.invalidate(request.videoId)
        provider.get("session-a", request)
        assertEquals(6, calls)
        provider.invalidateAll()
        provider.get("session-a", request)
        assertEquals(7, calls)
    }

    @Test fun retriesGenerationFailureOnceAndCachesSuccess() {
        var calls = 0
        val provider = PoTokenProvider(FakePoTokenGenerator {
            if (++calls == 1) PoTokenResult.Failure(PoTokenFailure.GenerationFailed())
            else PoTokenResult.Success(PoToken("fake-token", it.binding, 2_000))
        }, clock = { 1_000 })
        assertEquals("fake-token", provider.get("session", request).poToken)
        provider.get("session", request)
        assertEquals(2, calls)
    }

    @Test fun stopsAfterExactlyTwoFailures() {
        var calls = 0
        val provider = PoTokenProvider(FakePoTokenGenerator {
            calls++
            PoTokenResult.Failure(PoTokenFailure.GenerationFailed())
        })
        assertFailsWith<PoTokenFailure.GenerationFailed> { provider.get("session", request) }
        assertEquals(2, calls)
    }

    @Test fun terminalFailuresAreNotRetried() {
        for (error in listOf(PoTokenFailure.RuntimeUnavailable(), PoTokenFailure.SessionExpired(),
            PoTokenFailure.TokenRejected())) {
            var calls = 0
            val provider = PoTokenProvider(FakePoTokenGenerator {
                calls++
                PoTokenResult.Failure(error)
            })
            assertEquals(error.code, assertFailsWith<PoTokenFailure> {
                provider.get("session", request)
            }.code)
            assertEquals(1, calls)
            assertTrue(error.hasTerminalAudioAccessFailure())
        }
    }

    @Test fun rejectsWrongBindingAndExpiredResults() {
        var calls = 0
        val provider = PoTokenProvider(FakePoTokenGenerator {
            calls++
            PoTokenResult.Success(PoToken("fake", it.binding.copy(value = "wrong"), 1_060))
        }, clock = { 1_000 })
        assertFailsWith<PoTokenFailure.GenerationFailed> { provider.get("session", request) }
        assertEquals(2, calls)
    }

    @Test fun extendedDiagnosticsAreLazyAndNeverContainSecrets() {
        val lines = mutableListOf<String>()
        var enabled = false
        val provider = PoTokenProvider(FakePoTokenGenerator {
            PoTokenResult.Success(PoToken("private-token", it.binding, 2_000))
        }, clock = { 1_000 }, captureExtended = { enabled },
            observe = { event, numbers, labels -> lines += "$event $numbers $labels" })
        provider.get("private-session", request)
        assertTrue(lines.isEmpty())
        enabled = true
        provider.get("private-session", request)
        val log = lines.single()
        assertTrue(log.contains("cache_hit"))
        assertTrue(log.contains("VISITOR_DATA"))
        assertTrue(log.contains("2000"))
        assertFalse(log.contains("private-"))
        assertFalse(request.toString().contains("private-"))
    }
}
