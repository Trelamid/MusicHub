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

data class AudioStream(
    val delivery: AudioDelivery,
    val sizeBytes: Long?,
    val bitrateKbps: Int,
    val expiresAtEpochSeconds: Long? = null,
    val metadata: Map<String, String> = emptyMap()
) {
    constructor(url: String, sizeBytes: Long?, bitrateKbps: Int,
                headers: Map<String, String> = emptyMap(),
                expiresAtEpochSeconds: Long? = null,
                metadata: Map<String, String> = emptyMap()) :
        this(AudioDelivery.DirectHttp(url, headers), sizeBytes, bitrateKbps, expiresAtEpochSeconds, metadata)

    /** Compatibility for direct-HTTP consumers; generic consumers use delivery. */
    val url: String get() = requireDirectHttp().url
    val headers: Map<String, String> get() = requireDirectHttp().headers

    fun requireDirectHttp(): AudioDelivery.DirectHttp = delivery as? AudioDelivery.DirectHttp
        ?: throw UnsupportedAudioDeliveryException(delivery.kind)

    fun estimatedBytes(durationMs: Long): Long? =
        sizeBytes?.takeIf { it > 0 } ?: estimateBytes(bitrateKbps, durationMs)
}

fun estimateBytes(bitrateKbps: Int, durationMs: Long): Long? {
    if (bitrateKbps <= 0 || durationMs <= 0) return null
    if (durationMs > Long.MAX_VALUE / bitrateKbps) return null
    return durationMs * bitrateKbps / 8
}

fun formatBytes(bytes: Long, total: Boolean = false): String {
    val mb = bytes.coerceAtLeast(0) / (1024.0 * 1024.0)
    return if (total && mb >= 1024) String.format(Locale.forLanguageTag("ru-RU"), "%.1f ГБ", mb / 1024)
    else String.format(Locale.forLanguageTag("ru-RU"), "%.1f МБ", mb)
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
