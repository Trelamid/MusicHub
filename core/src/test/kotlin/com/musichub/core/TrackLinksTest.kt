package com.musichub.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrackLinksTest {
    private val id = "aBcdE_f-123"
    private val host = "music.example.org"

    @Test fun roundTripsAppLinksAndCustomLinks() {
        assertEquals(id, TrackLinks.fromUri(TrackLinks.share(id, host), host))
        assertEquals(id, TrackLinks.fromUri(TrackLinks.share(id, ""), ""))
        assertEquals("https://$host/track/?v=$id", TrackLinks.share(id, host))
        assertEquals("musichub://track/$id", TrackLinks.share(id, ""))
    }

    @Test fun productionPagesLinkRoundTrips() {
        val production = "musichub-app.pages.dev"
        assertTrue(TrackLinks.validHost(production))
        val link = "https://$production/track/?v=$id"
        assertEquals(link, TrackLinks.share(id, production))
        assertEquals(id, TrackLinks.fromUri(link, production))
        assertEquals(id, TrackLinks.fromText("MusicHub\n$link\nTitle", production))
        assertNull(TrackLinks.fromUri(link, host))
        assertNull(TrackLinks.fromUri("https://musichub.6969inot69.workers.dev/track/?v=$id", production))
        assertNull(TrackLinks.fromUri(link.replace(production, "$production.evil.org"), production))
    }

    @Test fun readsCommonYouTubeShareFormats() {
        for (url in listOf(TrackLinks.youtube(id), "https://youtu.be/$id?si=abc", "https://m.youtube.com/watch?feature=share&v=$id",
            "https://www.youtube.com/shorts/$id?si=x", "https://www.youtube.com/live/$id",
            "https://music.youtube.com/watch?v=$id", "https://youtube.com/watch?v=$id&list=PLabc",
            "http://youtu.be/$id")) {
            assertEquals(id, TrackLinks.fromUri(url, host), url)
        }
    }

    @Test fun rejectsNonVideoYouTubeLinks() {
        for (domain in listOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")) {
            for (path in listOf("/", "/playlist?list=PLabc", "/channel/$id", "/results?search_query=$id",
                "/watch", "/watch?v=$id&v=abcdefghijk", "/shorts/$id/extra", "/live/", "/embed/$id")) {
                val url = "https://$domain$path"
                assertNull(TrackLinks.fromUri(url, host), url)
            }
        }
        assertNull(TrackLinks.fromUri("https://youtu.be/", host))
        assertNull(TrackLinks.fromUri("https://youtu.be/$id/extra", host))
    }

    @Test fun readsSharedText() {
        assertEquals(id, TrackLinks.fromText("Listen!\n(https://youtu.be/$id?si=x)\nTitle", host))
        assertEquals(id, TrackLinks.fromText("${TrackLinks.custom(id)}\n${TrackLinks.youtube(id)}", host))
    }

    @Test fun rejectsOtherHostsAndMisleadingAuthorities() {
        for (url in listOf("https://www.youtube.com.evil.org/watch?v=$id", "https://evil.org/watch?v=$id",
            "https://www.youtube.com@evil.org/watch?v=$id", "https://evil.org@www.youtube.com/watch?v=$id",
            "https://www.youtube.com:443/watch?v=$id", "https://www.youtube.com:/watch?v=$id",
            "https://music.youtube.com.evil.org/watch?v=$id", "https://other.example.org/track/?v=$id",
            "file:///track/$id", "musichub://audio/$id")) assertNull(TrackLinks.fromUri(url, host), url)
    }

    @Test fun rejectsMalformedOrAmbiguousIdentifiers() {
        for (url in listOf("https://www.youtube.com/watch?v=short", "https://www.youtube.com/watch?v=$id&v=abcdefghijk",
            "https://www.youtube.com/watch?playlist=$id", "https://youtu.be/$id/extra", "musichub://track/$id?extra=1",
            "musichub://track/../$id", "https://$host/track/?v=%61BcdE_f-123", "https://$host/other/?v=$id",
            "https://youtu.be/$id%2f", "https://$host/track/?v=$id&v=$id")) assertNull(TrackLinks.fromUri(url, host), url)
        assertFailsWith<IllegalArgumentException> { TrackLinks.share("invalid", host) }
    }

    @Test fun rejectsUnconfiguredWebsiteAndOversizedInput() {
        assertNull(TrackLinks.fromUri(TrackLinks.share(id, host), ""))
        assertNull(TrackLinks.fromText("x".repeat(8193) + TrackLinks.youtube(id), host))
        assertNull(TrackLinks.fromUri("https://youtu.be/$id?x=" + "a".repeat(4096), host))
        assertNull(TrackLinks.fromText("https://evil.org/?next=${TrackLinks.youtube(id)}", host))
    }

    @Test fun validatesConfiguredDomain() {
        assertTrue(TrackLinks.validHost(host))
        for (bad in listOf("", "www.youtube.com", "music.youtube.com", "youtu.be", "google.com", "localhost", "127.0.0.1",
            "https://$host", "$host/path", "MUSIC.EXAMPLE.ORG", "bad-.org", "music.invalid")) {
            assertFalse(TrackLinks.validHost(bad), bad)
            assertFailsWith<IllegalArgumentException> { TrackLinks.share(id, bad.ifEmpty { "localhost" }) }
        }
    }
}
