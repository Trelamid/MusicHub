package com.musichub.extractor

import com.grack.nanojson.JsonParser
import com.musichub.core.HomeException
import com.musichub.core.HomeFailure
import com.musichub.core.Track
import com.musichub.core.youtubeConfigJson
import com.musichub.core.youtubeHomeJson
import com.musichub.core.youtubeHomeTracks

/** Decode metadata only. This adapter has no access to the account session or player. */
fun parseYouTubeHomePage(html: String): List<Track> {
    try {
        val json = youtubeHomeJson(html) ?: throw HomeException(HomeFailure.UNSUPPORTED)
        val data = JsonParser.`object`().from(json)
        val loginMarkers = youtubeConfigJson(html).mapNotNull { config ->
            JsonParser.`object`().from(config)["LOGGED_IN"] as? Boolean
        }
        val loggedIn = when {
            false in loginMarkers -> false
            true in loginMarkers -> true
            else -> null
        }
        return youtubeHomeTracks(data, loggedIn)
    } catch (error: HomeException) {
        throw error
    } catch (_: Exception) {
        throw HomeException(HomeFailure.UNSUPPORTED)
    }
}
