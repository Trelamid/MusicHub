package com.musichub.core

const val YOUTUBE_HOME_LIMIT = 50
const val YOUTUBE_SESSION_MAX_BYTES = 16 * 1024
const val YOUTUBE_HOME_MAX_BYTES = 6 * 1024 * 1024

enum class HomeFailure { INVALID_SESSION, SESSION_REJECTED, UNSUPPORTED, NETWORK, STORAGE }
class HomeException(val failure: HomeFailure) : IllegalStateException(failure.name)

/** Validate an explicitly supplied, single-host Cookie header. Never log this value. */
fun youtubeSessionHeader(raw: String): String {
    if (raw.length > YOUTUBE_SESSION_MAX_BYTES) throw HomeException(HomeFailure.INVALID_SESSION)
    val header = raw.trim().removePrefix("Cookie:").trim()
    if (header.any { it.code !in 32..126 }) throw HomeException(HomeFailure.INVALID_SESSION)
    val pairs = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
    if (pairs.size > 100) throw HomeException(HomeFailure.INVALID_SESSION)
    val names = mutableSetOf<String>()
    val namePattern = Regex("[A-Za-z0-9_.$-]+")
    val normalized = pairs.map { pair ->
        val separator = pair.indexOf('=')
        if (separator <= 0) throw HomeException(HomeFailure.INVALID_SESSION)
        val name = pair.substring(0, separator)
        val value = pair.substring(separator + 1)
        if (!namePattern.matches(name) || !names.add(name) || value.isEmpty() ||
            value.any { it.code !in 33..126 || it in "\",\\;" })
            throw HomeException(HomeFailure.INVALID_SESSION)
        "$name=$value"
    }
    if (names.none { it in setOf("LOGIN_INFO", "SAPISID", "__Secure-1PAPISID", "__Secure-3PAPISID") })
        throw HomeException(HomeFailure.INVALID_SESSION)
    return normalized.joinToString("; ").also {
        if (it.length > YOUTUBE_SESSION_MAX_BYTES) throw HomeException(HomeFailure.INVALID_SESSION)
    }
}

/** Extract only the bounded object assigned by the YouTube home page. */
fun youtubeHomeJson(html: String): String? {
    if (html.length > YOUTUBE_HOME_MAX_BYTES) return null
    val assignment = Regex("""(?:\b(?:var\s+)?ytInitialData|window\[\s*["']ytInitialData["']\s*])\s*=\s*(\{)""")
    val start = assignment.find(html)?.groups?.get(1)?.range?.first ?: return null
    return jsonObjectAt(html, start)
}

fun youtubeConfigJson(html: String): List<String> {
    if (html.length > YOUTUBE_HOME_MAX_BYTES) return emptyList()
    return Regex("""\bytcfg\.set\s*\(\s*(\{)""").findAll(html).take(32)
        .mapNotNull { match -> jsonObjectAt(html, match.groups[1]!!.range.first) }.toList()
}

private fun jsonObjectAt(text: String, start: Int): String? {
    var depth = 0
    var quoted = false
    var escaped = false
    for (i in start until minOf(text.length, start + YOUTUBE_HOME_MAX_BYTES)) {
        val c = text[i]
        if (quoted) {
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') quoted = false
        } else when (c) {
            '"' -> quoted = true
            '{' -> if (++depth > 128) return null
            '}' -> if (--depth == 0) return text.substring(start, i + 1)
        }
    }
    return null
}

private fun Any?.obj(): Map<*, *> = this as? Map<*, *> ?: emptyMap<Any, Any>()
private fun Any?.arr(): List<*> = this as? List<*> ?: emptyList<Any>()
private fun Map<*, *>.at(vararg keys: String): Any? = keys.fold(this as Any?) { item, key -> item.obj()[key] }
private fun Any?.label(): String {
    if (this is String) return trim()
    val objectValue = obj()
    return ((objectValue["simpleText"] as? String) ?: (objectValue["content"] as? String)
        ?: objectValue["runs"].arr().joinToString("") { it.obj()["text"] as? String ?: "" }).trim()
}

fun youtubeHomeTracks(data: Map<*, *>, configLogin: Boolean?): List<Track> {
    val loggedOut = data.at("responseContext", "mainAppWebResponseContext", "loggedOut") as? Boolean
    if (configLogin == false || loggedOut == true || (configLogin != true && loggedOut != false))
        throw HomeException(HomeFailure.SESSION_REJECTED)
    val tabs = data.at("contents", "twoColumnBrowseResultsRenderer", "tabs").arr()
    val home = tabs.map { it.obj()["tabRenderer"].obj() }.firstOrNull { tab ->
        tab["tabIdentifier"] == "FEwhat_to_watch" ||
            tab.at("endpoint", "browseEndpoint", "browseId") == "FEwhat_to_watch"
    } ?: tabs.map { it.obj()["tabRenderer"].obj() }.singleOrNull {
        it["selected"] == true && it["tabIdentifier"] == null &&
            it.at("endpoint", "browseEndpoint", "browseId") == null
    }
        ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val grid = home.at("content", "richGridRenderer") as? Map<*, *>
        ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val items = grid["contents"] as? List<*> ?: throw HomeException(HomeFailure.UNSUPPORTED)
    return items.asSequence().mapNotNull { item ->
        // Only top-level recommended videos, not advertisements, shelves, Shorts or playlists.
        val content = item.obj().at("richItemRenderer", "content").obj()
        when {
            content.containsKey("videoRenderer") -> legacyHomeTrack(content["videoRenderer"].obj())
            content.containsKey("lockupViewModel") -> lockupHomeTrack(content["lockupViewModel"].obj())
            else -> null
        }
    }.distinctBy(Track::id).take(YOUTUBE_HOME_LIMIT).toList()
}

private fun legacyHomeTrack(video: Map<*, *>): Track? {
    if (video.containsKey("upcomingEventData") || video.at("navigationEndpoint", "reelWatchEndpoint") != null ||
        video["badges"].arr().any { it.obj().at("metadataBadgeRenderer", "style") == "BADGE_STYLE_TYPE_LIVE_NOW" }) return null
    val overlays = video["thumbnailOverlays"].arr().map { it.obj()["thumbnailOverlayTimeStatusRenderer"].obj() }
    if (overlays.any { it["style"] in setOf("LIVE", "UPCOMING", "SHORTS") }) return null
    val duration = durationMillis(video["lengthText"].label()) ?: overlays.firstNotNullOfOrNull { durationMillis(it["text"].label()) }
    val channel = sequenceOf("ownerText", "longBylineText", "shortBylineText").map { video[it].label() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    return makeTrack(video["videoId"], video["title"].label(), channel, duration)
}

private fun lockupHomeTrack(video: Map<*, *>): Track? {
    if (video["contentType"] != "LOCKUP_CONTENT_TYPE_VIDEO") return null
    val metadata = video.at("metadata", "lockupMetadataViewModel").obj()
    val channel = metadata.at("metadata", "contentMetadataViewModel", "metadataRows").arr()
        .firstOrNull().obj()["metadataParts"].arr().firstOrNull().obj()["text"].label()
    val badges = video.at("contentImage", "thumbnailViewModel", "overlays").arr().flatMap { overlay ->
        overlay.obj().at("thumbnailBottomOverlayViewModel", "badges").arr() +
            overlay.obj().at("thumbnailOverlayBadgeViewModel", "thumbnailBadges").arr()
    }.map { it.obj()["thumbnailBadgeViewModel"].obj() }
    val duration = badges.firstNotNullOfOrNull { durationMillis(it["text"].label()) }
    return makeTrack(video["contentId"], metadata["title"].label(), channel, duration)
}

private fun makeTrack(id: Any?, title: String, channel: String, duration: Long?): Track? {
    if (id !is String || !isTrackId(id) || title.isEmpty() || channel.isEmpty() || duration == null) return null
    return Track(id, title.take(500), channel.take(250), duration)
}

private fun durationMillis(value: String): Long? {
    if (!Regex("""\d{1,4}:\d{2}(?::\d{2})?""").matches(value)) return null
    val fields = value.split(':').map { it.toLong() }
    if (fields.drop(1).any { it >= 60 }) return null
    val seconds = fields.fold(0L) { total, part -> total * 60 + part }
    return seconds.takeIf { it > 0 }?.times(1000)
}
