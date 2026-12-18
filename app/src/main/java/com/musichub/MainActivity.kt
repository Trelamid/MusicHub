package com.musichub

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.musichub.player.voiceSearchMediaItem
import com.musichub.player.voiceSearchQuery
import com.musichub.player.PlaybackService
import com.musichub.ui.MusicHubScreen
import com.musichub.ui.MusicViewModel
import com.musichub.sharing.TrackSharing

class MainActivity : ComponentActivity() {
    private lateinit var future: ListenableFuture<MediaController>
    private var controller by mutableStateOf<MediaController?>(null)
    private var connectionFailed by mutableStateOf(false)
    private var pendingVoiceSearch: String? = null
    private val model by lazy { ViewModelProvider(this)[MusicViewModel::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        future = MediaController.Builder(this, token).buildAsync()
        future.addListener({
            try {
                controller = future.get()
                pendingVoiceSearch?.let(::playVoiceSearch)
            } catch (error: Exception) {
                connectionFailed = true
            }
        }, ContextCompat.getMainExecutor(this))
        if (!model.initialShareIntentHandled) {
            model.initialShareIntentHandled = true
            if (savedInstanceState == null) receiveTrack(intent)
            else savedInstanceState.getString("pendingTrack")?.let(model::openSharedTrack)
        }
        if (savedInstanceState == null) receiveVoiceSearch(intent)
        else pendingVoiceSearch = savedInstanceState.getString("pendingVoiceSearch")
        setContent {
            MusicHubScreen(controller, connectionFailed, model)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveVoiceSearch(intent)
        receiveTrack(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        model.sharedTrack.value?.id?.let { outState.putString("pendingTrack", it) }
        pendingVoiceSearch?.let { outState.putString("pendingVoiceSearch", it) }
        super.onSaveInstanceState(outState)
    }

    private fun receiveTrack(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return
        val id = TrackSharing.receive(intent)
        if (id != null) model.openSharedTrack(id) else model.invalidSharedLink()
    }

    private fun receiveVoiceSearch(intent: Intent) {
        voiceSearchQuery(intent)?.let(::playVoiceSearch)
    }

    private fun playVoiceSearch(query: String) {
        val connected = controller ?: run {
            pendingVoiceSearch = query
            return
        }
        pendingVoiceSearch = null
        connected.setMediaItem(voiceSearchMediaItem(query))
        connected.prepare()
        connected.play()
    }

    override fun onDestroy() {
        MediaController.releaseFuture(future)
        super.onDestroy()
    }
}
