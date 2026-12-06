package com.musichub.core

import java.util.Locale

data class Track(
    val id: String,
    val title: String,
    val channel: String,
    val durationMs: Long
) {
    init {
        require(isTrackId(id)) { "Invalid video ID" }
        require(durationMs >= 0)
    }
}

fun isTrackId(id: String): Boolean = id.length == 11 &&
    id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }

data class AudioSource(val url: String, val sizeBytes: Long?, val bitrateKbps: Int) {
    fun estimatedBytes(durationMs: Long): Long? =
        sizeBytes?.takeIf { it > 0 } ?: estimateBytes(bitrateKbps, durationMs)
}

fun estimateBytes(bitrateKbps: Int, durationMs: Long): Long? {
    if (bitrateKbps <= 0 || durationMs <= 0) return null
    if (durationMs > Long.MAX_VALUE / bitrateKbps) return null
    return durationMs * bitrateKbps / 8
}

/** Defaults keep the original Russian output; the app passes its current locale and unit labels. */
fun formatBytes(
    bytes: Long,
    total: Boolean = false,
    locale: Locale = Locale.forLanguageTag("ru-RU"),
    megabytes: String = "МБ",
    gigabytes: String = "ГБ"
): String {
    val mb = bytes.coerceAtLeast(0) / (1024.0 * 1024.0)
    return if (total && mb >= 1024) String.format(locale, "%.1f %s", mb / 1024, gigabytes)
    else String.format(locale, "%.1f %s", mb, megabytes)
}

fun formatTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val hours = seconds / 3600
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

data class PlaybackState(
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0,
    val repeat: Int = 0,
    val shuffle: Boolean = false
) {
    fun normalized(): PlaybackState {
        if (queue.isEmpty()) return PlaybackState(repeat = repeat.coerceIn(0, 2), shuffle = shuffle)
        val safeIndex = index.coerceIn(queue.indices)
        return copy(
            index = safeIndex,
            positionMs = positionMs.coerceIn(0, queue[safeIndex].durationMs),
            repeat = repeat.coerceIn(0, 2)
        )
    }
}
