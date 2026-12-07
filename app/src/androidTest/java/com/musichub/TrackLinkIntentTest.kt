package com.musichub

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.sharing.TrackSharing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrackLinkIntentTest {
    private val app = ApplicationProvider.getApplicationContext<MusicHubApp>()
    private val id = "aBcdE_f-123"

    private fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)

    private fun resolves(url: String): Boolean {
        @Suppress("DEPRECATION")
        val activities = app.packageManager.queryIntentActivities(view(url), PackageManager.MATCH_DEFAULT_ONLY)
        return activities.any { it.activityInfo.name == MainActivity::class.java.name }
    }

    @Test fun videoLinksResolveAndParse() {
        for (host in listOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")) {
            for (path in listOf("/watch?v=" + id, "/shorts/" + id, "/live/" + id)) {
                val url = "https://" + host + path
                assertTrue(url, resolves(url))
                assertEquals(url, id, TrackSharing.receive(view(url)))
            }
        }
        for (url in listOf("https://youtu.be/" + id, "http://youtu.be/" + id,
            "https://musichub-app.pages.dev/track/?v=" + id, "musichub://track/" + id)) {
            assertTrue(url, resolves(url))
            assertEquals(url, id, TrackSharing.receive(view(url)))
        }
    }

    @Test fun unrelatedPathsAndHostsDoNotResolve() {
        for (url in listOf("https://www.youtube.com/", "https://www.youtube.com/playlist?list=PLabc",
            "https://www.youtube.com/channel/" + id, "https://www.youtube.com/shorts/" + id + "/extra",
            "https://youtu.be/" + id + "/extra", "https://www.youtube.com.evil.org/watch?v=" + id,
            "https://musichub-app.pages.dev/privacy/")) {
            assertFalse(url, resolves(url))
            assertNull(url, TrackSharing.receive(view(url)))
        }
    }

    @Test fun malformedWatchQueryIsRejectedByParser() {
        // Android's manifest filters match paths, not the video query on all supported API levels.
        for (url in listOf("https://www.youtube.com/watch", "https://music.youtube.com/watch?v=short",
            "https://www.youtube.com/watch?v=" + id + "&v=abcdefghijk")) {
            assertNull(url, TrackSharing.receive(view(url)))
        }
    }
}
