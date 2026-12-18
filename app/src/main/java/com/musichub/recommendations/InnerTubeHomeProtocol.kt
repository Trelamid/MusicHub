package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.HomeFeedPage
import com.musichub.core.HomeContinuation
import com.musichub.core.youtubeConfigJson
import com.musichub.core.youtubeHomeJson
import com.musichub.core.youtubeHomePage
import com.musichub.core.youtubeHomeContinuation
import com.musichub.core.youtubeSessionHeader
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal const val YOUTUBE_ORIGIN = "https://www.youtube.com"
internal const val YOUTUBE_WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/** Not a data class: context and request payload must not appear in toString(). */
internal class InnerTubeBootstrap(
    val body: String, val clientName: String, val clientVersion: String,
    val authUser: String, val visitorData: String?, val pageId: String?, val apiKey: String?,
    val accountName: String?
)

internal fun parseInnerTubeBootstrap(html: String): InnerTubeBootstrap = protocol {
    val config = JSONObject()
    for (part in youtubeConfigJson(html)) {
        // YouTube also calls ytcfg.set with JavaScript-only timing objects.
        // Ignore those fragments; the authenticated InnerTube configuration is still required below.
        val value = try { JSONObject(part) } catch (_: org.json.JSONException) { continue }
        if (value.opt("LOGGED_IN") == false) throw HomeException(HomeFailure.SESSION_REJECTED)
        for (key in value.keys()) config.put(key, value.get(key))
    }
    if (config.opt("LOGGED_IN") != true) throw HomeException(HomeFailure.SESSION_REJECTED)
    val context = config.optJSONObject("INNERTUBE_CONTEXT") ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val client = context.optJSONObject("client") ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val version = client.safeHeader("clientVersion") ?: throw HomeException(HomeFailure.UNSUPPORTED)
    if (client.optString("clientName") != "WEB") throw HomeException(HomeFailure.UNSUPPORTED)
    val name = config.safeHeader("INNERTUBE_CONTEXT_CLIENT_NAME") ?: "1"
    if (name != "1" || !Regex("[0-9.]{4,40}").matches(version)) throw HomeException(HomeFailure.UNSUPPORTED)
    val authUser = config.safeHeader("SESSION_INDEX") ?: "0"
    if (!Regex("[0-9]{1,4}").matches(authUser)) throw HomeException(HomeFailure.UNSUPPORTED)
    InnerTubeBootstrap(JSONObject().put("context", context).put("browseId", "FEwhat_to_watch").toString(),
        name, version, authUser, client.safeHeader("visitorData") ?: config.safeHeader("VISITOR_DATA"),
        config.safeHeader("DELEGATED_SESSION_ID"), config.safeHeader("INNERTUBE_API_KEY"),
        config.optString("USER_ACCOUNT_NAME").trim().takeIf { it.isNotEmpty() && it.length <= 256 })
}

private fun JSONObject.safeHeader(key: String): String? {
    val value = opt(key)
    if (value !is String && value !is Number) return null
    return value.toString().takeIf { it.length in 1..2048 && it.all { c -> c.code in 33..126 } }
}

/** Use the normal YouTube web session authorization; no other service receives these credentials. */
internal fun innerTubeAuthorization(header: String, timestamp: Long): String {
    val cookies = youtubeSessionHeader(header).split("; ").associate {
        it.substringBefore('=') to it.substringAfter('=')
    }
    val primary = cookies["SAPISID"] ?: cookies["__Secure-3PAPISID"]
        ?: throw HomeException(HomeFailure.INVALID_SESSION)
    fun signed(sid: String): String {
        val bytes = MessageDigest.getInstance("SHA-1")
            .digest("$timestamp $sid $YOUTUBE_ORIGIN".toByteArray(Charsets.UTF_8))
        val hex = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        return timestamp.toString() + "_" + hex
    }
    return buildList {
        add("SAPISIDHASH " + signed(primary))
        cookies["__Secure-1PAPISID"]?.let { add("SAPISID1PHASH " + signed(it)) }
        cookies["__Secure-3PAPISID"]?.let { add("SAPISID3PHASH " + signed(it)) }
    }.joinToString(" ")
}

/** Prefer the authenticated home feed already delivered in the HTML document. */
internal fun parseInitialHome(html: String): HomeFeedPage? {
    val json = youtubeHomeJson(html) ?: return null
    val data = try { JSONObject(json) } catch (_: org.json.JSONException) { return null }
    val web = data.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")
    if (web?.opt("loggedOut") == true) throw HomeException(HomeFailure.SESSION_REJECTED)
    if (web?.opt("loggedOut") != false) return null
    return try {
        youtubeHomePage(data.toMap(), null).takeIf { it.tracks.isNotEmpty() || it.continuation != null }
    } catch (error: HomeException) {
        if (error.failure != HomeFailure.UNSUPPORTED) throw error
        null
    }
}

internal fun parseInnerTubeHome(json: String): HomeFeedPage = protocol {
    val data = JSONObject(json)
    // A signed-in bootstrap alone does not prove the browse response is personalized.
    val web = data.optJSONObject("responseContext")?.optJSONObject("mainAppWebResponseContext")
    if (web?.opt("loggedOut") != false) throw HomeException(HomeFailure.SESSION_REJECTED)
    youtubeHomePage(data.toMap(), null)
}

internal fun parseInnerTubeContinuation(json: String, previous: HomeContinuation): HomeFeedPage = protocol {
    youtubeHomeContinuation(JSONObject(json).toMap(), previous)
}

internal fun continuationBody(session: InnerTubeBootstrap, cursor: HomeContinuation): JSONObject {
    val context = JSONObject(session.body).getJSONObject("context")
    cursor.clickTrackingParams?.let { context.put("clickTracking", JSONObject().put("clickTrackingParams", it)) }
    return JSONObject().put("context", context).put("continuation", cursor.token)
}

internal fun JSONObject.toMap(): Map<String, Any?> = keys().asSequence().associateWith { jsonValue(get(it)) }
private fun jsonValue(value: Any?): Any? = when (value) {
    JSONObject.NULL -> null
    is JSONObject -> value.toMap()
    is JSONArray -> (0 until value.length()).map { jsonValue(value.get(it)) }
    else -> value
}
private inline fun <T> protocol(action: () -> T): T = try {
    action()
} catch (error: HomeException) {
    throw error
} catch (_: Exception) {
    throw HomeException(HomeFailure.UNSUPPORTED)
}
