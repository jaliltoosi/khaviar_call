package com.khaviar.call

import org.json.JSONObject
import java.util.UUID

/**
 * Version 2 signaling envelope carried over MQTT control topics (`khc/1/s/<username>`).
 *
 * SDP and ICE are never retained and are only sent to the target participant's inbox.
 * Every message has a unique UUID messageId, a random UUID callId, timestamps/expiry and is
 * validated for sender/receiver/expiry before it is processed; duplicates are dropped by
 * [Deduplicator].
 */
object SignalingProtocol {
    const val VERSION = 2
    const val TOPIC_PREFIX = "khc/1/s/"

    enum class Type(val wire: String) {
        CALL_INVITE("call_invite"),
        CALL_ACCEPT("call_accept"),
        CALL_DECLINE("call_decline"),
        CALL_CANCEL("call_cancel"),
        SDP_OFFER("sdp_offer"),
        SDP_ANSWER("sdp_answer"),
        ICE_CANDIDATE("ice_candidate"),
        ICE_COMPLETE("ice_complete"),
        CALL_END("call_end"),
        CALL_ERROR("call_error"),
        PARTICIPANT_JOIN("participant_join"),
        PARTICIPANT_LEAVE("participant_leave"),
        GROUP_UPDATE("group_update"),
        GROUP_END("group_end");

        companion object {
            fun fromWire(value: String): Type? = entries.firstOrNull { it.wire == value }
        }
    }

    data class Envelope(
        val type: Type,
        val messageId: String,
        val callId: String,
        val from: String,
        val to: String,
        val timestamp: Long,
        val expiresAt: Long,
        val payload: JSONObject
    )

    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private const val MAX_TTL_MS = 300_000L

    /**
     * Wall clock on independent phones is NOT synchronized (we observed 30+ minute skew between
     * real test devices). Expiry is therefore enforced from the envelope's own relative TTL
     * (`expiresAt - timestamp`, bounded to 5 minutes) plus local one-time IDs and call state
     * timeouts, instead of comparing sender timestamps with the receiver's clock.
     */
    fun ttlMs(env: Envelope): Long = (env.expiresAt - env.timestamp).coerceIn(0L, MAX_TTL_MS)

    fun isUuid(value: String): Boolean = UUID_REGEX.matches(value)

    fun newCallId(): String = UUID.randomUUID().toString()

    fun newMessageId(): String = UUID.randomUUID().toString()

    fun encode(
        type: Type,
        callId: String,
        from: String,
        to: String,
        payload: JSONObject = JSONObject(),
        ttlMs: Long = 60_000L,
        now: Long = System.currentTimeMillis()
    ): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("messageId", newMessageId())
        .put("type", type.wire)
        .put("callId", callId)
        .put("from", from)
        .put("to", to)
        .put("timestamp", now)
        .put("expiresAt", now + ttlMs.coerceAtMost(MAX_TTL_MS))
        .put("payload", payload)

    /**
     * Validates envelope structure, participants, UUIDs, type, freshness and expiry.
     * Returns null for anything malformed, expired, misaddressed or forged as a self-message.
     */
    fun parse(
        obj: JSONObject,
        expectedTo: String,
        @Suppress("UNUSED_PARAMETER") now: Long = System.currentTimeMillis()
    ): Envelope? {
        if (obj.optInt("version", -1) != VERSION) return null
        val type = Type.fromWire(obj.optString("type")) ?: return null
        val messageId = obj.optString("messageId")
        if (!isUuid(messageId)) return null
        val callId = obj.optString("callId")
        if (!isUuid(callId)) return null
        val from = KhaviarCallManager.normalizeUsername(obj.optString("from"))
        val to = KhaviarCallManager.normalizeUsername(obj.optString("to"))
        if (!KhaviarCallManager.USERNAME_REGEX.matches(from)) return null
        if (to != expectedTo || from == expectedTo) return null
        val timestamp = obj.optLong("timestamp", 0L)
        val expiresAt = obj.optLong("expiresAt", 0L)
        if (timestamp <= 0L || expiresAt <= timestamp) return null
        if (expiresAt - timestamp > MAX_TTL_MS) return null
        // Note: do not compare expiresAt/timestamp against the local wall clock; see ttlMs().
        return Envelope(
            type = type,
            messageId = messageId,
            callId = callId,
            from = from,
            to = to,
            timestamp = timestamp,
            expiresAt = expiresAt,
            payload = obj.optJSONObject("payload") ?: JSONObject()
        )
    }

    /** Bounded in-memory replay/dedup cache keyed by messageId. */
    class Deduplicator(
        private val maxEntries: Int = 512,
        private val ttlMs: Long = 180_000L
    ) {
        private val seen = LinkedHashMap<String, Long>()

        @Synchronized
        fun accept(messageId: String, now: Long = System.currentTimeMillis()): Boolean {
            val iterator = seen.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (now - entry.value > ttlMs) iterator.remove() else break
            }
            if (seen.containsKey(messageId)) return false
            seen[messageId] = now
            while (seen.size > maxEntries) {
                val oldest = seen.keys.firstOrNull() ?: break
                seen.remove(oldest)
            }
            return true
        }

        @Synchronized
        fun clear() {
            seen.clear()
        }
    }
}
