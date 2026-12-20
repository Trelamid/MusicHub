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
        return parsePublicWebAudio(id, html, observe) { format -> resolveWebPlayerUrl(id, format) }
    }

    private companion object {
        const val MAX_HTML_BYTES = 6 * 1024 * 1024
        // Match the Firefox ESR generation used by NewPipeExtractor v0.27.1.
        const val WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:153.0) Gecko/20100101 Firefox/153.0"
    }
}

/** Uses the signed-in WEB client instead of NewPipe's anonymous VISION_OS client. */
internal class AuthenticatedWebAudio(sharedClient: OkHttpClient,
                                     private val observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> }) {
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
        observe("audio.auth.bootstrap", emptyMap(), mapOf("client" to "WEB",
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
        return parseAuthenticatedWebAudio(id, response, observe) { format ->
            resolveWebPlayerUrl(id, format)
        }
    }

    private fun execute(request: Request, stage: String): String = client.newCall(request).execute().use { response ->
        observe("audio.auth.response", mapOf("httpStatus" to response.code.toLong()),
            mapOf("stage" to stage), null)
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
                                 resolveUrl: (JsonObject) -> String?): AudioSource {
    val json = publicPlayerJson(html) ?: throw WebAudioException(WebFallbackStage.NO_RESPONSE)
    val response = JsonParser.`object`().from(json)
    return parseWebPlayerAudio(id, response, publicOnly = true, observe, resolveUrl)
}

internal fun parseAuthenticatedWebAudio(id: String, json: String,
                                        observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit = { _, _, _, _ -> },
                                        resolveUrl: (JsonObject) -> String?): AudioSource =
    parseWebPlayerAudio(id, JsonParser.`object`().from(json), publicOnly = false, observe, resolveUrl)

private fun parseWebPlayerAudio(id: String, response: JsonObject, publicOnly: Boolean,
                                observe: (String, Map<String, Long>, Map<String, String>, Throwable?) -> Unit,
                                resolveUrl: (JsonObject) -> String?): AudioSource {
    val details = response.getObject("videoDetails")
    val playability = response.getObject("playabilityStatus")
    val status = playability.getString("status")
    observe("audio.web.playability", emptyMap(), mapOf("status" to (status?.takeIf {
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
    if (!valid)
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

private fun resolveWebPlayerUrl(id: String, format: JsonObject): String? {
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

private fun JsonObject.isProtected(): Boolean =
    has("drmFamilies") || has("licenseInfos") || has("drmTrackType") || getBoolean("isDrm")

private const val YOUTUBE_ORIGIN = "https://www.youtube.com"
private const val AUTH_WEB_USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val MAX_WEB_RESPONSE_BYTES = 6 * 1024 * 1024
