package com.musichub.recommendations

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InnerTubeHomeProtocolTest {
    private fun config(loggedIn: Boolean, name: String = "WEB") = """
        ytcfg.set({"LOGGED_IN":$loggedIn,"SESSION_INDEX":"2","INNERTUBE_CONTEXT_CLIENT_NAME":1,
        "INNERTUBE_CONTEXT":{"client":{"clientName":"$name","clientVersion":"2.20261201.00.00","visitorData":"visitor"}}});
    """.trimIndent()

    @Test fun bootstrapUsesOrdinaryWebHome() {
        val result = parseInnerTubeBootstrap(config(true))
        assertEquals("FEwhat_to_watch", JSONObject(result.body).getString("browseId"))
        assertEquals("1", result.clientName)
        assertEquals("2", result.authUser)
        assertEquals("visitor", result.visitorData)
        assertFalse(result.toString().contains("visitor"))
    }

    @Test fun rejectsSignedOutAndMusicClients() {
        expect(HomeFailure.SESSION_REJECTED) { parseInnerTubeBootstrap(config(false)) }
        expect(HomeFailure.UNSUPPORTED) { parseInnerTubeBootstrap(config(true, "WEB_REMIX")) }
        expect(HomeFailure.SESSION_REJECTED) { parseInnerTubeBootstrap("") }
    }

    @Test fun authorizationUsesOnlySessionAndOrigin() {
        val result = innerTubeAuthorization("SAPISID=fixture", 1234)
        assertTrue(result.matches(Regex("SAPISIDHASH 1234_[a-f0-9]{40}")))
        assertFalse(result.contains("fixture"))
        assertEquals(result, innerTubeAuthorization("SAPISID=fixture", 1234))
        expect(HomeFailure.INVALID_SESSION) { innerTubeAuthorization("LOGIN_INFO=fixture", 1234) }
    }

    private fun video(id: String) = """
        {"richItemRenderer":{"content":{"videoRenderer":{"videoId":"$id",
        "title":{"simpleText":"Song"},"ownerText":{"simpleText":"Artist"},"lengthText":{"simpleText":"4:07"}}}}}
    """.trimIndent()
    private fun feed(loggedOut: Boolean) = """
        {"responseContext":{"mainAppWebResponseContext":{"loggedOut":$loggedOut}},
        "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"tabIdentifier":"FEwhat_to_watch",
        "selected":true,"content":{"richGridRenderer":{"contents":[${video("abcdefghijk")},${video("lmnopqrstuv")},${video("abcdefghijk")}]}}}}]}}}
    """.trimIndent()

    @Test fun preservesOrderAndRejectsAnonymousResponse() {
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), parseInnerTubeHome(feed(false)).map { it.id })
        expect(HomeFailure.SESSION_REJECTED) { parseInnerTubeHome(feed(true)) }
        expect(HomeFailure.SESSION_REJECTED) { parseInnerTubeHome("{}") }
    }

    @Test fun readsAuthenticatedInitialHtmlFeed() {
        val html = "<script>var ytInitialData = " + feed(false) + ";</script>"
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), parseInitialHome(html)?.map { it.id })
        assertEquals(null, parseInitialHome("<html></html>"))
        assertEquals(null, parseInitialHome("var ytInitialData = {};"))
        expect(HomeFailure.SESSION_REJECTED) {
            parseInitialHome("var ytInitialData = " + feed(true) + ";")
        }
    }

    @Test fun skipsUnrelatedJavaScriptConfigFragment() {
        val html = config(true) + """<script>ytcfg.set({"TIMING_INFO":function(){return 1;}});</script>"""
        assertEquals("2", parseInnerTubeBootstrap(html).authUser)
    }

    private fun expect(failure: HomeFailure, block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected " + failure)
        } catch (error: HomeException) { assertEquals(failure, error.failure) }
    }
}
