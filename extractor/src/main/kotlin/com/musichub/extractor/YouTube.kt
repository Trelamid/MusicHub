package com.musichub.extractor

import com.musichub.core.AudioAccessException
import com.musichub.core.AudioStream
import com.musichub.core.AudioDelivery
import com.musichub.core.PoTokenFailure
import com.musichub.core.PoTokenGenerator
import com.musichub.core.PoTokenProvider
import com.musichub.core.PoTokenResult
import com.musichub.core.SabrProtocolException
import com.musichub.core.WebAudioException
import com.musichub.core.WebFallbackStage
import com.musichub.core.classifyAudioAccessFailure
import com.musichub.core.DEFAULT_SEARCH_PAGE_SIZE
import com.musichub.core.SearchBatch
import com.musichub.core.SearchPager
import com.musichub.core.Track
import com.musichub.core.directAudioSource
import com.musichub.core.isTrackId
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.musichub.core.audioAccessFailure
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.AudioStream as NewPipeAudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object YouTube {
    const val USER_AGENT = "Mozilla/5.0"
    private const val CACHE_NS = 600_000_000_000L
    private data class Cached(val source: AudioStream, val at: Long) {
        fun valid(): Boolean {
            val expiresAt = source.expiresAtEpochSeconds
            return System.nanoTime() - at < CACHE_NS &&
                (expiresAt == null || expiresAt > System.currentTimeMillis() / 1000)
        }
    }
    @Volatile var onHttpResult: ((String, Int?, Long, Throwable?) -> Unit)? = null
    @Volatile var onAudioDiagnostic: ((String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit)? = null
    @Volatile var captureExtendedDiagnostics: () -> Boolean = { false }
    private data class AudioTrace(val id: String, val attempt: String, val sessionCookie: String?)
    private val audioTrace = ThreadLocal<AudioTrace>()

    private fun diagnostic(event: String, numbers: Map<String, Long> = emptyMap(),
                           labels: Map<String, String> = emptyMap(), error: Throwable? = null) {
        if (!captureExtendedDiagnostics()) return
        val trace = audioTrace.get() ?: return
        onAudioDiagnostic?.invoke(event, numbers, labels + mapOf("videoId" to trace.id,
            "attemptId" to trace.attempt), error)
    }

    private val sources = ConcurrentHashMap<String, Cached>()
    private val sourceLocks = Array(2) { Array(64) { Any() } }
    private val cacheLock = Any()
    private var cacheRevision = 0L

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val start = System.nanoTime()
            val request = chain.request()
            try {
                chain.proceed(request).also { response ->
                    if (captureExtendedDiagnostics()) diagnostic("audio.http.response", mapOf("status" to response.code.toLong(),
                        "elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                        mapOf("host" to request.url.host, "method" to request.method,
                            "cookieHeaderSent" to if (request.header("Cookie") != null) "1" else "0",
                            "authHeaderSent" to if (request.header("Authorization")?.startsWith("SAPISID") == true) "1" else "0"))
                    if (captureExtendedDiagnostics()) onHttpResult?.invoke(request.method, response.code,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), null)
                }
            } catch (error: IOException) {
                if (captureExtendedDiagnostics()) diagnostic("audio.http.failed", mapOf("elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                    mapOf("host" to request.url.host, "method" to request.method), error)
                if (captureExtendedDiagnostics()) onHttpResult?.invoke(request.method, null,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), error)
                throw error
            }
        }
        .build()

    @Volatile private var tokenProvider = PoTokenProvider(
        PoTokenGenerator { PoTokenResult.Failure(PoTokenFailure.RuntimeUnavailable()) })

    fun installPoTokenGenerator(generator: PoTokenGenerator) {
        tokenProvider = PoTokenProvider(generator, captureExtended = { captureExtendedDiagnostics() },
            observe = { event, numbers, labels -> diagnostic(event, numbers, labels) })
        invalidateAll()
    }

    private val authenticatedWebAudio by lazy {
        AuthenticatedWebAudio(httpClient, ::diagnostic, { captureExtendedDiagnostics() }) {
            cookie, request -> tokenProvider.get(sourceKey(request.videoId, cookie), request)
        }
    }
    private val sourceRouter by lazy {
        AudioSourceRouter(
            publicSource = NewPipeAudioSource(::resolveNewPipe),
            authenticatedSource = InnerTubeWebAudioSource(authenticatedWebAudio::resolve),
            observe = ::diagnostic,
            captureExtended = { captureExtendedDiagnostics() }
        )
    }

    init { NewPipe.init(HttpDownloader(httpClient)) }

    fun search(query: String): List<Track> = searchSession(query).page(0, DEFAULT_SEARCH_PAGE_SIZE).tracks

    fun searchSession(query: String): SearchPager<*> {
        var extractor: SearchExtractor? = null
        return SearchPager<Page>(
            first = {
                if (query.isBlank()) SearchBatch(emptyList(), null)
                else try {
                    val search = ServiceList.YouTube.getSearchExtractor(query.trim(), listOf("videos"), "")
                    search.fetchPage()
                    val batch = search.initialPage.toBatch()
                    extractor = search
                    batch
                } catch (_: SearchExtractor.NothingFoundException) {
                    SearchBatch(emptyList(), null)
                }
            },
            next = { page -> checkNotNull(extractor).getPage(page).toBatch() },
            cursorKey = { page -> page.id ?: page.url.orEmpty() }
        )
    }

    private fun ListExtractor.InfoItemsPage<InfoItem>.toBatch(): SearchBatch<Page> {
        val tracks = items.filterIsInstance<StreamInfoItem>().mapNotNull { item ->
            val id = runCatching { ServiceList.YouTube.streamLHFactory.getId(item.url) }.getOrNull()
            if (id == null || !isTrackId(id) || item.duration <= 0 || item.duration > Long.MAX_VALUE / 1000) null
            else Track(id, item.name.orEmpty(), item.uploaderName.orEmpty(), item.duration * 1000)
        }
        return SearchBatch(tracks, nextPage?.takeIf { Page.isValid(it) })
    }

    /** Metadata only for an explicitly opened track link. Playback keeps its own resolver. */
    fun track(id: String): Track {
        require(isTrackId(id))
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=" + id)
        extractor.fetchPage()
        val length = extractor.length
        if (extractor.streamType !in setOf(StreamType.VIDEO_STREAM, StreamType.AUDIO_STREAM) ||
            length <= 0 || length > Long.MAX_VALUE / 1000) throw IOException("Unsupported track")
        return Track(id, extractor.name.orEmpty(), extractor.uploaderName.orEmpty(), length * 1000)
    }

    fun audio(id: String): AudioStream = audio(id, java.util.UUID.randomUUID().toString(), null, false)

    fun audio(id: String, attemptId: String, sessionCookie: String? = null,
              personalizedRequestsEnabled: Boolean = sessionCookie != null): AudioStream {
        require(isTrackId(id))
        val previousTrace = audioTrace.get()
        audioTrace.set(AudioTrace(id, attemptId,
            sessionCookie.takeIf { personalizedRequestsEnabled }))
        try {
            return resolveCached(id, AudioRequestContext(sessionCookie, personalizedRequestsEnabled))
        } finally {
            if (previousTrace == null) audioTrace.remove() else audioTrace.set(previousTrace)
        }
    }

    private fun sourceKey(id: String, sessionCookie: String?): String = if (sessionCookie == null) id else {
        val digest = MessageDigest.getInstance("SHA-256").digest(sessionCookie.toByteArray(Charsets.UTF_8))
        id + "|auth:" + digest.joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun resolveCached(id: String, context: AudioRequestContext): AudioStream {
        val effectiveCookie = context.sessionCookie.takeIf { context.personalizedRequestsEnabled }
        val key = sourceKey(id, effectiveCookie)
        if (sources.size > 64) {
            sources.entries.removeIf { !it.value.valid() }
            if (sources.size > 64) sources.entries.minByOrNull { it.value.at }?.let {
                sources.remove(it.key, it.value)
            }
        }
        // Do not hold a ConcurrentHashMap bin lock across network/Node calls: the
        // main thread may invalidate the cache while the Node bridge needs Main.
        val locks = sourceLocks[if (effectiveCookie == null) 0 else 1]
        return synchronized(locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]) {
            val (previous, revision) = synchronized(cacheLock) { sources[key] to cacheRevision }
            if (previous != null && previous.valid()) {
                if (captureExtendedDiagnostics()) diagnostic("audio.cache.hit", mapOf("ageMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - previous.at)))
                previous.source
            } else {
                diagnostic("audio.cache.miss")
                val start = System.nanoTime()
                diagnostic("audio.extract.start")
                try {
                    val source = sourceRouter.resolve(id, context)
                    if (captureExtendedDiagnostics()) {
                        val url = (source.delivery as? AudioDelivery.DirectHttp)?.url?.toHttpUrlOrNull()
                        diagnostic("audio.stream.selected",
                            mapOf("expiresAtEpochSeconds" to (source.expiresAtEpochSeconds ?: -1L)),
                            source.metadata + mapOf("transport" to source.delivery.kind.name))
                        diagnostic("audio.source.selected", mapOf("bitrateKbps" to source.bitrateKbps.toLong(),
                            "sizeBytes" to (source.sizeBytes ?: -1L),
                            "elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                            "itag" to (url?.queryParameter("itag")?.toLongOrNull() ?: -1L)),
                            mapOf("mime" to (url?.queryParameter("mime")?.takeIf { it in setOf("audio/mp4", "audio/webm", "audio/ogg", "audio/mpeg", "audio/aac") } ?: "unknown")))
                    }
                    synchronized(cacheLock) {
                        if (revision == cacheRevision) sources[key] = Cached(source, System.nanoTime())
                        Unit
                    }
                    source
                } catch (error: Exception) {
                    if (captureExtendedDiagnostics()) diagnostic("audio.extract.failed", mapOf("elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                        (error.audioAccessFailure() ?: classifyAudioAccessFailure(error.javaClass.simpleName, error.message)).labels() +
                            error.audioResolutionFailure()?.let { mapOf("audioFailure" to it.name) }.orEmpty() +
                            (error.cause as? SabrProtocolException)?.let { mapOf("sabrCategory" to it.category) }.orEmpty(), error)
                    throw error
                }
            }
        }
    }

    fun cachedAudio(id: String, sessionCookie: String? = null,
                    personalizedRequestsEnabled: Boolean = sessionCookie != null): AudioStream? =
        sources[sourceKey(id, sessionCookie.takeIf { personalizedRequestsEnabled })]?.takeIf { it.valid() }?.source

    fun invalidate(id: String) {
        synchronized(cacheLock) {
            cacheRevision++
            sources.keys.removeIf { it == id || it.startsWith("$id|") }
        }
    }

    fun invalidateToken(id: String) {
        tokenProvider.invalidate(id)
        invalidate(id)
    }

    fun invalidateAll() {
        synchronized(cacheLock) {
            cacheRevision++
            sources.clear()
        }
        tokenProvider.invalidateAll()
    }

    internal fun resolveNewPipe(id: String): AudioStream = try {
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=" + id)
        extractor.fetchPage()
        val streams = extractor.audioStreams
        diagnostic("audio.extract.result", mapOf("streamCount" to streams.size.toLong()), mapOf("backend" to "newpipe"))
        streams.take(32).forEach { stream ->
            diagnostic("audio.extract.stream", mapOf("bitrateKbps" to stream.averageBitrate.toLong(),
                "sizeBytes" to (stream.itagItem?.contentLength ?: -1L)),
                mapOf("delivery" to stream.deliveryMethod.name, "direct" to stream.isUrl.toString()))
        }
        selectDirectAudio(streams) ?: throw WebAudioException(WebFallbackStage.NO_DIRECT_AUDIO)
    } catch (error: ContentNotAvailableException) {
        throw accessException(error)
    } catch (error: SignInConfirmNotBotException) {
        throw accessException(error)
    }

    private fun accessException(error: Exception): AudioAccessException =
        AudioAccessException(classifyAudioAccessFailure(error.javaClass.simpleName, error.message), error)

    private class HttpDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val method = request.httpMethod()
            val body = if (method == "GET" || method == "HEAD") null else
                request.dataToSend()?.toRequestBody()
                    ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody() else null
            val url = request.url().toHttpUrlOrNull()
            val builder = okhttp3.Request.Builder().url(request.url()).method(method, body)
                .header("User-Agent", USER_AGENT)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            val sessionCookie = audioTrace.get()?.sessionCookie
            val host = url?.host.orEmpty()
            val youtubeHost = host == "youtube.com" || host.endsWith(".youtube.com")
            val innerTubeHost = host == "youtubei.googleapis.com"
            if (sessionCookie != null && url?.isHttps == true && (youtubeHost || innerTubeHost)) {
                builder.header("Cookie", sessionCookie)
                sapisidAuthorization(sessionCookie)?.let { builder.header("Authorization", it) }
            }
            return client.newCall(builder.build()).execute().use {
                Response(it.code, it.message, it.headers.toMultimap(),
                    it.body?.string().orEmpty(), it.request.url.toString())
            }
        }
    }
}


internal fun sapisidAuthorization(cookieHeader: String): String? {
    val cookies = cookieHeader.split(';').mapNotNull { item ->
        val separator = item.indexOf('=')
        if (separator <= 0) null else item.substring(0, separator).trim() to item.substring(separator + 1).trim()
    }.toMap()
    val timestamp = System.currentTimeMillis() / 1000
    fun signed(name: String): String? {
        val sid = cookies[name] ?: return null
        val bytes = MessageDigest.getInstance("SHA-1")
            .digest("$timestamp $sid https://www.youtube.com".toByteArray(Charsets.UTF_8))
        return timestamp.toString() + "_" + bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    val primary = signed("SAPISID") ?: signed("__Secure-3PAPISID") ?: return null
    return buildList {
        add("SAPISIDHASH $primary")
        signed("__Secure-1PAPISID")?.let { add("SAPISID1PHASH $it") }
        signed("__Secure-3PAPISID")?.let { add("SAPISID3PHASH $it") }
    }.joinToString(" ")
}

internal fun selectDirectAudio(streams: List<NewPipeAudioStream>): AudioStream? = streams.asSequence()
    .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
    .mapNotNull { stream ->
        directAudioSource(stream.content, stream.itagItem?.contentLength, stream.averageBitrate)?.let { source ->
            source.copy(
                expiresAtEpochSeconds = source.requireDirectHttp().url.toHttpUrlOrNull()?.queryParameter("expire")?.toLongOrNull(),
                    metadata = mapOf("source" to "newpipe", "itag" to stream.itagItem?.id?.toString().orEmpty())
            )
        }
    }
    .maxByOrNull { it.bitrateKbps }
