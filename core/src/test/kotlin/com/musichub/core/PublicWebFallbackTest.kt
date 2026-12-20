package com.musichub.core

import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class PublicWebFallbackTest {
    @Test fun urlRejectionExplainsValidationWithoutDisclosingUrl() {
        assertEquals("invalid_host", publicAudioUrlRejection("https://example.test/videoplayback?token=SECRET"))
        assertEquals("invalid_path", publicAudioUrlRejection("https://rr1.googlevideo.com/other?token=SECRET"))
        assertEquals("not_audio_mime", publicAudioUrlRejection("https://rr1.googlevideo.com/videoplayback?mime=video%2Fmp4"))
        assertNull(publicAudioUrlRejection("https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm"))
    }
    private val id = "y_WxfQFc414"
    private val url = "https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm&clen=1234"
    private val source = AudioSource(url, 1234, 128)
    private val denied = AudioAccessException(AudioAccessFailure(AccessStatus.UNPLAYABLE, AccessReason.UNAVAILABLE), IOException())

    @Test fun primarySuccessDoesNotCallWeb() {
        assertSame(source, resolveWithPublicWeb({ source }, { error("Unexpected fallback") }) { _, _ -> error("Unexpected event") })
    }

    @Test fun eligibleFailureResolvesOnceAndLogsOutcome() {
        val events = mutableListOf<WebFallbackStage>()
        var calls = 0
        assertSame(source, resolveWithPublicWeb({ throw denied }, { calls++; source }) { stage, _ -> events += stage })
        assertEquals(1, calls)
        assertEquals(listOf(WebFallbackStage.ATTEMPT, WebFallbackStage.RESOLVED), events)
    }

    @Test fun restrictedContentAndOtherErrorsNeverCallWeb() {
        var calls = 0
        for (reason in AccessReason.entries - setOf(AccessReason.UNAVAILABLE, AccessReason.APP_REJECTED)) {
            val error = AudioAccessException(AudioAccessFailure(AccessStatus.UNPLAYABLE, reason), IOException())
            assertSame(error, assertFailsWith<AudioAccessException> {
                resolveWithPublicWeb({ throw error }, { calls++; source }) { _, _ -> calls++ }
            })
        }
        assertFalse(AudioAccessFailure(AccessStatus.LOGIN_REQUIRED, AccessReason.UNAVAILABLE).canTryPublicWeb())
        assertTrue(AudioAccessFailure(AccessStatus.ERROR, AccessReason.APP_REJECTED).canTryPublicWeb())
        assertFailsWith<IOException> { resolveWithPublicWeb({ throw IOException() }, { calls++; source }) { _, _ -> calls++ } }
        assertEquals(0, calls)
    }

    @Test fun failurePreservesOriginalErrorAndCancellationPropagates() {
        val events = mutableListOf<WebFallbackStage>()
        assertSame(denied, assertFailsWith<AudioAccessException> {
            resolveWithPublicWeb({ throw denied }, { throw WebAudioException(WebFallbackStage.NO_DIRECT_AUDIO) }) { stage, _ -> events += stage }
        })
        assertEquals(listOf(WebFallbackStage.ATTEMPT, WebFallbackStage.NO_DIRECT_AUDIO), events)
        assertFailsWith<CancellationException> {
            resolveWithPublicWeb({ throw denied }, { throw CancellationException() }) { _, _ -> }
        }
    }

    @Test fun verifiesExactPublicIdentityAndStatus() {
        assertTrue(isPublicWebResponse(id, id, "OK", false, false))
        assertFalse(isPublicWebResponse(id, "abcdefghijk", "OK", false, false))
        assertFalse(isPublicWebResponse(id, id, "LOGIN_REQUIRED", false, false))
        assertFalse(isPublicWebResponse(id, id, "OK", true, false))
        assertFalse(isPublicWebResponse(id, id, "OK", false, true))
        assertFalse(isPublicWebResponse(id, null, "OK", false, false))
    }

    @Test fun extractsBalancedJsonWithoutExecutingScript() {
        val json = """{"videoDetails":{"title":"A } \" { \\ song"},"playabilityStatus":{"status":"OK"}}"""
        assertEquals(json, publicPlayerJson("<script>var ytInitialPlayerResponse = " + json + ";other()</script>"))
        assertEquals(json, publicPlayerJson("<script>window[\"ytInitialPlayerResponse\"]=" + json + ";</script>"))
        assertNull(publicPlayerJson("consent screen"))
        assertNull(publicPlayerJson("var ytInitialPlayerResponse = {\"missing\":"))
    }

    @Test fun rejectsNonAudioAndUntrustedUrls() {
        assertEquals(source, publicAudioSource(url, "audio/webm; codecs=\"opus\"", null, 128000))
        assertNull(publicAudioSource(url, "video/mp4", 1234, 128000))
        assertNull(publicAudioSource(url.replace("audio%2Fwebm", "video%2Fmp4"), "audio/webm", 1234, 128000))
        assertNull(publicAudioSource(url, "audio/webm", 1234, 0))
        listOf("http://rr1.googlevideo.com/videoplayback?x=1", "https://googlevideo.com.example/videoplayback?x=1",
            "https://user@rr1.googlevideo.com/videoplayback?x=1", "https://rr1.googlevideo.com:8443/videoplayback?x=1",
            "https://rr1.googlevideo.com/other?x=1", "https://rr1.googlevideo.com/videoplayback?x=1#fragment").forEach {
            assertFalse(isPublicAudioUrl(it), it)
        }
    }
}
