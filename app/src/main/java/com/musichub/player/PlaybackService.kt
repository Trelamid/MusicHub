package com.musichub.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.musichub.MainActivity
import com.musichub.core.AutoSaveGate
import com.musichub.core.audioAccessFailure
import com.musichub.core.audioCacheKey
import com.musichub.core.PlaybackState
import com.musichub.core.isTrackId
import com.musichub.extractor.YouTube
import com.musichub.musicHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var restored = false
    private var queueChangedBeforeRestore = false
    private var autoSave = false
    private val autoSaveGate = AutoSaveGate()

    override fun onCreate() {
        super.onCreate()
        val library = musicHub.library
        val http = OkHttpDataSource.Factory(YouTube.httpClient)
            .setUserAgent(YouTube.USER_AGENT)
        val cachedHttp = musicHub.playbackCache.factory(http)
        val factory = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, cachedHttp)) { spec ->
            val id = spec.uri.lastPathSegment
            if (spec.uri.scheme != "musichub" || id == null || !isTrackId(id))
                throw IOException("Invalid media ID")
            val local = library.localFile(id)
            if (local != null) spec.withUri(Uri.fromFile(local))
            else try {
                val source = YouTube.audio(id)
                spec.buildUpon().setUri(source.url).setKey(audioCacheKey(id, source))
                    .setFlags(spec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
            } catch (error: Exception) {
                musicHub.diagnostics.log("playback.resolve.failed",
                    labels = error.audioAccessFailure()?.labels().orEmpty() +
                        mapOf("trackKey" to id.hashCode().toUInt().toString(16)), error = error)
                if (error is IOException) throw error
                throw IOException("Cannot resolve audio", error)
            }
        }
        val loadPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
                if (loadErrorInfo.exception.audioAccessFailure() != null) C.TIME_UNSET
                else super.getRetryDelayMsFor(loadErrorInfo)
        }
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory).setLoadErrorHandlingPolicy(loadPolicy))
            .build().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            }
        val activity = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(activity)
            .setCallback(Callback()).build()
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!restored && events.contains(Player.EVENT_TIMELINE_CHANGED)) queueChangedBeforeRestore = true
                musicHub.audioPriority.buffering(player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) {
                    requestAutoSave()
                    musicHub.diagnostics.log("playback.changed", mapOf(
                        "playing" to if (player.isPlaying) 1L else 0L,
                        "state" to player.playbackState.toLong(),
                        "queueSize" to player.mediaItemCount.toLong()))
                }
                if (restored && events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED
                    )) persist()
            }

            override fun onPlayerError(error: PlaybackException) {
                musicHub.diagnostics.log("playback.failed", mapOf("code" to error.errorCode.toLong()), error = error)
                player.currentMediaItem?.mediaId?.let(YouTube::invalidate)
                player.pause()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) player.pause()
            }
        })
        scope.launch {
            musicHub.settings.values.collect {
                autoSave = it.autoSave
                requestAutoSave()
            }
        }
        scope.launch {
            val state = musicHub.playerStore.load()
            // A newly selected or dismissed queue always wins over a pending restore.
            if (player.mediaItemCount == 0 && !queueChangedBeforeRestore) {
                player.repeatMode = state.repeat
                player.shuffleModeEnabled = state.shuffle
                if (state.queue.isNotEmpty()) {
                    player.setMediaItems(state.queue.map { it.mediaItem() }, state.index, state.positionMs)
                }
            }
            restored = true
            persist()
            while (isActive) {
                delay(2_000)
                if (player.isPlaying) persist()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        musicHub.audioPriority.buffering(false)
        if (restored) persist()
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun requestAutoSave() {
        val track = player.currentMediaItem?.track()
        if (!autoSaveGate.shouldSave(track?.id, player.isPlaying, autoSave) || track == null) return
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { musicHub.library.localFile(track.id) != null }
                if (autoSave && !saved) musicHub.downloads.save(track, automatic = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                musicHub.diagnostics.log("autosave.failed", error = error)
            }
        }
    }

    private fun persist() {
        val queue = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).track() }
        musicHub.playerStore.save(PlaybackState(queue, player.currentMediaItemIndex,
            player.currentPosition, player.repeatMode, player.shuffleModeEnabled))
    }

    private inner class Callback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession, controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult =
            when {
                controller.packageName == packageName -> super.onConnect(session, controller)
                !controller.isTrusted -> MediaSession.ConnectionResult.reject()
                else -> MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailablePlayerCommands(
                        MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                            .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                            .remove(Player.COMMAND_SET_MEDIA_ITEM)
                            .build()
                    ).build()
            }

        override fun onAddMediaItems(
            session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            if (controller.packageName != packageName)
                return Futures.immediateFailedFuture(SecurityException("Queue is managed by MusicHub"))
            val tracks = mediaItems.mapNotNull { it.track() }
            if (tracks.size != mediaItems.size)
                return Futures.immediateFailedFuture(IllegalArgumentException("Invalid media item"))
            return Futures.immediateFuture(tracks.map { it.mediaItem() })
        }
    }
}
