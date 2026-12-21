package com.musichub.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.musichub.R
import com.musichub.core.AudioHttpException
import com.musichub.core.AudioProgress
import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.core.Track
import com.musichub.core.hasTerminalAudioAccessFailure
import com.musichub.core.AccessReason
import com.musichub.core.AccessStatus
import com.musichub.core.audioAccessFailure
import com.musichub.extractor.YouTube
import com.musichub.extractor.audioResolutionFailure
import com.musichub.musicHub
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.File
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext.musicHub
    private val manager get() = applicationContext.getSystemService(NotificationManager::class.java)
    private val notificationId get() = (id.hashCode() and Int.MAX_VALUE).coerceAtLeast(1)
    private val jobLabel get() = id.toString().take(8)
    private var report = DownloadReport()
    private var copied = 0L

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        var temporary: File? = null
        try {
            val track = Track(inputData.getString("id") ?: error("Missing track ID"),
                inputData.getString("title").orEmpty(), inputData.getString("channel").orEmpty(),
                inputData.getLong("duration", 0))
            if (app.library.localFile(track.id) != null) return@withContext Result.success()

            report = DownloadReport(phase = DownloadPhase.RESOLVING, phaseAt = now())
            val queuedAt = inputData.getLong("queuedAt", System.currentTimeMillis())
            log("download.started", extra = mapOf("queueMs" to (System.currentTimeMillis() - queuedAt).coerceAtLeast(0),
                "attempt" to runAttemptCount.toLong()))
            manager.createNotificationChannel(NotificationChannel("downloads", "Загрузки", NotificationManager.IMPORTANCE_LOW))
            setForeground(foreground(track.title))
            val part = app.library.temporaryFile(track.id)
            temporary = part
            val settings = app.settings.values.first()
            if (!settings.disablePersonalizedRequests && app.youtubeSession.expired) {
                app.youtubeSessionExpired.emit(Unit)
                throw com.musichub.core.PoTokenFailure.SessionExpired()
            }
            val sessionCookie = if (app.youtubeSession.exists) app.youtubeSession.read() else null
            var attempt = 0
            while (true) {
                setProgress(snapshot().data())
                log("download.resolving")
                val cached = YouTube.cachedAudio(track.id, sessionCookie,
                    personalizedRequestsEnabled = !settings.disablePersonalizedRequests) != null
                val source = try {
                    YouTube.audio(track.id, java.util.UUID.randomUUID().toString(), sessionCookie,
                        personalizedRequestsEnabled = !settings.disablePersonalizedRequests)
                } catch (error: Exception) {
                    val failure = error.audioAccessFailure()
                    if (sessionCookie != null && !settings.disablePersonalizedRequests &&
                        ((failure?.status == AccessStatus.LOGIN_REQUIRED && failure.reason != AccessReason.BOT) ||
                            failure?.reason == AccessReason.LOGIN)) {
                        YouTube.invalidateToken(track.id)
                        runCatching { app.youtubeSession.markExpired() }
                        app.youtubeSessionExpired.emit(Unit)
                    }
                    throw error
                }
                report = report.copy(total = source.sizeBytes ?: -1, httpStatus = -1,
                    strategy = "", streams = 1, reusedBytes = 0, speed = 0, etaMs = -1)
                copied = 0
                transition(DownloadPhase.CONNECTING)
                log("download.resolved", extra = mapOf("cached" to if (cached) 1L else 0L))
                try {
                    copied = transfer(track, source, part)
                    break
                } catch (error: AudioHttpException) {
                    report = report.copy(httpStatus = error.status)
                    if (!cached || attempt != 0 || error.status !in setOf(403, 404, 410)) throw error
                    log("download.refreshUrl")
                    YouTube.invalidate(track.id)
                    attempt++
                    transition(DownloadPhase.RESOLVING)
                }
            }

            report = report.copy(total = copied, etaMs = 0)
            transition(DownloadPhase.SAVING)
            ensureActive()
            app.library.publish(track, part)
            log("download.audioSaved")

            transition(DownloadPhase.ARTWORK)
            if (!app.artwork.ensureSavedCover(track.id)) {
                log("download.artworkDeferred")
                try {
                    app.downloads.ensureCover(track.id)
                } catch (error: Exception) {
                    log("download.artworkEnqueueFailed", error)
                }
            }
            transition(DownloadPhase.DONE, publish = false)
            report = report.copy(finishedAt = System.currentTimeMillis())
            log("download.completed")
            Result.success(snapshot().data())
        } catch (error: CancellationException) {
            log("download.cancelled")
            throw error
        } catch (error: Exception) {
            ensureActive()
            val failure = error.audioAccessFailure()
            inputData.getString("id")?.let {
                if (failure?.reason == AccessReason.TOKEN_REJECTED) YouTube.invalidateToken(it)
                else YouTube.invalidate(it)
            }
            log("download.failed", error)
            if (!error.hasTerminalAudioAccessFailure() && runAttemptCount < 2 && transient(error)) {
                log("download.retryScheduled")
                Result.retry()
            } else Result.failure(snapshot().copy(finishedAt = System.currentTimeMillis(),
                accessStatus = failure?.status?.name.orEmpty(),
                accessReason = error.audioResolutionFailure()?.name ?: failure?.reason?.name.orEmpty()).data())
        } finally {
            temporary?.delete()
        }
    }

    private suspend fun transfer(track: Track, source: AudioStream, target: File): Long = coroutineScope {
        val progress = AudioTransferProgress(::now).apply { begin("single", source.sizeBytes) }
        val previousNetwork = report.networkBytes
        var sampleAt = now()
        var sampleBytes = 0L
        var lastNotification = sampleAt
        val monitor = launch {
            while (isActive) {
                delay(1_000)
                val state = progress.snapshot()
                val timestamp = now()
                val rate = (state.network - sampleBytes) * 1_000 / (timestamp - sampleAt).coerceAtLeast(1)
                sampleAt = timestamp
                sampleBytes = state.network
                updateTransfer(state, timestamp, previousNetwork, rate)
                try {
                    setProgress(snapshot().data())
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    app.diagnostics.log("download.progress.failed", error = error)
                }
                if (timestamp - lastNotification >= 2_000) {
                    runCatching { manager.notify(notificationId, notification(track.title)) }
                    lastNotification = timestamp
                }
            }
        }
        try {
            app.audioTransfer.transfer(track.id, source, target, progress)
        } finally {
            withContext(NonCancellable) {
                monitor.cancelAndJoin()
                val state = progress.snapshot()
                val timestamp = now()
                updateTransfer(state, timestamp, previousNetwork, 0)
                val elapsed = report.at(timestamp).downloadMs.coerceAtLeast(1)
                val rate = report.networkBytes * 1_000 / elapsed
                updateTransfer(state, timestamp, previousNetwork, rate)
            }
        }
    }

    private fun updateTransfer(state: AudioProgress, timestamp: Long, previousNetwork: Long, rate: Long) {
        val firstDataAt = state.startedAt
        if (report.phase == DownloadPhase.CONNECTING && firstDataAt != null) {
            val started = firstDataAt.coerceIn(report.phaseAt, timestamp)
            report = report.at(started).copy(phase = DownloadPhase.TRANSFERRING, phaseAt = started)
        }
        copied = state.bytes
        val eta = when {
            state.total > 0 && state.bytes >= state.total -> 0L
            state.total > 0 && rate > 0 -> ((state.total - state.bytes).toDouble() * 1_000 / rate).toLong()
            else -> -1L
        }
        report = report.copy(total = state.total, speed = rate, etaMs = eta, httpStatus = state.status,
            strategy = state.mode, streams = state.streams, reusedBytes = state.reused,
            networkBytes = previousNetwork + state.network)
    }

    private fun transient(error: Throwable): Boolean {
        var current: Throwable? = error
        repeat(12) {
            val item = current ?: return false
            if (item is AudioHttpException && (item.status == 408 || item.status in 500..599)) return true
            if (item is SocketTimeoutException || item is SocketException || item is UnknownHostException || item is EOFException)
                return true
            current = item.cause?.takeUnless { it === item }
        }
        return false
    }

    private fun now() = SystemClock.elapsedRealtime()
    private fun snapshot() = report.at(now()).copy(bytes = copied)

    private suspend fun transition(phase: DownloadPhase, publish: Boolean = true) {
        report = snapshot().copy(phase = phase, phaseAt = now())
        if (publish) setProgress(report.data())
    }

    private fun log(event: String, error: Throwable? = null, extra: Map<String, Long> = emptyMap()) {
        if (!app.diagnostics.extendedLogs.value) {
            if (event == "download.failed") app.diagnostics.log(event,
                labels = error?.audioAccessFailure()?.labels().orEmpty() +
                    error?.audioResolutionFailure()?.let { mapOf("reason" to it.name) }.orEmpty())
            return
        }
        val state = snapshot()
        app.diagnostics.log(event, state.numbers() + extra,
            mapOf("job" to jobLabel, "phase" to state.phase.name, "strategy" to state.strategy) +
                error?.audioAccessFailure()?.labels().orEmpty() +
                error?.audioResolutionFailure()?.let { mapOf("audioFailure" to it.name) }.orEmpty() +
                inputData.getString("id")?.let { mapOf("trackKey" to it.hashCode().toUInt().toString(16)) }.orEmpty(), error)
    }

    private fun notification(title: String) = NotificationCompat.Builder(applicationContext, "downloads")
        .setSmallIcon(R.drawable.ic_music).setContentTitle(title)
        .setContentText("Сохранение аудио").setOngoing(true).setOnlyAlertOnce(true)
        .setProgress(100, snapshot().percent.coerceAtLeast(0), snapshot().percent < 0).build()

    private fun foreground(title: String): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(notificationId, notification(title), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notificationId, notification(title))
}
