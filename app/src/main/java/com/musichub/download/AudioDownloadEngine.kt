package com.musichub.download

import android.content.Context
import android.os.SystemClock
import com.musichub.core.AudioCacheReader
import com.musichub.core.AudioRangeTransfer
import com.musichub.core.AudioResponse
import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.core.AudioTransport
import com.musichub.core.audioCacheKey
import com.musichub.extractor.YouTube
import com.musichub.network.AudioPriority
import com.musichub.network.consume
import com.musichub.player.PlaybackCache
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.File

/** A single active track download, with up to four concurrent ranges. */
class AudioDownloadEngine(context: Context, private val playbackCache: PlaybackCache,
                          private val priority: AudioPriority) {
    private val parts = File(context.cacheDir, "audio-parts")
    private val mutex = Mutex()

    suspend fun transfer(id: String, source: AudioStream, target: File,
                         progress: AudioTransferProgress): Long = mutex.withLock {
        priority.downloading(true)
        try {
            val key = audioCacheKey(id, source)
            val transport = AudioTransport { range, read ->
                val request = Request.Builder().url(source.url)
                    .header("User-Agent", YouTube.USER_AGENT).header("Accept-Encoding", "identity")
                    .apply { source.headers.forEach { (name, value) -> header(name, value) } }
                    .apply { range?.let { header("Range", it.header) } }.build()
                YouTube.httpClient.newCall(request).consume { response ->
                    val body = response.body
                    read(AudioResponse(response.code, response.header("Content-Range"),
                        body?.contentLength()?.takeIf { it >= 0 }, response.header("Content-Encoding"),
                        body?.contentType()?.toString(), response.header("ETag"), body?.byteStream()))
                }
            }
            val cached = AudioCacheReader { range, file -> playbackCache.copyPrefix(key, source.url, range, file) }
            AudioRangeTransfer(parts, transport, cached, SystemClock::elapsedRealtime)
                .transfer(key, source.sizeBytes, target, progress)
        } finally { priority.downloading(false) }
    }
}
