package com.musichub.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LibraryBackupTest {
    private val audio = byteArrayOf(1, 2, 3, 4)
    private val cover = byteArrayOf(5, 6, 7)
    private val record = BackupTrack(Track("aBcdE_f-123", "Музыка", "Канал", 42000), 123456L,
        audio.size.toLong(), cover.size)

    private fun archive(): ByteArray {
        val output = ByteArrayOutputStream()
        LibraryBackupWriter(output, 1).use {
            it.write(record, audio.inputStream(), cover.inputStream())
            it.finish()
        }
        return output.toByteArray()
    }

    @Test fun roundTrip() {
        LibraryBackupReader(archive().inputStream()).use {
            assertEquals(1, it.count)
            assertEquals(record, it.next())
            val restoredAudio = ByteArrayOutputStream()
            val restoredCover = ByteArrayOutputStream()
            it.readPayload(record, restoredAudio, restoredCover)
            assertContentEquals(audio, restoredAudio.toByteArray())
            assertContentEquals(cover, restoredCover.toByteArray())
            assertNull(it.next())
        }
    }

    @Test fun duplicateCanBeSkippedWithoutAllocatingPayload() {
        LibraryBackupReader(archive().inputStream()).use {
            val next = it.next()!!
            it.readPayload(next, null, null)
            assertNull(it.next())
        }
    }

    @Test fun emptyLibrary() {
        val output = ByteArrayOutputStream()
        LibraryBackupWriter(output, 0).use { it.finish() }
        LibraryBackupReader(output.toByteArray().inputStream()).use {
            assertEquals(0, it.count)
            assertNull(it.next())
        }
    }

    @Test fun rejectsWrongHeaderAndTraversal() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use {
            it.putNextEntry(ZipEntry("../audio"))
            it.write(audio)
            it.closeEntry()
        }
        assertFailsWith<IOException> { LibraryBackupReader(output.toByteArray().inputStream()) }
    }

    @Test fun rejectsUnexpectedAudioLength() {
        val output = ByteArrayOutputStream()
        assertFailsWith<IOException> {
            LibraryBackupWriter(output, 1).use {
                it.write(record, ByteArrayInputStream(byteArrayOf(1)), cover.inputStream())
            }
        }
        assertFailsWith<IOException> {
            LibraryBackupWriter(ByteArrayOutputStream(), 1).use {
                it.write(record, (audio + 9.toByte()).inputStream(), cover.inputStream())
            }
        }
    }

    @Test fun rejectsOversizedMetadata() {
        assertFailsWith<IllegalArgumentException> { record.copy(coverBytes = BACKUP_MAX_COVER + 1) }
        assertFailsWith<IllegalArgumentException> { record.copy(audioBytes = Long.MAX_VALUE) }
    }
}
