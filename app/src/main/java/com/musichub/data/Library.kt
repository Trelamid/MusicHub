package com.musichub.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.musichub.core.Track
import com.musichub.core.BackupTrack
import com.musichub.core.BACKUP_MAX_COVER
import com.musichub.core.LibraryBackupReader
import com.musichub.core.LibraryBackupWriter
import com.musichub.core.isTrackId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

@Entity(tableName = "saved_tracks")
data class SavedTrack(
    @PrimaryKey val id: String,
    val title: String,
    val channel: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val savedAt: Long
) {
    fun track() = Track(id, title, channel, durationMs)
}

@Dao
interface SavedDao {
    @Query("SELECT * FROM saved_tracks ORDER BY savedAt DESC, id")
    fun observe(): Flow<List<SavedTrack>>

    @Query("SELECT * FROM saved_tracks WHERE id = :id LIMIT 1")
    fun find(id: String): SavedTrack?

    @Query("SELECT * FROM saved_tracks")
    fun all(): List<SavedTrack>

    @Upsert suspend fun put(track: SavedTrack)
    @Query("DELETE FROM saved_tracks WHERE id = :id") suspend fun remove(id: String)
}

@Database(entities = [SavedTrack::class], version = 1, exportSchema = true)
abstract class MusicDatabase : RoomDatabase() {
    abstract fun saved(): SavedDao
}

class Library(private val directory: File, private val dao: SavedDao) {
    constructor(context: Context, dao: SavedDao) : this(File(context.filesDir, "audio"), dao)
    private val mutations = Mutex()
    val tracks = dao.observe()

    fun file(id: String): File {
        require(isTrackId(id))
        return File(directory, id + ".audio")
    }

    fun coverFile(id: String): File {
        require(isTrackId(id))
        return File(directory, id + ".jpg")
    }

    suspend fun saveCover(id: String, bytes: ByteArray, replaceInvalid: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        require(bytes.isNotEmpty() && bytes.size <= 512 * 1024)
        mutations.withLock {
            if (localFile(id) == null) return@withLock false
            val target = coverFile(id)
            if (!replaceInvalid && target.isFile && target.length() in 1..512 * 1024L) return@withLock true
            val temporary = temporaryFile(id)
            try {
                temporary.writeBytes(bytes)
                if (!temporary.renameTo(target)) throw IOException("Cannot save cover")
                true
            } finally {
                temporary.delete()
            }
        }
    }

    suspend fun missingCoverIds(): List<String> = withContext(Dispatchers.IO) {
        mutations.withLock {
            dao.all().filter { entry ->
                val audio = file(entry.id)
                val cover = coverFile(entry.id)
                audio.isFile && audio.length() == entry.sizeBytes &&
                    (!cover.isFile || cover.length() !in 1..512 * 1024L)
            }.map { it.id }
        }
    }

    // Only call from a background thread (Media3 loader or worker).
    fun localFile(id: String): File? =
        dao.find(id)?.let { file(id).takeIf { file -> file.isFile && file.length() == it.sizeBytes } }

    fun temporaryFile(id: String): File {
        require(isTrackId(id))
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
            throw IOException("Cannot create audio directory")
        return File.createTempFile(id, ".part", directory)
    }

    suspend fun publish(track: Track, temporary: File) = withContext(Dispatchers.IO + NonCancellable) {
        mutations.withLock {
            val target = file(track.id)
            if (localFile(track.id) != null) return@withLock
            if (temporary.length() <= 0 || !temporary.renameTo(target)) throw IOException("Cannot save audio")
            try {
                dao.put(SavedTrack(track.id, track.title, track.channel, track.durationMs,
                    target.length(), System.currentTimeMillis()))
            } catch (error: Exception) {
                target.delete()
                throw error
            }
        }
    }

    suspend fun remove(id: String) = withContext(Dispatchers.IO + NonCancellable) {
        mutations.withLock {
            val target = file(id)
            if (target.exists() && !target.delete()) throw IOException("Cannot delete audio")
            dao.remove(id)
            coverFile(id).delete()
        }
    }

    /** Hold the mutation lock to snapshot audio, covers and Room metadata consistently. */
    suspend fun exportBackup(output: OutputStream, progress: (Int, Int, Int) -> Unit) = withContext(Dispatchers.IO) {
        val context = coroutineContext
        mutations.withLock {
            val rows = dao.all().sortedBy { it.id }
            progress(0, rows.size, 0)
            LibraryBackupWriter(output, rows.size).use { writer ->
                rows.forEachIndexed { index, row ->
                    context.ensureActive()
                    val audio = file(row.id)
                    if (!audio.isFile || audio.length() != row.sizeBytes) throw IOException("Missing saved audio")
                    val cover = coverFile(row.id).takeIf { it.isFile && it.length() in 1..BACKUP_MAX_COVER.toLong() }
                    val record = BackupTrack(row.track(), row.savedAt, row.sizeBytes, cover?.length()?.toInt() ?: 0)
                    audio.inputStream().use { source ->
                        if (cover != null) cover.inputStream().use { image ->
                            writer.write(record, source, image) { context.ensureActive() }
                        } else writer.write(record, source, null) { context.ensureActive() }
                    }
                    progress(index + 1, rows.size, index + 1)
                }
                writer.finish()
            }
        }
    }

    /** Merge without overwriting existing valid tracks. Each completed track is committed separately. */
    suspend fun importBackup(input: InputStream, progress: (Int, Int, Int) -> Unit): Int = withContext(Dispatchers.IO) {
        val context = coroutineContext
        mutations.withLock {
            var processed = 0
            var restored = 0
            LibraryBackupReader(input).use { reader ->
                progress(0, reader.count, 0)
                while (true) {
                    context.ensureActive()
                    val record = reader.next() ?: break
                    val track = record.track
                    if (localFile(track.id) != null) {
                        reader.readPayload(record, null, null) { context.ensureActive() }
                    } else {
                        val audio = temporaryFile(track.id)
                        var cover: File? = null
                        try {
                            if (record.coverBytes > 0) cover = temporaryFile(track.id)
                            val image = cover
                            audio.outputStream().use { target ->
                                if (image != null) image.outputStream().use { imageTarget ->
                                    reader.readPayload(record, target, imageTarget) { context.ensureActive() }
                                } else reader.readPayload(record, target, null) { context.ensureActive() }
                            }
                            context.ensureActive()
                            withContext(NonCancellable) {
                                val target = file(track.id)
                                val targetCover = coverFile(track.id)
                                if (!audio.renameTo(target)) throw IOException("Cannot restore audio")
                                var coverPublished = false
                                try {
                                    if (image != null) {
                                        if (!image.renameTo(targetCover)) throw IOException("Cannot restore cover")
                                        coverPublished = true
                                    }
                                    dao.put(SavedTrack(track.id, track.title, track.channel, track.durationMs,
                                        record.audioBytes, record.savedAt))
                                } catch (error: Exception) {
                                    target.delete()
                                    if (coverPublished) targetCover.delete()
                                    throw error
                                }
                                restored++
                            }
                        } finally {
                            audio.delete()
                            cover?.delete()
                        }
                    }
                    progress(++processed, reader.count, restored)
                }
            }
            restored
        }
    }

    suspend fun reconcile() = withContext(Dispatchers.IO) {
        mutations.withLock {
            val valid = mutableSetOf<String>()
            for (entry in dao.all()) {
                if (localFile(entry.id) != null) valid += entry.id
                else dao.remove(entry.id)
            }
            val staleBefore = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            directory.listFiles()?.forEach { file ->
                if (((file.name.endsWith(".audio") || file.name.endsWith(".jpg")) &&
                        file.name.substringBeforeLast('.') !in valid) ||
                    (file.name.endsWith(".part") && file.lastModified() < staleBefore)) file.delete()
            }
        }
    }
}
