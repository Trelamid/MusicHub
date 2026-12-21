package com.musichub.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import com.musichub.core.RollingLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class Diagnostics(private val context: Context) {
    private val directory = File(context.filesDir, "diagnostics")
    private val responseDumps = mapOf(
        "html" to File(directory, "youtube-home-html.txt"),
        "json" to File(directory, "youtube-home-json.txt"),
        "continuation" to File(directory, "youtube-home-continuation.txt"),
        "search" to File(directory, "youtube-search.json.txt"),
        "search-continuation" to File(directory, "youtube-search-continuation.json.txt"),
        "other" to File(directory, "youtube-home-other.txt")
    )
    private val lock = Any()
    private val preferences = context.getSharedPreferences("diagnostics", Context.MODE_PRIVATE)
    private val _extendedLogs = MutableStateFlow(preferences.getBoolean("extended_logs", false))
    val extendedLogs = _extendedLogs.asStateFlow()
    private fun journalLimit(extended: Boolean) = (if (extended) 50 else 5) * 1024 * 1024
    private val store = RollingLog(directory, journalLimit(extendedLogs.value))

    init {
        try { store.resize(journalLimit(extendedLogs.value)) } catch (_: IOException) {
            android.util.Log.e("MusicHub", "Cannot resize diagnostics")
        }
        if (!extendedLogs.value) {
            try { clearResponseDumps() } catch (_: IOException) {
                android.util.Log.e("MusicHub", "Cannot clear old response diagnostics")
            }
        }
    }

    suspend fun setExtendedLogs(enabled: Boolean) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!preferences.edit().putBoolean("extended_logs", enabled).commit())
                throw IOException("Cannot save diagnostics settings")
            store.resize(journalLimit(enabled))
            _extendedLogs.value = enabled
            if (!enabled) clearResponseDumps()
            Unit
        }
    }

    private fun clearResponseDumps() {
        (responseDumps.values + File(directory, "youtube-home-last-response.txt")).forEach { file ->
            if (file.exists() && !file.delete()) throw IOException("Cannot clear response diagnostics")
        }
    }

    // Keep only terminal failures in normal mode; transient errors and successful operations are opt-in.
    private val essentialEvents = setOf(
        "playback.failed", "download.failed", "library.reconcile.failed",
        "autosave.failed", "voice.search.failed", "playback.cache.unavailable"
    )

    /** Writes immediately so an export cannot race queued diagnostic writes. */
    fun log(event: String, numbers: Map<String, Long> = emptyMap(),
            labels: Map<String, String> = emptyMap(), error: Throwable? = null) {
        if (!extendedLogs.value && event !in essentialEvents) return
        synchronized(lock) {
            try {
                if (extendedLogs.value) store.append(event, numbers, labels, error)
                else if (event in essentialEvents) store.append(event,
                    numbers.filterKeys { it == "code" || it == "httpStatus" },
                    labels.filterKeys { it == "errorCodeName" || it == "reason" || it == "playability" || it == "videoId" },
                    error = null)
            } catch (failure: Exception) {
                android.util.Log.e("MusicHub", "Cannot write diagnostics: " + failure.javaClass.simpleName)
            }
        }
    }

    /** Stores bounded response material for debugging. Authentication secrets and account identifiers are redacted. */
    fun logYouTubeResponse(stage: String, status: Int, contentType: String?, declaredBytes: Long, body: String) {
        synchronized(lock) {
            if (!extendedLogs.value) return
            try {
                if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
                    throw IOException("Cannot create diagnostic directory")
                val redacted = redactResponse(body)
                val safeBody = redacted.take(6 * 1024 * 1024)
                val header = buildString {
                    append("stage=").append(stage.take(32)).append('\n')
                    append("httpStatus=").append(status).append('\n')
                    append("contentType=").append((contentType ?: "unknown").take(160)).append('\n')
                    append("declaredBytes=").append(declaredBytes).append('\n')
                    append("capturedChars=").append(safeBody.length).append('\n')
                    append("truncated=").append(redacted.length > safeBody.length).append("\n\n")
                }
                val target = responseDumps[stage] ?: responseDumps.getValue("other")
                target.writeText(header + safeBody, Charsets.UTF_8)
            } catch (failure: Exception) {
                android.util.Log.e("MusicHub", "Cannot write YouTube response diagnostics: " + failure.javaClass.simpleName)
            }
        }
    }

    private fun redactResponse(value: String): String {
        val keyValue = Regex("""(?i)("(?:access_token|refresh_token|id_token|identityToken|authorization|cookie|set-cookie|sapisid|login_info|__secure-[0-9]papisid|xsrf_token|csrf_token|sessionToken|DATASYNC_ID|DELEGATED_SESSION_ID|visitorData|VISITOR_DATA|USER_ACCOUNT_NAME|continuation|token|poToken|pot|clickTrackingParams|query|searchQuery|search_query)"\s*:\s*")([^"]*)(")""")
        val cookieValue = Regex("""(?i)(SAPISID|LOGIN_INFO|__Secure-[0-9]PAPISID)=([^;\s"']+)""")
        return keyValue.replace(value) { match ->
            match.groupValues[1] + "[REDACTED]" + match.groupValues[3]
        }.let { text ->
            cookieValue.replace(text) { match -> match.groupValues[1] + "=[REDACTED]" }
        }.replace(Regex("""(?i)([?&]pot=)[^&\s"'<>]+"""), "$1[REDACTED]")
            .replace(Regex("""(?<![A-Z0-9._%+-])[A-Z0-9._%+-]{1,254}+@[A-Z0-9.-]{1,253}\.[A-Z]{2,63}""", RegexOption.IGNORE_CASE), "[EMAIL_REDACTED]")
    }

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
                throw IOException("Cannot create diagnostics directory")
            val output = context.contentResolver.openOutputStream(uri, "wt")
                ?: throw IOException("Cannot open export")
            @Suppress("DEPRECATION")
            val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            val device = (Build.MANUFACTURER + " " + Build.MODEL).replace('\n', ' ').replace('\r', ' ').take(160)
            output.use {
                it.write(("MusicHub " + version + " | Android " + Build.VERSION.SDK_INT + " | " + device + "\n").toByteArray(Charsets.UTF_8))
                it.write(("diagnosticsDirectory=" + directory.absolutePath + "\n").toByteArray(Charsets.UTF_8))
                val snapshot = store.snapshot()
                it.write(("extendedLogs=" + extendedLogs.value + "\n").toByteArray(Charsets.UTF_8))
                it.write(("structuredLogLimitBytes=" + journalLimit(extendedLogs.value) + "\n").toByteArray(Charsets.UTF_8))
                it.write(("structuredLogBytes=" + snapshot.size + "\n\n").toByteArray(Charsets.UTF_8))
                if (snapshot.isNotEmpty()) it.write(snapshot)
                else it.write("[NO STRUCTURED EVENTS RECORDED]\n".toByteArray(Charsets.UTF_8))
                if (extendedLogs.value) responseDumps.forEach { (stage, file) ->
                    val section = if (stage.startsWith("search")) "YOUTUBE " else "YOUTUBE HOME "
                    it.write(("\n--- " + section + stage.uppercase() + " RESPONSE ---\n").toByteArray(Charsets.UTF_8))
                    if (file.isFile) {
                        it.write(("fileBytes=" + file.length() + "\n").toByteArray(Charsets.UTF_8))
                        it.write(file.readBytes())
                    } else {
                        it.write("[FILE NOT CREATED]\n".toByteArray(Charsets.UTF_8))
                    }
                }
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            store.clear()
            clearResponseDumps()
        }
    }
}
