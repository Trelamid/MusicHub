package com.musichub.core

import java.io.IOException

enum class AudioDeliveryKind { DIRECT_HTTP, SABR }

/** Describes a representation's delivery without coupling metadata to a direct file URL. */
sealed interface AudioDelivery {
    val kind: AudioDeliveryKind

    data class DirectHttp(val url: String, val headers: Map<String, String> = emptyMap()) : AudioDelivery {
        override val kind = AudioDeliveryKind.DIRECT_HTTP
        override fun toString() = "DirectHttp(redacted)"
    }

    /** Immutable metadata from one accepted, ordinary VOD player response. */
    data class Sabr(
        val endpoint: String,
        val formatId: Long,
        val videoId: String,
        val lastModified: Long,
        val xtags: String?,
        val durationMs: Long,
        val encodedConfig: String,
        val clientVersion: String,
        val mimeType: String,
        val audioTrackId: String? = null,
        val drc: Boolean = false
    ) : AudioDelivery {
        override val kind = AudioDeliveryKind.SABR
        override fun toString() = "Sabr(formatId=$formatId)"
    }
}

class UnsupportedAudioDeliveryException(val kind: AudioDeliveryKind) :
    IOException("Unsupported audio delivery: ${kind.name}")
