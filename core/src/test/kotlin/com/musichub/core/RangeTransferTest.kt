package com.musichub.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class RangeTransferTest {
    private val key = "a".repeat(64)
    private val block = AUDIO_BLOCK_BYTES.toInt()
    private val audio = ByteArray(block * 5 + 137) { (it * 31 + it / 257).toByte() }
    private fun response(range: AudioRange?, data: ByteArray = audio, etag: String = "\"stable\""): AudioResponse {
        val bytes = range?.let { data.copyOfRange(it.start.toInt(), it.endExclusive.toInt()) } ?: data
        return AudioResponse(if (range == null) 200 else 206,
            range?.let { "bytes ${it.start}-${it.endExclusive - 1}/${data.size}" }, bytes.size.toLong(),
            "identity", "audio/webm", etag, ByteArrayInputStream(bytes))
    }

    @Test fun rangeValidationAndParallelism() {
        val range = AudioRange(512, 1024)
        assertEquals("bytes=512-1023", range.header)
        assertTrue(matchesContentRange("bytes 512-1023/2048", range, 2048))
        for (invalid in listOf(null, "bytes 0-511/2048", "bytes 512-1024/2048", "bytes 512-1023/*", "bytes 512-1023/2049"))
            assertFalse(matchesContentRange(invalid, range, 2048))
        assertEquals(4, rangeParallelism(45_000))
        assertEquals(2, rangeParallelism(300_000))
        assertEquals(1, rangeParallelism(2_000_000))
    }

    @Test fun stableRepresentationKeyAndPrivacy() {
        fun source(signature: String, itag: String = "251", lmt: String = "123") = AudioStream(
            "https://rr1.googlevideo.com/videoplayback?id=media&itag=$itag&lmt=$lmt&clen=10&sig=$signature", 10, 128)
        val first = audioCacheKey("abcdefghijk", source("private"))
        assertEquals(64, first.length)
        assertEquals(first, audioCacheKey("abcdefghijk", source("refreshed")))
        assertNotEquals(first, audioCacheKey("abcdefghijk", source("refreshed", itag = "140")))
        assertNotEquals(first, audioCacheKey("abcdefghijk", source("refreshed", lmt = "124")))
        assertNotEquals(first, audioCacheKey("abcdefghijl", source("private")))
        assertNotEquals(audioCacheKey("abcdefghijk", AudioStream("https://example.test/a?sig=1", 10, 128)),
            audioCacheKey("abcdefghijk", AudioStream("https://example.test/a?sig=2", 10, 128)))
        assertFalse(first.contains("private"))
    }

    @Test fun parallelHttpRangeTransferIsByteExact() = inDirectory { directory ->
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val executor = Executors.newFixedThreadPool(8)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/audio") { exchange ->
            val count = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, count) }
            try {
                val header = checkNotNull(exchange.requestHeaders.getFirst("Range"))
                requests.add(header)
                val bounds = header.removePrefix("bytes=").split('-').map(String::toInt)
                val bytes = audio.copyOfRange(bounds[0], bounds[1] + 1)
                Thread.sleep(80)
                exchange.responseHeaders.add("Content-Range", "bytes ${bounds[0]}-${bounds[1]}/${audio.size}")
                exchange.responseHeaders.add("Content-Type", "audio/webm")
                exchange.responseHeaders.add("ETag", "\"stable\"")
                exchange.sendResponseHeaders(206, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            } finally { exchange.close(); active.decrementAndGet() }
        }
        server.start()
        try {
            val transport = AudioTransport { range, consume ->
                val connection = URL("http://127.0.0.1:${server.address.port}/audio").openConnection() as HttpURLConnection
                connection.connectTimeout = 2_000
                connection.readTimeout = 3_000
                range?.let { connection.setRequestProperty("Range", it.header) }
                try {
                    connection.inputStream.use { body ->
                        consume(AudioResponse(connection.responseCode, connection.getHeaderField("Content-Range"),
                            connection.contentLengthLong, null, connection.contentType, connection.getHeaderField("ETag"), body))
                    }
                } finally { connection.disconnect() }
            }
            val clock = AtomicLong()
            val progress = AudioTransferProgress { System.nanoTime() / 1_000_000 }
            val target = File(directory, "output.audio")
            val engine = AudioRangeTransfer(File(directory, "parts"), transport, clockMs = { clock.getAndAdd(6_000) })
            assertEquals(audio.size.toLong(), engine.transfer(key, audio.size.toLong(), target, progress))
            assertContentEquals(audio, target.readBytes())
            assertEquals(6, requests.size)
            assertEquals(4, progress.snapshot().streams)
            assertTrue(peak.get() in 2..4, "peak=" + peak.get())
            assertEquals(audio.size.toLong(), progress.snapshot().network)
        } finally { server.stop(0); executor.shutdownNow() }
    }

    @Test fun resumesCompletedChunksAfterFailure() = inDirectory { directory ->
        val parts = File(directory, "parts")
        val output = File(directory, "output")
        val calls = Collections.synchronizedList(mutableListOf<Long>())
        val first = AudioRangeTransfer(parts, AudioTransport { range, consume ->
            val requested = checkNotNull(range)
            if (requested.start >= block) throw AudioHttpException(403)
            consume(response(requested))
        })
        assertFailsWith<AudioHttpException> {
            first.transfer(key, audio.size.toLong(), output, AudioTransferProgress { 0 })
        }
        assertEquals(block.toLong(), File(File(parts, key), "0.chunk").length())
        val second = AudioRangeTransfer(parts, AudioTransport { range, consume ->
            val requested = checkNotNull(range)
            calls.add(requested.start)
            consume(response(requested))
        })
        val progress = AudioTransferProgress { 0 }
        second.transfer(key, audio.size.toLong(), output, progress)
        assertContentEquals(audio, output.readBytes())
        assertFalse(0L in calls)
        assertEquals(block.toLong(), progress.snapshot().reused)
        assertEquals(audio.size.toLong() - block, progress.snapshot().network)
        assertFalse(File(parts, key).exists())
    }

    @Test fun reusesCachedPrefixAndFullBlock() = inDirectory { directory ->
        val requests = Collections.synchronizedList(mutableListOf<AudioRange>())
        val cached = AudioCacheReader { range, target ->
            val count = when (range.start) { 0L -> block; block.toLong() -> 12345; else -> 0 }
            if (count > 0) target.writeBytes(audio.copyOfRange(range.start.toInt(), range.start.toInt() + count))
            count.toLong()
        }
        val engine = AudioRangeTransfer(File(directory, "parts"), AudioTransport { range, consume ->
            requests.add(checkNotNull(range)); consume(response(range))
        }, cached)
        val progress = AudioTransferProgress { 0 }
        val output = File(directory, "output")
        engine.transfer(key, audio.size.toLong(), output, progress)
        assertContentEquals(audio, output.readBytes())
        assertEquals(block + 12345L, progress.snapshot().reused)
        assertEquals(audio.size - block - 12345L, progress.snapshot().network)
        assertFalse(requests.any { it.start == 0L || it.start == block.toLong() })
        assertTrue(requests.any { it.start == block + 12345L })
    }

    @Test fun rangeRejectionFallsBackToSingleDownload() = inDirectory { directory ->
        for (malformed in listOf(false, true)) {
            val calls = mutableListOf<AudioRange?>()
            val transport = AudioTransport { range, consume ->
                calls.add(range)
                consume(if (range == null || !malformed) response(null) else response(range).copy(contentRange = "bytes 1-2/3"))
            }
            val output = File(directory, "output")
            val progress = AudioTransferProgress { 0 }
            AudioRangeTransfer(File(directory, "parts"), transport).transfer(key, audio.size.toLong(), output, progress)
            assertContentEquals(audio, output.readBytes())
            assertEquals(listOf(AudioRange(0, AUDIO_BLOCK_BYTES), null), calls)
            assertEquals("single", progress.snapshot().mode)
            assertEquals(audio.size.toLong(), progress.snapshot().network)
        }
    }

    @Test fun retriesShortBodyWithoutCountingPartialBytesTwice() = inDirectory { directory ->
        val small = audio.copyOf(block)
        var calls = 0
        val transport = AudioTransport { range, consume ->
            val valid = response(range, small)
            consume(if (++calls == 1) valid.copy(body = ByteArrayInputStream(small.copyOf(100_000))) else valid)
        }
        val progress = AudioTransferProgress { 0 }
        val output = File(directory, "output")
        AudioRangeTransfer(File(directory, "parts"), transport).transfer(key, small.size.toLong(), output, progress)
        assertEquals(2, calls)
        assertContentEquals(small, output.readBytes())
        assertEquals(small.size.toLong(), progress.snapshot().bytes)
        assertEquals(small.size + 100_000L, progress.snapshot().network)
    }

    @Test fun unknownSizeSingleAndInvalidPayload() = inDirectory { directory ->
        val output = File(directory, "output")
        val progress = AudioTransferProgress { 0 }
        val parts = File(directory, "parts")
        AudioRangeTransfer(parts, AudioTransport { range, consume ->
            assertEquals(null, range)
            consume(response(null).copy(length = null))
        }).transfer(key, null, output, progress)
        assertContentEquals(audio, output.readBytes())
        assertEquals("single", progress.snapshot().mode)
        assertFailsWith<IOException> {
            AudioRangeTransfer(parts, AudioTransport { range, consume -> consume(response(range).copy(type = "text/html")) })
                .transfer(key, audio.size.toLong(), output, AudioTransferProgress { 0 })
        }
        assertFailsWith<IOException> {
            AudioRangeTransfer(parts, AudioTransport { range, consume -> consume(response(range).copy(encoding = "gzip")) })
                .transfer(key, audio.size.toLong(), output, AudioTransferProgress { 0 })
        }
    }

    private fun inDirectory(block: suspend (File) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("musichub-range-test").toFile()
        try { block(directory) } finally { directory.deleteRecursively() }
    }
}
