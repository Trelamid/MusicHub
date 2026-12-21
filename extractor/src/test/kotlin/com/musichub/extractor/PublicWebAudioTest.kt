package com.musichub.extractor

import com.musichub.core.WebAudioException
import com.musichub.core.WebFallbackStage
import com.musichub.core.PoToken
import com.musichub.core.PoTokenBinding
import com.musichub.core.PoTokenBindingKind
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PublicWebAudioTest {
    private val id = "y_WxfQFc414"
    private val audio = "https://rr1.googlevideo.com/videoplayback?mime=audio%2Fwebm&clen=1234"
    private val video = "https://rr1.googlevideo.com/videoplayback?mime=video%2Fmp4"
    private val goodFormat = """{"url":"$audio","mimeType":"audio/webm","bitrate":128000,"contentLength":"1234"}"""
    private fun page(formats: String, status: String = "OK", videoId: String = id,
                     extra: String = "") = """
        <script>var ytInitialPlayerResponse = {
            "playabilityStatus":{"status":"$status"},
            "videoDetails":{"videoId":"$videoId"$extra},
            "streamingData":{"adaptiveFormats":[$formats]}
        };</script>
        """.trimIndent()

    @Test fun selectsAudioOnlyAndHighestValidBitrate() {
        val mixed = """{"url":"$video","mimeType":"video/mp4","bitrate":1000000}"""
        val drm = """{"url":"$audio","mimeType":"audio/webm","bitrate":256000,"drmFamilies":["WIDEVINE"]}"""
        val badHost = """{"url":"https://example.test/videoplayback?x=1","mimeType":"audio/mp4","bitrate":192000}"""
        val source = parsePublicWebAudio(id, page(listOf(mixed, drm, badHost, goodFormat).joinToString(","))) {
            it.getString("url")
        }
        assertEquals(audio, source.url)
        assertEquals(1234L, source.sizeBytes)
        assertEquals(128, source.bitrateKbps)
    }

    @Test fun refusesNonPublicOrDifferentVideoBeforeResolvingFormats() {
        for (html in listOf(page(goodFormat, "LOGIN_REQUIRED"), page(goodFormat, "UNPLAYABLE"),
            page(goodFormat, videoId = "abcdefghijk"), page(goodFormat, extra = ""","isPrivate":true"""),
            page(goodFormat, extra = ""","isLiveContent":true"""))) {
            assertEquals(WebFallbackStage.NOT_PUBLIC, assertFailsWith<WebAudioException> {
                parsePublicWebAudio(id, html) { throw AssertionError("Unexpected URL resolution") }
            }.stage)
        }
    }

    @Test fun diagnosticsReportStatusAndCandidateFailureWithoutUrls() {
        val events = mutableListOf<String>()
        val broken = """{"signatureCipher":"unavailable","mimeType":"audio/webm","bitrate":192000}"""
        val source = parsePublicWebAudio(id, page("$broken,$goodFormat"),
            { event, numbers, labels, _ -> events += "$event $numbers $labels" }, { true }) {
            if (it.has("signatureCipher")) throw java.io.IOException("secret URL")
            it.getString("url")
        }
        assertEquals(audio, source.url)
        kotlin.test.assertTrue(events.any { it.contains("audio.web.playability") && it.contains("OK") })
        kotlin.test.assertTrue(events.any { it.contains("audio.web.stream.failed") })
        kotlin.test.assertTrue(events.none { it.contains("https://") || it.contains("secret URL") })
    }

    @Test fun formatDiagnosticsAreOptInAndDoNotContainSecrets() {
        val events = mutableListOf<String>()
        val format = """{"signatureCipher":"SECRET_CIPHER","mimeType":"audio/webm","bitrate":192000}"""
        var enabled = false
        repeat(2) {
            assertFailsWith<WebAudioException> {
                parsePublicWebAudio(id, page(format), { event, numbers, labels, _ ->
                    events += "$event $numbers $labels"
                }, { enabled }) { null }
            }
            if (!enabled) assertEquals(emptyList(), events)
            enabled = true
        }
        kotlin.test.assertTrue(events.any { it.contains("audio.web.format.structure") && it.contains("hasSignatureCipher=true") })
        kotlin.test.assertTrue(events.any { it.contains("url_resolution_null") })
        kotlin.test.assertTrue(events.none { it.contains("SECRET_CIPHER") })
    }

    @Test fun missingResponseAndSabrOnlyAreReported() {
        assertEquals(WebFallbackStage.NO_RESPONSE, assertFailsWith<WebAudioException> {
            parsePublicWebAudio(id, "<html>Consent</html>") { null }
        }.stage)
        assertEquals(WebFallbackStage.NO_DIRECT_AUDIO, assertFailsWith<WebAudioException> {
            parsePublicWebAudio(id, page("")) { null }
        }.stage)
    }

    @Test fun authenticatedSabrIsDistinguishedFromMissingAudio() {
        val format = """{"itag":251,"mimeType":"audio/webm","bitrate":128000,"contentLength":"1234","lastModified":"42","approxDurationMs":"1000"}"""
        val endpoint = "https://rr1.googlevideo.com/videoplayback?expire=2000000000"
        val json = """{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$id"},
            "playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"AQID"}}},
            "streamingData":{"serverAbrStreamingUrl":"$endpoint","adaptiveFormats":[$format]}}"""
        val source = parseAuthenticatedWebAudio(id, json, clientVersion = "2.20261220.00.00") { null }
        val delivery = kotlin.test.assertIs<com.musichub.core.AudioDelivery.Sabr>(source.delivery)
        assertEquals(251L, delivery.formatId)
        assertEquals(42L, delivery.lastModified)
        assertEquals(1000L, delivery.durationMs)
        assertEquals("2.20261220.00.00", delivery.clientVersion)
        assertFailsWith<com.musichub.core.SabrProtocolException> {
            parseAuthenticatedWebAudio(id, json) { null }
        }
        assertEquals(1234L, source.sizeBytes)
        assertEquals(2000000000L, source.expiresAtEpochSeconds)
        assertFailsWith<com.musichub.core.UnsupportedAudioDeliveryException> { source.requireDirectHttp() }
        kotlin.test.assertFalse(source.toString().contains(endpoint))
    }

    @Test fun unsupportedFormatCanFallBackToAnotherAudioFormat() {
        val broken = """{"signatureCipher":"unavailable","mimeType":"audio/webm","bitrate":192000}"""
        val source = parsePublicWebAudio(id, page("$broken,$goodFormat")) {
            if (it.has("signatureCipher")) throw java.io.IOException("No signature")
            it.getString("url")
        }
        assertEquals(audio, source.url)
    }

    @Test fun suppliedTokenIsAppliedOnlyToValidatedAuthenticatedMedia() {
        val token = PoToken("fixture-token", PoTokenBinding(PoTokenBindingKind.VISITOR_DATA, "fixture"), 2_000)
        val stream = com.musichub.core.AudioStream(audio, 1234, 128, expiresAtEpochSeconds = 3_000)
        val updated = stream.withPoToken(token)
        assertEquals("fixture-token", updated.url.toHttpUrlOrNull()?.queryParameter("pot"))
        assertEquals(1940L, updated.expiresAtEpochSeconds)
        assertEquals(audio, stream.url)
        assertFailsWith<WebAudioException> {
            com.musichub.core.AudioStream("https://example.test/videoplayback?x=1", 1, 128)
                .withPoToken(token)
        }
    }
}
