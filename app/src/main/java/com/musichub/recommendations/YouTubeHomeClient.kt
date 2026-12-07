package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.YOUTUBE_HOME_MAX_BYTES
import com.musichub.core.youtubeSessionHeader
import com.musichub.extractor.parseYouTubeHomePage
import com.musichub.network.consume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Isolated read-only client: no shared cookies, redirects, logging, or media requests. */
internal class YouTubeHomeClient {
    private val http = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun tracks(header: String): List<Track> {
        val request = Request.Builder().url("https://www.youtube.com/?hl=en")
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64; rv:153.0) Gecko/20100101 Firefox/153.0")
            .header("Accept", "text/html")
            .header("Accept-Language", "en-US,en;q=0.8")
            .header("Cookie", youtubeSessionHeader(header))
            .build()
        return try {
            val html = http.newCall(request).consume { response ->
                if (response.code in 300..399 || response.code == 401 || response.code == 403)
                    throw HomeException(HomeFailure.SESSION_REJECTED)
                if (!response.isSuccessful) throw HomeException(HomeFailure.NETWORK)
                val body = response.body ?: throw HomeException(HomeFailure.UNSUPPORTED)
                if (body.contentLength() > YOUTUBE_HOME_MAX_BYTES || body.contentType()?.subtype != "html")
                    throw HomeException(HomeFailure.UNSUPPORTED)
                body.byteStream().readHomeBytes(YOUTUBE_HOME_MAX_BYTES, HomeFailure.UNSUPPORTED).toString(Charsets.UTF_8)
            }
            coroutineContext.ensureActive()
            parseYouTubeHomePage(html)
        } catch (error: CancellationException) {
            throw error
        } catch (error: HomeException) {
            throw error
        } catch (_: Exception) {
            coroutineContext.ensureActive()
            // No exception or request object reaches diagnostics or UI.
            throw HomeException(HomeFailure.NETWORK)
        }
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
