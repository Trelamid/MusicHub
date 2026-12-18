package com.musichub

import android.app.SearchManager
import android.content.Intent
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.player.ACTION_PLAY_FROM_SEARCH
import com.musichub.player.voiceSearchMediaItem
import com.musichub.player.voiceSearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceSearchIntentTest {
    @Test fun readsAndTrimsAssistantQuery() {
        val intent = Intent(ACTION_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, "  Massive Attack  ")
        assertEquals("Massive Attack", voiceSearchQuery(intent))
    }

    @Test fun fallsBackToMediaTitle() {
        val intent = Intent(ACTION_PLAY_FROM_SEARCH).putExtra(MediaStore.EXTRA_MEDIA_TITLE, "Teardrop")
        assertEquals("Teardrop", voiceSearchQuery(intent))
    }

    @Test fun ignoresOtherActionsAndBlankQueries() {
        assertNull(voiceSearchQuery(Intent(Intent.ACTION_VIEW).putExtra(SearchManager.QUERY, "song")))
        assertNull(voiceSearchQuery(Intent(ACTION_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, "  ")))
    }

    @Test fun createsMedia3SearchRequest() {
        assertEquals("Teardrop", voiceSearchMediaItem("Teardrop").requestMetadata.searchQuery)
    }
}
