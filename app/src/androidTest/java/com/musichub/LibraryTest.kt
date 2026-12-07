package com.musichub

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.musichub.core.Track
import com.musichub.data.Library
import com.musichub.data.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LibraryTest {
    @Test fun publishDeleteAndReconcile() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<MusicHubApp>()
        val directory = File(app.cacheDir, "library-test-" + UUID.randomUUID())
        val database = Room.inMemoryDatabaseBuilder(app, MusicDatabase::class.java).build()
        val library = Library(directory, database.saved())
        val first = Track("testtrack01", "First", "Test", 1_000)
        val second = Track("testtrack02", "Second", "Test", 2_000)
        try {
            val bytes = ByteArray(4096) { it.toByte() }
            val part = library.temporaryFile(first.id).apply { writeBytes(bytes) }
            library.publish(first, part)
            assertFalse(part.exists())
            assertEquals(4096L, library.tracks.first().single().sizeBytes)
            val cover = byteArrayOf(1, 2, 3, 4)
            assertEquals(listOf(first.id), library.missingCoverIds())
            assertTrue(library.saveCover(first.id, cover))
            assertTrue(library.saveCover(first.id, byteArrayOf(9)))
            assertArrayEquals(cover, library.coverFile(first.id).readBytes())
            assertTrue(library.saveCover(first.id, byteArrayOf(9), replaceInvalid = true))
            assertArrayEquals(byteArrayOf(9), library.coverFile(first.id).readBytes())
            assertTrue(library.missingCoverIds().isEmpty())
            assertFalse(library.saveCover(second.id, cover))
            assertFalse(library.coverFile(second.id).exists())
            assertArrayEquals(bytes, withContext(Dispatchers.IO) {
                library.localFile(first.id)!!.readBytes()
            })

            val duplicate = library.temporaryFile(first.id).apply { writeBytes(ByteArray(10)) }
            try {
                library.publish(first, duplicate)
                assertEquals(4096L, library.tracks.first().single().sizeBytes)
            } finally {
                duplicate.delete()
            }

            library.publish(second, library.temporaryFile(second.id).apply { writeBytes(ByteArray(2048)) })
            assertEquals(6144L, library.tracks.first().sumOf { it.sizeBytes })
            library.remove(first.id)
            assertFalse(library.file(first.id).exists())
            assertFalse(library.coverFile(first.id).exists())
            assertEquals(2048L, library.tracks.first().single().sizeBytes)
            assertEquals(listOf(second.id), library.missingCoverIds())

            library.saveCover(second.id, cover)
            assertTrue(library.coverFile(second.id).isFile)
            library.file(second.id).writeBytes(byteArrayOf(1))
            val orphan = library.file(first.id).apply { writeBytes(byteArrayOf(2)) }
            library.reconcile()
            assertTrue(library.tracks.first().isEmpty())
            assertFalse(orphan.exists())
            assertFalse(library.file(second.id).exists())
            assertFalse(library.coverFile(second.id).exists())
        } finally {
            database.close()
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun backupRestoresMissingTracksWithoutReplacingExistingOnes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<MusicHubApp>()
        val directory = File(app.cacheDir, "backup-test-" + UUID.randomUUID())
        val sourceDatabase = Room.inMemoryDatabaseBuilder(app, MusicDatabase::class.java).build()
        val targetDatabase = Room.inMemoryDatabaseBuilder(app, MusicDatabase::class.java).build()
        val source = Library(File(directory, "source"), sourceDatabase.saved())
        val target = Library(File(directory, "target"), targetDatabase.saved())
        val first = Track("testtrack01", "First", "Test", 1_000)
        val second = Track("testtrack02", "Second", "Test", 2_000)
        val firstAudio = byteArrayOf(1, 2, 3)
        val secondAudio = ByteArray(4096) { it.toByte() }
        val cover = byteArrayOf(8, 9, 10)
        try {
            source.publish(first, source.temporaryFile(first.id).apply { writeBytes(firstAudio) })
            source.publish(second, source.temporaryFile(second.id).apply { writeBytes(secondAudio) })
            assertTrue(source.saveCover(second.id, cover))
            val original = source.tracks.first().associateBy { it.id }
            val output = ByteArrayOutputStream()
            source.exportBackup(output) { _, _, _ -> }
            val archive = output.toByteArray()
            val existing = first.copy(title = "Existing")
            val existingAudio = byteArrayOf(7, 7)
            target.publish(existing, target.temporaryFile(first.id).apply { writeBytes(existingAudio) })

            assertEquals(1, target.importBackup(archive.inputStream()) { _, _, _ -> })
            val merged = target.tracks.first().associateBy { it.id }
            assertEquals(existing.title, merged[first.id]?.title)
            assertArrayEquals(existingAudio, target.file(first.id).readBytes())
            assertEquals(original[second.id], merged[second.id])
            assertArrayEquals(secondAudio, target.file(second.id).readBytes())
            assertArrayEquals(cover, target.coverFile(second.id).readBytes())

            target.remove(first.id)
            assertEquals(1, target.importBackup(archive.inputStream()) { _, _, _ -> })
            assertEquals(original, target.tracks.first().associateBy { it.id })
            assertArrayEquals(firstAudio, target.file(first.id).readBytes())
            assertEquals(0, target.importBackup(archive.inputStream()) { _, _, _ -> })
            assertEquals(2, target.tracks.first().size)
            try {
                target.importBackup(byteArrayOf(1, 2, 3).inputStream()) { _, _, _ -> }
                fail("Invalid archive was accepted")
            } catch (_: java.io.IOException) { }
            assertEquals(original, target.tracks.first().associateBy { it.id })
            assertEquals(original, source.tracks.first().associateBy { it.id })
        } finally {
            sourceDatabase.close()
            targetDatabase.close()
            directory.deleteRecursively()
        }
        Unit
    }
}
