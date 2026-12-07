package com.musichub.core

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val HEADER = "musichub-library-v1"
private const val MAX_TRACKS = 50_000
private const val MAX_AUDIO = 4L * 1024 * 1024 * 1024
private const val MAX_TOTAL = 128L * 1024 * 1024 * 1024
const val BACKUP_MAX_COVER = 512 * 1024

data class BackupTrack(val track: Track, val savedAt: Long, val audioBytes: Long, val coverBytes: Int) {
    init {
        require(savedAt >= 0 && audioBytes in 1..MAX_AUDIO && coverBytes in 0..BACKUP_MAX_COVER)
        require(track.title.length <= 8192 && track.channel.length <= 8192)
    }
}

private fun invalid(): Nothing = throw IOException("Invalid MusicHub library backup")

private fun copyExact(input: InputStream, output: OutputStream?, size: Long, checkActive: () -> Unit) {
    val buffer = ByteArray(64 * 1024)
    var left = size
    while (left > 0) {
        checkActive()
        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
        if (count <= 0) invalid()
        output?.write(buffer, 0, count)
        left -= count
    }
    checkActive()
    if (input.read() != -1) invalid()
}

/** Sequential ZIP: explicit metadata and bounded payloads; never extracts arbitrary paths. */
class LibraryBackupWriter(output: OutputStream, private val count: Int) : Closeable {
    private val zip = ZipOutputStream(output.buffered())
    private var written = 0
    private var total = 0L
    private val ids = HashSet<String>()

    init {
        require(count in 0..MAX_TRACKS)
        zip.setLevel(Deflater.NO_COMPRESSION)
        entry(HEADER) { DataOutputStream(zip).writeInt(count) }
    }

    private fun entry(name: String, write: () -> Unit) {
        zip.putNextEntry(ZipEntry(name))
        write()
        zip.closeEntry()
    }

    fun write(record: BackupTrack, audio: InputStream, cover: InputStream?, checkActive: () -> Unit = {}) {
        val track = record.track
        require(written < count && ids.add(track.id))
        require((cover != null) == (record.coverBytes > 0))
        total += record.audioBytes + record.coverBytes
        require(total <= MAX_TOTAL)
        entry(track.id + ".meta") {
            DataOutputStream(zip).apply {
                writeUTF(track.id)
                writeUTF(track.title)
                writeUTF(track.channel)
                writeLong(track.durationMs)
                writeLong(record.savedAt)
                writeLong(record.audioBytes)
                writeInt(record.coverBytes)
            }
        }
        entry(track.id + ".audio") { copyExact(audio, zip, record.audioBytes, checkActive) }
        if (cover != null) entry(track.id + ".jpg") { copyExact(cover, zip, record.coverBytes.toLong(), checkActive) }
        written++
    }

    fun finish() {
        check(written == count)
        zip.finish()
    }

    override fun close() = zip.close()
}

class LibraryBackupReader(input: InputStream) : Closeable {
    private val zip = ZipInputStream(input.buffered())
    val count: Int
    private var read = 0
    private var total = 0L
    private var pending: BackupTrack? = null
    private val ids = HashSet<String>()

    init {
        val header = zip.nextEntry ?: invalid()
        if (header.name != HEADER || header.isDirectory) invalid()
        count = DataInputStream(zip).readInt()
        if (count !in 0..MAX_TRACKS || zip.read() != -1) invalid()
        zip.closeEntry()
    }

    fun next(): BackupTrack? {
        check(pending == null)
        if (read == count) {
            if (zip.nextEntry != null) invalid()
            return null
        }
        val entry = zip.nextEntry ?: invalid()
        if (entry.isDirectory) invalid()
        val data = DataInputStream(zip)
        val record = try {
            BackupTrack(Track(data.readUTF(), data.readUTF(), data.readUTF(), data.readLong()),
                data.readLong(), data.readLong(), data.readInt())
        } catch (_: IllegalArgumentException) { invalid() }
        val id = record.track.id
        if (entry.name != id + ".meta" || !ids.add(id) || zip.read() != -1) invalid()
        zip.closeEntry()
        total += record.audioBytes + record.coverBytes
        if (total > MAX_TOTAL) invalid()
        pending = record
        return record
    }

    fun readPayload(record: BackupTrack, audio: OutputStream?, cover: OutputStream?, checkActive: () -> Unit = {}) {
        check(record == pending)
        fun payload(name: String, output: OutputStream?, size: Long) {
            val entry = zip.nextEntry ?: invalid()
            if (entry.isDirectory || entry.name != name) invalid()
            copyExact(zip, output, size, checkActive)
            zip.closeEntry()
        }
        val id = record.track.id
        payload(id + ".audio", audio, record.audioBytes)
        if (record.coverBytes > 0) payload(id + ".jpg", cover, record.coverBytes.toLong())
        pending = null
        read++
    }

    override fun close() = zip.close()
}
