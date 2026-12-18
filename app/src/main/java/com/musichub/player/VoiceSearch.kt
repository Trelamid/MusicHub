package com.musichub.player

import android.app.SearchManager
import android.content.Intent
import android.provider.MediaStore
import androidx.media3.common.MediaItem

const val ACTION_PLAY_FROM_SEARCH = "android.media.action.MEDIA_PLAY_FROM_SEARCH"

internal fun voiceSearchQuery(intent: Intent): String? {
    if (intent.action != ACTION_PLAY_FROM_SEARCH) return null
    return sequenceOf(
        intent.getStringExtra(SearchManager.QUERY),
        intent.getStringExtra(MediaStore.EXTRA_MEDIA_TITLE),
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
    ).mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.firstOrNull()
}

internal fun voiceSearchMediaItem(query: String): MediaItem = MediaItem.Builder()
    .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(query).build())
    .build()
