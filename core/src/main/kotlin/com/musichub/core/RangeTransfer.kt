package com.musichub.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

const val AUDIO_BLOCK_BYTES = 512L * 1024
private const val MAX_RESUMABLE_BYTES = 128L * 1024 * 1024
private const val PARTS_BUDGET = 256L * 1024 * 1024

/** Persist only a digest, and reuse across URL refreshes only with matching media identity. */
fun audioCacheKey(id: String, source: AudioStream): String {
    require(isTrackId(id))
    val direct = source.requireDirectHttp()
    val uri = URI(direct.url)
    val values = uri.rawQuery.orEmpty().split('&').mapNotNull { item ->
        val separator = item.indexOf('=')
        if (separator <= 0) null else item.substring(0, separator) to item.substring(separator + 1)
    }.groupBy({ it.first }, { it.second })
    val media = listOf("id", "itag", "lmt", "clen").map { values[it]?.singleOrNull() }
    val host = uri.host.orEmpty().lowercase(Locale.ROOT)
    val stable = (host == "googlevideo.com" || host.endsWith(".googlevideo.com")) &&
        media[0]?.matches(Regex("[A-Za-z0-9._%-]+")) == true &&
        media.drop(1).all { it?.matches(Regex("[0-9]+")) == true } &&
        media[3]?.toLongOrNull() == source.sizeBytes && source.sizeBytes != null
    val identity = if (stable) media.joinToString("|") else direct.url
    return MessageDigest.getInstance("SHA-256").digest("$id|${source.sizeBytes}|$identity".toByteArray())
        .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
}

data class AudioRange(val start: Long, val endExclusive: Long) {
    init { require(start >= 0 && endExclusive > start) }
    val length: Long get() = endExclusive - start
    val header: String get() = "bytes=$start-${endExclusive - 1}"
}

fun matchesContentRange(header: String?, range: AudioRange, total: Long): Boolean {
    val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
        .matchEntire(header.orEmpty().trim()) ?: return false
    return match.groupValues[1].toLongOrNull() == range.start &&
        match.groupValues[2].toLongOrNull() == range.endExclusive - 1 &&
        match.groupValues[3].toLongOrNull() == total
}

fun rangeParallelism(bytesPerSecond: Long): Int = when {
    bytesPerSecond >= 1024 * 1024 -> 1
    bytesPerSecond >= 256 * 1024 -> 2
    else -> 4
}

data class AudioResponse(val status: Int, val contentRange: String?, val length: Long?,
                         val encoding: String?, val type: String?, val etag: String?, val body: InputStream?)

fun interface AudioTransport {
    suspend fun fetch(range: AudioRange?, consume: suspend (AudioResponse) -> Unit)
}

/** Return a committed contiguous prefix copied into target, or zero. Never use the network. */
fun interface AudioCacheReader {
    suspend fun copyPrefix(range: AudioRange, target: File): Long
}

class AudioHttpException(val status: Int) : IOException("Audio HTTP $status")
private class RangeRejected : IOException("Server did not return the exact requested audio range")
private class InvalidAudio : IOException("Invalid audio response")

data class AudioProgress(val mode: String = "single", val total: Long = -1, val bytes: Long = 0,
                         val reused: Long = 0, val network: Long = 0, val streams: Int = 1,
                         val status: Int = -1, val startedAt: Long? = null)

class AudioTransferProgress(private val clockMs: () -> Long) {
    private var state = AudioProgress()
    @Synchronized fun snapshot(): AudioProgress = state
    @Synchronized fun begin(mode: String, total: Long?) {
        state = state.copy(mode = mode, total = total ?: -1, bytes = 0, reused = 0, streams = 1)
    }
    @Synchronized fun total(bytes: Long?) { state = state.copy(total = bytes ?: -1) }
    @Synchronized fun headers(status: Int) { state = state.copy(status = status) }
    @Synchronized fun started() { if (state.startedAt == null) state = state.copy(startedAt = clockMs()) }
    @Synchronized fun streams(count: Int) { state = state.copy(streams = count) }
    @Synchronized fun receive(bytes: Long, networkBytes: Long = bytes) {
        state = state.copy(bytes = state.bytes + bytes, network = state.network + networkBytes)
    }
    @Synchronized fun reuse(bytes: Long) { started(); state = state.copy(bytes = state.bytes + bytes, reused = state.reused + bytes) }
    @Synchronized fun rollback(bytes: Long, reused: Long) { state = state.copy(bytes = state.bytes - bytes, reused = state.reused - reused) }
}

/** One active file per owner. Verified chunks survive interruption; never publish partial audio. */
class AudioRangeTransfer(private val parts: File, private val transport: AudioTransport,
                         private val cached: AudioCacheReader = AudioCacheReader { _, _ -> 0 },
                         private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    suspend fun transfer(key: String, expected: Long?, target: File, progress: AudioTransferProgress): Long {
        require(key.matches(Regex("[a-f0-9]{64}")))
        val length = expected?.takeIf { it > 0 }
        if (length != null && length <= MAX_RESUMABLE_BYTES) {
            progress.begin("range", length)
            val directory = prepare(key, length)
            try {
                ranged(directory, length, target, progress)
                directory.deleteRecursively()
                return length
            } catch (_: RangeRejected) {
                directory.deleteRecursively()
            }
        }
        progress.begin("single", length)
        return single(length, target, progress)
    }

    private fun prepare(key: String, length: Long): File {
        val directory = File(parts, key)
        val stale = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        parts.listFiles()?.filter { it.isDirectory && it.lastModified() < stale }?.forEach { it.deleteRecursively() }
        val others = parts.listFiles()?.filter { it.isDirectory && it != directory }?.sortedBy { it.lastModified() }.orEmpty()
        var occupied = others.sumOf { it.listFiles()?.sumOf(File::length) ?: 0L }
        for (old in others) {
            if (occupied + length <= PARTS_BUDGET) break
            val bytes = old.listFiles()?.sumOf(File::length) ?: 0L
            if (old.deleteRecursively()) occupied -= bytes
        }
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create audio parts")
        directory.setLastModified(System.currentTimeMillis())
        return directory
    }

    private suspend fun ranged(directory: File, total: Long, target: File, progress: AudioTransferProgress) {
        val ranges = (0 until ((total + AUDIO_BLOCK_BYTES - 1) / AUDIO_BLOCK_BYTES).toInt()).map { index ->
            val start = index * AUDIO_BLOCK_BYTES
            AudioRange(start, minOf(total, start + AUDIO_BLOCK_BYTES))
        }
        fun part(range: AudioRange) = File(directory, "${range.start}.chunk")
        val pending = ranges.filter { range ->
            val file = part(range)
            if (file.isFile && file.length() == range.length) { progress.reuse(range.length); false }
            else { file.delete(); true }
        }
        // ETags, when present, must agree within this transfer. The cache key identifies the representation.
        val validator = AtomicReference<String?>()
        val first = pending.firstOrNull()
        if (first != null) {
            val before = progress.snapshot().network
            val started = clockMs()
            fetchChunk(first, total, part(first), progress, validator)
            val received = progress.snapshot().network - before
            val rate = if (received == 0L) 256L * 1024 else received * 1000 / (clockMs() - started).coerceAtLeast(1)
            val parallelism = rangeParallelism(rate).coerceAtMost((pending.size - 1).coerceAtLeast(1))
            progress.streams(parallelism)
            val next = AtomicInteger(1)
            coroutineScope {
                List(parallelism) {
                    async(Dispatchers.IO) {
                        while (true) {
                            val range = pending.getOrNull(next.getAndIncrement()) ?: break
                            fetchChunk(range, total, part(range), progress, validator)
                        }
                    }
                }.awaitAll()
            }
        }
        val context = currentCoroutineContext()
        FileOutputStream(target).use { output ->
            for (range in ranges) {
                context.ensureActive()
                part(range).inputStream().use { copyAudio(it, output, range.length, { context.ensureActive() }) }
            }
            output.fd.sync()
        }
        if (target.length() != total) throw IOException("Incomplete assembled audio")
    }

    private suspend fun fetchChunk(range: AudioRange, total: Long, target: File, progress: AudioTransferProgress,
                                   validator: AtomicReference<String?>) {
        val temporary = File(target.parentFile, target.name + ".tmp")
        val context = currentCoroutineContext()
        repeat(2) { attempt ->
            var reused = 0L
            var received = 0L
            try {
                context.ensureActive()
                temporary.delete()
                val prefix = cached.copyPrefix(range, temporary)
                reused = prefix.takeIf { it in 1..range.length && temporary.length() == it } ?: 0
                if (reused == 0L) temporary.delete() else progress.reuse(reused)
                if (reused < range.length) {
                    val remaining = AudioRange(range.start + reused, range.endExclusive)
                    transport.fetch(remaining) { response ->
                        progress.headers(response.status)
                        if (response.status == 200 || response.status == 416) throw RangeRejected()
                        if (response.status != 206) throw AudioHttpException(response.status)
                        if (!matchesContentRange(response.contentRange, remaining, total) ||
                            (response.length != null && response.length != remaining.length)) throw RangeRejected()
                        val etag = response.etag?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
                        if (etag != null) {
                            validator.compareAndSet(null, etag)
                            if (validator.get() != etag) throw RangeRejected()
                        }
                        val input = validate(response)
                        progress.started()
                        FileOutputStream(temporary, reused > 0).use { output ->
                            copyAudio(input, output, remaining.length, { context.ensureActive() }) { bytes ->
                                val delta = bytes - received
                                received = bytes
                                progress.receive(delta)
                            }
                        }
                    }
                }
                if (temporary.length() != range.length) throw IOException("Incomplete audio block")
                RandomAccessFile(temporary, "rw").use { it.fd.sync() }
                context.ensureActive()
                if (!temporary.renameTo(target)) throw IOException("Cannot commit audio block")
                target.parentFile?.setLastModified(System.currentTimeMillis())
                return
            } catch (error: Throwable) {
                progress.rollback(reused + received, reused)
                if (error is CancellationException || error !is IOException || error is RangeRejected || error is InvalidAudio ||
                    (error is AudioHttpException && error.status != 408 && error.status !in 500..599) || attempt == 1) throw error
                context.ensureActive()
                delay(200)
            } finally {
                temporary.delete()
            }
        }
    }

    private suspend fun single(expected: Long?, target: File, progress: AudioTransferProgress): Long {
        val context = currentCoroutineContext()
        var copied = 0L
        transport.fetch(null) { response ->
            progress.headers(response.status)
            if (response.status != 200) throw AudioHttpException(response.status)
            if (!response.contentRange.isNullOrBlank()) throw InvalidAudio()
            val input = validate(response)
            val reported = response.length?.takeIf { it > 0 }
            if (expected != null && reported != null && expected != reported) throw InvalidAudio()
            val length = expected ?: reported
            progress.total(length)
            progress.started()
            FileOutputStream(target).use { output ->
                copyAudio(input, output, length, { context.ensureActive() }) { bytes ->
                    progress.receive(bytes - copied)
                    copied = bytes
                }
                output.fd.sync()
            }
        }
        if (copied <= 0 || target.length() != copied) throw IOException("Incomplete audio")
        return copied
    }

    private fun validate(response: AudioResponse): InputStream {
        val type = response.type.orEmpty().lowercase(Locale.ROOT)
        if ((!response.encoding.isNullOrBlank() && !response.encoding.equals("identity", true)) ||
            type.startsWith("text/") || type.startsWith("video/") || type.startsWith("image/") ||
            "json" in type || "html" in type || "xml" in type) throw InvalidAudio()
        return response.body ?: throw InvalidAudio()
    }
}
