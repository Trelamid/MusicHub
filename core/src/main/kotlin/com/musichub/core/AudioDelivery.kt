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

    /** Descriptor only. A protocol-specific transport is required to read this representation. */
    data class Sabr(val endpoint: String, val formatId: Long) : AudioDelivery {
        override val kind = AudioDeliveryKind.SABR
        override fun toString() = "Sabr(formatId=$formatId)"
    }
}

class UnsupportedAudioDeliveryException(val kind: AudioDeliveryKind) :
    IOException("Unsupported audio delivery: ${kind.name}")
