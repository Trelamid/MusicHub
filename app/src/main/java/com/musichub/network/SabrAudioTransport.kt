package com.musichub.network

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.musichub.core.AudioDelivery
import com.musichub.core.AudioDeliveryKind
import com.musichub.core.AudioStream
import com.musichub.core.AudioTransferProgress
import com.musichub.core.SabrBatch
import com.musichub.core.PoTokenFailure
import com.musichub.core.SabrProtocolException
import com.musichub.core.SabrSession
import com.musichub.core.UnsupportedAudioDeliveryException
import com.musichub.diagnostics.Diagnostics
import com.musichub.extractor.YouTube
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Fixed-format SABR: progressive, validated bytes with a bounded temporary seek buffer. */
@OptIn(UnstableApi::class)
class SabrAudioTransport(context: Context, private val diagnostics: Diagnostics) : AudioDeliveryTransport {
    override val kind = AudioDeliveryKind.SABR
    override val playbackSchemes = setOf("musichub-sabr")
    private val cache = File(context.cacheDir, "sabr-playback").apply {
        mkdirs()
        listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
    private val spools = LinkedHashMap<String, Spool>(4, 0.75f, true)
    private val http = YouTube.httpClient.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(25, TimeUnit.SECONDS).build()

    private fun descriptor(id: String, stream: AudioStream): AudioDelivery.Sabr {
        val format = stream.delivery as? AudioDelivery.Sabr
            ?: throw UnsupportedAudioDeliveryException(stream.delivery.kind)
        if (id != format.videoId) throw SabrProtocolException("unexpected_video")
        endpoint(format)
        return format
    }

    private fun endpoint(format: AudioDelivery.Sabr): HttpUrl {
        val url = format.endpoint.toHttpUrlOrNull() ?: throw SabrProtocolException("invalid_endpoint")
        if (!url.isHttps || url.port != 443 || url.encodedPath != "/videoplayback" ||
            (url.host != "googlevideo.com" && !url.host.endsWith(".googlevideo.com")) ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null)
            throw SabrProtocolException("invalid_endpoint")
        return url
    }

    private fun request(format: AudioDelivery.Sabr, session: SabrSession): Request {
        val payload = session.requestBody()
        val url = endpoint(format).newBuilder().setQueryParameter("rn", (session.requestCount - 1).toString()).build()
        if (diagnostics.extendedLogs.value) {
            val now = System.currentTimeMillis() / 1000
            diagnostics.log("audio.sabr.request", mapOf(
                "request" to session.requestCount.toLong(), "payloadBytes" to payload.size.toLong(),
                "expiresInSeconds" to (url.queryParameter("expire")?.toLongOrNull()?.minus(now) ?: -1L)),
                mapOf("videoId" to format.videoId, "hasN" to (url.queryParameter("n") != null).toString(),
                    "hasProofInUrl" to (url.queryParameter("pot")?.isNotEmpty() == true).toString(),
                    "hasLanguage" to (format.webContext.language != null).toString(),
                    "hasRegion" to (format.webContext.region != null).toString(),
                    "hasOs" to (format.webContext.osName != null).toString(),
                    "hasDeviceMake" to (format.webContext.deviceMake != null).toString(),
                    "hasDeviceModel" to (format.webContext.deviceModel != null).toString(),
                    "hasAcceptRegion" to (format.webContext.acceptRegion != null).toString(),
                    "hasScreenSize" to (format.webContext.screenWidthPoints != null &&
                        format.webContext.screenHeightPoints != null).toString(),
                    "hasScreenInches" to (format.webContext.screenWidthInches != null &&
                        format.webContext.screenHeightInches != null).toString(),
                    "hasScreenDensity" to (format.webContext.screenPixelDensity != null ||
                        format.webContext.screenDensityFloat != null).toString(),
                    "hasWindowSize" to (format.webContext.windowWidthPoints != null &&
                        format.webContext.windowHeightPoints != null).toString(),
                    "hasFormFactor" to (format.webContext.clientFormFactor != null).toString()))
        }
        return Request.Builder().url(url)
            .header("Accept", "application/vnd.yt-ump")
            .header("Accept-Encoding", "identity")
            // Preserve the existing WEB request identity; no account cookies are forwarded to media hosts.
            .header("User-Agent", WEB_USER_AGENT)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .apply { format.webContext.acceptLanguage?.let { header("Accept-Language", it) } }
            .post(payload.toRequestBody("application/x-protobuf".toMediaType())).build()
    }

    private fun consumeResponse(response: Response, session: SabrSession, format: AudioDelivery.Sabr): SabrBatch = try {
        parseResponse(response, session, format.videoId)
    } catch (error: SabrProtocolException) {
        if (diagnostics.extendedLogs.value) diagnostics.log("audio.sabr.failed",
            mapOf("request" to session.requestCount.toLong(), "httpStatus" to (error.httpStatus ?: response.code).toLong()),
            mapOf("videoId" to format.videoId, "category" to error.category, "denied" to error.denied.toString()))
        if (error.category == "stream_protection" && endpoint(format).queryParameter("pot") != null)
            throw PoTokenFailure.TokenRejected()
        throw error
    }

    private fun parseResponse(response: Response, session: SabrSession, videoId: String): SabrBatch {
        if (diagnostics.extendedLogs.value) {
            val contentType = response.body?.contentType()?.let { it.type + "/" + it.subtype }
            diagnostics.log("audio.sabr.response", mapOf(
                "httpStatus" to response.code.toLong(), "request" to session.requestCount.toLong(),
                "declaredBytes" to (response.body?.contentLength() ?: -1L),
                "headersMs" to (response.receivedResponseAtMillis - response.sentRequestAtMillis).coerceAtLeast(0L)),
                mapOf("videoId" to videoId, "contentType" to when (contentType) {
                    "application/vnd.yt-ump" -> "ump"
                    "text/html" -> "html"
                    "text/plain" -> "text"
                    "application/json" -> "json"
                    null -> "absent"
                    else -> "other"
                }, "hasAuthenticate" to (response.header("WWW-Authenticate") != null).toString(),
                    "hasRetryAfter" to (response.header("Retry-After") != null).toString()))
            if (response.code != 200) logRefusal(response, session, videoId)
        }
        if (response.code != 200) throw SabrProtocolException("http_" + response.code,
            response.code in 300..399 || response.code == 401 || response.code == 403 || response.code == 429,
            httpStatus = response.code)
        val body = response.body ?: throw SabrProtocolException("empty_response")
        val type = body.contentType()?.let { it.type + "/" + it.subtype }
        if (type != "application/vnd.yt-ump" ||
            response.header("Content-Encoding")?.let { !it.equals("identity", true) } == true)
            throw SabrProtocolException("unexpected_content_type")
        val batch = try { session.accept(body.byteStream()) }
            catch (error: java.io.EOFException) { throw SabrProtocolException("truncated_response") }
        if (diagnostics.extendedLogs.value) diagnostics.log("audio.sabr.batch",
            mapOf("request" to session.requestCount.toLong(), "wireBytes" to batch.wireBytes,
                "audioBytes" to batch.mediaBytes, "durationMs" to batch.durationMs,
                "segments" to batch.chunks.size.toLong(), "backoffMs" to batch.backoffMs),
            mapOf("complete" to batch.complete.toString()))
        return batch
    }

    /** Inspect only a bounded sample; store categories, never server URLs or credential values. */
    private fun logRefusal(response: Response, session: SabrSession, videoId: String) {
        val sample = try { response.peekBody(8192L).bytes() }
        catch (_: IOException) { null }
        val text = sample?.toString(Charsets.UTF_8)?.lowercase(java.util.Locale.ROOT).orEmpty()
        diagnostics.log("audio.sabr.refusal", mapOf(
            "httpStatus" to response.code.toLong(), "request" to session.requestCount.toLong(),
            "sampleBytes" to (sample?.size?.toLong() ?: -1L)),
            mapOf("videoId" to videoId,
                "mentionsProof" to ("po token" in text || "potoken" in text || "proof of origin" in text).toString(),
                "mentionsIntegrity" to ("integrity" in text || "attestation" in text).toString(),
                "mentionsForbidden" to ("forbidden" in text || "access denied" in text).toString(),
                "mentionsExpired" to ("expired" in text || "expiration" in text).toString(),
                "mentionsBot" to ("bot" in text || "captcha" in text).toString()))
    }

    override fun playbackSpec(id: String, stream: AudioStream, spec: DataSpec): DataSpec {
        val format = descriptor(id, stream)
        val key = MessageDigest.getInstance("SHA-256")
            .digest((format.endpoint + "|" + format.videoId + "|" + format.formatId + "|" +
                format.lastModified + "|" + format.xtags + "|" + format.audioTrackId + "|" +
                format.drc + "|" + format.clientVersion + "|" + format.encodedConfig + "|" +
                format.webContext).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        register(key, format, stream.sizeBytes)
        val uri = Uri.Builder().scheme("musichub-sabr").authority(key).build()
        return spec.buildUpon().setUri(uri).setHttpRequestHeaders(emptyMap()).setKey(key).build()
    }

    @Synchronized private fun register(key: String, format: AudioDelivery.Sabr, size: Long?) {
        val old = spools[key]
        if (old != null && (!old.failed || old.users > 0)) return
        if (old != null) { spools.remove(key); old.dispose() }
        while (spools.size >= 2) {
            val victim = spools.entries.firstOrNull { it.value.users == 0 }
                ?: throw SabrProtocolException("playback_buffer_limit")
            spools.remove(victim.key)?.dispose()
        }
        spools[key] = Spool(format, size)
    }

    @Synchronized private fun acquire(uri: Uri): Spool {
        val spool = spools[uri.host] ?: throw SabrProtocolException("missing_playback_session")
        spool.users++
        return spool
    }

    @Synchronized private fun release(spool: Spool) {
        spool.users--
        if (spool.users == 0) spool.cancel()
    }

    private inner class Spool(val format: AudioDelivery.Sabr, val size: Long?) {
        private val session = SabrSession(format, size)
        private val file = File.createTempFile("audio-", ".part", cache)
        private val storage = RandomAccessFile(file, "rw")
        var users = 0
        @Volatile var failed = false
            private set
        private var error: IOException? = null
        @Volatile private var activeCall: okhttp3.Call? = null

        @Synchronized fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
            error?.let { throw it }
            try {
                while (position >= session.bytes && !session.complete) {
                    if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException("Playback cancelled")
                    if (session.backoffMs > 0) Thread.sleep(session.backoffMs)
                    val call = http.newCall(request(format, session))
                    activeCall = call
                    val batch = try { call.execute().use { consumeResponse(it, session, format) } }
                        finally { activeCall = null }
                    storage.seek(storage.length())
                    batch.chunks.forEach { storage.write(it) }
                    if (storage.length() != session.bytes) throw SabrProtocolException("buffer_size_mismatch")
                }
                if (position >= session.bytes) return C.RESULT_END_OF_INPUT
                storage.seek(position)
                return storage.read(buffer, offset, minOf(length.toLong(), session.bytes - position).toInt())
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                val cancelled = java.io.InterruptedIOException("Playback cancelled")
                error = cancelled
                failed = true
                throw cancelled
            } catch (failure: IOException) {
                error = failure
                failed = true
                throw failure
            }
        }

        fun cancel() { activeCall?.cancel() }
        fun dispose() {
            cancel()
            synchronized(this) { storage.close(); file.delete() }
        }
    }

    override fun playbackFactory(): DataSource.Factory = DataSource.Factory { SabrDataSource() }

    private inner class SabrDataSource : BaseDataSource(true) {
        @Volatile private var spool: Spool? = null
        private var currentUri: Uri? = null
        private var position = 0L
        private var remaining = C.LENGTH_UNSET.toLong()
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            transferInitializing(dataSpec)
            val item = acquire(dataSpec.uri)
            try {
                val total = item.size
                if (total != null && dataSpec.position > total) throw SabrProtocolException("seek_out_of_range")
                position = dataSpec.position
                val available = total?.minus(position)
                remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong())
                    minOf(dataSpec.length, available ?: dataSpec.length) else available ?: C.LENGTH_UNSET.toLong()
                spool = item
                currentUri = dataSpec.uri
                opened = true
                transferStarted(dataSpec)
                return remaining
            } catch (error: Exception) {
                spool = null
                currentUri = null
                opened = false
                release(item)
                throw error
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            val wanted = if (remaining < 0) length else minOf(length.toLong(), remaining).toInt()
            val count = checkNotNull(spool).readAt(position, buffer, offset, wanted)
            if (count > 0) {
                position += count
                if (remaining >= 0) remaining -= count
                bytesTransferred(count)
            }
            return count
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            val item = spool
            spool = null
            currentUri = null
            if (item != null) release(item)
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    override suspend fun transfer(id: String, stream: AudioStream, target: File,
                                  progress: AudioTransferProgress): Long {
        val format = descriptor(id, stream)
        val session = SabrSession(format, stream.sizeBytes)
        val coroutine = currentCoroutineContext()
        progress.begin("sabr", stream.sizeBytes)
        FileOutputStream(target).use { output ->
            while (!session.complete) {
                coroutine.ensureActive()
                if (session.backoffMs > 0) delay(session.backoffMs)
                val batch = http.newCall(request(format, session)).consume { response ->
                    progress.headers(response.code)
                    consumeResponse(response, session, format)
                }
                coroutine.ensureActive()
                if (batch.chunks.isNotEmpty()) progress.started()
                batch.chunks.forEach { output.write(it) }
                progress.receive(batch.mediaBytes, batch.wireBytes)
            }
            output.fd.sync()
        }
        if (session.bytes <= 0 || target.length() != session.bytes) throw SabrProtocolException("incomplete_audio")
        progress.total(session.bytes)
        return session.bytes
    }

    private companion object {
        // Matches AuthenticatedWebAudio; not a new client or a fallback profile.
        const val WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
