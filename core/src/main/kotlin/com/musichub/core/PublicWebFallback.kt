package com.musichub.core

import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.CancellationException

enum class WebFallbackStage { ATTEMPT, RESOLVED, NO_RESPONSE, NOT_PUBLIC, NO_DIRECT_AUDIO, FAILED }
class WebAudioException(val stage: WebFallbackStage) : IOException(stage.name)

fun AudioAccessFailure.canTryPublicWeb(): Boolean =
    status in setOf(AccessStatus.UNPLAYABLE, AccessStatus.ERROR) &&
        reason in setOf(AccessReason.UNAVAILABLE, AccessReason.APP_REJECTED)

/** Try at most one anonymous WEB resolution after an eligible primary failure. */
fun resolveWithPublicWeb(primary: () -> AudioStream, web: () -> AudioStream,
                         observe: (WebFallbackStage, Throwable?) -> Unit): AudioStream {
    return try {
        primary()
    } catch (original: AudioAccessException) {
        if (!original.failure.canTryPublicWeb()) throw original
        observe(WebFallbackStage.ATTEMPT, null)
        try {
            web().also { observe(WebFallbackStage.RESOLVED, null) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            observe((error as? WebAudioException)?.stage ?: WebFallbackStage.FAILED, error)
            throw original
        }
    }
}

fun isPublicWebResponse(requestedId: String, responseId: String?, status: String?,
                        isPrivate: Boolean, isLive: Boolean): Boolean =
    isTrackId(requestedId) && responseId == requestedId && status == "OK" && !isPrivate && !isLive

/** A bounded JSON object from the public watch page. Braces inside strings are ignored. */
private val playerAssignment = Regex("""(?:\b(?:var\s+)?ytInitialPlayerResponse|window\[\s*["']ytInitialPlayerResponse["']\s*])\s*=\s*(\{)""")

fun publicPlayerJson(html: String): String? {
    for (match in playerAssignment.findAll(html)) {
        val start = match.groups[1]!!.range.first
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until minOf(html.length, start + 2 * 1024 * 1024)) {
            val c = html[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else when (c) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> if (--depth == 0) return html.substring(start, i + 1)
            }
        }
    }
    return null
}

/** Fixed diagnostic categories only; never expose a signed URL or its query values. */
fun publicAudioUrlRejection(url: String): String? {
    val uri = try { URI(url) } catch (_: Exception) { return "invalid_uri" }
    val host = uri.host?.lowercase(Locale.ROOT) ?: return "missing_host"
    if (uri.scheme != "https") return "invalid_scheme"
    if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return "invalid_host"
    if (uri.userInfo != null) return "unexpected_user_info"
    if (uri.port !in setOf(-1, 443)) return "invalid_port"
    if (uri.path != "/videoplayback") return "invalid_path"
    if (uri.fragment != null) return "unexpected_fragment"
    if (uri.rawQuery.isNullOrEmpty()) return "missing_query"
    val mime = uri.query.orEmpty().split('&').firstOrNull { it.startsWith("mime=") }?.substringAfter('=')
    if (mime != null && !mime.startsWith("audio/")) return "not_audio_mime"
    return null
}

fun isPublicAudioUrl(url: String): Boolean = publicAudioUrlRejection(url) == null

fun publicAudioSource(url: String, mime: String, contentLength: Long?, bitrateBps: Long): AudioStream? {
    if (mime.substringBefore(';').trim().lowercase(Locale.ROOT) !in setOf("audio/mp4", "audio/webm", "audio/ogg", "audio/mpeg", "audio/aac") ||
        bitrateBps <= 0 || !isPublicAudioUrl(url)) return null
    return directAudioSource(url, contentLength, (bitrateBps / 1_000).coerceIn(1, Int.MAX_VALUE.toLong()).toInt())
}
