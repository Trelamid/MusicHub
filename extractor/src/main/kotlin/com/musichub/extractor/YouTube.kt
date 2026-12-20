package com.musichub.extractor

import com.musichub.core.AudioAccessException
import com.musichub.core.AudioSource
import com.musichub.core.WebFallbackStage
import com.musichub.core.resolveWithPublicWeb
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
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object YouTube {
    const val USER_AGENT = "Mozilla/5.0"
    private const val CACHE_NS = 600_000_000_000L
    private data class Cached(val source: AudioSource, val at: Long) {
        fun valid(): Boolean = System.nanoTime() - at < CACHE_NS
    }
    @Volatile var onHttpResult: ((String, Int?, Long, Throwable?) -> Unit)? = null
    @Volatile var onAudioFallback: ((String, WebFallbackStage, Throwable?) -> Unit)? = null
    @Volatile var onAudioDiagnostic: ((String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit)? = null
    private data class AudioTrace(val id: String, val attempt: String)
    private val audioTrace = ThreadLocal<AudioTrace>()

    private fun diagnostic(event: String, numbers: Map<String, Long> = emptyMap(),
                           labels: Map<String, String> = emptyMap(), error: Throwable? = null) {
        val trace = audioTrace.get() ?: return
        onAudioDiagnostic?.invoke(event, numbers, labels + mapOf("videoId" to trace.id,
            "attemptId" to trace.attempt), error)
    }

    private val sources = ConcurrentHashMap<String, Cached>()

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val start = System.nanoTime()
            val request = chain.request()
            try {
                chain.proceed(request).also { response ->
                    diagnostic("audio.http.response", mapOf("status" to response.code.toLong(),
                        "elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                        mapOf("host" to request.url.host, "method" to request.method))
                    onHttpResult?.invoke(request.method, response.code,
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), null)
                }
            } catch (error: IOException) {
                diagnostic("audio.http.failed", mapOf("elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                    mapOf("host" to request.url.host, "method" to request.method), error)
                onHttpResult?.invoke(request.method, null,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), error)
                throw error
            }
        }
        .build()

    private val webAudio by lazy { PublicWebAudio(httpClient, ::diagnostic) }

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

    fun audio(id: String): AudioSource = audio(id, java.util.UUID.randomUUID().toString())

    fun audio(id: String, attemptId: String): AudioSource {
        require(isTrackId(id))
        val previousTrace = audioTrace.get()
        audioTrace.set(AudioTrace(id, attemptId))
        try {
            return resolveCached(id)
        } finally {
            if (previousTrace == null) audioTrace.remove() else audioTrace.set(previousTrace)
        }
    }

    private fun resolveCached(id: String): AudioSource {
        if (sources.size > 64) {
            sources.entries.removeIf { !it.value.valid() }
            if (sources.size > 64) sources.entries.minByOrNull { it.value.at }?.let {
                sources.remove(it.key, it.value)
            }
        }
        return requireNotNull(sources.compute(id) { _, previous ->
            if (previous != null && previous.valid()) {
                diagnostic("audio.cache.hit", mapOf("ageMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - previous.at)))
                previous
            } else {
                diagnostic("audio.cache.miss")
                val start = System.nanoTime()
                diagnostic("audio.extract.start")
                try {
                    val source = resolve(id)
                    val url = source.url.toHttpUrlOrNull()
                    diagnostic("audio.source.selected", mapOf("bitrateKbps" to source.bitrateKbps.toLong(),
                        "sizeBytes" to (source.sizeBytes ?: -1L),
                        "elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start),
                        "itag" to (url?.queryParameter("itag")?.toLongOrNull() ?: -1L)),
                        mapOf("mime" to (url?.queryParameter("mime")?.takeIf { it in setOf("audio/mp4", "audio/webm", "audio/ogg", "audio/mpeg", "audio/aac") } ?: "unknown")))
                    Cached(source, System.nanoTime())
                } catch (error: Exception) {
                    diagnostic("audio.extract.failed", mapOf("elapsedMs" to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)),
                        (error.audioAccessFailure() ?: classifyAudioAccessFailure(error.javaClass.simpleName, error.message)).labels(), error)
                    throw error
                }
            }
        }).source
    }

    fun cachedAudio(id: String): AudioSource? = sources[id]?.takeIf { it.valid() }?.source

    fun invalidate(id: String) { sources.remove(id) }

    private fun resolve(id: String): AudioSource = resolveWithPublicWeb(
        primary = { resolveNewPipe(id) },
        web = { webAudio.resolve(id) },
        observe = { stage, error ->
            diagnostic("audio.fallback", labels = mapOf("stage" to stage.name), error = error)
            onAudioFallback?.invoke(id, stage, error)
        }
    )

    private fun resolveNewPipe(id: String): AudioSource = try {
        val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=" + id)
        extractor.fetchPage()
        val streams = extractor.audioStreams
        diagnostic("audio.extract.result", mapOf("streamCount" to streams.size.toLong()), mapOf("backend" to "newpipe"))
        streams.take(32).forEach { stream ->
            diagnostic("audio.extract.stream", mapOf("bitrateKbps" to stream.averageBitrate.toLong(),
                "sizeBytes" to (stream.itagItem?.contentLength ?: -1L)),
                mapOf("delivery" to stream.deliveryMethod.name, "direct" to stream.isUrl.toString()))
        }
        selectDirectAudio(streams) ?: throw IOException("No direct audio stream available")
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
            val builder = okhttp3.Request.Builder().url(request.url()).method(method, body)
                .header("User-Agent", USER_AGENT)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            return client.newCall(builder.build()).execute().use {
                Response(it.code, it.message, it.headers.toMultimap(),
                    it.body?.string().orEmpty(), it.request.url.toString())
            }
        }
    }
}

internal fun selectDirectAudio(streams: List<AudioStream>): AudioSource? = streams.asSequence()
    .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
    .mapNotNull { directAudioSource(it.content, it.itagItem?.contentLength, it.averageBitrate) }
    .maxByOrNull { it.bitrateKbps }
