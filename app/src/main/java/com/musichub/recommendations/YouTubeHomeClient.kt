package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.HomeFeedPage
import com.musichub.core.HomeContinuation
import com.musichub.core.SearchSession
import com.musichub.core.SuspendSearchPager
import com.musichub.core.YouTubeSearchCursor
import com.musichub.core.YOUTUBE_HOME_MAX_BYTES
import com.musichub.core.youtubeSessionHeader
import com.musichub.network.consume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

internal class InitialHome(val page: HomeFeedPage, val session: InnerTubeBootstrap?)

/** The supplied session is used only for read-only requests to www.youtube.com. */
internal class YouTubeHomeClient(
    private val onResponse: (String, Int, String?, Long, String?) -> Unit = { _, _, _, _, _ -> },
    private val captureExtended: () -> Boolean = { false },
    private val onParseFailure: (String, String) -> Unit = { _, _ -> }
) {
    private class CachedSearchBootstrap(val revision: Long, val session: InnerTubeBootstrap,
                                        val createdAt: Long = System.nanoTime())
    @Volatile private var searchBootstrap: CachedSearchBootstrap? = null

    private val http = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun firstPage(header: String): InitialHome = homeRequest {
        val cookie = youtubeSessionHeader(header)
        val html = read(Request.Builder().url("$YOUTUBE_ORIGIN/").header("Accept", "text/html")
            .header("User-Agent", YOUTUBE_WEB_USER_AGENT).header("Cookie", cookie).build(), "html")
        coroutineContext.ensureActive()
        val initial = parseInitialHome(html)
        // The initial HTML feed must still work even if a later page cannot be requested.
        val session = if (initial != null && initial.continuation == null) null else try {
            parseInnerTubeBootstrap(html)
        } catch (error: Exception) {
            reportFailure("bootstrap", error)
            if (error is CancellationException) throw error
            if (initial == null) {
                if (error is HomeException) throw error
                throw HomeException(HomeFailure.UNSUPPORTED)
            }
            null
        }
        if (initial != null) {
            InitialHome(if (session == null) initial.copy(continuation = null) else initial, session)
        } else {
            val bootstrap = session ?: throw HomeException(HomeFailure.UNSUPPORTED)
            val request = innerTubeRequest(cookie, bootstrap, "browse", JSONObject(bootstrap.body))
            val response = read(request, "json")
            coroutineContext.ensureActive()
            InitialHome(parseResponse("home") { parseInnerTubeHome(response) }, bootstrap)
        }
    }

    suspend fun nextPage(header: String, session: InnerTubeBootstrap, cursor: HomeContinuation): HomeFeedPage = homeRequest {
        val cookie = youtubeSessionHeader(header)
        val request = innerTubeRequest(cookie, session, "browse", continuationBody(session, cursor))
        val response = read(request, "continuation", subtype = "json")
        coroutineContext.ensureActive()
        parseResponse("continuation") { parseInnerTubeContinuation(response, cursor) }
    }

    fun rememberSearchBootstrap(revision: Long, session: InnerTubeBootstrap?) {
        searchBootstrap = session?.let { CachedSearchBootstrap(revision, it) }
    }

    /** Each query owns its own continuation and never switches accounts or providers mid-search. */
    fun searchSession(query: String, revision: Long, readHeader: suspend () -> String): SearchSession {
        var session: InnerTubeBootstrap? = null
        return SuspendSearchPager<YouTubeSearchCursor>(
            first = {
                homeRequest {
                    val cookie = youtubeSessionHeader(readHeader())
                    val cached = searchBootstrap?.takeIf {
                        it.revision == revision && System.nanoTime() - it.createdAt < 300_000_000_000L
                    }?.session
                    val bootstrap = cached ?: run {
                        val html = read(Request.Builder().url("$YOUTUBE_ORIGIN/").header("Accept", "text/html")
                            .header("User-Agent", YOUTUBE_WEB_USER_AGENT).header("Cookie", cookie).build(),
                            "search-bootstrap", subtype = "html", captureBody = false)
                        coroutineContext.ensureActive()
                        parseResponse("search-bootstrap") { parseInnerTubeBootstrap(html) }
                    }
                    try {
                        val request = innerTubeRequest(cookie, bootstrap, "search", searchBody(bootstrap, query))
                        val response = read(request, "search", subtype = "json")
                        coroutineContext.ensureActive()
                        val batch = parseResponse("search") { parseInnerTubeSearch(response) }
                        session = bootstrap
                        rememberSearchBootstrap(revision, bootstrap)
                        batch
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (searchBootstrap?.revision == revision) searchBootstrap = null
                        throw error
                    }
                }
            },
            next = { cursor ->
                homeRequest {
                    val cookie = youtubeSessionHeader(readHeader())
                    val bootstrap = session ?: throw HomeException(HomeFailure.UNSUPPORTED)
                    val request = innerTubeRequest(cookie, bootstrap, "search", searchContinuationBody(bootstrap, cursor))
                    val response = read(request, "search-continuation", subtype = "json")
                    coroutineContext.ensureActive()
                    parseResponse("search-continuation") { parseInnerTubeSearch(response, cursor) }
                }
            },
            cursorKey = { it.token }
        )
    }

    private fun reportFailure(stage: String, error: Exception) {
        onParseFailure(stage, error.javaClass.simpleName + (if (error is HomeException) ": " + error.failure.name else ""))
    }

    private inline fun <T> parseResponse(stage: String, action: () -> T): T = try {
        action()
    } catch (error: Exception) {
        reportFailure(stage, error)
        if (error is CancellationException || error is HomeException) throw error
        throw HomeException(HomeFailure.UNSUPPORTED)
    }

    private suspend fun <T> homeRequest(action: suspend () -> T): T = try {
        action()
    } catch (error: CancellationException) {
        throw error
    } catch (error: HomeException) {
        throw error
    } catch (_: Exception) {
        coroutineContext.ensureActive()
        throw HomeException(HomeFailure.NETWORK)
    }

    /** Profile lookup is independent of the recommendation feed and never logs account response bodies. */
    suspend fun profile(header: String): YouTubeProfile? {
        val cookie = youtubeSessionHeader(header)
        val html = read(Request.Builder().url("$YOUTUBE_ORIGIN/").header("Accept", "text/html")
            .header("User-Agent", YOUTUBE_WEB_USER_AGENT).header("Cookie", cookie).build(),
            "profile-bootstrap", subtype = "html", captureBody = false)
        coroutineContext.ensureActive()
        val session = parseInnerTubeBootstrap(html)
        val context = JSONObject(session.body).getJSONObject("context")
        val menu = try {
            JSONObject(read(innerTubeRequest(cookie, session, "account/account_menu",
                JSONObject().put("context", context)), "profile-menu", subtype = "json", captureBody = false))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        coroutineContext.ensureActive()
        val active = menu?.let(::parseAccountMenu)
        val selected = if (active?.email == null || active?.handle == null) {
            try {
                val parameters = menu?.let(::accountsListParameters) ?: JSONObject()
                parameters.put("context", context)
                parseSelectedAccount(JSONObject(read(innerTubeRequest(cookie, session, "account/accounts_list", parameters),
                    "profile-accounts", subtype = "json", captureBody = false)))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        } else null
        coroutineContext.ensureActive()
        // Don't combine two different channels if the server returns inconsistent identity data.
        val matching = selected?.takeIf { active == null ||
            (active.handle == null || it.handle == null || active.handle == it.handle) &&
            (active.name == null || it.name == null || active.name == it.name ||
                (active.handle != null && active.handle == it.handle)) }
        val result = YouTubeProfile(active?.name ?: matching?.name ?: session.accountName,
            active?.handle ?: matching?.handle, active?.email ?: matching?.email)
        return result.takeIf { it.name != null || it.handle != null || it.email != null }
    }

    private fun innerTubeRequest(cookie: String, session: InnerTubeBootstrap, endpoint: String,
                                 body: JSONObject): Request {
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("www.youtube.com")
            .addPathSegments("youtubei/v1/" + endpoint).addQueryParameter("prettyPrint", "false")
        session.apiKey?.let { url.addQueryParameter("key", it) }
        val request = Request.Builder().url(url.build())
            .header("User-Agent", YOUTUBE_WEB_USER_AGENT)
            .header("Accept", "application/json")
            .header("Origin", YOUTUBE_ORIGIN)
            .header("Referer", "$YOUTUBE_ORIGIN/")
            .header("X-Origin", YOUTUBE_ORIGIN)
            .header("Cookie", cookie)
            .header("Authorization", innerTubeAuthorization(cookie, System.currentTimeMillis() / 1000))
            .header("X-YouTube-Client-Name", session.clientName)
            .header("X-YouTube-Client-Version", session.clientVersion)
            .header("X-Goog-AuthUser", session.authUser)
            .header("X-Youtube-Bootstrap-Logged-In", "true")
        session.visitorData?.let { request.header("X-Goog-Visitor-Id", it) }
        session.pageId?.let { request.header("X-Goog-PageId", it) }
        return request.post(body.toString().toRequestBody("application/json".toMediaType())).build()
    }

    private suspend fun read(request: Request, stage: String, subtype: String = stage,
                             captureBody: Boolean = true): String = http.newCall(request).consume { response ->
        fun capturing() = captureBody && captureExtended()
        val body = response.body ?: run {
            onResponse(stage, response.code, response.header("Content-Type"), -1L,
                if (capturing()) "<empty response body>" else null)
            throw HomeException(HomeFailure.UNSUPPORTED)
        }
        val contentType = body.contentType()?.toString() ?: response.header("Content-Type")
        val declaredLength = body.contentLength()
        if (declaredLength > YOUTUBE_HOME_MAX_BYTES) {
            val prefix = if (capturing()) body.byteStream().use { input ->
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (bytes.size() < 64 * 1024) {
                    val count = input.read(buffer, 0, minOf(buffer.size, 64 * 1024 - bytes.size()))
                    if (count <= 0) break
                    bytes.write(buffer, 0, count)
                }
                bytes.toByteArray().toString(Charsets.UTF_8)
            } else null
            onResponse(stage, response.code, contentType, declaredLength,
                prefix?.let { it + "\n[RESPONSE TRUNCATED: declared body exceeds limit]" })
            throw HomeException(HomeFailure.UNSUPPORTED)
        }
        val text = body.byteStream().readHomeBytes(YOUTUBE_HOME_MAX_BYTES, HomeFailure.UNSUPPORTED).toString(Charsets.UTF_8)
        onResponse(stage, response.code, contentType, declaredLength, text.takeIf { capturing() })
        if (response.code in 300..399 || response.code == 401 || response.code == 403)
            throw HomeException(HomeFailure.SESSION_REJECTED)
        if (!response.isSuccessful) throw HomeException(HomeFailure.NETWORK)
        if (body.contentType()?.subtype != subtype) throw HomeException(HomeFailure.UNSUPPORTED)
        text
    }
}

internal fun InputStream.readHomeBytes(limit: Int, failure: HomeFailure): ByteArray = use { input ->
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (output.size() + count > limit) throw HomeException(failure)
        output.write(buffer, 0, count)
    }
    output.toByteArray()
}
