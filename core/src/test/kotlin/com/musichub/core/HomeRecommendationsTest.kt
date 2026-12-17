package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeRecommendationsTest {
    private fun text(s: String) = mapOf("simpleText" to s)
    private fun item(renderer: String, value: Map<*, *>) = mapOf("richItemRenderer" to mapOf("content" to mapOf(renderer to value)))
    private fun legacy(id: String = "abcdefghijk", time: String = "4:07", extra: Map<String, Any> = emptyMap()) =
        item("videoRenderer", mapOf("videoId" to id, "title" to text("Song"), "ownerText" to text("Artist"), "lengthText" to text(time)) + extra)
    private fun lockup(type: String = "LOCKUP_CONTENT_TYPE_VIDEO") = item("lockupViewModel", mapOf(
        "contentId" to "lmnopqrstuv", "contentType" to type,
        "metadata" to mapOf("lockupMetadataViewModel" to mapOf(
            "title" to mapOf("content" to "Modern song"),
            "metadata" to mapOf("contentMetadataViewModel" to mapOf("metadataRows" to listOf(
                mapOf("metadataParts" to listOf(mapOf("text" to mapOf("content" to "Modern artist"))))))))),
        "contentImage" to mapOf("thumbnailViewModel" to mapOf("overlays" to listOf(
            mapOf("thumbnailBottomOverlayViewModel" to mapOf("badges" to listOf(
                mapOf("thumbnailBadgeViewModel" to mapOf("text" to "1:02:03"))))))))))
    private fun page(items: List<Any>, loggedOut: Boolean? = false): Map<String, Any> = mapOf(
        "responseContext" to mapOf("mainAppWebResponseContext" to mapOf("loggedOut" to loggedOut)),
        "contents" to mapOf("twoColumnBrowseResultsRenderer" to mapOf("tabs" to listOf(
            mapOf("tabRenderer" to mapOf("tabIdentifier" to "FEwhat_to_watch", "selected" to true,
                "content" to mapOf("richGridRenderer" to mapOf("contents" to items))))))))

    @Test fun preservesOrderAndDeduplicatesBothLayouts() {
        val tracks = youtubeHomeTracks(page(listOf(lockup(), legacy(), lockup())), true)
        assertEquals(listOf(Track("lmnopqrstuv", "Modern song", "Modern artist", 3723000),
            Track("abcdefghijk", "Song", "Artist", 247000)), tracks)
    }
    @Test fun excludesNonVideosLiveShortsAndMalformedEntries() {
        val live = legacy(extra = mapOf("thumbnailOverlays" to listOf(mapOf("thumbnailOverlayTimeStatusRenderer" to mapOf("style" to "LIVE")))))
        val shorts = legacy(extra = mapOf("navigationEndpoint" to mapOf("reelWatchEndpoint" to emptyMap<String, String>())))
        val upcoming = legacy(extra = mapOf("upcomingEventData" to emptyMap<String, String>()))
        val ad = item("adSlotRenderer", mapOf("videoRenderer" to legacy()))
        assertTrue(youtubeHomeTracks(page(listOf(live, shorts, upcoming, ad, lockup("LOCKUP_CONTENT_TYPE_PLAYLIST"),
            legacy(id = "bad"), legacy(time = "LIVE"), legacy(time = "1:99"))), true).isEmpty())
    }
    @Test fun requiresExplicitAuthenticationAndRejectsContradictions() {
        for ((loggedOut, login) in listOf(true to true, false to false, null to null)) {
            assertEquals(HomeFailure.SESSION_REJECTED, assertFailsWith<HomeException> {
                youtubeHomeTracks(page(listOf(legacy()), loggedOut), login)
            }.failure)
        }
        assertEquals(1, youtubeHomeTracks(page(listOf(legacy()), null), true).size)
        assertEquals(1, youtubeHomeTracks(page(listOf(legacy()), false), null).size)
    }
    @Test fun unsupportedAndEmptyAreDifferent() {
        assertEquals(HomeFailure.UNSUPPORTED, assertFailsWith<HomeException> { youtubeHomeTracks(emptyMap<String, Any>(), true) }.failure)
        assertTrue(youtubeHomeTracks(page(emptyList()), true).isEmpty())
    }
    @Test fun capsFeedSize() {
        val items = (0..100).map { legacy(id = it.toString().padStart(11, 'a')) }
        assertEquals(YOUTUBE_HOME_LIMIT, youtubeHomeTracks(page(items), true).size)
    }
    private fun continuation(token: String, api: String = "/youtubei/v1/browse") = mapOf(
        "continuationItemRenderer" to mapOf("trigger" to "CONTINUATION_TRIGGER_ON_ITEM_SHOWN",
            "continuationEndpoint" to mapOf("clickTrackingParams" to "click",
                "commandMetadata" to mapOf("webCommandMetadata" to mapOf("apiUrl" to api)),
                "continuationCommand" to mapOf("token" to token, "request" to "CONTINUATION_REQUEST_TYPE_BROWSE"))))

    private fun continuationPage(items: List<Any>, target: String = "browse-feedFEwhat_to_watch", loggedOut: Boolean = false) =
        mapOf("responseContext" to mapOf("mainAppWebResponseContext" to mapOf("loggedOut" to loggedOut)),
            "onResponseReceivedActions" to listOf(mapOf("appendContinuationItemsAction" to
                mapOf("targetId" to target, "continuationItems" to items))))

    @Test fun followsHomeCursorAndAppendsUniqueVideosInOrder() {
        val first = youtubeHomePage(page(listOf(legacy(), continuation("page-two"))), null)
        val next = checkNotNull(first.continuation)
        assertEquals("page-two", next.token)
        assertEquals("click", next.clickTrackingParams)
        val second = youtubeHomeContinuation(continuationPage(listOf(legacy(), lockup(), continuation("page-three"))), next)
        assertEquals("page-three", second.continuation?.token)
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), appendHomeTracks(first.tracks, second.tracks).map(Track::id))
        val last = youtubeHomeContinuation(continuationPage(listOf(lockup())), checkNotNull(second.continuation))
        assertNull(last.continuation)
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), appendHomeTracks(appendHomeTracks(first.tracks, second.tracks), last.tracks).map(Track::id))
        assertTrue(!next.toString().contains("page-two"))
    }

    @Test fun rejectsUnrelatedAndAnonymousContinuation() {
        val cursor = HomeContinuation("page-two", null, "browse-feedFEwhat_to_watch")
        assertEquals(HomeFailure.UNSUPPORTED, assertFailsWith<HomeException> {
            youtubeHomeContinuation(continuationPage(listOf(legacy()), target = "another-feed"), cursor)
        }.failure)
        assertEquals(HomeFailure.SESSION_REJECTED, assertFailsWith<HomeException> {
            youtubeHomeContinuation(continuationPage(listOf(legacy()), loggedOut = true), cursor)
        }.failure)
        assertNull(youtubeHomePage(page(listOf(legacy(), continuation("invalid", "/youtubei/v1/next"))), true).continuation)
    }

    @Test fun allowsMoreThanFiftyItemsAndEmptyPageWithCursor() {
        val items = (0..65).map { legacy(id = it.toString().padStart(11, 'a')) }
        val first = youtubeHomePage(page(items + continuation("next")), true)
        assertEquals(66, first.tracks.size)
        val empty = youtubeHomeContinuation(continuationPage(listOf(continuation("another"))),
            checkNotNull(first.continuation))
        assertTrue(empty.tracks.isEmpty())
        assertEquals("another", empty.continuation?.token)
    }

    @Test fun readsLegacyRichGridContinuation() {
        val response = mapOf("continuationContents" to mapOf("richGridContinuation" to mapOf(
            "contents" to listOf(legacy()), "continuations" to listOf(mapOf(
                "nextContinuationData" to mapOf("continuation" to "legacy-next", "clickTrackingParams" to "click"))))))
        val page = youtubeHomeContinuation(response, HomeContinuation("initial", null, null))
        assertEquals(1, page.tracks.size)
        assertEquals("legacy-next", page.continuation?.token)
    }

    @Test fun readsBalancedObjectsAndRejectsTruncatedPage() {
        val data = """{"title":"a } \" { b","nested":{"yes":true}}"""
        assertEquals(data, youtubeHomeJson("<script>var ytInitialData = $data;</script>"))
        assertEquals(data, youtubeHomeJson("<script>window[\"ytInitialData\"] = $data;</script>"))
        assertNull(youtubeHomeJson("var ytInitialData = {"))
        assertEquals(listOf("""{"LOGGED_IN":true}"""), youtubeConfigJson("ytcfg.set({\"LOGGED_IN\":true});"))
    }
    @Test fun validatesUserSuppliedHeaderWithoutLeakingIt() {
        assertEquals("LOGIN_INFO=abc=; PREF=hl=en", youtubeSessionHeader("Cookie: LOGIN_INFO=abc=; PREF=hl=en\n"))
        for (bad in listOf("", "PREF=abc", "LOGIN_INFO=abc\nX-Test: value", "LOGIN_INFO=abc; LOGIN_INFO=def", "LOGIN_INFO=\"abc\"", "LOGIN_INFO=")) {
            assertEquals(HomeFailure.INVALID_SESSION, assertFailsWith<HomeException> { youtubeSessionHeader(bad) }.failure)
        }
    }
}
