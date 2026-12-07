package com.musichub.core

import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertFails

class ApkDeltaTest {
    private fun fixture(action: (File, File, File) -> Unit) {
        val dir = Files.createTempDirectory("mh-delta").toFile()
        try {
            val base = File(dir, "base.apk").apply { writeText("abcdefghij") }
            action(base, File(dir, "update.patch"), File(dir, "new.apk"))
        } finally { dir.deleteRecursively() }
    }

    private fun writePatch(patch: File, size: Int, commands: DataOutputStream.() -> Unit) {
        DataOutputStream(GZIPOutputStream(patch.outputStream())).use {
            it.writeBytes("MHDELTA1")
            it.writeInt(size)
            it.commands()
        }
    }

    @Test fun copiesAndInsertsExactBytes() = fixture { base, patch, output ->
        writePatch(patch, 9) {
            writeByte(1); writeInt(2); writeInt(4)
            writeByte(2); writeInt(2); writeBytes("XY")
            writeByte(1); writeInt(7); writeInt(3)
            writeByte(0)
        }
        ApkDelta.apply(base, patch, output, 9)
        assertEquals("cdefXYhij", output.readText())
        assertTrue(UpdateAsset("MusicHub.apk", 9, updateSha256(output)).matches(output))
    }

    @Test fun rejectsOverrunAndOutOfBoundsCopy() = fixture { base, patch, output ->
        writePatch(patch, 4) { writeByte(1); writeInt(8); writeInt(4); writeByte(0) }
        assertFails { ApkDelta.apply(base, patch, output, 4) }
        assertFalse(output.exists())
        writePatch(patch, 2) { writeByte(2); writeInt(3); writeBytes("abc"); writeByte(0) }
        assertFails { ApkDelta.apply(base, patch, output, 2) }
        assertFalse(output.exists())
    }

    @Test fun rejectsTruncatedOrTrailingOutput() = fixture { base, patch, output ->
        writePatch(patch, 2) { writeByte(2); writeInt(2); writeBytes("a") }
        assertFails { ApkDelta.apply(base, patch, output, 2) }
        writePatch(patch, 1) { writeByte(2); writeInt(1); writeBytes("a"); writeByte(0); writeByte(3) }
        assertFails { ApkDelta.apply(base, patch, output, 1) }
        assertFalse(output.exists())
    }

    @Test fun choosesOnlyExactSmallerSource() {
        val hash = "a".repeat(64)
        val patch = UpdatePatch("0.2.16", 1000, hash, UpdateAsset("test.patch", 20, "b".repeat(64)))
        assertEquals(patch, bestUpdatePatch(listOf(patch), "0.2.16", 1000, hash, 1500))
        assertNull(bestUpdatePatch(listOf(patch), "0.2.16", 1000, "c".repeat(64), 1500))
        assertNull(bestUpdatePatch(listOf(patch), "0.2.16", 999, hash, 1500))
        assertNull(bestUpdatePatch(listOf(patch), "0.2.15", 1000, hash, 1500))
        assertNull(bestUpdatePatch(listOf(patch), "0.2.16", 1000, hash, 20))
    }

    @Test fun comparesStableNumericVersions() {
        assertTrue(isNewerUpdate("0.10.0", "0.2.99"))
        assertFalse(isNewerUpdate("0.2.16", "0.2.16"))
        assertFalse(isNewerUpdate("0.2.15", "0.2.16"))
        assertFalse(isNewerUpdate("0.2.17-beta", "0.2.16"))
        assertFalse(isNewerUpdate("99999999999.1.1", "0.2.16"))
    }
}
