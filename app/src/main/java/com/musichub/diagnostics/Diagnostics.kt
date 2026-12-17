package com.musichub.diagnostics

import android.content.Context
import android.net.Uri
import android.os.Build
import com.musichub.core.RollingLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class Diagnostics(private val context: Context) {
    private val directory = File(context.filesDir, "diagnostics")
    private val store = RollingLog(directory)
    private val responseDumps = mapOf("html" to File(directory, "youtube-home-html.txt"), "json" to File(directory, "youtube-home-json.txt"))
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    fun log(event: String, numbers: Map<String, Long> = emptyMap(),
            labels: Map<String, String> = emptyMap(), error: Throwable? = null) {
        scope.launch {
            try {
                store.append(event, numbers, labels, error)
            } catch (_: IOException) {
                android.util.Log.w("MusicHub", "Cannot write diagnostics")
            } catch (_: SecurityException) {
                android.util.Log.w("MusicHub", "Cannot access diagnostics")
            }
        }
    }

    /** Stores bounded response material for debugging. Authentication secrets and account identifiers are redacted. */
    fun logYouTubeResponse(stage: String, status: Int, contentType: String?, declaredBytes: Long, body: String) {
        scope.launch {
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
                val target = responseDumps[stage] ?: File(directory, "youtube-home-other.txt")
                target.writeText(header + safeBody, Charsets.UTF_8)
            } catch (_: IOException) {
                android.util.Log.w("MusicHub", "Cannot write YouTube response diagnostics")
            } catch (_: SecurityException) {
                android.util.Log.w("MusicHub", "Cannot access YouTube response diagnostics")
            }
        }
    }

    private fun redactResponse(value: String): String {
        val keyValue = Regex("""(?i)("?(?:access_token|refresh_token|id_token|identityToken|authorization|cookie|set-cookie|sapisid|login_info|__secure-[0-9]papisid|xsrf_token|csrf_token|sessionToken|DATASYNC_ID|DELEGATED_SESSION_ID|visitorData|VISITOR_DATA)"?\s*[:=]\s*")([^"]*)(")""")
        val cookieValue = Regex("""(?i)(SAPISID|LOGIN_INFO|__Secure-[0-9]PAPISID)=([^;\s"']+)""")
        return keyValue.replace(value) { match ->
            match.groupValues[1] + "[REDACTED]" + match.groupValues[3]
        }.let { text ->
            cookieValue.replace(text) { match -> match.groupValues[1] + "=[REDACTED]" }
        }.replace(Regex("""[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}""", RegexOption.IGNORE_CASE), "[EMAIL_REDACTED]")
    }

    suspend fun export(uri: Uri) = withContext(dispatcher) {
        val snapshot = store.snapshot()
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open export")
        @Suppress("DEPRECATION")
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        val device = (Build.MANUFACTURER + " " + Build.MODEL).replace('\n', ' ').replace('\r', ' ').take(160)
        val header = "MusicHub " + version + " | Android " + Build.VERSION.SDK_INT + " | " + device + "\n\n"
        output.use {
            it.write(header.toByteArray(Charsets.UTF_8))
            it.write(snapshot)
            (responseDumps + ("other" to File(directory, "youtube-home-other.txt"))).forEach { (stage, file) ->
                if (file.isFile) {
                    it.write("\n--- YOUTUBE HOME ${stage.uppercase()} RESPONSE (REDACTED) ---\n".toByteArray(Charsets.UTF_8))
                    it.write(file.readBytes())
                }
            }
        }
    }

    suspend fun clear() = withContext(dispatcher) {
        store.clear()
        (responseDumps.values + File(directory, "youtube-home-other.txt") + File(directory, "youtube-home-last-response.txt")).forEach { file ->
            if (file.exists() && !file.delete()) throw IOException("Cannot clear response diagnostics")
        }
    }
}
