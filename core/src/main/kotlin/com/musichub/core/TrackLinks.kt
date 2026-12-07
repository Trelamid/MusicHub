package com.musichub.core

import java.net.URI
import java.util.Locale

/** Links contain only a public video ID; never a stream URL, local path or session. */
object TrackLinks {
    private val webHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com")
    private val candidate = Regex("""(?:https?://|musichub://)[^\s<>"'\u0000-\u001f]+""", RegexOption.IGNORE_CASE)
    private val hostPattern = Regex("""(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z](?:[a-z0-9-]{0,61}[a-z0-9])?""")

    fun validHost(host: String): Boolean = host.matches(hostPattern) &&
        host !in webHosts && host != "youtu.be" && !host.endsWith(".youtube.com") &&
        host != "google.com" && !host.endsWith(".google.com") && host != "googlevideo.com" &&
        !host.endsWith(".googlevideo.com") && !host.endsWith(".invalid") && !host.endsWith(".test") &&
        !host.endsWith(".example") && !host.endsWith(".localhost")

    fun custom(id: String): String {
        require(isTrackId(id))
        return "musichub://track/$id"
    }

    fun youtube(id: String): String {
        require(isTrackId(id))
        return "https://www.youtube.com/watch?v=$id"
    }

    fun share(id: String, host: String): String = if (host.isEmpty()) custom(id) else {
        require(validHost(host) && isTrackId(id))
        "https://$host/track/?v=$id"
    }

    fun fromUri(value: String, appHost: String): String? {
        if (value.length !in 1..4096) return null
        val uri = try { URI(value) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (uri.rawUserInfo != null || uri.port != -1 || !uri.rawAuthority.equals(host, true)) return null
        val path = uri.rawPath.orEmpty()
        val id = when {
            scheme == "musichub" && host == "track" && uri.rawQuery == null && uri.rawFragment == null ->
                path.removePrefix("/").takeIf { path == "/$it" }
            scheme !in setOf("http", "https") -> null
            appHost.isNotEmpty() && validHost(appHost) && host == appHost && path in setOf("/track", "/track/") ->
                videoParameter(uri)
            host in webHosts && path == "/watch" -> videoParameter(uri)
            host == "youtu.be" -> path.removePrefix("/").takeIf { path == "/$it" }
            host in webHosts && path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
            host in webHosts && path.startsWith("/live/") -> path.removePrefix("/live/")
            else -> null
        }
        return id?.takeIf(::isTrackId)
    }

    private fun videoParameter(uri: URI): String? {
        val values = uri.rawQuery.orEmpty().split('&').filter { it.substringBefore('=') == "v" }
        return values.singleOrNull()?.substringAfter('=', "")
    }

    fun fromText(text: CharSequence, appHost: String): String? {
        if (text.length > 8192) return null
        return candidate.findAll(text).mapNotNull { match ->
            fromUri(match.value.trimEnd('.', ',', ';', ')', ']', '}', '!', '?'), appHost)
        }.firstOrNull()
    }
}
