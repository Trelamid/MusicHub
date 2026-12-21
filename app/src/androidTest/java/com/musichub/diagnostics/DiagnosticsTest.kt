package com.musichub.diagnostics

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DiagnosticsTest {
    @Test fun extendedLogsAreOptInAndRemovedWhenDisabled() = runBlocking {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val name = "diagnostics-test-" + UUID.randomUUID()
        val root = File(base.cacheDir, name).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = root
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                base.getSharedPreferences(root.name, mode)
        }
        val directory = File(root, "diagnostics").apply { mkdirs() }
        val dump = File(directory, "youtube-home-html.txt")
        try {
            dump.writeText("old log")
            val diagnostics = Diagnostics(context)
            assertFalse(diagnostics.extendedLogs.value)
            assertFalse(dump.exists())
            diagnostics.logYouTubeResponse("html", 200, "text/html", 7, "fixture")
            assertFalse(dump.exists())
            val journal = File(directory, "current.txt")
            diagnostics.log("playback.started", labels = mapOf("videoId" to "abcdefghijk"))
            diagnostics.log("http.response", mapOf("status" to 200L))
            assertFalse(journal.exists())
            diagnostics.log("playback.failed", mapOf("code" to 2000L, "positionMs" to 42L),
                mapOf("videoId" to "abcdefghijk", "attemptId" to "hidden"), IOException("secret"))
            val minimal = journal.readText()
            assertTrue(minimal.contains("playback.failed"))
            assertTrue(minimal.contains("code=2000"))
            assertFalse(minimal.contains("positionMs"))
            assertFalse(minimal.contains("attemptId"))
            assertFalse(minimal.contains("IOException"))
            diagnostics.setExtendedLogs(true)
            diagnostics.log("playback.started", labels = mapOf("attemptId" to "visible"))
            assertTrue(journal.readText().contains("attemptId=visible"))
            assertTrue(Diagnostics(context).extendedLogs.value)
            diagnostics.logYouTubeResponse("html", 200, "text/html", 7, "fixture")
            assertTrue(dump.readText().contains("fixture"))
            diagnostics.logYouTubeResponse("html", 200, "application/json", 100,
                """{"poToken":"secret-proof","cookie":"secret-cookie","sapisid":"secret-sid","authorization":"secret-auth","url":"https://example.test/?pot=secret-url"}""")
            val redacted = dump.readText()
            assertFalse(redacted.contains("secret-"))
            // Simulate a large journal without thousands of synchronous writes.
            journal.appendText(("x".repeat(1023) + "\n").repeat(6 * 1024))
            diagnostics.log("playback.started", labels = mapOf("attemptId" to "latest"))
            assertTrue(journal.length() > 5L * 1024 * 1024)
            diagnostics.setExtendedLogs(false)
            assertTrue(journal.length() <= 5L * 1024 * 1024 / 2)
            assertTrue(journal.readText().contains("attemptId=latest"))
            assertFalse(dump.exists())
            assertFalse(Diagnostics(context).extendedLogs.value)
            val before = journal.readText()
            diagnostics.log("playback.started")
            assertEquals(before, journal.readText())
            diagnostics.logYouTubeResponse("html", 200, "text/html", 7, "fixture")
            assertFalse(dump.exists())
        } finally {
            base.deleteSharedPreferences(name)
            root.deleteRecursively()
        }
        Unit
    }
}
