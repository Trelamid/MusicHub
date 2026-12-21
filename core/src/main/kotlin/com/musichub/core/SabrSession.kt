package com.musichub.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.Base64

/** Safe, fixed-format VOD subset. Never follows redirects, renews sessions or handles challenges. */
class SabrProtocolException(val category: String, val denied: Boolean = false,
                            val httpStatus: Int? = null) : IOException("SABR: $category")

const val SABR_MAX_AUDIO_BYTES = 128L * 1024 * 1024
private const val MAX_RESPONSE = 16 * 1024 * 1024
private const val MAX_CONTROL = 64 * 1024

private fun verify(ok: Boolean, category: String) {
    if (!ok) throw SabrProtocolException(category)
}

/** The wire protocol has two independent integer encodings: protobuf and UMP framing. */
internal class SabrProto {
    private val out = ByteArrayOutputStream()
    private fun integer(value: Long) {
        var rest = value
        while ((rest and -128L) != 0L) {
            out.write(((rest and 127L) or 128L).toInt())
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
    fun number(field: Int, value: Long) {
        integer(field.toLong() shl 3)
        integer(value)
    }
    fun float(field: Int, value: Float) {
        integer((field.toLong() shl 3) or 5L)
        val bits = value.toRawBits()
        for (shift in 0..24 step 8) out.write((bits ushr shift) and 255)
    }
    fun bytes(field: Int, value: ByteArray) {
        integer((field.toLong() shl 3) or 2L)
        integer(value.size.toLong())
        out.write(value)
    }
    fun text(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
    fun message(field: Int, block: SabrProto.() -> Unit) = bytes(field, SabrProto().apply(block).build())
    fun build(): ByteArray = out.toByteArray()
}

private fun InputStream.exact(size: Int): ByteArray {
    val result = ByteArray(size)
    var offset = 0
    while (offset < size) {
        val n = read(result, offset, size - offset)
        if (n <= 0) throw EOFException("Truncated SABR response")
        offset += n
    }
    return result
}

private fun InputStream.varint(): Long {
    var value = 0L
    for (index in 0..9) {
        val b = read()
        if (b < 0) throw EOFException("Truncated SABR protobuf")
        verify(index < 9 || b <= 1, "protobuf_integer")
        value = value or ((b and 127).toLong() shl (index * 7))
        if (b and 128 == 0) return value
    }
    throw SabrProtocolException("protobuf_integer")
}

internal class SabrFields(data: ByteArray) {
    private val fields = mutableMapOf<Int, MutableList<Any>>()
    init {
        verify(data.size <= MAX_CONTROL, "control_limit")
        val input = ByteArrayInputStream(data)
        while (input.available() > 0) {
            val tag = input.varint()
            val field = tag ushr 3
            verify(field in 1..536870911, "protobuf_tag")
            val value: Any = when ((tag and 7).toInt()) {
                0 -> input.varint()
                1 -> input.exact(8)
                2 -> {
                    val n = input.varint()
                    verify(n in 0..input.available().toLong(), "protobuf_length")
                    input.exact(n.toInt())
                }
                5 -> input.exact(4)
                else -> throw SabrProtocolException("protobuf_wire_type")
            }
            fields.getOrPut(field.toInt()) { mutableListOf() }.add(value)
        }
    }
    fun number(field: Int): Long? = fields[field]?.lastOrNull() as? Long
    fun bytes(field: Int): ByteArray? = fields[field]?.lastOrNull() as? ByteArray
    fun text(field: Int): String? = bytes(field)?.toString(Charsets.UTF_8)
    fun nested(field: Int): SabrFields? = bytes(field)?.let(::SabrFields)
    fun numbers(field: Int): List<Long> = fields[field].orEmpty().flatMap { item ->
        if (item is Long) listOf(item) else {
            val input = ByteArrayInputStream(item as ByteArray)
            buildList { while (input.available() > 0) add(input.varint()) }
        }
    }
}

private fun InputStream.umpNumber(): Long {
    val first = read()
    if (first < 0) return -1
    val width = when {
        first < 128 -> 1
        first < 192 -> 2
        first < 224 -> 3
        first < 240 -> 4
        else -> 5
    }
    var shift = if (width == 5) 0 else 8 - width
    var value = if (width == 5) 0L else (first and ((1 shl shift) - 1)).toLong()
    repeat(width - 1) {
        val next = read()
        if (next < 0) throw EOFException("Truncated UMP integer")
        value = value or (next.toLong() shl shift)
        shift += 8
    }
    return value
}

data class SabrBatch(val chunks: List<ByteArray>, val wireBytes: Long, val durationMs: Long,
                     val complete: Boolean, val backoffMs: Long) {
    val mediaBytes: Long get() = chunks.sumOf { it.size.toLong() }
}

/** One session per actual transfer. Server state is committed only after an entire valid response. */
class SabrSession(private val format: AudioDelivery.Sabr, private val expectedBytes: Long?) {
    private val config: ByteArray
    private val identity: ByteArray
    private data class Range(val start: Long, val duration: Long, val sequence: Long)
    private data class Context(val bytes: ByteArray, val scope: Long)
    private data class State(
        var initialized: Boolean = false,
        var declared: Boolean = false,
        var bound: Boolean = false,
        var endMs: Long = 0,
        var endTime: Long? = null,
        var endSequence: Long? = null,
        var sequence: Long? = null,
        var bytes: Long = 0,
        var cookie: ByteArray? = null,
        var backoff: Long = 0,
        var complete: Boolean = false,
        val ranges: MutableList<Range> = mutableListOf(),
        val contexts: MutableMap<Long, Context> = mutableMapOf(),
        val active: MutableSet<Long> = mutableSetOf()
    )
    private data class Part(val header: SabrFields, val own: Boolean, val data: ByteArrayOutputStream = ByteArrayOutputStream(),
                            var received: Long = 0)
    private var state = State()
    private var requests = 0
    private var noProgress = 0
    private var awaitingResponse = false
    val complete: Boolean get() = state.complete
    val bytes: Long get() = state.bytes
    val backoffMs: Long get() = state.backoff
    val requestCount: Int get() = requests

    init {
        verify(isTrackId(format.videoId) && format.formatId in 1..Int.MAX_VALUE.toLong() &&
            format.lastModified > 0 && format.durationMs in 1..86_400_000 &&
            format.clientVersion.matches(Regex("[0-9.]{4,40}")) &&
            format.mimeType in setOf("audio/webm", "audio/mp4") &&
            (format.xtags?.length ?: 0) <= 4096 && (format.audioTrackId?.length ?: 0) <= 256,
            "invalid_descriptor")
        verify(expectedBytes == null || expectedBytes in 1..SABR_MAX_AUDIO_BYTES, "audio_size_limit")
        verify(format.encodedConfig.length in 1..90_000, "configuration_limit")
        config = try { Base64.getUrlDecoder().decode(format.encodedConfig) }
            catch (_: IllegalArgumentException) { throw SabrProtocolException("invalid_configuration") }
        verify(config.size in 1..MAX_CONTROL, "configuration_limit")
        identity = SabrProto().apply {
            number(1, format.formatId)
            number(2, format.lastModified)
            format.xtags?.takeIf { it.isNotEmpty() }?.let { text(3, it) }
        }.build()
    }

    fun requestBody(): ByteArray {
        verify(!complete && !awaitingResponse && requests < 4096, "request_state")
        requests++
        awaitingResponse = true
        return SabrProto().apply {
            message(1) {
                number(28, state.endMs)
                number(40, 1)
                number(46, if (format.drc) 1 else 0)
                format.audioTrackId?.let { text(69, it) }
            }
            if (state.declared) bytes(2, identity)
            state.ranges.takeLast(16).forEach { range ->
                message(3) {
                    bytes(1, identity)
                    number(2, range.start)
                    number(3, range.duration)
                    number(4, range.sequence)
                    number(5, range.sequence)
                    message(6) { number(1, range.start); number(2, range.duration); number(3, 1000) }
                }
            }
            bytes(5, config)
            bytes(16, identity)
            message(19) {
                message(1) {
                    // Same WEB client and version as the accepted player response.
                    val web = format.webContext
                    web.language?.let { text(1, it) }
                    web.region?.let { text(2, it) }
                    web.deviceMake?.let { text(12, it) }
                    web.deviceModel?.let { text(13, it) }
                    number(16, 1)
                    text(17, format.clientVersion)
                    web.osName?.let { text(18, it) }
                    web.osVersion?.let { text(19, it) }
                    web.acceptLanguage?.let { text(21, it) }
                    web.acceptRegion?.let { text(22, it) }
                    web.screenWidthPoints?.let { number(37, it) }
                    web.screenHeightPoints?.let { number(38, it) }
                    web.screenWidthInches?.let { float(39, it) }
                    web.screenHeightInches?.let { float(40, it) }
                    web.screenPixelDensity?.let { number(41, it) }
                    web.clientFormFactor?.let { number(46, it) }
                    web.windowWidthPoints?.let { number(55, it) }
                    web.windowHeightPoints?.let { number(56, it) }
                    web.screenDensityFloat?.let { float(65, it) }
                    web.utcOffsetMinutes?.let { number(67, it) }
                    web.timeZone?.let { text(80, it) }
                }
                state.cookie?.let { bytes(3, it) }
                state.active.forEach { type ->
                    val context = state.contexts[type]
                    if (context == null) number(6, type)
                    else message(5) { number(1, type); bytes(2, context.bytes) }
                }
            }
        }.build()
    }

    fun accept(input: InputStream): SabrBatch {
        verify(awaitingResponse && !complete, "response_state")
        // A complete response is checked before any of its media is exposed.
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            verify(count > 0 && output.size() + count <= MAX_RESPONSE, "response_limit")
            output.write(buffer, 0, count)
        }
        val payload = output.toByteArray()
        val raw = ByteArrayInputStream(payload)
        val next = state.copy(backoff = 0, ranges = state.ranges.toMutableList(),
            contexts = state.contexts.filterValues { it.scope != 2L }.toMutableMap(), active = state.active.toMutableSet())
        val pending = mutableMapOf<Long, Part>()
        val chunks = mutableListOf<ByteArray>()
        var count = 0
        fun bind(video: String?) {
            if (video != null) {
                verify(video == format.videoId, "unexpected_video")
                next.bound = true
            }
        }
        fun own(fields: SabrFields?): Boolean {
            if (fields == null) return false
            return fields.number(1) == format.formatId && fields.number(2) == format.lastModified &&
                fields.text(3).orEmpty() == format.xtags.orEmpty()
        }
        while (raw.available() > 0) {
            val type = raw.umpNumber()
            val length = raw.umpNumber()
            verify(++count <= 8192 && length in 0..raw.available().toLong() &&
                (type == 21L || length <= MAX_CONTROL), "ump_part_limit")
            val bytes = raw.exact(length.toInt())
            when (type) {
                42L -> {
                    val fields = SabrFields(bytes)
                    bind(fields.text(1))
                    verify(next.bound, "unbound_metadata")
                    if (own(fields.nested(2))) {
                        next.declared = true
                        fields.number(3)?.takeIf { it in 1..format.durationMs + 2000 }?.let { next.endTime = it }
                        fields.number(4)?.takeIf { it > 0 }?.let { next.endSequence = it }
                    }
                }
                20L -> {
                    val header = SabrFields(bytes)
                    bind(header.text(2))
                    val id = header.number(1) ?: throw SabrProtocolException("missing_header_id")
                    verify(next.bound && id >= 0 && pending.size < 16 && id !in pending &&
                        header.number(7) == null &&
                        (header.number(14)?.let { it in 0..MAX_RESPONSE.toLong() } ?: true), "invalid_header")
                    val selected = own(header.nested(13))
                    if (header.nested(13)?.number(1) == format.formatId && !selected)
                        throw SabrProtocolException("representation_changed")
                    pending[id] = Part(header, selected)
                }
                21L -> {
                    val partInput = ByteArrayInputStream(bytes)
                    val id = partInput.umpNumber()
                    val part = pending[id] ?: throw SabrProtocolException("unknown_header")
                    val media = partInput.exact(partInput.available())
                    part.received += media.size
                    verify(part.received <= MAX_RESPONSE &&
                        (part.header.number(14)?.let { part.received <= it } ?: true), "media_size")
                    if (part.own) part.data.write(media)
                }
                22L -> {
                    val partInput = ByteArrayInputStream(bytes)
                    val part = pending.remove(partInput.umpNumber()) ?: throw SabrProtocolException("unknown_media_end")
                    verify(partInput.available() == 0 && part.received > 0 &&
                        (part.header.number(14)?.let { it == part.received } ?: true), "incomplete_segment")
                    if (!part.own) continue
                    val header = part.header
                    verify(header.number(6)?.let { it == next.bytes } ?: true, "noncontiguous_bytes")
                    if (header.number(8) == 1L) {
                        verify(!next.initialized && next.bytes == 0L, "duplicate_initialization")
                        next.initialized = true
                        next.declared = true
                    } else {
                        verify(next.initialized, "missing_initialization")
                        val sequence = header.number(9) ?: throw SabrProtocolException("missing_sequence")
                        val previous = next.sequence
                        verify(sequence > 0 && (previous == null || sequence == previous + 1), "sequence_gap")
                        val time = header.nested(15)
                        val scale = time?.number(3)
                        fun millis(ticks: Long?): Long {
                            verify(ticks != null && ticks >= 0 && ticks <= Long.MAX_VALUE / 1000 &&
                                scale != null && scale > 0, "invalid_time_range")
                            return checkNotNull(ticks) * 1000 / checkNotNull(scale)
                        }
                        val start = if (time == null) header.number(11) ?: -1 else millis(time.number(1))
                        val duration = if (time == null) header.number(12) ?: -1 else millis(time.number(2))
                        verify(start >= 0 && duration in 1..120_000 && start <= format.durationMs + 2000 &&
                            start + duration <= format.durationMs + 2000 &&
                            kotlin.math.abs(start - next.endMs) <= 50, "media_time_gap")
                        next.endMs = start + duration
                        next.sequence = sequence
                        next.ranges.add(Range(start, duration, sequence))
                        if (next.ranges.size > 16) next.ranges.removeAt(0)
                    }
                    next.bytes += part.received
                    verify(next.bytes <= SABR_MAX_AUDIO_BYTES &&
                        (expectedBytes?.let { next.bytes <= it } ?: true), "audio_size_limit")
                    chunks.add(part.data.toByteArray())
                }
                35L -> {
                    val fields = SabrFields(bytes)
                    bind(fields.text(8))
                    next.backoff = fields.number(4) ?: 0
                    verify(next.backoff in 0..20_000, "backoff_limit")
                    fields.bytes(7)?.let { next.cookie = it }
                }
                57L -> {
                    val fields = SabrFields(bytes)
                    val id = fields.number(1) ?: throw SabrProtocolException("missing_context")
                    val value = fields.bytes(3) ?: throw SabrProtocolException("missing_context")
                    val scope = fields.number(2) ?: 0
                    verify(id > 0 && scope in 0..2 && value.size <= 16 * 1024, "unsupported_context")
                    if (fields.number(5) != 2L || id !in next.contexts) next.contexts[id] = Context(value, scope)
                    if (fields.number(4) == 1L) next.active.add(id)
                }
                59L -> {
                    val fields = SabrFields(bytes)
                    next.active.addAll(fields.numbers(1))
                    next.active.removeAll(fields.numbers(2).toSet())
                    fields.numbers(3).forEach { next.active.remove(it); next.contexts.remove(it) }
                }
                58L -> {
                    // Stop on any explicit status other than OK. No challenge retries or token acquisition.
                    if (SabrFields(bytes).number(1) != 1L) throw SabrProtocolException("stream_protection", true)
                }
                43L, 44L, 46L -> throw SabrProtocolException("server_refusal", true)
                47L, 48L, 49L, 50L, 51L, 52L, 53L, 56L, 62L, 65L -> Unit
                else -> throw SabrProtocolException("unsupported_ump_part")
            }
            verify(next.contexts.size <= 32 && next.active.size <= 32, "context_limit")
        }
        verify(pending.isEmpty(), "incomplete_response")
        val endSequence = next.endSequence
        val sequence = next.sequence
        if (endSequence != null && sequence != null) verify(sequence <= endSequence, "sequence_overrun")
        val endTime = next.endTime ?: format.durationMs
        val atEnd = if (endSequence == null) next.endMs >= endTime - 50
            else sequence == endSequence && next.endMs >= endTime - 2000
        next.complete = next.initialized && sequence != null && atEnd &&
            (expectedBytes == null || next.bytes == expectedBytes)
        if (atEnd && expectedBytes != null) verify(next.bytes == expectedBytes, "incomplete_audio_size")
        if (expectedBytes != null && next.bytes == expectedBytes)
            verify(next.complete, "incomplete_audio_timeline")
        noProgress = if (chunks.isEmpty()) noProgress + 1 else 0
        verify(noProgress < 3, "no_media_progress")
        awaitingResponse = false
        state = next
        return SabrBatch(chunks, payload.size.toLong(), next.endMs, next.complete, next.backoff)
    }
}
