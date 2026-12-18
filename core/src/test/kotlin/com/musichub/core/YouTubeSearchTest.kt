package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YouTubeSearchTest {
    private fun video(id: String) = mapOf("videoRenderer" to mapOf(
        "videoId" to id, "title" to mapOf("simpleText" to "Song"),
        "ownerText" to mapOf("simpleText" to "Artist"),
        "lengthText" to mapOf("simpleText" to "3:21")))
    private fun cursor(token: String) = mapOf("continuationItemRenderer" to mapOf(
        "continuationEndpoint" to mapOf("clickTrackingParams" to "track",
            "commandMetadata" to mapOf("webCommandMetadata" to mapOf("apiUrl" to "/youtubei/v1/search")),
            "continuationCommand" to mapOf("token" to token, "request" to "CONTINUATION_REQUEST_TYPE_SEARCH"))))
    private fun first(items: List<Any>, loggedOut: Boolean = false) = mapOf(
        "responseContext" to mapOf("mainAppWebResponseContext" to mapOf("loggedOut" to loggedOut)),
        "contents" to mapOf("twoColumnSearchResultsRenderer" to mapOf("primaryContents" to
            mapOf("sectionListRenderer" to mapOf("targetId" to "search-feed", "contents" to items)))))

    @Test fun parsesPagesAndIgnoresShelves() {
        val first = youtubeSearchFirst(first(listOf(mapOf("itemSectionRenderer" to mapOf("contents" to listOf(
            video("abcdefghijk"), mapOf("shelfRenderer" to video("zzzzzzzzzzz"))))), cursor("next"))))
        assertEquals(listOf("abcdefghijk"), first.tracks.map { it.id })
        val next = checkNotNull(first.next)
        assertTrue(!next.toString().contains("next"))
        val response = mapOf("onResponseReceivedCommands" to listOf(mapOf("appendContinuationItemsAction" to mapOf(
            "targetId" to "search-feed", "continuationItems" to listOf(
                mapOf("itemSectionRenderer" to mapOf("contents" to listOf(video("lmnopqrstuv")))))))))
        val second = youtubeSearchContinuation(response, next)
        assertEquals(listOf("lmnopqrstuv"), second.tracks.map { it.id })
        assertNull(second.next)
    }

    @Test fun rejectsAnonymousAndWrongTarget() {
        assertEquals(HomeFailure.SESSION_REJECTED, assertFailsWith<HomeException> {
            youtubeSearchFirst(first(emptyList(), loggedOut = true))
        }.failure)
        assertEquals(HomeFailure.SESSION_REJECTED, assertFailsWith<HomeException> {
            youtubeSearchFirst(first(emptyList()) - "responseContext")
        }.failure)
        assertEquals(HomeFailure.UNSUPPORTED, assertFailsWith<HomeException> {
            youtubeSearchContinuation(mapOf("onResponseReceivedCommands" to listOf(mapOf(
                "appendContinuationItemsAction" to mapOf("targetId" to "other", "continuationItems" to emptyList<Any>())))),
                YouTubeSearchCursor("cursor", null, "search-feed"))
        }.failure)
    }
}
