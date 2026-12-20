package com.musichub.network

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.musichub.core.AudioCacheReader
import com.musichub.core.AudioDeliveryKind
import com.musichub.core.AudioRangeTransfer
import com.musichub.core.AudioResponse
import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.core.AudioTransport
import com.musichub.core.audioCacheKey
import com.musichub.extractor.YouTube
import com.musichub.player.PlaybackCache
import okhttp3.Request
import java.io.File

/** Existing progressive HTTP transport, including range downloads and shared playback cache. */
@OptIn(UnstableApi::class)
class DirectHttpAudioTransport(context: Context, private val playbackCache: PlaybackCache) : AudioDeliveryTransport {
    override val kind = AudioDeliveryKind.DIRECT_HTTP
    override val playbackSchemes = setOf("https")
    private val parts = File(context.cacheDir, "audio-parts")
    private val cachedHttp by lazy {
        playbackCache.factory(OkHttpDataSource.Factory(YouTube.httpClient).setUserAgent(YouTube.USER_AGENT))
    }

    override fun playbackFactory(): DataSource.Factory = cachedHttp

    override fun playbackSpec(id: String, stream: AudioStream, spec: DataSpec): DataSpec {
        val direct = stream.requireDirectHttp()
        return spec.buildUpon().setUri(direct.url).setHttpRequestHeaders(direct.headers)
            .setKey(audioCacheKey(id, stream))
            .setFlags(spec.flags or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
    }

    override suspend fun transfer(id: String, stream: AudioStream, target: File,
                                  progress: AudioTransferProgress): Long {
        val direct = stream.requireDirectHttp()
        val key = audioCacheKey(id, stream)
        val transport = AudioTransport { range, read ->
            val request = Request.Builder().url(direct.url)
                .header("User-Agent", YouTube.USER_AGENT).header("Accept-Encoding", "identity")
                .apply { direct.headers.forEach { (name, value) -> header(name, value) } }
                .apply { range?.let { header("Range", it.header) } }.build()
            YouTube.httpClient.newCall(request).consume { response ->
                val body = response.body
                read(AudioResponse(response.code, response.header("Content-Range"),
                    body?.contentLength()?.takeIf { it >= 0 }, response.header("Content-Encoding"),
                    body?.contentType()?.toString(), response.header("ETag"), body?.byteStream()))
            }
        }
        val cached = AudioCacheReader { range, file -> playbackCache.copyPrefix(key, direct.url, range, file) }
        return AudioRangeTransfer(parts, transport, cached, SystemClock::elapsedRealtime)
            .transfer(key, stream.sizeBytes, target, progress)
    }
}
