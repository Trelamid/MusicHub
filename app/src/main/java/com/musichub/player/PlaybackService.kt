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
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import com.musichub.MainActivity
import com.musichub.core.AutoSaveGate
import com.musichub.core.DEFAULT_SEARCH_PAGE_SIZE
import com.musichub.core.audioAccessFailure
import com.musichub.core.SabrProtocolException
import com.musichub.extractor.AudioResolutionFailure
import com.musichub.extractor.audioResolutionFailure
import com.musichub.core.hasTerminalAudioAccessFailure
import com.musichub.core.PlaybackState
import com.musichub.core.isTrackId
import com.musichub.extractor.YouTube
import com.musichub.musicHub
import com.musichub.recommendations.YouTubeHomeClient
import com.musichub.recommendations.YouTubeSessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.common.Timeline

private val VOICE_ASSISTANT_PACKAGES = setOf(
    "com.google.android.googlequicksearchbox",
    "com.google.android.carassistant"
)

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private val attempts = ConcurrentHashMap<String, String>()
    private fun attempt(id: String) = attempts.getOrPut(id) { UUID.randomUUID().toString() }
    private var selectedId: String? = null
    private val refreshedSources = mutableSetOf<String>()
    private val authenticatedAudioIds = ConcurrentHashMap.newKeySet<String>()
    private fun trace(id: String?) = if (id != null && isTrackId(id))
        mapOf("videoId" to id, "attemptId" to attempt(id)) else emptyMap()

    private var restored = false
    private var queueChangedBeforeRestore = false
    private var autoSave = false
    @Volatile private var disablePersonalizedRequests = false
    private val autoSaveGate = AutoSaveGate()
    private val voiceSession by lazy { musicHub.youtubeSession }
    private val voiceSearch by lazy {
        YouTubeHomeClient(
            captureExtended = { musicHub.diagnostics.extendedLogs.value },
            onResponse = { stage, status, contentType, length, body ->
                musicHub.diagnostics.log("voice.search.response",
                    mapOf("httpStatus" to status.toLong(), "declaredBytes" to length),
                    mapOf("stage" to stage, "contentType" to (contentType ?: "unknown").take(100)))
                if (body != null) musicHub.diagnostics.logYouTubeResponse(
                    "voice-$stage", status, contentType, length, body)
            },
            onParseFailure = { stage, detail ->
                musicHub.diagnostics.log("voice.search.parse.failed",
                    labels = mapOf("stage" to stage, "detail" to detail.take(160)))
            }
        )
    }

    override fun onCreate() {
        super.onCreate()
        val library = musicHub.library
        val delivery = musicHub.audioDelivery
        val factory = ResolvingDataSource.Factory(delivery.playbackFactory()) { spec ->
            val id = spec.uri.lastPathSegment
            if (spec.uri.scheme != "musichub" || id == null || !isTrackId(id))
                throw IOException("Invalid media ID")
            val labels = trace(id)
            val started = if (musicHub.diagnostics.extendedLogs.value) android.os.SystemClock.elapsedRealtime() else null
            if (musicHub.diagnostics.extendedLogs.value)
                musicHub.diagnostics.log("playback.request", mapOf("position" to spec.position), labels)
            val local = library.localFile(id)
            if (local != null) {
                if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("audio.local", labels = labels)
                spec.withUri(Uri.fromFile(local))
            } else try {
                if (!disablePersonalizedRequests && voiceSession.expired) {
                    authenticatedAudioIds.add(id)
                    throw com.musichub.core.PoTokenFailure.SessionExpired()
                }
                val sessionCookie = if (voiceSession.exists) voiceSession.read() else null
                val personalized = !disablePersonalizedRequests && sessionCookie != null
                if (personalized) authenticatedAudioIds.add(id) else authenticatedAudioIds.remove(id)
                val source = YouTube.audio(id, labels.getValue("attemptId"), sessionCookie,
                    personalizedRequestsEnabled = !disablePersonalizedRequests)
                if (started != null && musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.resolve.completed", mapOf(
                    "elapsedMs" to android.os.SystemClock.elapsedRealtime() - started,
                    "bitrateKbps" to source.bitrateKbps.toLong(), "sizeBytes" to (source.sizeBytes ?: -1L)), labels)
                delivery.playbackSpec(id, source, spec)
            } catch (error: Exception) {
                if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.resolve.failed",
                    labels = error.audioAccessFailure()?.labels().orEmpty() +
                        labels, error = error)
                if (error is IOException) throw error
                throw IOException("Cannot resolve audio", error)
            }
        }
        val loadPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                val status = loadErrorInfo.exception.audioHttpStatus()
                val delay = if (loadErrorInfo.exception.hasTerminalAudioAccessFailure() ||
                    status?.let { it in STALE_AUDIO_STATUSES } == true) C.TIME_UNSET
                    else super.getRetryDelayMsFor(loadErrorInfo)
                val uri = loadErrorInfo.loadEventInfo.dataSpec.uri
                val id = if (uri.scheme == "musichub") uri.lastPathSegment else null
                if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.retry", mapOf("errorCount" to loadErrorInfo.errorCount.toLong(),
                    "delayMs" to if (delay == C.TIME_UNSET) -1L else delay),
                    trace(id) + mapOf("decision" to if (delay == C.TIME_UNSET) "stop" else "retry"), loadErrorInfo.exception)
                return delay
            }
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
        player.addAnalyticsListener(object : AnalyticsListener {
            private val window = Timeline.Window()
            private fun id(event: AnalyticsListener.EventTime): String? =
                if (event.windowIndex in 0 until event.timeline.windowCount)
                    event.timeline.getWindow(event.windowIndex, window).mediaItem.mediaId else null

            override fun onLoadStarted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                       mediaLoadData: MediaLoadData) {
                if (musicHub.diagnostics.extendedLogs.value)
                    musicHub.diagnostics.log("audio.load.started", mapOf("loadId" to loadEventInfo.loadTaskId), trace(id(eventTime)))
            }

            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                         mediaLoadData: MediaLoadData) {
                if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("audio.load.completed", mapOf("loadId" to loadEventInfo.loadTaskId, "bytes" to loadEventInfo.bytesLoaded,
                    "elapsedMs" to loadEventInfo.loadDurationMs), trace(id(eventTime)))
            }

            override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                     mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) {
                if (!musicHub.diagnostics.extendedLogs.value) return
                val status = error.audioHttpStatus() ?: -1
                musicHub.diagnostics.log("audio.load.failed", mapOf("httpStatus" to status.toLong(),
                    "bytes" to loadEventInfo.bytesLoaded, "elapsedMs" to loadEventInfo.loadDurationMs,
                    "canceled" to if (wasCanceled) 1L else 0L), trace(id(eventTime)), error)
            }
        })
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.mediaId?.takeIf(::isTrackId)?.let { id ->
                    if (selectedId != id || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                        attempts[id] = UUID.randomUUID().toString()
                    }
                    if (selectedId != id || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                        refreshedSources.clear()
                        authenticatedAudioIds.clear()
                    }
                    selectedId = id
                    if (attempts.size > 128) attempts.keys.filter { it != id }.take(64).forEach { attempts.remove(it) }
                    if (musicHub.diagnostics.extendedLogs.value)
                        musicHub.diagnostics.log("playback.selected", mapOf("reason" to reason.toLong()),
                            trace(id) + mapOf("title" to mediaItem.mediaMetadata.title.toString()))
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && musicHub.diagnostics.extendedLogs.value)
                    musicHub.diagnostics.log("playback.started", labels = trace(player.currentMediaItem?.mediaId))
            }
            override fun onEvents(player: Player, events: Player.Events) {
                if (!restored && events.contains(Player.EVENT_TIMELINE_CHANGED)) queueChangedBeforeRestore = true
                musicHub.audioPriority.buffering(player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
                if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED)) {
                    requestAutoSave()
                    if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.changed", mapOf(
                        "playing" to if (player.isPlaying) 1L else 0L,
                        "state" to player.playbackState.toLong(),
                        "queueSize" to player.mediaItemCount.toLong()), trace(player.currentMediaItem?.mediaId))
                }
                if (restored && events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                        Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED
                    )) persist()
            }

            override fun onPlayerError(error: PlaybackException) {
                val trackId = player.currentMediaItem?.mediaId
                val status = error.audioHttpStatus()
                val failure = error.audioAccessFailure()
                val resolutionFailure = error.audioResolutionFailure()
                if (trackId != null && trackId in authenticatedAudioIds &&
                    (resolutionFailure == AudioResolutionFailure.SESSION_EXPIRED ||
                        (failure?.status == com.musichub.core.AccessStatus.LOGIN_REQUIRED &&
                            failure.reason != com.musichub.core.AccessReason.BOT) ||
                        failure?.reason == com.musichub.core.AccessReason.LOGIN)) {
                    YouTube.invalidateToken(trackId)
                    attempts.remove(trackId)
                    player.pause()
                    if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("youtube.audio.session.expired", labels = trace(trackId), error = error)
                    musicHub.diagnostics.log("playback.failed", mapOf("code" to error.errorCode.toLong()),
                        mapOf("reason" to "SESSION_EXPIRED"))
                    musicHub.playbackNotice.tryEmit("Сессия YouTube истекла. Переподключите аккаунт в настройках.")
                    scope.launch(Dispatchers.IO) {
                        runCatching { voiceSession.markExpired() }
                        musicHub.youtubeSessionExpired.emit(Unit)
                    }
                    return
                }
                if (trackId != null && status != null && status in STALE_AUDIO_STATUSES &&
                    failure?.reason != com.musichub.core.AccessReason.TOKEN_REJECTED &&
                    failure?.reason != com.musichub.core.AccessReason.SABR_ACCESS_DENIED &&
                    failure?.reason != com.musichub.core.AccessReason.SABR_PROTOCOL &&
                    refreshedSources.add(trackId)) {
                    YouTube.invalidate(trackId)
                    if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.source.refresh", mapOf(
                        "httpStatus" to status.toLong(), "positionMs" to player.currentPosition.coerceAtLeast(0)),
                        trace(trackId), error)
                    val resume = player.playWhenReady
                    player.prepare()
                    if (resume) player.play()
                    return
                }
                when {
                    failure?.reason == com.musichub.core.AccessReason.RUNTIME_UNAVAILABLE ->
                        musicHub.playbackNotice.tryEmit("Генератор токенов недоступен. Проверьте сборку и наличие JS-бандла.")
                    failure?.reason == com.musichub.core.AccessReason.GENERATION_FAILED ->
                        musicHub.playbackNotice.tryEmit("Не удалось получить токен YouTube после повторной попытки.")
                    failure?.reason == com.musichub.core.AccessReason.TOKEN_REJECTED ->
                        musicHub.playbackNotice.tryEmit("YouTube отклонил запрос с токеном.")
                    resolutionFailure == AudioResolutionFailure.BOT || failure?.reason == com.musichub.core.AccessReason.BOT ->
                        musicHub.playbackNotice.tryEmit("YouTube отклонил запрос после повтора. Попробуйте позже.")
                    failure?.reason == com.musichub.core.AccessReason.SABR_ACCESS_DENIED ->
                        musicHub.playbackNotice.tryEmit("YouTube отклонил доставку SABR. Откройте видео в YouTube для проверки доступа.")
                    failure?.reason == com.musichub.core.AccessReason.SABR_PROTOCOL ->
                        musicHub.playbackNotice.tryEmit("Не удалось обработать поток SABR.")
                    failure?.reason == com.musichub.core.AccessReason.UNSUPPORTED_TRANSPORT ->
                        musicHub.playbackNotice.tryEmit("YouTube предоставил поток с неподдерживаемым протоколом доставки.")
                    resolutionFailure == AudioResolutionFailure.NO_AUDIO_FORMAT || failure?.reason == com.musichub.core.AccessReason.NO_DIRECT_AUDIO ->
                        musicHub.playbackNotice.tryEmit("YouTube не предоставил пригодный аудиопоток для этого видео.")
                    resolutionFailure == AudioResolutionFailure.NETWORK ->
                        musicHub.playbackNotice.tryEmit("Не удалось получить аудио из YouTube. Проверьте подключение.")
                    resolutionFailure == AudioResolutionFailure.OTHER ->
                        musicHub.playbackNotice.tryEmit("YouTube отклонил запрос. Этот трек сейчас недоступен.")
                    else -> musicHub.playbackNotice.tryEmit("Не удалось воспроизвести трек. Проверьте источник аудио.")
                }
                if (musicHub.diagnostics.extendedLogs.value) musicHub.diagnostics.log("playback.failed", mapOf("code" to error.errorCode.toLong(),
                    "positionMs" to player.currentPosition, "httpStatus" to (status?.toLong() ?: -1L)),
                    trace(trackId) + mapOf("errorCodeName" to error.errorCodeName) + failure?.labels().orEmpty(), error)
                else musicHub.diagnostics.log("playback.failed",
                    mapOf("code" to error.errorCode.toLong(), "httpStatus" to (status?.toLong() ?: -1L)),
                    resolutionFailure?.let { mapOf("reason" to it.name) } ?: failure?.labels().orEmpty())
                trackId?.let {
                    if (failure?.reason == com.musichub.core.AccessReason.TOKEN_REJECTED) YouTube.invalidateToken(it)
                    else YouTube.invalidate(it)
                }
                trackId?.let { attempts.remove(it) }
                player.pause()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) player.pause()
            }
        })
        scope.launch {
            musicHub.settings.values.collect {
                autoSave = it.autoSave
                if (disablePersonalizedRequests != it.disablePersonalizedRequests) {
                    disablePersonalizedRequests = it.disablePersonalizedRequests
                    YouTube.invalidateAll()
                }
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
                controller.packageName in VOICE_ASSISTANT_PACKAGES -> super.onConnect(session, controller)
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
            val query = mediaItems.singleOrNull()?.requestMetadata?.searchQuery?.trim()
            if (!query.isNullOrEmpty()) {
                if (query.length > 500)
                    return Futures.immediateFailedFuture(IllegalArgumentException("Search query is too long"))
                if (controller.packageName != packageName &&
                    controller.packageName !in VOICE_ASSISTANT_PACKAGES)
                    return Futures.immediateFailedFuture(SecurityException("Voice search is not allowed"))
                return resolveVoiceSearch(query)
            }
            if (controller.packageName != packageName)
                return Futures.immediateFailedFuture(SecurityException("Queue is managed by MusicHub"))
            val tracks = mediaItems.mapNotNull { it.track() }
            if (tracks.size != mediaItems.size)
                return Futures.immediateFailedFuture(IllegalArgumentException("Invalid media item"))
            return Futures.immediateFuture(tracks.map { it.mediaItem() })
        }
    }

    private fun resolveVoiceSearch(query: String): ListenableFuture<List<MediaItem>> {
        val future = SettableFuture.create<List<MediaItem>>()
        val job = scope.launch {
            val linked = voiceSession.exists
            val started = android.os.SystemClock.elapsedRealtime()
            try {
                val tracks = withContext(Dispatchers.IO) {
                    if (linked) {
                        val header = voiceSession.read()
                        voiceSearch.searchSession(query, header.hashCode().toLong()) { header }
                            .page(0, DEFAULT_SEARCH_PAGE_SIZE).tracks
                    } else {
                        val pager = YouTube.searchSession(query)
                        val context = kotlin.coroutines.coroutineContext
                        pager.page(0, DEFAULT_SEARCH_PAGE_SIZE) { context.ensureActive() }.tracks
                    }
                }
                if (tracks.isEmpty()) throw IOException("No voice search results")
                musicHub.diagnostics.log("voice.search.completed",
                    mapOf("results" to tracks.size.toLong(),
                        "elapsedMs" to android.os.SystemClock.elapsedRealtime() - started),
                    labels = mapOf("backend" to if (linked) "innertube" else "newpipe"))
                future.set(tracks.map { it.mediaItem() })
            } catch (error: CancellationException) {
                future.cancel(false)
                throw error
            } catch (error: Exception) {
                musicHub.diagnostics.log("voice.search.failed",
                    mapOf("elapsedMs" to android.os.SystemClock.elapsedRealtime() - started),
                    labels = mapOf("backend" to if (linked) "innertube" else "newpipe"), error = error)
                future.setException(error)
            }
        }
        future.addListener({ if (future.isCancelled) job.cancel() }, MoreExecutors.directExecutor())
        job.invokeOnCompletion { error ->
            if (error != null && !future.isDone) future.setException(error)
        }
        return future
    }
}

private val STALE_AUDIO_STATUSES = setOf(403, 404, 410)

private fun Throwable.audioHttpStatus(): Int? {
    var cause: Throwable? = this
    repeat(12) {
        val error = cause ?: return null
        if (error is HttpDataSource.InvalidResponseCodeException) return error.responseCode
        if (error is SabrProtocolException && error.httpStatus != null) return error.httpStatus
        cause = error.cause?.takeUnless { it === error }
    }
    return null
}
