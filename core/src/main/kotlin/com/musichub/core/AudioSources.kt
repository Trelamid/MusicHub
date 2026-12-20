package com.musichub.core

import java.net.URI
import java.net.URISyntaxException

fun directAudioSource(url: String, contentLength: Long?, bitrateKbps: Int): AudioStream? {
    val uri = try {
        URI(url)
    } catch (_: URISyntaxException) {
        return null
    }
    if (uri.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) return null
    val size = contentLength?.takeIf { it > 0 }
        ?: uri.rawQuery?.split('&')?.asSequence()
            ?.filter { it.startsWith("clen=") }
            ?.mapNotNull { it.substringAfter('=').toLongOrNull()?.takeIf { bytes -> bytes > 0 } }
            ?.firstOrNull()
    return AudioStream(url, size, bitrateKbps)
}
