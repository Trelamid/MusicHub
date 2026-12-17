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
            diagnostics.setExtendedLogs(true)
            assertTrue(Diagnostics(context).extendedLogs.value)
            diagnostics.logYouTubeResponse("html", 200, "text/html", 7, "fixture")
            assertTrue(dump.readText().contains("fixture"))
            diagnostics.setExtendedLogs(false)
            assertFalse(dump.exists())
            assertFalse(Diagnostics(context).extendedLogs.value)
            diagnostics.logYouTubeResponse("html", 200, "text/html", 7, "fixture")
            assertFalse(dump.exists())
        } finally {
            base.deleteSharedPreferences(name)
            root.deleteRecursively()
        }
        Unit
    }
}
