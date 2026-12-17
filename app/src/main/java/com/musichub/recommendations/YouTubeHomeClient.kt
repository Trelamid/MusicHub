package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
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

/** The supplied session is used only for read-only requests to www.youtube.com. */
internal class YouTubeHomeClient(
    private val onResponse: (String, Int, String?, Long, String?) -> Unit = { _, _, _, _, _ -> },
    private val captureExtended: () -> Boolean = { false },
    private val onParseFailure: (String, String) -> Unit = { _, _ -> }
) {
    private val http = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun tracks(header: String): List<Track> = try {
        val cookie = youtubeSessionHeader(header)
        val html = read(Request.Builder().url("$YOUTUBE_ORIGIN/").header("Accept", "text/html")
            .header("User-Agent", YOUTUBE_WEB_USER_AGENT).header("Cookie", cookie).build(), "html")
        coroutineContext.ensureActive()
        val initial = parseInitialHome(html)
        if (initial != null) initial else {
            val session = try { parseInnerTubeBootstrap(html) } catch (error: Exception) {
                onParseFailure("bootstrap", error.javaClass.simpleName + (if (error is HomeException) ": " + error.failure.name else ""))
                if (error is CancellationException || error is HomeException) throw error
                throw HomeException(HomeFailure.UNSUPPORTED)
            }
            val request = innerTubeRequest(cookie, session, "browse", JSONObject(session.body))
            val response = read(request, "json")
            coroutineContext.ensureActive()
            try { parseInnerTubeHome(response) } catch (error: Exception) {
                onParseFailure("home", error.javaClass.simpleName + (if (error is HomeException) ": " + error.failure.name else ""))
                if (error is CancellationException || error is HomeException) throw error
                throw HomeException(HomeFailure.UNSUPPORTED)
            }
        }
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
