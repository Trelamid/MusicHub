package com.musichub.recommendations

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.core.HomeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YouTubeAccountClientTest {
    private fun item(id: String, privacy: String = "public", live: String = "none", duration: String = "PT3M14S") =
        """{"id":"$id","snippet":{"title":"Song","channelTitle":"Artist","liveBroadcastContent":"$live"},"status":{"privacyStatus":"$privacy"},"contentDetails":{"duration":"$duration"}}"""

    @Test fun onlyFinitePublicVideosAreReturnedAndDeduplicated() {
        val items = listOf(item("aBcdE_f-123"), item("aBcdE_f-123"),
            item("abcdefghijk", privacy = "private"), item("ABCDEFGHIJK", live = "live"),
            item("12345678901", duration = "PT0S"))
        val tracks = parseLikedVideos("""{"items":[""" + items.joinToString(",") + "]}")
        assertEquals(1, tracks.size)
        assertEquals("aBcdE_f-123", tracks[0].id)
        assertEquals(194000L, tracks[0].durationMs)
    }

    @Test fun emptyResponseIsSupported() {
        assertTrue(parseLikedVideos("""{"items":[]}""").isEmpty())
    }

    @Test(expected = HomeException::class)
    fun invalidResponseIsRejected() {
        parseLikedVideos("{}")
    }
}
