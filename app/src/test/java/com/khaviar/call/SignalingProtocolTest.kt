package com.khaviar.call

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalingProtocolTest {
    private val callId = SignalingProtocol.newCallId()

    private fun envelope(
        type: SignalingProtocol.Type = SignalingProtocol.Type.CALL_INVITE,
        from: String = "alice_1",
        to: String = "bob_2",
        ttlMs: Long = 37_000L,
        now: Long = 1_790_000_000_000L
    ): JSONObject = SignalingProtocol.encode(
        type,
        callId,
        from,
        to,
        JSONObject().put("name", "Alice"),
        ttlMs,
        now
    )

    @Test
    fun roundTripWithHostileClockSkewIsAccepted() {
        val raw = envelope(now = 1_790_000_000_000L)
        val parsed = SignalingProtocol.parse(raw, "bob_2", now = 1_790_000_000_000L + 6 * 3600_000L)
        assertNotNull(parsed)
        assertEquals(SignalingProtocol.Type.CALL_INVITE, parsed!!.type)
        assertEquals(callId, parsed.callId)
        assertEquals("alice_1", parsed.from)
        assertEquals("bob_2", parsed.to)
        assertEquals(37_000L, SignalingProtocol.ttlMs(parsed))
        assertEquals("Alice", parsed.payload.optString("name"))
    }

    @Test
    fun rejectsMalformedVersionIdsAndTtl() {
        val badVersion = envelope().put("version", 1)
        assertNull(SignalingProtocol.parse(badVersion, "bob_2"))

        val badMessageId = envelope().put("messageId", "not-a-uuid")
        assertNull(SignalingProtocol.parse(badMessageId, "bob_2"))

        val badCallId = envelope().put("callId", "1234")
        assertNull(SignalingProtocol.parse(badCallId, "bob_2"))

        val invalidTtl = envelope().apply { put("expiresAt", getLong("timestamp") + 301_000L) }
        assertNull(SignalingProtocol.parse(invalidTtl, "bob_2"))

        val reversedTimes = envelope().apply { put("expiresAt", getLong("timestamp") - 1L) }
        assertNull(SignalingProtocol.parse(reversedTimes, "bob_2"))

        val unknownType = envelope().put("type", "audio_frame")
        assertNull(SignalingProtocol.parse(unknownType, "bob_2"))
    }

    @Test
    fun rejectsWrongRecipientSenderAndSelfMessages() {
        val raw = envelope()
        assertNull(SignalingProtocol.parse(raw, "carol_3"))
        assertNull(SignalingProtocol.parse(envelope(from = "bob_2"), "bob_2"))
        assertNull(SignalingProtocol.parse(envelope(to = "BAD NAME"), "BAD NAME"))
        assertNull(SignalingProtocol.parse(envelope(from = "A"), "bob_2"))
    }

    @Test
    fun allMessageTypesRoundTrip() {
        for (type in SignalingProtocol.Type.entries) {
            val raw = envelope(type = type)
            val parsed = SignalingProtocol.parse(raw, "bob_2")
            assertNotNull("type ${type.wire}", parsed)
            assertEquals(type, parsed!!.type)
        }
    }

    @Test
    fun deduplicatorDropsReplaysButAcceptsUniqueIds() {
        val dedup = SignalingProtocol.Deduplicator(maxEntries = 2, ttlMs = 10_000L)
        val a = SignalingProtocol.newMessageId()
        val b = SignalingProtocol.newMessageId()
        val c = SignalingProtocol.newMessageId()
        assertTrue(dedup.accept(a, 1000L))
        assertFalse(dedup.accept(a, 1001L))
        assertTrue(dedup.accept(b, 1002L))
        assertTrue(dedup.accept(c, 1003L))
        // a was evicted (maxEntries=2) -> treated as new, bound remains bounded
        assertTrue(dedup.accept(a, 1004L))
        // expired entries are purged
        assertTrue(dedup.accept(b, 20_000L))
    }
}
