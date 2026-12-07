package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.isTrackId
import com.musichub.network.consume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** OAuth is confined to the official read-only metadata endpoint. */
internal class YouTubeAccountClient {
    private val http = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun likedVideos(token: String): List<Track> = try {
        val request = Request.Builder()
            .url("https://youtube.googleapis.com/youtube/v3/videos?part=snippet,contentDetails,status&myRating=like&maxResults=50")
            .header("Authorization", "Bearer " + token)
            .header("Accept", "application/json")
            .build()
        val result = http.newCall(request).consume { response ->
            if (response.code == 401 || response.code == 403)
                throw HomeException(HomeFailure.SESSION_REJECTED)
            if (!response.isSuccessful) throw HomeException(HomeFailure.NETWORK)
            val body = response.body ?: throw HomeException(HomeFailure.UNSUPPORTED)
            val limit = 2 * 1024 * 1024
            if (body.contentLength() > limit) throw HomeException(HomeFailure.UNSUPPORTED)
            val bytes = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (bytes.size() + count > limit) throw HomeException(HomeFailure.UNSUPPORTED)
                    bytes.write(buffer, 0, count)
                }
            }
            parseLikedVideos(bytes.toString(Charsets.UTF_8.name()))
        }
        coroutineContext.ensureActive()
        result
    } catch (error: CancellationException) {
        throw error
    } catch (error: HomeException) {
        throw error
    } catch (_: Exception) {
        coroutineContext.ensureActive()
        // Never forward the request, token or API response to diagnostics.
        throw HomeException(HomeFailure.NETWORK)
    }
}

internal fun parseLikedVideos(json: String): List<Track> {
    val items = try { JSONObject(json).getJSONArray("items") }
    catch (_: Exception) { throw HomeException(HomeFailure.UNSUPPORTED) }
    val tracks = ArrayList<Track>()
    val ids = HashSet<String>()
    for (index in 0 until minOf(items.length(), 50)) {
        val item = items.optJSONObject(index) ?: continue
        val id = item.opt("id") as? String ?: continue
        if (!isTrackId(id) || id in ids) continue
        // Only public, finite videos; no authenticated media extraction.
        if (item.optJSONObject("status")?.optString("privacyStatus") != "public") continue
        val snippet = item.optJSONObject("snippet") ?: continue
        if (snippet.optString("liveBroadcastContent") != "none") continue
        val title = (snippet.opt("title") as? String)?.trim()?.take(500) ?: continue
        val channel = (snippet.opt("channelTitle") as? String)?.trim()?.take(250) ?: continue
        if (title.isEmpty() || channel.isEmpty()) continue
        val duration = try {
            Duration.parse(item.optJSONObject("contentDetails")?.optString("duration").orEmpty()).toMillis()
        } catch (_: Exception) { continue }
        if (duration <= 0) continue
        ids.add(id)
        tracks.add(Track(id, title, channel, duration))
    }
    return tracks
}
