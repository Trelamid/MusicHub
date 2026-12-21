package com.musichub.core

import java.io.IOException

enum class AudioDeliveryKind { DIRECT_HTTP, SABR }

/** Optional non-secret client attributes from the accepted WEB bootstrap. */
data class SabrWebContext(
    val language: String? = null,
    val region: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val acceptLanguage: String? = null,
    val utcOffsetMinutes: Long? = null,
    val timeZone: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val acceptRegion: String? = null,
    val screenWidthPoints: Long? = null,
    val screenHeightPoints: Long? = null,
    val screenWidthInches: Float? = null,
    val screenHeightInches: Float? = null,
    val screenPixelDensity: Long? = null,
    val clientFormFactor: Long? = null,
    val windowWidthPoints: Long? = null,
    val windowHeightPoints: Long? = null,
    val screenDensityFloat: Float? = null
)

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
        val drc: Boolean = false,
        val webContext: SabrWebContext = SabrWebContext()
    ) : AudioDelivery {
        override val kind = AudioDeliveryKind.SABR
        override fun toString() = "Sabr(formatId=$formatId)"
    }
}

class UnsupportedAudioDeliveryException(val kind: AudioDeliveryKind) :
    IOException("Unsupported audio delivery: ${kind.name}")
