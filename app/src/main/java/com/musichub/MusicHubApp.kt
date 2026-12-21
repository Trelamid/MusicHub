package com.musichub

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.room.Room
import com.musichub.data.ArtworkStore
import com.musichub.data.SettingsStore
import com.musichub.data.Library
import com.musichub.data.MusicDatabase
import com.musichub.data.PlayerStore
import com.musichub.download.Downloads
import com.musichub.download.AudioDownloadEngine
import com.musichub.network.AudioPriority
import com.musichub.network.AudioDeliveryRouter
import com.musichub.network.DirectHttpAudioTransport
import com.musichub.network.SabrAudioTransport
import com.musichub.player.PlaybackCache
import com.musichub.extractor.YouTube
import com.musichub.potoken.NodePoTokenGenerator
import com.musichub.recommendations.YouTubeSessionStore
import kotlinx.coroutines.flow.MutableSharedFlow
import com.musichub.diagnostics.Diagnostics
import com.musichub.update.UpdateController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class MusicHubApp : Application() {
    val database by lazy { Room.databaseBuilder(this, MusicDatabase::class.java, "music.db").build() }
    val library by lazy { Library(this, database.saved()) }
    val playerStore by lazy { PlayerStore(this) }
    val downloads by lazy { Downloads(this) }
    val settings by lazy { SettingsStore(this) }
    internal val youtubeSession by lazy { YouTubeSessionStore(this) }
    internal val youtubeSessionExpired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    internal val playbackNotice = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val diagnostics by lazy { Diagnostics(this) }
    internal val updates by lazy { UpdateController(this, diagnostics) }
    val audioPriority = AudioPriority()
    val playbackCache by lazy { PlaybackCache(this, diagnostics) }
    val audioDelivery by lazy {
        AudioDeliveryRouter(this, listOf(DirectHttpAudioTransport(this, playbackCache),
            SabrAudioTransport(this, diagnostics)), diagnostics)
    }
    val audioTransfer by lazy { AudioDownloadEngine(audioDelivery, audioPriority) }
    val artwork by lazy { ArtworkStore(this, library, diagnostics, audioPriority) }

    override fun onCreate() {
        super.onCreate()
        // Application.onCreate also runs in secondary processes. Keep app services in the main process.
        if (!isMainProcess()) return
        @Suppress("DEPRECATION")
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        diagnostics.log("app.start", mapOf("sdk" to Build.VERSION.SDK_INT.toLong()),
            mapOf("version" to version, "device" to Build.MODEL, "manufacturer" to Build.MANUFACTURER))
        YouTube.captureExtendedDiagnostics = { diagnostics.extendedLogs.value }
        YouTube.installPoTokenGenerator(NodePoTokenGenerator(this))
        YouTube.onHttpResult = { method, status, elapsed, error ->
            diagnostics.log("http.response", mapOf("status" to (status ?: -1).toLong(),
                "headersMs" to elapsed), mapOf("method" to method), error)
        }
        YouTube.onAudioDiagnostic = { event, numbers, labels, error ->
            if (diagnostics.extendedLogs.value) diagnostics.log(event, numbers, labels, error)
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                library.reconcile()
                library.missingCoverIds().forEach(downloads::ensureCover)
            } catch (error: Exception) {
                diagnostics.log("library.reconcile.failed", error = error)
            }
        }
    }

    private fun isMainProcess(): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            val manager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            manager?.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
                ?: runCatching { File("/proc/self/cmdline").readText().substringBefore('\u0000') }.getOrNull()
        }
        return processName != null && processName == applicationInfo.processName
    }
}

val Context.musicHub: MusicHubApp get() = applicationContext as MusicHubApp
