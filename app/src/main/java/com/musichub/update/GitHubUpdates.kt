package com.musichub.update

import com.musichub.core.MAX_UPDATE_BYTES
import com.musichub.core.UpdateAsset
import com.musichub.core.UpdatePatch
import com.musichub.core.isNewerUpdate
import com.musichub.core.isUpdateSha256
import com.musichub.core.updateVersion
import com.musichub.network.consume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val UPDATE_REPO = "Trelamid/MusicHub"
private const val API = "https://api.github.com/repos/$UPDATE_REPO/releases/latest"
private const val RELEASE_LIMIT = 512 * 1024
private const val METADATA_LIMIT = 256 * 1024
private const val APK_NAME = "MusicHub.apk"
private const val META_NAME = "update.json"

internal data class ReleaseCatalog(
    val version: String,
    val versionCode: Long?,
    val signerSha256: String?,
    val apk: UpdateAsset,
    val patches: List<UpdatePatch>,
    val notes: String
)

internal data class ReleaseDocuments(val release: String, val metadata: String?)

private data class RemoteAsset(val name: String, val size: Long, val sha: String?)

private fun releaseVersion(json: JSONObject): String {
    require(!json.optBoolean("draft") && !json.optBoolean("prerelease"))
    val tag = json.getString("tag_name")
    require(tag.startsWith("v"))
    return tag.substring(1).also { require(updateVersion(it) != null) }
}

private fun assets(json: JSONObject): Map<String, RemoteAsset> {
    val array = json.getJSONArray("assets")
    require(array.length() <= 100)
    val result = mutableMapOf<String, RemoteAsset>()
    for (index in 0 until array.length()) {
        val entry = array.getJSONObject(index)
        val name = entry.getString("name")
        val size = entry.getLong("size")
        if (entry.optString("state", "uploaded") != "uploaded" || size !in 1..MAX_UPDATE_BYTES) continue
        if (!Regex("[A-Za-z0-9._-]{1,100}").matches(name) || name in setOf(".", "..")) continue
        val digest = entry.optString("digest", "").removePrefix("sha256:")
        require(name !in result)
        result[name] = RemoteAsset(name, size, digest.takeIf(::isUpdateSha256))
    }
    return result
}

private fun asset(metadata: JSONObject, remote: Map<String, RemoteAsset>): UpdateAsset {
    val expected = UpdateAsset(metadata.getString("name"), metadata.getLong("size"), metadata.getString("sha256"))
    val actual = requireNotNull(remote[expected.name])
    require(actual.size == expected.size && (actual.sha == null || actual.sha == expected.sha256))
    return expected
}

/** Only stable releases, exact tag/version and asset identities. A broken optional patch never blocks full APK. */
internal fun parseRelease(documents: ReleaseDocuments, installedVersion: String, installedCode: Long): ReleaseCatalog? {
    require(documents.release.length <= RELEASE_LIMIT)
    val release = JSONObject(documents.release)
    val version = releaseVersion(release)
    if (!isNewerUpdate(version, installedVersion)) return null
    val remote = assets(release)
    val full = requireNotNull(remote[APK_NAME])
    val notes = release.optString("body", "").take(20_000)
    val metadata = documents.metadata?.let { raw ->
        runCatching {
            val metaAsset = requireNotNull(remote[META_NAME])
            val bytes = raw.toByteArray(Charsets.UTF_8)
            require(bytes.size == metaAsset.size.toInt() && bytes.size <= METADATA_LIMIT)
            require(metaAsset.sha == null || sha256(bytes) == metaAsset.sha)
            val json = JSONObject(raw)
            require(json.getInt("schema") == 1 && json.getString("version") == version &&
                json.getString("package") == "com.musichub")
            val code = json.getLong("versionCode")
            require(code in 1..Int.MAX_VALUE.toLong())
            val cert = json.getString("signerSha256")
            require(isUpdateSha256(cert))
            val apk = asset(json.getJSONObject("apk"), remote)
            require(apk.name == APK_NAME)
            val patches = mutableListOf<UpdatePatch>()
            val list = json.optJSONArray("patches")
            if (list != null && list.length() <= 3) {
                for (index in 0 until list.length()) {
                    runCatching {
                        val item = list.getJSONObject(index)
                        val from = item.getString("fromVersion")
                        require(item.getString("format") == "mhdelta1" && isNewerUpdate(version, from))
                        val file = asset(item, remote)
                        require(file.name == "$from-to-$version.patch" && file.size < apk.size)
                        UpdatePatch(from, item.getLong("fromSize"), item.getString("fromSha256"), file)
                    }.getOrNull()?.let(patches::add)
                }
            }
            ReleaseCatalog(version, code, cert, apk, patches, notes)
        }.getOrNull()
    }
    if (metadata != null) return metadata.takeIf { requireNotNull(it.versionCode) > installedCode }
    // Releases published without the manifest can still be installed using GitHub's asset digest.
    val digest = requireNotNull(full.sha) { "Missing full APK SHA-256" }
    return ReleaseCatalog(version, null, null, UpdateAsset(APK_NAME, full.size, digest), emptyList(), notes)
}

private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

internal class GitHubUpdates {
    private val hosts = setOf("api.github.com", "github.com", "release-assets.githubusercontent.com",
        "objects.githubusercontent.com", "github-releases.githubusercontent.com")
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url
            if (!url.isHttps || url.host !in hosts) throw IOException("Unexpected update host")
            chain.proceed(chain.request())
        }.build()

    private fun url(version: String, name: String): String {
        require(updateVersion(version) != null && Regex("[A-Za-z0-9._-]{1,100}").matches(name) &&
            name !in setOf(".", ".."))
        return "https://github.com/$UPDATE_REPO/releases/download/v$version/$name"
    }

    private fun request(url: String, api: Boolean = false): Request = Request.Builder().url(url)
        .header("User-Agent", "MusicHub-updater")
        .header("Accept", if (api) "application/vnd.github+json" else "application/octet-stream")
        .build()

    private suspend fun text(url: String, limit: Int, api: Boolean = false): ByteArray =
        client.newCall(request(url, api)).consume { response ->
            if (!response.isSuccessful) throw IOException("GitHub HTTP " + response.code)
            val body = requireNotNull(response.body)
            require(body.contentLength() <= limit.toLong())
            val result = ByteArrayOutputStream()
            body.byteStream().use { source ->
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = source.read(buffer)
                    if (count < 0) break
                    require(result.size() + count <= limit)
                    result.write(buffer, 0, count)
                }
            }
            result.toByteArray()
        }

    suspend fun latest(installedVersion: String): ReleaseDocuments {
        val raw = text(API, RELEASE_LIMIT, api = true).toString(Charsets.UTF_8)
        val release = JSONObject(raw)
        val version = releaseVersion(release)
        if (!isNewerUpdate(version, installedVersion)) return ReleaseDocuments(raw, null)
        val meta = assets(release)[META_NAME]?.takeIf { it.size <= METADATA_LIMIT }?.let { info ->
            try {
                val bytes = text(url(version, META_NAME), METADATA_LIMIT)
                require(bytes.size.toLong() == info.size && (info.sha == null || sha256(bytes) == info.sha))
                bytes.toString(Charsets.UTF_8)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) { null }
        }
        return ReleaseDocuments(raw, meta)
    }

    suspend fun download(version: String, asset: UpdateAsset, destination: File, progress: (Long) -> Unit) {
        try {
            client.newCall(request(url(version, asset.name))).consume { response ->
                if (!response.isSuccessful) throw IOException("GitHub HTTP " + response.code)
                val body = requireNotNull(response.body)
                require(body.contentLength() == -1L || body.contentLength() == asset.size)
                body.byteStream().use { source ->
                    destination.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var reported = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= asset.size)
                            output.write(buffer, 0, count)
                            if (total - reported >= 128 * 1024 || total == asset.size) {
                                progress(total)
                                reported = total
                            }
                        }
                        require(total == asset.size)
                    }
                }
            }
            require(asset.matches(destination)) { "Update SHA-256 mismatch" }
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }
}
