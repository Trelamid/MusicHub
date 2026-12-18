package com.musichub.core

import java.io.File
import java.io.IOException
import java.time.Instant

/** Stores only structured diagnostics; exception messages and request URLs are never recorded. */
class RollingLog(private val directory: File, maxBytes: Int = 5 * 1024 * 1024) {
    private var segmentLimit = maxBytes / 2
    private val current = File(directory, "current.txt")
    private val previous = File(directory, "previous.txt")

    init { require(segmentLimit >= 256) }

    /** Retain the newest complete lines when a smaller limit is selected. */
    @Synchronized
    fun resize(maxBytes: Int) {
        val limit = maxBytes / 2
        require(limit >= 256)
        if (limit < segmentLimit || current.length() > limit || previous.length() > limit) {
            for (file in listOf(previous, current)) {
                if (file.length() <= limit) continue
                java.io.RandomAccessFile(file, "r").use { input ->
                    input.seek(input.length() - limit)
                    // Skip a partial line, including a possible partial UTF-8 character.
                    while (input.filePointer < input.length() && input.read() != 10) { }
                    val tail = ByteArray((input.length() - input.filePointer).toInt())
                    input.readFully(tail)
                    // Close the reader before replacing the file.
                    tail
                }.let { tail -> file.writeBytes(tail) }
            }
        }
        segmentLimit = limit
    }

    @Synchronized
    fun append(event: String, numbers: Map<String, Long> = emptyMap(),
               labels: Map<String, String> = emptyMap(), error: Throwable? = null) {
        val line = buildString {
            append(Instant.now()).append(' ').append(token(event))
            numbers.forEach { (key, value) -> append(' ').append(token(key)).append('=').append(value) }
            labels.forEach { (key, value) -> append(' ').append(token(key)).append('=').append(token(value)) }
            var cause = error
            repeat(4) {
                val item = cause ?: return@repeat
                append("\n  ").append(token(item.javaClass.name))
                item.stackTrace.take(16).forEach { frame ->
                    append("\n    at ").append(token(frame.className)).append('.').append(token(frame.methodName))
                        .append(':').append(frame.lineNumber)
                }
                cause = item.cause?.takeUnless { it === item }
            }
            append('\n')
        }
        val raw = line.toByteArray(Charsets.UTF_8)
        val bytes = if (raw.size <= segmentLimit) raw else (line.take((segmentLimit - 1) / 4) + "\n").toByteArray(Charsets.UTF_8)
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
            throw IOException("Cannot create diagnostic directory")
        if (current.length() + bytes.size > segmentLimit) {
            if (previous.exists() && !previous.delete()) throw IOException("Cannot rotate diagnostics")
            if (current.exists() && !current.renameTo(previous)) throw IOException("Cannot rotate diagnostics")
        }
        current.appendBytes(bytes)
    }

    @Synchronized
    fun snapshot(): ByteArray = listOf(previous, current).fold(ByteArray(0)) { all, file ->
        if (file.isFile && file.length() in 1..segmentLimit.toLong()) all + file.readBytes() else all
    }

    @Synchronized
    fun clear() {
        for (file in listOf(previous, current))
            if (file.exists() && !file.delete()) throw IOException("Cannot clear diagnostics")
    }

    private fun token(value: String): String = value.take(160).map {
        if (it.isLetterOrDigit() || it in "._- ") it else '_'
    }.joinToString("")
}
