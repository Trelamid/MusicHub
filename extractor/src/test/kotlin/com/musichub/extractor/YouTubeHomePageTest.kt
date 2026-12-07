package com.musichub.extractor

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class YouTubeHomePageTest {
    private fun page(loggedIn: Boolean) = """
        <script>ytcfg.set({"LOGGED_IN":$loggedIn});</script>
        <script>var ytInitialData = {
          "responseContext":{"mainAppWebResponseContext":{"loggedOut":${!loggedIn}}},
          "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{
            "tabIdentifier":"FEwhat_to_watch","selected":true,
            "content":{"richGridRenderer":{"contents":[{"richItemRenderer":{"content":{"videoRenderer":{
              "videoId":"abcdefghijk","title":{"runs":[{"text":"Track"}]},
              "ownerText":{"runs":[{"text":"Artist"}]},"lengthText":{"simpleText":"3:21"}
            }}}}]}}
          }}]}}
        };</script>
    """.trimIndent()

    @Test fun parsesAuthenticatedHtml() {
        assertEquals(listOf(Track("abcdefghijk", "Track", "Artist", 201000)), parseYouTubeHomePage(page(true)))
    }

    @Test fun refusesAnonymousAndMalformedPages() {
        assertEquals(HomeFailure.SESSION_REJECTED, assertFailsWith<HomeException> { parseYouTubeHomePage(page(false)) }.failure)
        assertEquals(HomeFailure.UNSUPPORTED, assertFailsWith<HomeException> { parseYouTubeHomePage("<html>Consent</html>") }.failure)
    }
}
