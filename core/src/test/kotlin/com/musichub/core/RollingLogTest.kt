package com.musichub.core

import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RollingLogTest {
    @Test fun rotatesAndClears() = inDirectory { directory ->
        val log = RollingLog(directory, 1024)
        repeat(100) { log.append("download.progress", mapOf("seq" to it.toLong())) }
        val text = log.snapshot().toString(Charsets.UTF_8)
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 1024)
        assertTrue(text.contains("seq=99"))
        assertFalse(text.contains("seq=0\n"))
        log.clear()
        assertEquals(0, log.snapshot().size)
    }

    @Test fun resizingPreservesRecentEntriesAndEnforcesSmallerLimit() = inDirectory { directory ->
        val log = RollingLog(directory, 1024)
        log.resize(8192)
        repeat(100) { log.append("event", mapOf("seq" to it.toLong())) }
        assertTrue(log.snapshot().size > 1024)
        log.resize(1024)
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 1024)
        assertTrue(log.snapshot().toString(Charsets.UTF_8).contains("seq=99"))
        log.append("event", mapOf("seq" to 100L))
        assertTrue(log.snapshot().toString(Charsets.UTF_8).contains("seq=100"))
        assertTrue(directory.listFiles()!!.sumOf { it.length() } <= 1024)
    }

    @Test fun neverStoresExceptionMessages() = inDirectory { directory ->
        val log = RollingLog(directory)
        val error = IllegalStateException("https://example.test/?token=PRIVATE_TOKEN", java.io.IOException("Cookie: SECRET"))
        log.append("download.failed", mapOf("status" to 403), error = error)
        val text = log.snapshot().toString(Charsets.UTF_8)
        assertTrue(text.contains("status=403"))
        assertTrue(text.contains("IllegalStateException"))
        assertTrue(text.contains("IOException"))
        assertTrue(text.contains("at com.musichub"))
        assertFalse(text.contains("PRIVATE_TOKEN"))
        assertFalse(text.contains("SECRET"))
        assertFalse(text.contains("https://"))
    }

    @Test fun serializesConcurrentWriters() = inDirectory { directory ->
        val log = RollingLog(directory, 64 * 1024)
        val writers = List(4) { worker -> thread {
            repeat(50) { log.append("event", mapOf("worker" to worker.toLong(), "seq" to it.toLong())) }
        } }
        writers.forEach { it.join() }
        assertEquals(200, log.snapshot().toString(Charsets.UTF_8).lineSequence().count { it.isNotBlank() })
    }

    private fun inDirectory(block: (java.io.File) -> Unit) {
        val directory = Files.createTempDirectory("musichub-log").toFile()
        try { block(directory) } finally { directory.deleteRecursively() }
    }
}
