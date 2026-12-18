package com.musichub.recommendations

import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.SearchBatch
import com.musichub.core.YouTubeSearchCursor
import com.musichub.core.youtubeSearchFirst
import com.musichub.core.youtubeSearchContinuation
import org.json.JSONObject

// YouTube's WEB Videos filter, matching the existing video-only NewPipe search.
internal const val YOUTUBE_VIDEO_SEARCH_FILTER = "EgIQAQ%3D%3D"

internal fun searchBody(session: InnerTubeBootstrap, query: String): JSONObject =
    JSONObject().put("context", JSONObject(session.body).getJSONObject("context"))
        .put("query", query).put("params", YOUTUBE_VIDEO_SEARCH_FILTER)

internal fun searchContinuationBody(session: InnerTubeBootstrap, cursor: YouTubeSearchCursor): JSONObject {
    val context = JSONObject(session.body).getJSONObject("context")
    cursor.clickTrackingParams?.let { context.put("clickTracking", JSONObject().put("clickTrackingParams", it)) }
    return JSONObject().put("context", context).put("continuation", cursor.token)
}

internal fun parseInnerTubeSearch(json: String, cursor: YouTubeSearchCursor? = null): SearchBatch<YouTubeSearchCursor> =
    try {
        val data = JSONObject(json).toMap()
        if (cursor == null) youtubeSearchFirst(data) else youtubeSearchContinuation(data, cursor)
    } catch (error: HomeException) {
        throw error
    } catch (_: Exception) {
        throw HomeException(HomeFailure.UNSUPPORTED)
    }
