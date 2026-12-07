package com.musichub.core

import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

const val MAX_UPDATE_BYTES = 128L * 1024 * 1024
private val deltaMagic = "MHDELTA1".toByteArray(Charsets.US_ASCII)
private val shaPattern = Regex("[0-9a-f]{64}")

fun isUpdateSha256(value: String): Boolean = shaPattern.matches(value)

fun updateSha256(file: File): String {
    require(file.isFile && file.length() in 1..MAX_UPDATE_BYTES)
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}

data class UpdateAsset(val name: String, val size: Long, val sha256: String) {
    init {
        require(Regex("[A-Za-z0-9._-]{1,100}").matches(name) && name !in setOf(".", ".."))
        require(size in 1..MAX_UPDATE_BYTES && isUpdateSha256(sha256))
    }

    fun matches(file: File): Boolean = file.isFile && file.length() == size && updateSha256(file) == sha256
}

data class UpdatePatch(val fromVersion: String, val fromSize: Long, val fromSha256: String, val asset: UpdateAsset) {
    init {
        require(updateVersion(fromVersion) != null && fromSize in 1..MAX_UPDATE_BYTES)
        require(isUpdateSha256(fromSha256))
    }
}

fun updateVersion(value: String): List<Int>? {
    if (!Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})").matches(value)) return null
    return value.split('.').map { it.toInt() }
}

fun isNewerUpdate(candidate: String, installed: String): Boolean {
    val a = updateVersion(candidate) ?: return false
    val b = updateVersion(installed) ?: return false
    for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

fun bestUpdatePatch(patches: List<UpdatePatch>, installed: String, baseSize: Long,
                    baseSha256: String, fullSize: Long): UpdatePatch? =
    patches.filter { it.fromVersion == installed && it.fromSize == baseSize &&
        it.fromSha256 == baseSha256 && it.asset.size < fullSize }.minByOrNull { it.asset.size }

/** Bounded streaming COPY/LITERAL decoder. Callers authenticate the source, patch and output hashes. */
object ApkDelta {
    fun apply(base: File, patch: File, output: File, expectedSize: Long, checkActive: () -> Unit = {}) {
        require(base.isFile && base.length() in 1..MAX_UPDATE_BYTES)
        require(patch.isFile && patch.length() in 1..MAX_UPDATE_BYTES)
        require(expectedSize in 1..MAX_UPDATE_BYTES)
        require(output.canonicalFile != base.canonicalFile && output.canonicalFile != patch.canonicalFile)
        try {
            DataInputStream(GZIPInputStream(patch.inputStream().buffered())).use { input ->
                val magic = ByteArray(deltaMagic.size)
                input.readFully(magic)
                require(magic.contentEquals(deltaMagic) && input.readInt().toLong() == expectedSize)
                RandomAccessFile(base, "r").use { source ->
                    output.outputStream().buffered().use { target ->
                        val buffer = ByteArray(64 * 1024)
                        var written = 0L
                        var operations = 0
                        while (true) {
                            checkActive()
                            val op = input.readUnsignedByte()
                            if (op == 0) {
                                require(written == expectedSize && input.read() == -1)
                                break
                            }
                            require(++operations <= 1_000_000)
                            val offset = if (op == 1) input.readInt().toLong() else 0L
                            require(op == 1 || op == 2)
                            var remaining = input.readInt().toLong()
                            require(remaining in 1..(expectedSize - written))
                            if (op == 1) {
                                require(offset >= 0 && offset <= source.length() && remaining <= source.length() - offset)
                                source.seek(offset)
                            }
                            written += remaining
                            while (remaining > 0) {
                                checkActive()
                                val count = minOf(remaining, buffer.size.toLong()).toInt()
                                if (op == 1) source.readFully(buffer, 0, count)
                                else input.readFully(buffer, 0, count)
                                target.write(buffer, 0, count)
                                remaining -= count
                            }
                        }
                    }
                }
            }
        } catch (error: Exception) {
            output.delete()
            throw error
        }
    }
}
