package com.musichub.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SabrSessionTest {
    private val id = "abcdefghijk"
    private val format = AudioDelivery.Sabr(
        "https://rr1.googlevideo.com/videoplayback?expire=2000000000", 251, id, 42,
        null, 1000, "AQID", "2.20261220.00.00", "audio/webm"
    )

    private fun proto(block: SabrProto.() -> Unit) = SabrProto().apply(block).build()
    private fun SabrProto.identity(field: Int) = message(field) { number(1, 251); number(2, 42) }

    private fun part(type: Int, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        fun number(value: Int) {
            require(value in 0..16383)
            if (value < 128) write(value) else {
                write(128 or (value and 63))
                write(value shr 6)
            }
        }
        number(type)
        number(data.size)
        write(data)
    }.toByteArray()

    private fun metadata() = part(42, proto {
        text(1, id)
        identity(2)
        number(3, 1000)
        number(4, 1)
    })

    private fun segment(header: Int, init: Boolean, offset: Long, data: ByteArray): ByteArray =
        part(20, proto {
            number(1, header.toLong())
            text(2, id)
            number(6, offset)
            number(8, if (init) 1 else 0)
            if (!init) { number(9, 1); number(11, 0); number(12, 1000) }
            identity(13)
            number(14, data.size.toLong())
        }) + part(21, byteArrayOf(header.toByte()) + data) +
            part(22, byteArrayOf(header.toByte()))

    @Test fun commitsCompleteSegmentsAcrossResponses() {
        val session = SabrSession(format, 5)
        val firstRequest = SabrFields(session.requestBody())
        assertEquals(1L, firstRequest.nested(1)?.number(40))
        assertEquals(251L, firstRequest.nested(16)?.number(1))
        assertEquals(1L, firstRequest.nested(19)?.nested(1)?.number(16))
        val first = session.accept(ByteArrayInputStream(metadata() + segment(1, true, 0, byteArrayOf(1, 2))))
        assertFalse(first.complete)
        assertEquals(2L, session.bytes)
        session.requestBody()
        val second = session.accept(ByteArrayInputStream(segment(2, false, 2, byteArrayOf(3, 4, 5))))
        assertTrue(second.complete)
        assertEquals(5L, session.bytes)
        assertContentEquals(byteArrayOf(3, 4, 5), second.chunks.single())
        assertFailsWith<SabrProtocolException> { session.requestBody() }
    }

    @Test fun protectionDenialDiscardsEvenPrecedingMediaInSameResponse() {
        val session = SabrSession(format, 5)
        session.requestBody()
        val response = metadata() + segment(1, true, 0, byteArrayOf(1, 2)) +
            part(58, proto { number(1, 3) })
        val error = assertFailsWith<SabrProtocolException> { session.accept(ByteArrayInputStream(response)) }
        assertTrue(error.denied)
        assertEquals(0L, session.bytes)
        assertEquals(AccessReason.SABR_ACCESS_DENIED, error.audioAccessFailure()?.reason)
        assertTrue(error.hasTerminalAudioAccessFailure())
        assertFailsWith<SabrProtocolException> { session.requestBody() }
    }

    @Test fun pendingAttestationIsNotRetried() {
        val session = SabrSession(format, null)
        session.requestBody()
        val error = assertFailsWith<SabrProtocolException> {
            session.accept(ByteArrayInputStream(part(58, proto { number(1, 2) })))
        }
        assertTrue(error.denied)
        assertEquals(1, session.requestCount)
    }

    @Test fun rejectsIncompleteAndNoncontiguousSegments() {
        for (data in listOf(
            metadata() + segment(1, true, 0, byteArrayOf(1, 2)).dropLast(1).toByteArray(),
            metadata() + segment(1, true, 1, byteArrayOf(1, 2))
        )) {
            val session = SabrSession(format, 5)
            session.requestBody()
            assertFailsWith<SabrProtocolException> { session.accept(ByteArrayInputStream(data)) }
            assertEquals(0L, session.bytes)
        }
    }

    @Test fun refusesIncompleteAudioAtEnd() {
        val session = SabrSession(format, 6)
        session.requestBody()
        val data = metadata() + segment(1, true, 0, byteArrayOf(1, 2)) +
            segment(2, false, 2, byteArrayOf(3, 4, 5))
        assertFailsWith<SabrProtocolException> { session.accept(ByteArrayInputStream(data)) }
        assertEquals(0L, session.bytes)
    }
}
