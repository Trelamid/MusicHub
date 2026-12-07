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
internal class YouTubeAccountClient(private val onHttpStatus: (Int) -> Unit = {}) {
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
            onHttpStatus(response.code)
            if (!response.isSuccessful) {
                val reason = try { youtubeApiErrorReason(response.peekBody(16 * 1024L).string()) }
                catch (_: Exception) { "unknown" }
                throw YouTubeApiException(response.code, reason)
            }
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
    } catch (error: YouTubeApiException) {
        throw error
    } catch (error: HomeException) {
        throw error
    } catch (_: Exception) {
        coroutineContext.ensureActive()
        // Never forward the request, token or API response to diagnostics.
        throw HomeException(HomeFailure.NETWORK)
    }
}

/** Retain only known machine-readable reasons; never expose response messages or identifiers. */
internal fun youtubeApiErrorReason(json: String): String {
    val error = try { JSONObject(json).getJSONObject("error") } catch (_: Exception) { return "unknown" }
    val allowed = setOf("accessNotConfigured", "SERVICE_DISABLED", "API_DISABLED", "insufficientPermissions",
        "ACCESS_TOKEN_SCOPE_INSUFFICIENT", "quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded",
        "forbidden", "youtubeSignupRequired", "authError", "UNAUTHENTICATED", "PERMISSION_DENIED")
    val reasons = mutableSetOf<String>()
    for (field in listOf("errors", "details")) {
        val array = error.optJSONArray(field) ?: continue
        for (index in 0 until minOf(array.length(), 32)) {
            val reason = array.optJSONObject(index)?.optString("reason") ?: continue
            if (reason in allowed) reasons.add(reason)
        }
    }
    return listOf("SERVICE_DISABLED", "API_DISABLED", "accessNotConfigured", "ACCESS_TOKEN_SCOPE_INSUFFICIENT",
        "insufficientPermissions", "quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded",
        "youtubeSignupRequired", "authError", "UNAUTHENTICATED", "PERMISSION_DENIED", "forbidden")
        .firstOrNull { it in reasons } ?: "unknown"
}

internal class YouTubeApiException(val httpStatus: Int, val reason: String) : IllegalStateException("YouTube API error") {
    val failure: HomeFailure get() = when {
        reason in setOf("quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded") -> HomeFailure.NETWORK
        httpStatus == 401 || httpStatus == 403 -> HomeFailure.SESSION_REJECTED
        else -> HomeFailure.NETWORK
    }

    fun notice(): String = when (reason) {
        "SERVICE_DISABLED", "API_DISABLED", "accessNotConfigured" ->
            "YouTube Data API недоступен для OAuth-проекта. Проверьте включение API в Google Cloud."
        "ACCESS_TOKEN_SCOPE_INSUFFICIENT", "insufficientPermissions" ->
            "Недостаточно разрешений YouTube (youtube.readonly)."
        "quotaExceeded", "dailyLimitExceeded", "rateLimitExceeded" ->
            "Превышен лимит YouTube Data API."
        "youtubeSignupRequired" -> "Для выбранного Google-аккаунта требуется аккаунт YouTube."
        else -> "Ответ YouTube Data API: HTTP " + httpStatus + " (" + reason + ")."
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
