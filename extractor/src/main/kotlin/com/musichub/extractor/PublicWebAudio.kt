package com.musichub.extractor

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.musichub.core.AudioSource
import com.musichub.core.WebAudioException
import com.musichub.core.WebFallbackStage
import com.musichub.core.isPublicAudioUrl
import com.musichub.core.isPublicWebResponse
import com.musichub.core.isTrackId
import com.musichub.core.publicAudioSource
import com.musichub.core.publicPlayerJson
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.utils.Parser
import java.io.ByteArrayOutputStream
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/** Reads an anonymous watch page, never using account cookies or restricted responses. */
internal class PublicWebAudio(sharedClient: OkHttpClient,
                              private val observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> }) {
    private val client = sharedClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    fun resolve(id: String): AudioSource {
        require(isTrackId(id))
        val request = Request.Builder().url("https://www.youtube.com/watch?v=" + id)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "text/html")
            .header("Accept-Language", "en-US,en;q=0.8")
            // NewPipe's anonymous reject-nonessential-cookies value, not account credentials.
            .header("Cookie", "SOCS=CAE=")
            .build()
        val html = client.newCall(request).execute().use { response ->
            val body = response.body
            if (response.code != 200 || body == null || body.contentLength() > MAX_HTML_BYTES ||
                body.contentType()?.subtype != "html") throw WebAudioException(WebFallbackStage.NO_RESPONSE)
            val output = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_HTML_BYTES) throw WebAudioException(WebFallbackStage.NO_RESPONSE)
                    output.write(buffer, 0, count)
                }
            }
            output.toString(Charsets.UTF_8.name())
        }
        return parsePublicWebAudio(id, html, observe) { format -> resolveUrl(id, format) }
    }

    private fun resolveUrl(id: String, format: JsonObject): String? {
        var url = format.getString("url")?.takeIf { it.isNotBlank() }
        if (url == null) {
            val cipher = format.getString("signatureCipher") ?: format.getString("cipher") ?: return null
            val fields = Parser.compatParseMap(cipher)
            val base = fields["url"]?.takeIf(::isPublicAudioUrl) ?: return null
            val parameter = fields["sp"]?.takeIf { it == "sig" || it == "signature" } ?: return null
            val signature = fields["s"]?.takeIf { it.isNotBlank() } ?: return null
            val decoded = YoutubeJavaScriptPlayerManager.deobfuscateSignature(id, signature)
            url = base.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter(parameter, decoded)?.build()?.toString()
        }
        if (url == null || !isPublicAudioUrl(url)) return null
        return YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(id, url)
    }

    private companion object {
        const val MAX_HTML_BYTES = 6 * 1024 * 1024
        // Match the Firefox ESR generation used by NewPipeExtractor v0.27.1.
        const val WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }
}

internal fun parsePublicWebAudio(id: String, html: String,
                                 observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                                 resolveUrl: (JsonObject) -> String?): AudioSource {
    val json = publicPlayerJson(html) ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val response = JsonParser.`object`().from(json)
    val details = response.getObject("videoDetails")
    val status = response.getObject("playabilityStatus").getString("status")
    observe("audio.web.playability", emptyMap(), mapOf("status" to (status?.takeIf {
        it in setOf("OK", "UNPLAYABLE", "ERROR", "LOGIN_REQUIRED", "LIVE_STREAM_OFFLINE")
    } ?: "UNKNOWN")), null)
    if (!isPublicWebResponse(id, details.getString("videoId"), status,
            details.getBoolean("isPrivate"), details.getBoolean("isLiveContent") ||
                details.getBoolean("isLive") || details.getBoolean("isUpcoming")))
        throw WebAudioException(WebFallbackStage.NOT_PUBLIC)

    val streaming = response.getObject("streamingData")
    if (streaming.isProtected()) throw WebAudioException(WebFallbackStage.NOT_PUBLIC)

    fun bitrate(format: JsonObject) = format.getLong("averageBitrate", format.getLong("bitrate", 0))
    val candidates = streaming.getArray("adaptiveFormats").filterIsInstance<JsonObject>()
        .filter { format ->
            format.getString("mimeType", "").startsWith("audio/") &&
                !format.isProtected() && format.getString("type", "") != "FORMAT_STREAM_TYPE_OTF" &&
                format.getLong("width", 0) == 0L && format.getLong("height", 0) == 0L &&
                format.getLong("fps", 0) == 0L && bitrate(format) > 0
        }.sortedByDescending(::bitrate)
    observe("audio.web.streams", mapOf("count" to candidates.size.toLong()), emptyMap(), null)
    for (format in candidates) {
        val numbers = mapOf("itag" to format.getLong("itag", -1), "bitrateBps" to bitrate(format))
        observe("audio.web.stream", numbers, emptyMap(), null)
        try {
            val url = resolveUrl(format) ?: continue
            val length = format.getString("contentLength")?.toLongOrNull()
                ?: format.getLong("contentLength", -1)
            publicAudioSource(url, format.getString("mimeType", ""), length, bitrate(format))?.let { return it }
        } catch (error: CancellationException) {
            throw error
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            observe("audio.web.stream.failed", numbers, emptyMap(), error)
            // A malformed or unsupported audio format does not invalidate other formats.
        }
    }
    throw WebAudioException(WebFallbackStage.NO_DIRECT_AUDIO)
}

private fun JsonObject.isProtected(): Boolean =
    has("drmFamilies") || has("licenseInfos") || has("drmTrackType") || getBoolean("isDrm")
