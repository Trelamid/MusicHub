package com.musichub.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReleaseCatalogTest {
    private val apkHash = "a".repeat(64)
    private val patchHash = "b".repeat(64)
    private val baseHash = "c".repeat(64)
    private val certHash = "d".repeat(64)

    private fun asset(name: String, size: Long, hash: String) = JSONObject()
        .put("name", name).put("size", size).put("sha256", hash)

    private fun remote(name: String, size: Long, hash: String? = null) = JSONObject()
        .put("name", name).put("size", size).put("state", "uploaded").apply {
            if (hash != null) put("digest", "sha256:" + hash)
        }

    private fun documents(version: String = "0.2.17", code: Int = 22, patchSize: Long = 100,
                          includeMeta: Boolean = true, patchDigest: String = patchHash): ReleaseDocuments {
        val patchName = "0.2.16-to-$version.patch"
        val metadata = JSONObject().put("schema", 1).put("version", version).put("versionCode", code)
            .put("package", "com.musichub").put("signerSha256", certHash)
            .put("apk", asset("MusicHub.apk", 1000, apkHash))
            .put("patches", JSONArray().put(asset(patchName, patchSize, patchHash)
                .put("format", "mhdelta1").put("fromVersion", "0.2.16").put("fromSize", 900)
                .put("fromSha256", baseHash))).toString()
        val assets = JSONArray().put(remote("MusicHub.apk", 1000, apkHash))
            .put(remote(patchName, patchSize, patchDigest))
        if (includeMeta) assets.put(remote("update.json", metadata.toByteArray(Charsets.UTF_8).size.toLong()))
        val release = JSONObject().put("tag_name", "v$version").put("draft", false).put("prerelease", false)
            .put("assets", assets).put("body", "Changes").toString()
        return ReleaseDocuments(release, metadata.takeIf { includeMeta })
    }

    @Test fun acceptsMatchingManifestAndPatch() {
        val result = requireNotNull(parseRelease(documents(), "0.2.16", 21))
        assertEquals(22L, result.versionCode)
        assertEquals(apkHash, result.apk.sha256)
        assertEquals(certHash, result.signerSha256)
        assertEquals(1, result.patches.size)
        assertEquals(baseHash, result.patches.single().fromSha256)
    }

    @Test fun absentManifestSupportsDigestVerifiedFullApk() {
        val result = requireNotNull(parseRelease(documents(includeMeta = false), "0.2.16", 21))
        assertNull(result.versionCode)
        assertTrue(result.patches.isEmpty())
        assertEquals(apkHash, result.apk.sha256)
    }

    @Test fun rejectsDowngradesAndEqualVersionCodes() {
        assertNull(parseRelease(documents(version = "0.2.16"), "0.2.16", 21))
        assertNull(parseRelease(documents(code = 21), "0.2.16", 21))
    }

    @Test fun largerOrMismatchingPatchNeverBlocksFullApk() {
        assertTrue(requireNotNull(parseRelease(documents(patchSize = 1000), "0.2.16", 21)).patches.isEmpty())
        assertTrue(requireNotNull(parseRelease(documents(patchDigest = "e".repeat(64)),
            "0.2.16", 21)).patches.isEmpty())
    }

    @Test fun invalidManifestFallsBackToGitHubDigest() {
        val raw = documents()
        val invalid = raw.copy(metadata = raw.metadata!!.replace("com.musichub", "com.invalid."))
        val result = requireNotNull(parseRelease(invalid, "0.2.16", 21))
        assertNull(result.signerSha256)
        assertEquals(apkHash, result.apk.sha256)
        assertTrue(result.patches.isEmpty())
    }
}
