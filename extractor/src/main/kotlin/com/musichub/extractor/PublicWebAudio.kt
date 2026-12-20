package com.musichub.extractor

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import com.musichub.core.AudioAccessException
import com.musichub.core.AudioSource
import com.musichub.core.WebAudioException
import com.musichub.core.WebFallbackStage
import com.musichub.core.classifyAudioAccessFailure
import com.musichub.core.isPublicAudioUrl
import com.musichub.core.isPublicWebResponse
import com.musichub.core.isTrackId
import com.musichub.core.publicAudioSource
import com.musichub.core.publicAudioUrlRejection
import com.musichub.core.publicPlayerJson
import com.musichub.core.youtubeConfigJson
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.utils.Parser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/** Reads an anonymous watch page, never using account cookies or restricted responses. */
internal class PublicWebAudio(sharedClient: OkHttpClient,
                              private val observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                              private val captureExtended: () -> Boolean = { false }) {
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
        return parsePublicWebAudio(id, html, observe, captureExtended) { format ->
            resolveWebPlayerUrl(id, format, observe, captureExtended)
        }
    }

    private companion object {
        const val MAX_HTML_BYTES = 6 * 1024 * 1024
        // Match the Firefox ESR generation used by NewPipeExtractor v0.27.1.
        const val WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }
}

/** Uses the signed-in WEB client instead of NewPipe's anonymous VISION_OS client. */
internal class AuthenticatedWebAudio(sharedClient: OkHttpClient,
                                     private val observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                              private val captureExtended: () -> Boolean = { false }) {
    private val client = sharedClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    fun resolve(id: String, cookie: String): AudioSource {
        require(isTrackId(id))
        val htmlRequest = Request.Builder().url("https://www.youtube.com/watch?v=$id")
            .header("User-Agent", AUTH_WEB_USER_AGENT)
            .header("Accept", "text/html")
            .header("Accept-Language", "en-US,en;q=0.8")
            .header("Cookie", cookie)
            .build()
        val html = execute(htmlRequest, "bootstrap")
        val bootstrap = authenticatedBootstrap(html)
        val signatureTimestamp = bootstrap.signatureTimestamp
            ?: runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(id)?.toLong() }.getOrNull()
        if (captureExtended()) observe("audio.auth.bootstrap", emptyMap(), mapOf("client" to "WEB",
            "visitorData" to "1",
            "signatureTimestamp" to if (signatureTimestamp != null) "1" else "0"), null)

        val body = JsonObject().apply {
            put("context", bootstrap.context)
            put("videoId", id)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            signatureTimestamp?.let { timestamp ->
                put("playbackContext", JsonObject().apply {
                    put("contentPlaybackContext", JsonObject().apply {
                        put("signatureTimestamp", timestamp)
                    })
                })
            }
        }
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("www.youtube.com")
            .addPathSegments("youtubei/v1/player").addQueryParameter("prettyPrint", "false")
            .addQueryParameter("key", bootstrap.apiKey).build()
        val request = Request.Builder().url(url)
            .header("User-Agent", AUTH_WEB_USER_AGENT)
            .header("Accept", "application/json")
            .header("Origin", YOUTUBE_ORIGIN)
            .header("Referer", "$YOUTUBE_ORIGIN/watch?v=$id")
            .header("X-Origin", YOUTUBE_ORIGIN)
            .header("Cookie", cookie)
            .header("Authorization", sapisidAuthorization(cookie)
                ?: throw audioFailure("LOGIN_REQUIRED", false))
            .header("X-YouTube-Client-Name", bootstrap.clientName)
            .header("X-YouTube-Client-Version", bootstrap.clientVersion)
            .header("X-Goog-AuthUser", bootstrap.authUser)
            .header("X-Goog-Visitor-Id", bootstrap.visitorData)
            .header("X-Youtube-Bootstrap-Logged-In", "true")
            .apply {
                bootstrap.pageId?.let { header("X-Goog-PageId", it) }
            }
            .post(JsonWriter.string(body).toRequestBody("application/json".toMediaType()))
            .build()
        val response = execute(request, "player")
        return parseAuthenticatedWebAudio(id, response, observe, captureExtended) { format ->
            resolveWebPlayerUrl(id, format, observe, captureExtended)
        }
    }

    private fun execute(request: Request, stage: String): String = client.newCall(request).execute().use { response ->
        if (captureExtended()) observe("audio.auth.response", mapOf("httpStatus" to response.code.toLong()),
            mapOf("stage" to stage, "contentType" to when (response.body?.contentType()?.subtype) {
                "html" -> "html"
                "json" -> "json"
                else -> "other"
            }), null)
        val body = response.body ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
        val text = body.byteStream().readBounded(MAX_WEB_RESPONSE_BYTES)
        if (response.code in 300..399 || response.code == 401 ||
            (stage == "bootstrap" && response.code == 403))
            throw audioFailure("LOGIN_REQUIRED", false)
        if (response.code == 403) throw audioFailure("ERROR", true)
        if (!response.isSuccessful) throw WebAudioException(WebFallbackStage.NO_RESPONSE)
        text
    }
}

private class AuthenticatedBootstrap(
    val context: JsonObject,
    val clientName: String,
    val clientVersion: String,
    val authUser: String,
    val visitorData: String,
    val pageId: String?,
    val apiKey: String,
    val signatureTimestamp: Long?
)

private fun authenticatedBootstrap(html: String): AuthenticatedBootstrap {
    val config = JsonObject()
    for (part in youtubeConfigJson(html)) {
        val value = try { JsonParser.`object`().from(part) } catch (_: Exception) { continue }
        value.forEach { (key, item) -> config[key] = item }
    }
    if (!config.getBoolean("LOGGED_IN")) throw audioFailure("LOGIN_REQUIRED", false)
    val context = config["INNERTUBE_CONTEXT"] as? JsonObject
        ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val client = context["client"] as? JsonObject
        ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val clientVersion = client.string("clientVersion")
        ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    if (client.string("clientName") != "WEB") throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val clientName = config.header("INNERTUBE_CONTEXT_CLIENT_NAME") ?: "1"
    val authUser = config.header("SESSION_INDEX") ?: "0"
    val visitorData = client.string("visitorData") ?: config.header("VISITOR_DATA")
        ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val apiKey = config.header("INNERTUBE_API_KEY")
        ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    return AuthenticatedBootstrap(context, clientName, clientVersion, authUser,
        visitorData, config.header("DELEGATED_SESSION_ID"), apiKey,
        (config["STS"] as? Number)?.toLong()?.takeIf { it > 0 })
}

private fun JsonObject.string(key: String): String? = (this[key] as? String)?.takeIf { it.isNotBlank() }
private fun JsonObject.header(key: String): String? = this[key]?.toString()?.takeIf {
    it.length in 1..2048 && it.all { char -> char.code in 33..126 }
}

private fun ByteArrayOutputStream.utf8() = toString(Charsets.UTF_8.name())
private fun java.io.InputStream.readBounded(limit: Int): String = use { input ->
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (output.size() + count > limit) throw WebAudioException(WebFallbackStage.NO_RESPONSE)
        output.write(buffer, 0, count)
    }
    output.utf8()
}

private fun audioFailure(status: String, bot: Boolean, reason: String? = null): AudioAccessException {
    val type = if (bot || reason.orEmpty().contains("bot", ignoreCase = true))
        "SignInConfirmNotBotException" else "AuthenticatedWebPlayerException"
    return AudioAccessException(classifyAudioAccessFailure(type, "$status: ${reason.orEmpty()}"),
        IOException("Authenticated YouTube player rejected request"))
}

internal fun parsePublicWebAudio(id: String, html: String,
                                 observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                                 captureExtended: () -> Boolean = { false },
                                 resolveUrl: (JsonObject) -> String?): AudioSource {
    val json = publicPlayerJson(html) ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val response = JsonParser.`object`().from(json)
    return parseWebPlayerAudio(id, response, publicOnly = true, observe, captureExtended, resolveUrl)
}

internal fun parseAuthenticatedWebAudio(id: String, json: String,
                                        observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                                        captureExtended: () -> Boolean = { false },
                                        resolveUrl: (JsonObject) -> String?): AudioSource =
    parseWebPlayerAudio(id, JsonParser.`object`().from(json), publicOnly = false, observe, captureExtended, resolveUrl)

private fun parseWebPlayerAudio(id: String, response: JsonObject, publicOnly: Boolean,
                                observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit,
                                captureExtended: () -> Boolean,
                                resolveUrl: (JsonObject) -> String?): AudioSource {
    val details = response.getObject("videoDetails")
    val playability = response.getObject("playabilityStatus")
    val status = playability.getString("status")
    if (captureExtended()) observe("audio.web.playability", emptyMap(), mapOf("status" to (status?.takeIf {
        it in setOf("OK", "UNPLAYABLE", "ERROR", "LOGIN_REQUIRED", "LIVE_STREAM_OFFLINE")
    } ?: "UNKNOWN")), null)
    if (!publicOnly && status != "OK")
        throw audioFailure(status ?: "UNKNOWN", false, playability.getString("reason"))
    val valid = if (publicOnly) isPublicWebResponse(id, details.getString("videoId"), status,
        details.getBoolean("isPrivate"), details.getBoolean("isLiveContent") ||
            details.getBoolean("isLive") || details.getBoolean("isUpcoming"))
    else details.getString("videoId") == id && status == "OK" &&
        !details.getBoolean("isLiveContent") && !details.getBoolean("isLive") &&
        !details.getBoolean("isUpcoming")
    if (!valid) {
        if (captureExtended()) observe("audio.web.response.rejected", emptyMap(), mapOf(
            "reason" to "video_or_playability_validation", "videoMatches" to (details.getString("videoId") == id).toString(),
            "private" to details.getBoolean("isPrivate").toString(), "live" to
                (details.getBoolean("isLiveContent") || details.getBoolean("isLive") || details.getBoolean("isUpcoming")).toString()), null)
        throw WebAudioException(WebFallbackStage.NOT_PUBLIC)
    }

    val streaming = response.getObject("streamingData")
    if (captureExtended()) observe("audio.web.response.structure", mapOf(
        "adaptiveFormats" to streaming.getArray("adaptiveFormats").size.toLong(),
        "formats" to streaming.getArray("formats").size.toLong()), mapOf(
        "mode" to if (publicOnly) "public" else "authenticated",
        "hasStreamingData" to response.has("streamingData").toString(),
        "hasVideoDetails" to response.has("videoDetails").toString(),
        "hasServerAbrStreamingUrl" to streaming.has("serverAbrStreamingUrl").toString(),
        "hasDashManifest" to streaming.has("dashManifestUrl").toString(),
        "hasHlsManifest" to streaming.has("hlsManifestUrl").toString(),
        "protected" to streaming.isProtected().toString()), null)
    if (streaming.isProtected()) throw WebAudioException(WebFallbackStage.NOT_PUBLIC)

    fun bitrate(format: JsonObject) = format.getLong("averageBitrate", format.getLong("bitrate", 0))
    val candidates = streaming.getArray("adaptiveFormats").filterIsInstance<JsonObject>()
        .filter { format ->
            val reason = when {
                !format.getString("mimeType", "").startsWith("audio/") -> "not_audio"
                format.isProtected() -> "protected"
                format.getString("type", "") == "FORMAT_STREAM_TYPE_OTF" -> "otf"
                format.getLong("width", 0) != 0L || format.getLong("height", 0) != 0L ||
                    format.getLong("fps", 0) != 0L -> "video_dimensions"
                bitrate(format) <= 0 -> "invalid_bitrate"
                else -> null
            }
            if (captureExtended()) observe("audio.web.format.structure",
                mapOf("itag" to format.getLong("itag", -1), "bitrateBps" to bitrate(format),
                    "contentLength" to (format.getString("contentLength")?.toLongOrNull()
                        ?: format.getLong("contentLength", -1))),
                mapOf("mime" to safeAudioMime(format),
                    "hasUrl" to (!format.getString("url").isNullOrBlank()).toString(),
                    "hasSignatureCipher" to (!format.getString("signatureCipher").isNullOrBlank()).toString(),
                    "hasCipher" to (!format.getString("cipher").isNullOrBlank()).toString(),
                    "hasContentLength" to format.has("contentLength").toString(),
                    "protected" to format.isProtected().toString(),
                    "candidate" to (reason == null).toString(),
                    "reason" to (reason ?: "accepted")), null)
            reason == null
        }.sortedByDescending(::bitrate)
    if (captureExtended()) observe("audio.web.streams", mapOf("count" to candidates.size.toLong()), emptyMap(), null)
    for (format in candidates) {
        try {
            if (captureExtended()) observe("audio.web.stream",
                mapOf("itag" to format.getLong("itag", -1), "bitrateBps" to bitrate(format)), emptyMap(), null)
            val url = resolveUrl(format)
            if (url == null) {
                if (captureExtended()) observe("audio.web.stream.rejected",
                    mapOf("itag" to format.getLong("itag", -1)), mapOf("reason" to "url_resolution_null"), null)
                continue
            }
            val length = format.getString("contentLength")?.toLongOrNull()
                ?: format.getLong("contentLength", -1)
            val source = publicAudioSource(url, format.getString("mimeType", ""), length, bitrate(format))
            if (source != null) {
                if (captureExtended()) observe("audio.web.stream.accepted",
                    mapOf("itag" to format.getLong("itag", -1), "sizeBytes" to (source.sizeBytes ?: -1L)),
                    mapOf("mime" to safeAudioMime(format)), null)
                return source
            }
            if (captureExtended()) observe("audio.web.stream.rejected",
                mapOf("itag" to format.getLong("itag", -1)),
                mapOf("reason" to "audio_source_validation", "urlValid" to isPublicAudioUrl(url).toString(),
                    "urlRejection" to (publicAudioUrlRejection(url) ?: "none"),
                    "mime" to safeAudioMime(format)), null)
        } catch (error: CancellationException) {
            throw error
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw error
        } catch (error: Exception) {
            if (captureExtended()) observe("audio.web.stream.failed",
                mapOf("itag" to format.getLong("itag", -1), "bitrateBps" to bitrate(format)),
                mapOf("reason" to "resolver_exception", "exceptionType" to error.javaClass.simpleName), null)
        }
    }
    throw WebAudioException(WebFallbackStage.NO_DIRECT_AUDIO)
}

private fun safeAudioMime(format: JsonObject): String =
    format.getString("mimeType", "").substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
        .takeIf { it in setOf("audio/mp4", "audio/webm", "audio/ogg", "audio/mpeg", "audio/aac") } ?: "other"

private fun resolveWebPlayerUrl(id: String, format: JsonObject,
                                observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit,
                                captureExtended: () -> Boolean): String? {
    fun report(reason: String, validation: String? = null) {
        if (captureExtended()) observe("audio.web.url", mapOf("itag" to format.getLong("itag", -1)),
            mapOf("reason" to reason, "validation" to (validation ?: "none")), null)
    }
    fun reject(reason: String, validation: String? = null): String? {
        report(reason, validation)
        return null
    }
    var url = format.getString("url")?.takeIf { it.isNotBlank() }
    if (url == null) {
        val cipher = format.getString("signatureCipher") ?: format.getString("cipher") ?: return reject("no_url_or_cipher")
        val fields = Parser.compatParseMap(cipher)
        val base = fields["url"] ?: return reject("cipher_missing_url")
        publicAudioUrlRejection(base)?.let { return reject("cipher_url_validation", it) }
        val parameter = fields["sp"]?.takeIf { it == "sig" || it == "signature" }
            ?: return reject("cipher_parameter_validation")
        val signature = fields["s"]?.takeIf { it.isNotBlank() } ?: return reject("cipher_missing_signature")
        report("cipher_resolution_started")
        val decoded = YoutubeJavaScriptPlayerManager.deobfuscateSignature(id, signature)
        url = base.toHttpUrlOrNull()?.newBuilder()?.setQueryParameter(parameter, decoded)?.build()?.toString()
    } else {
        report("direct_url_present")
    }
    if (url == null) return reject("resolved_url_null")
    publicAudioUrlRejection(url)?.let { return reject("resolved_url_validation", it) }
    report("url_processing_started")
    val resolved = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(id, url)
    if (resolved == null) return reject("url_processing_null")
    report("url_processing_completed")
    return resolved
}

private fun JsonObject.isProtected(): Boolean =
    has("drmFamilies") || has("licenseInfos") || has("drmTrackType") || getBoolean("isDrm")

private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
private const val AUTH_WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val MAX_WEB_RESPONSE_BYTES = 6 * 1024 * 1024
