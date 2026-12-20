package com.musichub.core

/** Cursor values are opaque, account-specific request material. Never log them. */
data class YouTubeSearchCursor(val token: String, val clickTrackingParams: String?, val targetId: String) {
    override fun toString() = "YouTubeSearchCursor"
}

private fun Any?.searchObject(): Map<*, *> = this as? Map<*, *> ?: emptyMap<Any, Any>()
private fun Any?.searchItems(): List<*> = this as? List<*> ?: emptyList<Any>()
private fun Map<*, *>.searchPath(vararg keys: String): Any? =
    keys.fold(this as Any?) { value, key -> value.searchObject()[key] }

private fun requireSearchLogin(data: Map<*, *>, continuation: Boolean) {
    val response = data["responseContext"].searchObject()
    val loggedOut = response.searchPath("mainAppWebResponseContext", "loggedOut") as? Boolean
    val signals = response["serviceTrackingParams"].searchItems().flatMap { service ->
        service.searchObject()["params"].searchItems().mapNotNull { parameter ->
            val entry = parameter.searchObject()
            if (entry["key"] in setOf("logged_in", "yt_li"))
                (entry["value"] as? String)?.lowercase() else null
        }
    }
    if (loggedOut == true || signals.any { it in setOf("0", "false") } ||
        (!continuation && loggedOut != false && signals.none { it in setOf("1", "true") }))
        throw HomeException(HomeFailure.SESSION_REJECTED)
}

fun youtubeSearchFirst(data: Map<*, *>): SearchBatch<YouTubeSearchCursor> {
    requireSearchLogin(data, continuation = false)
    val primary = data.searchPath("contents", "twoColumnSearchResultsRenderer", "primaryContents").searchObject()
    val container = (primary["sectionListRenderer"] ?: primary["richGridRenderer"]) as? Map<*, *>
        ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val items = container["contents"] as? List<*> ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val target = (container["targetId"] as? String)?.takeIf { it.isNotBlank() } ?: "search-feed"
    return searchBatch(items, target, container)
}

fun youtubeSearchContinuation(data: Map<*, *>, cursor: YouTubeSearchCursor): SearchBatch<YouTubeSearchCursor> {
    // Only a previously verified authenticated first page can supply this cursor.
    requireSearchLogin(data, continuation = true)
    val actions = data["onResponseReceivedCommands"].searchItems() + data["onResponseReceivedActions"].searchItems() +
        data["onResponseReceivedEndpoints"].searchItems()
    val matching = actions.flatMap { action ->
        val command = action.searchObject()
        listOfNotNull(command["appendContinuationItemsAction"] as? Map<*, *>,
            command["reloadContinuationItemsCommand"] as? Map<*, *>)
    }.filter {
        val target = it["targetId"] as? String
        target == null || target == cursor.targetId
    }
    if (matching.isNotEmpty()) {
        val items = matching.flatMap {
            it["continuationItems"] as? List<*> ?: throw HomeException(HomeFailure.UNSUPPORTED)
        }
        return searchBatch(items, cursor.targetId)
    }
    val legacy = data["continuationContents"].searchObject()
    val container = (legacy["itemSectionContinuation"] ?: legacy["sectionListContinuation"] ?:
        legacy["richGridContinuation"]) as? Map<*, *> ?: throw HomeException(HomeFailure.UNSUPPORTED)
    val target = container["targetId"] as? String
    if (target != null && target != cursor.targetId) throw HomeException(HomeFailure.UNSUPPORTED)
    val items = container["contents"] as? List<*> ?: throw HomeException(HomeFailure.UNSUPPORTED)
    return searchBatch(items, cursor.targetId, container)
}

private fun searchBatch(items: List<*>, target: String,
                        container: Map<*, *> = emptyMap<String, Any>()): SearchBatch<YouTubeSearchCursor> {
    // Expand only the main result sections. Do not traverse ad, recommendation, Shorts or playlist shelves.
    val flattened = items.flatMap { item ->
        val node = item.searchObject()
        val section = node["itemSectionRenderer"] as? Map<*, *>
        if (section == null) listOf(node)
        else section["contents"].searchItems().map { it.searchObject() }
    }
    val tracks = flattened.mapNotNull { node ->
        val content = (node.searchPath("richItemRenderer", "content") as? Map<*, *>) ?: node
        youtubeVideoTrack(content)
    }.distinctBy(Track::id)
    val cursor = flattened.asReversed().firstNotNullOfOrNull { node ->
        val renderer = node["continuationItemRenderer"].searchObject()
        val endpoint = (renderer["continuationEndpoint"] ?: renderer.searchPath("button", "buttonRenderer", "command")).searchObject()
        val api = endpoint.searchPath("commandMetadata", "webCommandMetadata", "apiUrl")
        val request = endpoint.searchPath("continuationCommand", "request")
        if ((api != null && api != "/youtubei/v1/search") ||
            (request != null && request != "CONTINUATION_REQUEST_TYPE_SEARCH")) null
        else makeSearchCursor(endpoint.searchPath("continuationCommand", "token"), endpoint["clickTrackingParams"], target)
    } ?: container["continuations"].searchItems().firstNotNullOfOrNull { item ->
        val next = item.searchObject()["nextContinuationData"].searchObject()
        makeSearchCursor(next["continuation"], next["clickTrackingParams"], target)
    }
    return SearchBatch(tracks, cursor)
}

private fun makeSearchCursor(token: Any?, click: Any?, target: String): YouTubeSearchCursor? {
    val value = (token as? String)?.takeIf { it.length in 1..65536 && it.none(Char::isWhitespace) } ?: return null
    val tracking = (click as? String)?.takeIf { it.length in 1..8192 && it.none(Char::isWhitespace) }
    return YouTubeSearchCursor(value, tracking, target)
}
