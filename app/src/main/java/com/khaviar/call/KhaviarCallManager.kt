package com.khaviar.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.khaviar.call.webrtc.DirectPathType
import com.khaviar.call.webrtc.MediaConnectionState
import com.khaviar.call.webrtc.MediaFailureCode
import com.khaviar.call.webrtc.MeshCallManager
import org.webrtc.AudioTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

enum class BrokerState { CONNECTING, CONNECTED, RECONNECTING, DISCONNECTED }
enum class LoginError { INVALID_USERNAME, TAKEN, NETWORK, TIMEOUT }
enum class Notice { USER_OFFLINE, MIC_UNAVAILABLE, ALREADY_IN_CALL, RELAY_UNAVAILABLE, GROUP_NEEDS_TWO }
enum class CallDirection { OUTGOING, INCOMING }
enum class CallPhase { RINGING, CONNECTED, ENDED }
enum class EndReason {
    ENDED, DECLINED, BUSY, NO_ANSWER, CANCELLED, MISSED, CONNECTION_LOST, AUDIO_ERROR, PEER_OFFLINE,
    DIRECT_CONNECTION_FAILED
}
enum class GroupMemberState { INVITED, JOINED, DECLINED, LEFT, MISSED, BUSY }

data class OnlineUser(val username: String, val displayName: String, val lastSeenAt: Long)

/** One participant of a group call. The roster includes the local user as well. */
data class CallMember(
    val username: String,
    val displayName: String,
    val state: GroupMemberState
)

data class CallInfo(
    val callId: String,
    val peerUsername: String,
    val peerName: String,
    val direction: CallDirection,
    val phase: CallPhase,
    val connectedAt: Long = 0L,
    val endReason: EndReason? = null,
    val muted: Boolean = false,
    val speakerOn: Boolean = false,
    val isGroup: Boolean = false,
    val members: List<CallMember> = emptyList(),
    val mediaState: MediaConnectionState? = null,
    val mediaPath: String? = null,
    val mediaError: String? = null
) {
    val joinedCount: Int get() = members.count { it.state == GroupMemberState.JOINED }
    val pendingInvites: Int get() = members.count { it.state == GroupMemberState.INVITED }
}

/**
 * Application-level call client.
 *
 * Control plane: a public MQTT-over-WSS relay carries presence, call signaling v2 (UUID callId,
 * message IDs, expiry, dedup) and group roster coordination. Media plane: direct WebRTC peer
 * connections (DTLS-SRTP, Opus, ICE/STUN only, no TURN, no SFU, no MQTT audio). Two-party and
 * group calls use the same full-mesh media manager. Usernames are made unique with a retained
 * claim per username under [TOPIC_ROOT].
 */
class KhaviarCallManager(
    context: Context,
    installSecret: String,
    private val listener: Listener
) {
    interface Listener {
        fun onBrokerState(state: BrokerState)
        fun onLoginResult(success: Boolean, username: String?, displayName: String?, error: LoginError?)
        fun onUsersChanged(users: List<OnlineUser>)
        fun onCallChanged(call: CallInfo?)
        fun onAudioLevel(level: Float)
        fun onNotice(notice: Notice)
    }

    companion object {
        private const val TAG = "KhaviarCall"

        /**
         * Secure WebSocket endpoint of an MQTT 3.1.1/5 broker. The default is HiveMQ's public
         * broker (fine for testing and personal use). Point this to your own broker with
         * authentication for a private production deployment.
         */
        const val BROKER_URL = "wss://broker.hivemq.com:8884/mqtt"

        const val TOPIC_ROOT = "khc/1"
        /** Maximum number of participants in one group call (including the caller). */
        const val MAX_GROUP_MEMBERS = 8
        private const val CLAIM_PREFIX = "$TOPIC_ROOT/r/"
        private const val PRESENCE_PREFIX = "$TOPIC_ROOT/p/"
        private const val INBOX_PREFIX = SignalingProtocol.TOPIC_PREFIX
        private const val QUERY_TOPIC = "$TOPIC_ROOT/q"
        private const val PRESENCE_WILDCARD = "$TOPIC_ROOT/p/+"

        private const val PRESENCE_INTERVAL_SECONDS = 5
        private const val PRESENCE_TTL_MS = 22_000L
        private const val RING_TIMEOUT_MS = 35_000L
        private const val ENDED_OVERLAY_MS = 1_700L
        private const val RECONNECT_DELAY_MS = 2_000L

        val USERNAME_REGEX = Regex("^[a-z0-9_]{3,20}$")
        private const val HEX = "0123456789abcdef"
        private val RNG = SecureRandom()

        fun normalizeUsername(raw: String): String = raw.trim().lowercase(Locale.ROOT)

        fun sanitizeDisplayName(raw: String, fallback: String): String {
            val cleaned = raw.trim().filter { !it.isISOControl() }.take(32).trim()
            return cleaned.ifBlank { fallback }
        }

        fun randomHex(bytes: Int): String {
            val data = ByteArray(bytes)
            RNG.nextBytes(data)
            val out = StringBuilder(bytes * 2)
            for (b in data) {
                val v = b.toInt() and 0xFF
                out.append(HEX[v ushr 4])
                out.append(HEX[v and 0x0F])
            }
            return out.toString()
        }

        fun sha256Hex(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val out = StringBuilder(digest.size * 2)
            for (b in digest) {
                val v = b.toInt() and 0xFF
                out.append(HEX[v ushr 4])
                out.append(HEX[v and 0x0F])
            }
            return out.toString()
        }
    }

    private data class PresenceEntry(
        val username: String,
        val displayName: String,
        val sessionId: String,
        val lastSeenAt: Long
    )

    private data class Claim(val owner: String, val displayName: String, val updatedAt: Long)

    private class RelayTimeoutException : Exception()

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ownerHash = sha256Hex(installSecret)
    private val sessionId = randomHex(6)
    private val subAckWaiters = mutableMapOf<Int, CompletableDeferred<Unit>>()

    private var stopped = false
    private var generation = 0
    private var mqtt: MqttOverWs? = null
    private var brokerState = BrokerState.DISCONNECTED
    private var reconnectJob: Job? = null
    private var pingJob: Job? = null
    private var onlineJob: Job? = null
    private var loginJob: Job? = null
    private var loginTarget: String? = null
    private var claimInbox: Channel<ByteArray>? = null
    private var claimTopic: String? = null

    private var loggedIn = false
    private var username = ""
    private var displayName = ""
    private val presence = LinkedHashMap<String, PresenceEntry>()
    private var lastEmittedUsers: List<OnlineUser> = emptyList()

    private var currentCall: CallInfo? = null
    private var mesh: MeshCallManager? = null
    private var mediaCallId: String = ""
    private val signalingDedup = SignalingProtocol.Deduplicator()
    private val peerMediaStates = HashMap<String, MediaConnectionState>()
    private val peerPaths = HashMap<String, DirectPathType>()
    private var mediaConnectJob: Job? = null
    private var alert: IncomingAlert? = null
    private var callTimeoutJob: Job? = null
    private var clearCallJob: Job? = null

    // ------------------------------------------------------------- lifecycle

    fun start() {
        if (stopped) return
        if (mqtt != null || reconnectJob?.isActive == true) return
        connectBroker()
    }

    fun stop() {
        if (stopped) return
        val wasLoggedIn = loggedIn
        val call = currentCall
        if (wasLoggedIn && call != null) {
            try { sendExitSignals(call) } catch (_: Throwable) {}
        }
        if (wasLoggedIn) {
            try { publishOffline() } catch (_: Throwable) {}
        }
        stopped = true
        generation++
        reconnectJob?.cancel(); reconnectJob = null
        pingJob?.cancel(); pingJob = null
        onlineJob?.cancel(); onlineJob = null
        loginJob?.cancel(); loginJob = null
        callTimeoutJob?.cancel(); callTimeoutJob = null
        clearCallJob?.cancel(); clearCallJob = null
        subAckWaiters.clear()
        claimInbox?.close()
        claimInbox = null
        claimTopic = null
        loginTarget = null
        stopAlert()
        releaseMedia()
        currentCall = null
        val client = mqtt
        mqtt = null
        try { client?.stop() } catch (_: Throwable) {}
        loggedIn = false
        scope.cancel()
    }

    // ------------------------------------------------------------ connection

    private fun connectBroker() {
        if (stopped) return
        reconnectJob?.cancel()
        reconnectJob = null
        val gen = ++generation
        pingJob?.cancel(); pingJob = null
        subAckWaiters.clear()
        claimInbox = null
        claimTopic = null
        val old = mqtt
        mqtt = null
        try { old?.stop() } catch (_: Throwable) {}
        brokerState = if (loggedIn) BrokerState.RECONNECTING else BrokerState.CONNECTING
        listener.onBrokerState(brokerState)
        val client = MqttOverWs(
            url = BROKER_URL,
            clientId = "khc_" + randomHex(8),
            keepAliveSeconds = 30,
            onConnected = {
                mainHandler.post { if (!stopped && gen == generation) onBrokerConnected() }
            },
            onDisconnected = { reason ->
                mainHandler.post { if (!stopped && gen == generation) onBrokerLost(reason) }
            },
            onMessage = { topic, payload, retained ->
                if (!stopped && gen == generation) {
                    mainHandler.post {
                        if (!stopped && gen == generation) handleMessage(topic, payload, retained)
                    }
                }
            },
            onSubAck = { id ->
                mainHandler.post {
                    if (!stopped && gen == generation) {
                        subAckWaiters.remove(id)?.complete(Unit)
                    }
                }
            }
        )
        mqtt = client
        client.connect()
    }

    private fun onBrokerConnected() {
        brokerState = BrokerState.CONNECTED
        listener.onBrokerState(brokerState)
        startPingLoop()
        if (loggedIn) {
            subscribeOnlineTopics()
            publishPresence()
            requestPresence()
        }
    }

    private fun onBrokerLost(reason: String) {
        Log.w(TAG, "Relay disconnected: $reason")
        pingJob?.cancel(); pingJob = null
        mqtt = null
        brokerState = BrokerState.RECONNECTING
        listener.onBrokerState(brokerState)

        val target = loginTarget
        if (target != null) {
            loginTarget = null
            loginJob?.cancel(); loginJob = null
            subAckWaiters.clear()
            claimInbox = null
            claimTopic = null
            listener.onLoginResult(false, null, null, LoginError.NETWORK)
        }

        if (loggedIn) {
            val c = currentCall
            if (c != null) {
                when {
                    c.phase == CallPhase.RINGING && c.direction == CallDirection.INCOMING ->
                        endActiveCall(EndReason.CANCELLED, showEnded = false)
                    c.phase == CallPhase.CONNECTED || c.phase == CallPhase.RINGING ->
                        endActiveCall(EndReason.CONNECTION_LOST, showEnded = true)
                }
            }
            clearUsers(notifyAlways = true)
        }
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (stopped) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(RECONNECT_DELAY_MS)
            if (!stopped) connectBroker()
        }
    }

    private fun startPingLoop() {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                delay(10_000)
                if (brokerState == BrokerState.CONNECTED) mqtt?.ping()
            }
        }
    }

    // ------------------------------------------------------------------ login

    fun login(rawUsername: String, rawDisplayName: String) {
        if (stopped) return
        val uname = normalizeUsername(rawUsername)
        if (!USERNAME_REGEX.matches(uname)) {
            listener.onLoginResult(false, null, null, LoginError.INVALID_USERNAME)
            return
        }
        if (loggedIn) return
        if (brokerState != BrokerState.CONNECTED || mqtt == null) {
            listener.onLoginResult(false, null, null, LoginError.NETWORK)
            return
        }
        val dname = sanitizeDisplayName(rawDisplayName, uname)
        loginJob?.cancel()
        loginJob = null
        claimInbox?.close()
        claimInbox = null
        claimTopic = null
        loginTarget = uname
        val topic = CLAIM_PREFIX + uname

        loginJob = scope.launch {
            try {
                if (brokerState != BrokerState.CONNECTED) throw RelayTimeoutException()
                val existing = readRetainedClaim(topic)
                if (existing != null && existing.owner != ownerHash) {
                    if (loginTarget == uname) {
                        loginTarget = null
                        listener.onLoginResult(false, null, null, LoginError.TAKEN)
                    }
                    return@launch
                }
                if (existing == null) {
                    // Nothing retained yet: publish our claim, then re-read the retained value
                    // to confirm that the broker stored us (and not someone claiming concurrently).
                    publishClaim(topic, dname)
                    delay(250)
                    val verify = readRetainedClaim(topic)
                    if (verify == null) {
                        if (loginTarget == uname) {
                            loginTarget = null
                            listener.onLoginResult(false, null, null, LoginError.TIMEOUT)
                        }
                        return@launch
                    }
                    if (verify.owner != ownerHash) {
                        if (loginTarget == uname) {
                            loginTarget = null
                            listener.onLoginResult(false, null, null, LoginError.TAKEN)
                        }
                        return@launch
                    }
                } else {
                    // Returning user on this installation: refresh the display name on the claim.
                    publishClaim(topic, dname)
                }

                if (brokerState != BrokerState.CONNECTED) throw RelayTimeoutException()
                username = uname
                displayName = dname
                loggedIn = true
                loginTarget = null
                claimInbox = null
                claimTopic = null
                mqtt?.unsubscribe(topic)
                enterOnline()
                listener.onLoginResult(true, uname, dname, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RelayTimeoutException) {
                if (loginTarget == uname) {
                    loginTarget = null
                    listener.onLoginResult(false, null, null, LoginError.TIMEOUT)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Login failed", e)
                if (loginTarget == uname) {
                    loginTarget = null
                    listener.onLoginResult(false, null, null, LoginError.NETWORK)
                }
            }
        }
    }

    private suspend fun readRetainedClaim(topic: String): Claim? {
        val client = mqtt ?: throw RelayTimeoutException()
        val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        claimInbox = inbox
        claimTopic = topic
        try {
            val ack = CompletableDeferred<Unit>()
            val subId = client.subscribe(topic)
            if (subId < 0) throw RelayTimeoutException()
            subAckWaiters[subId] = ack
            try {
                val acked = withTimeoutOrNull(4_000) { ack.await() }
                if (acked == null) throw RelayTimeoutException()
                val first = withTimeoutOrNull(850) { inbox.receive() }
                return first?.let { parseClaim(it) }
            } finally {
                subAckWaiters.remove(subId)
            }
        } finally {
            if (claimInbox === inbox) {
                claimInbox = null
                claimTopic = null
            }
        }
    }

    private fun parseClaim(payload: ByteArray): Claim = try {
        val obj = JSONObject(String(payload, Charsets.UTF_8))
        Claim(
            owner = obj.optString("o"),
            displayName = sanitizeDisplayName(obj.optString("n"), ""),
            updatedAt = obj.optLong("t")
        )
    } catch (_: Throwable) {
        Claim("", "", 0L)
    }

    private fun publishClaim(topic: String, name: String) {
        val obj = JSONObject()
            .put("o", ownerHash)
            .put("n", name)
            .put("t", System.currentTimeMillis())
        mqtt?.publish(topic, obj.toString().toByteArray(Charsets.UTF_8), retained = true)
    }

    fun logout() {
        if (!loggedIn) return
        loginJob?.cancel(); loginJob = null
        loginTarget = null
        claimInbox = null
        claimTopic = null

        val c = currentCall
        if (c != null) {
            try { sendExitSignals(c) } catch (_: Throwable) {}
            val reason = if (c.direction == CallDirection.INCOMING && c.phase == CallPhase.RINGING) {
                EndReason.DECLINED
            } else {
                EndReason.CANCELLED
            }
            endActiveCall(reason, showEnded = false)
        }

        publishOffline()
        onlineJob?.cancel(); onlineJob = null
        val m = mqtt
        if (brokerState == BrokerState.CONNECTED && m != null) {
            m.unsubscribe(PRESENCE_WILDCARD)
            m.unsubscribe(INBOX_PREFIX + username)
            m.unsubscribe(QUERY_TOPIC)
        }
        loggedIn = false
        username = ""
        displayName = ""
        clearUsers(notifyAlways = true)
        listener.onCallChanged(null)
    }

    // --------------------------------------------------------------- presence

    private fun enterOnline() {
        clearUsers(notifyAlways = true)
        subscribeOnlineTopics()
        publishPresence()
        requestPresence()
        startOnlineLoop()
    }

    private fun subscribeOnlineTopics() {
        val m = mqtt ?: return
        m.subscribe(PRESENCE_WILDCARD, qos = 1)
        m.subscribe(INBOX_PREFIX + username, qos = 1)
        m.subscribe(QUERY_TOPIC, qos = 0)
    }

    private fun startOnlineLoop() {
        onlineJob?.cancel()
        onlineJob = scope.launch {
            var tick = 0
            while (isActive && loggedIn) {
                delay(1_000)
                if (brokerState == BrokerState.CONNECTED) {
                    tick++
                    if (tick >= PRESENCE_INTERVAL_SECONDS) {
                        tick = 0
                        publishPresence()
                    }
                } else {
                    tick = 0
                }
                prunePresence()
            }
        }
    }

    private fun publishPresence() {
        if (!loggedIn || brokerState != BrokerState.CONNECTED) return
        val obj = JSONObject()
            .put("o", 1)
            .put("s", sessionId)
            .put("d", displayName)
            .put("t", System.currentTimeMillis())
        mqtt?.publish(PRESENCE_PREFIX + username, obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun publishOffline() {
        if (!loggedIn || brokerState != BrokerState.CONNECTED) return
        val obj = JSONObject().put("o", 0).put("s", sessionId)
        mqtt?.publish(PRESENCE_PREFIX + username, obj.toString().toByteArray(Charsets.UTF_8))
    }

    fun refreshUsers() {
        if (loggedIn && brokerState == BrokerState.CONNECTED) requestPresence()
    }

    private fun requestPresence() {
        if (!loggedIn || brokerState != BrokerState.CONNECTED) return
        val obj = JSONObject().put("from", username).put("ts", System.currentTimeMillis())
        mqtt?.publish(QUERY_TOPIC, obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun handleQuery(payload: ByteArray) {
        if (!loggedIn || brokerState != BrokerState.CONNECTED) return
        val from = try {
            normalizeUsername(JSONObject(String(payload, Charsets.UTF_8)).optString("from"))
        } catch (_: Throwable) {
            return
        }
        if (!USERNAME_REGEX.matches(from) || from == username) return
        scope.launch {
            delay(RNG.nextInt(250).toLong())
            if (loggedIn && brokerState == BrokerState.CONNECTED) publishPresence()
        }
    }

    private fun handlePresence(user: String, payload: ByteArray) {
        if (!USERNAME_REGEX.matches(user) || user == username) return
        if (payload.isEmpty()) {
            if (presence.remove(user) != null) {
                emitUsers()
                onPeerBecameOffline(user)
            }
            return
        }
        val obj = try {
            JSONObject(String(payload, Charsets.UTF_8))
        } catch (_: Throwable) {
            return
        }
        val sid = obj.optString("s")
        if (obj.optInt("o", 1) == 0) {
            val existing = presence[user]
            if (existing != null && (sid.isEmpty() || existing.sessionId == sid)) {
                presence.remove(user)
                emitUsers()
                onPeerBecameOffline(user)
            }
            return
        }
        val name = sanitizeDisplayName(obj.optString("d"), user)
        presence[user] = PresenceEntry(user, name, sid, System.currentTimeMillis())
        emitUsers()
    }

    private fun prunePresence() {
        val now = System.currentTimeMillis()
        val iterator = presence.entries.iterator()
        val removed = ArrayList<String>()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (now - entry.lastSeenAt > PRESENCE_TTL_MS) {
                iterator.remove()
                removed.add(entry.username)
            }
        }
        if (removed.isNotEmpty()) {
            emitUsers()
            for (user in removed) onPeerBecameOffline(user)
        }
    }

    /**
     * Called whenever a listed user disappears (explicit offline heartbeat or presence TTL expiry).
     * Any call involving that user is cancelled immediately instead of waiting for ring timeout
     * or talking into a dead connection.
     */
    private fun onPeerBecameOffline(user: String) {
        val call = currentCall ?: return
        if (call.phase == CallPhase.ENDED) return
        if (call.isGroup) {
            onGroupPeerOffline(call, user)
            return
        }
        if (call.peerUsername != user) return
        when {
            call.phase == CallPhase.ENDED -> return
            call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING -> {
                // Caller vanished before we answered; stop ringing quietly.
                endActiveCall(EndReason.CANCELLED, showEnded = false)
            }
            call.direction == CallDirection.OUTGOING && call.phase == CallPhase.RINGING -> {
                // Callee is no longer online; no point in ringing for the rest of the timeout.
                endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            }
            call.phase == CallPhase.CONNECTED -> {
                endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            }
        }
    }

    private fun emitUsers() {
        val list = presence.values
            .sortedBy { it.username }
            .map { OnlineUser(it.username, it.displayName, it.lastSeenAt) }
        var changed = list.size != lastEmittedUsers.size
        if (!changed) {
            for (i in list.indices) {
                if (list[i].username != lastEmittedUsers[i].username ||
                    list[i].displayName != lastEmittedUsers[i].displayName
                ) {
                    changed = true
                    break
                }
            }
        }
        lastEmittedUsers = list
        if (changed) listener.onUsersChanged(list)
    }

    private fun clearUsers(notifyAlways: Boolean) {
        presence.clear()
        val hadUsers = lastEmittedUsers.isNotEmpty()
        lastEmittedUsers = emptyList()
        if (hadUsers || notifyAlways) listener.onUsersChanged(emptyList())
    }

    // --------------------------------------------------------------- messages

    private fun handleMessage(topic: String, payload: ByteArray, retained: Boolean) {
        if (claimTopic != null && topic == claimTopic) {
            claimInbox?.trySend(payload)
            return
        }
        if (!loggedIn) return
        when {
            topic.startsWith(PRESENCE_PREFIX) -> handlePresence(topic.removePrefix(PRESENCE_PREFIX), payload)
            topic == QUERY_TOPIC -> handleQuery(payload)
            topic == INBOX_PREFIX + username -> handleSignal(payload)
        }
    }

    /** Sends a v2 signaling envelope to [to] over MQTT at QoS 1; signaling is never retained. */
    private fun sendSignaling(
        type: SignalingProtocol.Type,
        callId: String,
        to: String,
        payload: JSONObject = JSONObject(),
        ttlMs: Long = 60_000L
    ): Boolean {
        if (!loggedIn || brokerState != BrokerState.CONNECTED || !USERNAME_REGEX.matches(to)) {
            Log.w(TAG, "Cannot send ${type.wire}: loggedIn=$loggedIn broker=$brokerState to=$to")
            return false
        }
        val envelope = SignalingProtocol.encode(type, callId, username, to, payload, ttlMs)
        val sent = mqtt?.publish(
            INBOX_PREFIX + to,
            envelope.toString().toByteArray(Charsets.UTF_8),
            retained = false,
            qos = 1
        ) ?: false
        Log.d(TAG, "Signaling send ${type.wire} -> $to call=$callId sent=$sent")
        return sent
    }

    private fun handleSignal(payload: ByteArray) {
        val obj = try {
            JSONObject(String(payload, Charsets.UTF_8))
        } catch (_: Throwable) {
            return
        }
        val env = SignalingProtocol.parse(obj, username)
        if (env == null) {
            Log.w(
                TAG,
                "Signaling rejected: version=${obj.optInt("version")} type=${obj.optString("type")} " +
                    "from=${obj.optString("from")} to=${obj.optString("to")} call=${obj.optString("callId")}"
            )
            return
        }
        if (!signalingDedup.accept(env.messageId)) {
            Log.d(TAG, "Duplicate signaling dropped ${env.type.wire} id=${env.messageId}")
            return
        }
        Log.d(TAG, "Signaling recv ${env.type.wire} from=${env.from} call=${env.callId} ttl=${SignalingProtocol.ttlMs(env)}")
        when (env.type) {
            SignalingProtocol.Type.CALL_INVITE -> onCallInvite(env)
            SignalingProtocol.Type.CALL_ACCEPT -> onCallAccept(env)
            SignalingProtocol.Type.CALL_DECLINE -> onCallDecline(env)
            SignalingProtocol.Type.CALL_CANCEL -> onCallCancel(env)
            SignalingProtocol.Type.SDP_OFFER -> onSdpOffer(env)
            SignalingProtocol.Type.SDP_ANSWER -> onSdpAnswer(env)
            SignalingProtocol.Type.ICE_CANDIDATE -> onIceCandidate(env)
            SignalingProtocol.Type.ICE_COMPLETE -> onIceComplete(env)
            SignalingProtocol.Type.CALL_END -> onCallEnd(env)
            SignalingProtocol.Type.CALL_ERROR -> onCallError(env)
            SignalingProtocol.Type.PARTICIPANT_JOIN -> onParticipantJoin(env)
            SignalingProtocol.Type.PARTICIPANT_LEAVE -> onParticipantLeave(env)
            SignalingProtocol.Type.GROUP_UPDATE -> onGroupUpdateMsg(env)
            SignalingProtocol.Type.GROUP_END -> onGroupEndMsg(env)
        }
    }

    // ------------------------------------------------------------------ calls

    private fun clearEndedOverlayIfNeeded(): Boolean {
        val existing = currentCall ?: return true
        if (existing.phase == CallPhase.ENDED) {
            clearCallJob?.cancel(); clearCallJob = null
            currentCall = null
            listener.onCallChanged(null)
            return true
        }
        return false
    }

    fun placeCall(rawUsername: String) {
        val peer = normalizeUsername(rawUsername)
        if (!loggedIn || !USERNAME_REGEX.matches(peer) || peer == username) return
        if (brokerState != BrokerState.CONNECTED) {
            listener.onNotice(Notice.RELAY_UNAVAILABLE)
            return
        }
        if (!hasMicPermission()) {
            listener.onNotice(Notice.MIC_UNAVAILABLE)
            return
        }
        if (!clearEndedOverlayIfNeeded()) {
            listener.onNotice(Notice.ALREADY_IN_CALL)
            return
        }
        val now = System.currentTimeMillis()
        val entry = presence[peer]
        if (entry == null || now - entry.lastSeenAt > PRESENCE_TTL_MS) {
            if (entry != null) {
                presence.remove(peer)
                emitUsers()
            }
            listener.onNotice(Notice.USER_OFFLINE)
            return
        }

        val callId = SignalingProtocol.newCallId()
        val call = CallInfo(
            callId = callId,
            peerUsername = peer,
            peerName = entry.displayName,
            direction = CallDirection.OUTGOING,
            phase = CallPhase.RINGING
        )
        signalingDedup.clear()
        currentCall = call
        listener.onCallChanged(call)
        Log.i(TAG, "placeCall peer=$peer call=$callId")

        val invite = JSONObject()
            .put("name", displayName)
            .put("media", "audio")
            .put("codec", "opus")
            .put("group", false)
        if (!sendSignaling(SignalingProtocol.Type.CALL_INVITE, callId, peer, invite, RING_TIMEOUT_MS + 2_000)) {
            endActiveCall(EndReason.CONNECTION_LOST, showEnded = true)
            return
        }
        CallForegroundService.start(appContext, callId)
        armRingTimeout(callId)
    }

    fun acceptCall() {
        val call = currentCall ?: return
        if (call.direction != CallDirection.INCOMING || call.phase != CallPhase.RINGING) return
        if (brokerState != BrokerState.CONNECTED) {
            listener.onNotice(Notice.RELAY_UNAVAILABLE)
            endActiveCall(EndReason.CANCELLED, showEnded = false)
            return
        }
        if (!hasMicPermission()) {
            listener.onNotice(Notice.MIC_UNAVAILABLE)
            declineCall()
            return
        }
        callTimeoutJob?.cancel(); callTimeoutJob = null
        stopAlert()
        signalingDedup.clear()
        if (ensureMesh() == null) {
            if (call.isGroup) sendParticipantLeave(call)
            endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
            return
        }
        if (call.isGroup) {
            val connected = call.copy(
                phase = CallPhase.CONNECTED,
                connectedAt = System.currentTimeMillis(),
                mediaState = MediaConnectionState.CONNECTING,
                members = call.members.map {
                    if (it.username == username) it.copy(state = GroupMemberState.JOINED) else it
                }
            )
            currentCall = connected
            listener.onCallChanged(connected)
            CallForegroundService.start(appContext, connected.callId)
            sendSignaling(
                SignalingProtocol.Type.CALL_ACCEPT,
                connected.callId,
                connected.peerUsername,
                JSONObject().put("media", "audio")
            )
            val joinPayload = JSONObject().put("name", displayName)
            for (member in connected.members) {
                if (member.username == username || member.username == connected.peerUsername) continue
                if (member.state == GroupMemberState.JOINED) {
                    sendSignaling(SignalingProtocol.Type.PARTICIPANT_JOIN, connected.callId, member.username, joinPayload)
                }
            }
            return
        }
        val connected = call.copy(
            phase = CallPhase.CONNECTED,
            connectedAt = System.currentTimeMillis(),
            mediaState = MediaConnectionState.CONNECTING
        )
        currentCall = connected
        listener.onCallChanged(connected)
        CallForegroundService.start(appContext, connected.callId)
        sendSignaling(
            SignalingProtocol.Type.CALL_ACCEPT,
            connected.callId,
            connected.peerUsername,
            JSONObject().put("media", "audio")
        )
        armMediaConnectTimeout(connected.callId)
    }

    fun declineCall() {
        val call = currentCall ?: return
        if (call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING) {
            sendSignaling(
                SignalingProtocol.Type.CALL_DECLINE,
                call.callId,
                call.peerUsername,
                JSONObject().put("reason", "declined")
            )
            endActiveCall(EndReason.DECLINED, showEnded = false)
        } else {
            hangup()
        }
    }

    fun hangup() {
        val call = currentCall ?: return
        when {
            call.phase == CallPhase.ENDED -> clearEndedCall(call.callId)
            call.isGroup -> hangupGroup(call)
            call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING -> declineCall()
            call.phase == CallPhase.RINGING -> {
                sendSignaling(
                    SignalingProtocol.Type.CALL_CANCEL,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "cancel")
                )
                endActiveCall(EndReason.CANCELLED, showEnded = false)
            }
            call.phase == CallPhase.CONNECTED -> {
                sendSignaling(
                    SignalingProtocol.Type.CALL_END,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "ended")
                )
                endActiveCall(EndReason.ENDED, showEnded = true)
            }
        }
    }

    fun setMuted(value: Boolean) {
        val call = currentCall ?: return
        if (call.phase != CallPhase.CONNECTED && call.phase != CallPhase.RINGING) return
        val updated = call.copy(muted = value)
        currentCall = updated
        mesh?.setMuted(value)
        listener.onCallChanged(updated)
    }

    fun setSpeaker(value: Boolean) {
        val call = currentCall ?: return
        if (call.phase != CallPhase.CONNECTED && call.phase != CallPhase.RINGING) return
        val updated = call.copy(speakerOn = value)
        currentCall = updated
        mesh?.setSpeaker(value)
        listener.onCallChanged(updated)
    }

    private fun armRingTimeout(callId: String) {
        callTimeoutJob?.cancel()
        callTimeoutJob = scope.launch {
            delay(RING_TIMEOUT_MS)
            val call = currentCall ?: return@launch
            if (call.callId != callId) return@launch
            if (call.isGroup) {
                handleGroupRingTimeout(call)
                return@launch
            }
            if (call.phase != CallPhase.RINGING) return@launch
            if (call.direction == CallDirection.OUTGOING) {
                sendSignaling(
                    SignalingProtocol.Type.CALL_END,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "timeout")
                )
                endActiveCall(EndReason.NO_ANSWER, showEnded = true)
            } else {
                endActiveCall(EndReason.MISSED, showEnded = false)
            }
        }
    }

    private fun onCallInvite(env: SignalingProtocol.Envelope) {
        val callId = env.callId
        val from = env.from
        Log.i(TAG, "onCallInvite from=$from call=$callId group=${env.payload.optBoolean("group", false)}")
        val existing = currentCall
        if (existing != null) {
            if (existing.callId == callId) return
            if (existing.phase != CallPhase.ENDED) {
                sendSignaling(
                    SignalingProtocol.Type.CALL_DECLINE,
                    callId,
                    from,
                    JSONObject().put("reason", "busy")
                )
                return
            }
            clearCallJob?.cancel(); clearCallJob = null
            currentCall = null
        }
        if (brokerState != BrokerState.CONNECTED) return
        val payload = env.payload
        val hostName = sanitizeDisplayName(payload.optString("name"), from)
        val group = payload.optBoolean("group", false)
        val call = if (group) {
            val parsed = parseRoster(payload.optJSONArray("members"))
            val roster = ArrayList<CallMember>()
            for (m in parsed) {
                when (m.username) {
                    from -> roster.add(
                        CallMember(from, if (m.displayName.isBlank()) hostName else m.displayName, GroupMemberState.JOINED)
                    )
                    username -> roster.add(m.copy(state = GroupMemberState.INVITED))
                    else -> roster.add(m.copy(state = GroupMemberState.INVITED))
                }
            }
            if (roster.none { it.username == from }) {
                roster.add(0, CallMember(from, hostName, GroupMemberState.JOINED))
            }
            if (roster.none { it.username == username }) {
                roster.add(CallMember(username, displayName, GroupMemberState.INVITED))
            }
            if (roster.size < 2 || roster.size > MAX_GROUP_MEMBERS) return
            CallInfo(
                callId = callId,
                peerUsername = from,
                peerName = hostName,
                direction = CallDirection.INCOMING,
                phase = CallPhase.RINGING,
                isGroup = true,
                members = roster
            )
        } else {
            CallInfo(
                callId = callId,
                peerUsername = from,
                peerName = hostName,
                direction = CallDirection.INCOMING,
                phase = CallPhase.RINGING
            )
        }
        signalingDedup.clear()
        currentCall = call
        startAlert()
        armRingTimeout(callId)
        listener.onCallChanged(call)
    }

    private fun onCallAccept(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        Log.i(TAG, "onCallAccept from=${env.from} call=${env.callId} current=${call.callId} phase=${call.phase}")
        if (call.callId != env.callId) return
        if (call.isGroup) {
            if (call.direction != CallDirection.OUTGOING) return
            if (call.phase != CallPhase.RINGING && call.phase != CallPhase.CONNECTED) return
            val member = call.members.firstOrNull { it.username == env.from } ?: return
            if (member.state == GroupMemberState.JOINED) return
            if (member.state != GroupMemberState.INVITED && member.state != GroupMemberState.MISSED) return
            var updated = call.copy(
                members = call.members.map {
                    if (it.username == env.from) it.copy(state = GroupMemberState.JOINED) else it
                }
            )
            if (updated.phase == CallPhase.RINGING) {
                updated = updated.copy(
                    phase = CallPhase.CONNECTED,
                    connectedAt = System.currentTimeMillis(),
                    mediaState = MediaConnectionState.CONNECTING
                )
                currentCall = updated
                listener.onCallChanged(updated)
                CallForegroundService.start(appContext, updated.callId)
                if (ensureMesh() == null) {
                    sendGroupEnd(updated, "error")
                    endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
                    return
                }
            } else {
                currentCall = updated
                listener.onCallChanged(updated)
            }
            broadcastGroupUpdate(updated)
            for (m in updated.members) {
                if (m.username != username && m.state == GroupMemberState.JOINED) {
                    ensureGroupPeer(updated, m.username)
                }
            }
            return
        }
        if (call.direction != CallDirection.OUTGOING || call.phase != CallPhase.RINGING ||
            call.peerUsername != env.from
        ) return
        callTimeoutJob?.cancel(); callTimeoutJob = null
        val connected = call.copy(
            phase = CallPhase.CONNECTED,
            connectedAt = System.currentTimeMillis(),
            mediaState = MediaConnectionState.CONNECTING
        )
        currentCall = connected
        listener.onCallChanged(connected)
        CallForegroundService.start(appContext, connected.callId)
        val meshManager = ensureMesh()
        if (meshManager == null) {
            sendCallError(connected, env.from, MediaFailureCode.NETWORK_RESTRICTED, "webrtc_unavailable")
            endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
            return
        }
        armMediaConnectTimeout(connected.callId)
        meshManager.ensurePeer(env.from, offer = true)
    }

    private fun onCallDecline(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId) return
        val reason = env.payload.optString("reason")
        if (call.isGroup) {
            if (call.direction != CallDirection.OUTGOING) return
            if (call.phase != CallPhase.RINGING && call.phase != CallPhase.CONNECTED) return
            val member = call.members.firstOrNull { it.username == env.from } ?: return
            if (member.state != GroupMemberState.INVITED) return
            val newState = if (reason == "busy") GroupMemberState.BUSY else GroupMemberState.DECLINED
            val updated = call.copy(
                members = call.members.map {
                    if (it.username == env.from) it.copy(state = newState) else it
                }
            )
            currentCall = updated
            listener.onCallChanged(updated)
            broadcastGroupUpdate(updated)
            if (updated.phase == CallPhase.RINGING && updated.pendingInvites == 0 && updated.joinedCount <= 1) {
                val anyBusy = updated.members.any { it.state == GroupMemberState.BUSY }
                endActiveCall(if (anyBusy) EndReason.BUSY else EndReason.DECLINED, showEnded = true)
            }
            return
        }
        if (call.direction != CallDirection.OUTGOING || call.phase != CallPhase.RINGING ||
            call.peerUsername != env.from
        ) return
        val endReason = when (reason) {
            "busy" -> EndReason.BUSY
            "timeout" -> EndReason.NO_ANSWER
            else -> EndReason.DECLINED
        }
        endActiveCall(endReason, showEnded = true)
    }

    private fun onCallCancel(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId) return
        if (call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING &&
            call.peerUsername == env.from
        ) {
            endActiveCall(EndReason.CANCELLED, showEnded = false)
        }
    }

    private fun isPeerInActiveCall(call: CallInfo, from: String): Boolean =
        if (call.isGroup) {
            call.members.any { it.username == from && (it.state == GroupMemberState.JOINED || it.state == GroupMemberState.INVITED) }
        } else {
            call.peerUsername == from
        }

    private fun onSdpOffer(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        Log.i(TAG, "onSdpOffer from=${env.from} call=${env.callId} phase=${call.phase}")
        if (call.callId != env.callId || call.phase != CallPhase.CONNECTED) return
        if (!isPeerInActiveCall(call, env.from)) return
        val sdp = env.payload.optString("sdp")
        if (sdp.isBlank()) return
        val meshManager = ensureMesh()
        if (meshManager == null) {
            handleMediaFailure(env.from, MediaFailureCode.NETWORK_RESTRICTED, "webrtc_unavailable")
            return
        }
        if (call.mediaState == null) {
            updateCallMedia(call.copy(mediaState = MediaConnectionState.CONNECTING))
        }
        if (call.isGroup) {
            val member = call.members.firstOrNull { it.username == env.from }
            if (member != null && member.state != GroupMemberState.JOINED) {
                val updated = call.copy(
                    members = call.members.map {
                        if (it.username == env.from) it.copy(state = GroupMemberState.JOINED) else it
                    }
                )
                currentCall = updated
                listener.onCallChanged(updated)
            }
        }
        meshManager.handleOffer(env.from, sdp)
    }

    private fun onSdpAnswer(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        Log.i(TAG, "onSdpAnswer from=${env.from} call=${env.callId} phase=${call.phase}")
        if (call.callId != env.callId || call.phase != CallPhase.CONNECTED) return
        if (!isPeerInActiveCall(call, env.from)) return
        val sdp = env.payload.optString("sdp")
        if (sdp.isBlank()) return
        mesh?.handleAnswer(env.from, sdp)
    }

    private fun onIceCandidate(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId || call.phase != CallPhase.CONNECTED) return
        if (!isPeerInActiveCall(call, env.from)) return
        mesh?.handleCandidate(env.from, env.payload)
    }

    private fun onIceComplete(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId) return
        Log.d(TAG, "ICE gathering complete from ${env.from}")
    }

    private fun onCallEnd(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId) return
        if (call.isGroup) {
            onGroupEndMsg(env)
            return
        }
        if (call.peerUsername != env.from) return
        val reason = env.payload.optString("reason")
        when {
            call.phase == CallPhase.RINGING && call.direction == CallDirection.INCOMING -> {
                endActiveCall(
                    if (reason == "timeout") EndReason.MISSED else EndReason.CANCELLED,
                    showEnded = false
                )
            }
            call.phase == CallPhase.RINGING && call.direction == CallDirection.OUTGOING -> {
                endActiveCall(
                    if (reason == "timeout") EndReason.NO_ANSWER else EndReason.DECLINED,
                    showEnded = true
                )
            }
            call.phase == CallPhase.CONNECTED -> {
                endActiveCall(
                    if (reason == "error") EndReason.AUDIO_ERROR else EndReason.ENDED,
                    showEnded = true
                )
            }
        }
    }

    private fun onCallError(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (call.callId != env.callId) return
        if (!isPeerInActiveCall(call, env.from)) return
        val code = env.payload.optString("code", MediaFailureCode.DIRECT_CONNECTION_FAILED.wire)
        if (call.isGroup) {
            handleMediaFailure(env.from, MediaFailureCode.entries.firstOrNull { it.wire == code } ?: MediaFailureCode.DIRECT_CONNECTION_FAILED, "remote_error")
            return
        }
        currentCall = call.copy(mediaState = MediaConnectionState.FAILED, mediaError = code)
        listener.onCallChanged(currentCall)
        endActiveCall(EndReason.DIRECT_CONNECTION_FAILED, showEnded = true)
    }

    // ------------------------------------------------------------ group calls

    /**
     * Starts a group call with the chosen online users. The caller becomes the coordinator:
     * it fans out the invites and keeps every participant's roster in sync, while voice itself
     * flows directly between participants over per-user audio topics.
     */
    fun placeGroupCall(rawUsernames: Collection<String>) {
        if (!loggedIn || brokerState != BrokerState.CONNECTED) {
            listener.onNotice(Notice.RELAY_UNAVAILABLE)
            return
        }
        val selected = rawUsernames
            .map { normalizeUsername(it) }
            .filter { USERNAME_REGEX.matches(it) && it != username }
            .distinct()
            .take(MAX_GROUP_MEMBERS - 1)
        if (selected.size < 2) {
            listener.onNotice(Notice.GROUP_NEEDS_TWO)
            return
        }
        if (!hasMicPermission()) {
            listener.onNotice(Notice.MIC_UNAVAILABLE)
            return
        }
        if (!clearEndedOverlayIfNeeded()) {
            listener.onNotice(Notice.ALREADY_IN_CALL)
            return
        }
        val now = System.currentTimeMillis()
        val invitees = ArrayList<CallMember>()
        for (peer in selected) {
            val entry = presence[peer]
            if (entry == null || now - entry.lastSeenAt > PRESENCE_TTL_MS) {
                if (entry != null) {
                    presence.remove(peer)
                    emitUsers()
                }
                listener.onNotice(Notice.USER_OFFLINE)
                return
            }
            invitees.add(CallMember(peer, entry.displayName, GroupMemberState.INVITED))
        }

        val callId = SignalingProtocol.newCallId()
        val roster = listOf(CallMember(username, displayName, GroupMemberState.JOINED)) + invitees
        val call = CallInfo(
            callId = callId,
            peerUsername = "",
            peerName = "",
            direction = CallDirection.OUTGOING,
            phase = CallPhase.RINGING,
            isGroup = true,
            members = roster
        )
        signalingDedup.clear()
        currentCall = call
        listener.onCallChanged(call)

        var sent = 0
        for (member in invitees) {
            val payload = JSONObject()
                .put("name", displayName)
                .put("media", "audio")
                .put("codec", "opus")
                .put("group", true)
                .put("members", rosterToJson(roster))
            if (sendSignaling(
                    SignalingProtocol.Type.CALL_INVITE,
                    callId,
                    member.username,
                    payload,
                    RING_TIMEOUT_MS + 2_000
                )
            ) sent++
        }
        if (sent == 0) {
            endActiveCall(EndReason.CONNECTION_LOST, showEnded = true)
            return
        }
        CallForegroundService.start(appContext, callId)
        armRingTimeout(callId)
    }

    private fun hangupGroup(call: CallInfo) {
        when {
            call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING -> declineCall()
            call.phase == CallPhase.RINGING -> {
                sendGroupEnd(call, "cancel")
                endActiveCall(EndReason.CANCELLED, showEnded = false)
            }
            call.phase == CallPhase.CONNECTED -> {
                // Any member can leave independently; remaining peers keep their mesh links.
                sendParticipantLeave(call)
                endActiveCall(EndReason.ENDED, showEnded = true)
            }
        }
    }

    /** Signals sent when the local user signs out or the app tears down mid-call. */
    private fun sendExitSignals(call: CallInfo) {
        if (call.isGroup) {
            when {
                call.phase == CallPhase.RINGING && call.direction == CallDirection.OUTGOING ->
                    sendGroupEnd(call, "cancel")
                call.phase == CallPhase.RINGING && call.direction == CallDirection.INCOMING ->
                    sendSignaling(
                        SignalingProtocol.Type.CALL_DECLINE,
                        call.callId,
                        call.peerUsername,
                        JSONObject().put("reason", "declined")
                    )
                call.phase == CallPhase.CONNECTED -> sendParticipantLeave(call)
            }
            return
        }
        when {
            call.phase == CallPhase.RINGING && call.direction == CallDirection.INCOMING ->
                sendSignaling(
                    SignalingProtocol.Type.CALL_DECLINE,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "declined")
                )
            call.phase == CallPhase.CONNECTED ->
                sendSignaling(
                    SignalingProtocol.Type.CALL_END,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "ended")
                )
            call.phase == CallPhase.RINGING && call.direction == CallDirection.OUTGOING ->
                sendSignaling(
                    SignalingProtocol.Type.CALL_CANCEL,
                    call.callId,
                    call.peerUsername,
                    JSONObject().put("reason", "cancel")
                )
        }
    }

    private fun handleGroupRingTimeout(call: CallInfo) {
        when {
            call.direction == CallDirection.OUTGOING && call.phase == CallPhase.RINGING -> {
                sendGroupEnd(call, "timeout")
                endActiveCall(EndReason.NO_ANSWER, showEnded = true)
            }
            call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING -> {
                endActiveCall(EndReason.MISSED, showEnded = false)
            }
            call.direction == CallDirection.OUTGOING && call.phase == CallPhase.CONNECTED -> {
                // The call is already live; only stop ringing the invitees that never answered.
                val pending = call.members.filter { it.state == GroupMemberState.INVITED }
                if (pending.isEmpty()) return
                for (m in pending) {
                    sendSignaling(
                        SignalingProtocol.Type.GROUP_END,
                        call.callId,
                        m.username,
                        JSONObject().put("reason", "timeout"),
                        RING_TIMEOUT_MS
                    )
                }
                val pendingNames = pending.map { it.username }.toSet()
                val updated = call.copy(
                    members = call.members.map {
                        if (it.username in pendingNames) it.copy(state = GroupMemberState.MISSED) else it
                    }
                )
                currentCall = updated
                listener.onCallChanged(updated)
                broadcastGroupUpdate(updated)
            }
        }
    }

    private fun onGroupUpdateMsg(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (!call.isGroup || call.callId != env.callId) return
        if (env.from != call.peerUsername) return
        if (call.phase == CallPhase.ENDED) return
        val roster = parseRoster(env.payload.optJSONArray("members"))
        if (roster.isEmpty()) return
        if (roster.none { it.username == env.from } || roster.none { it.username == username }) return
        val oldJoined = call.members.filter { it.state == GroupMemberState.JOINED }.map { it.username }.toSet()
        val newJoined = roster.filter { it.state == GroupMemberState.JOINED }.map { it.username }.toSet()
        for (gone in oldJoined - newJoined) {
            if (gone != username) mesh?.closePeer(gone)
        }
        val updated = call.copy(members = roster)
        currentCall = updated
        listener.onCallChanged(updated)
        if (updated.phase == CallPhase.CONNECTED) {
            for (m in updated.members) {
                if (m.username != username && m.state == GroupMemberState.JOINED) {
                    ensureGroupPeer(updated, m.username)
                }
            }
        }
    }

    private fun onParticipantJoin(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (!call.isGroup || call.callId != env.callId) return
        if (call.phase == CallPhase.ENDED || env.from == username) return
        val member = call.members.firstOrNull { it.username == env.from } ?: return
        if (member.state == GroupMemberState.LEFT) return
        val updated = if (member.state == GroupMemberState.JOINED) {
            call
        } else {
            call.copy(members = call.members.map {
                if (it.username == env.from) it.copy(state = GroupMemberState.JOINED) else it
            })
        }
        currentCall = updated
        listener.onCallChanged(updated)
        if (call.direction == CallDirection.OUTGOING) broadcastGroupUpdate(updated)
        if (updated.phase == CallPhase.CONNECTED) ensureGroupPeer(updated, env.from)
    }

    private fun onParticipantLeave(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (!call.isGroup || call.callId != env.callId) return
        if (env.from == username) return
        val member = call.members.firstOrNull { it.username == env.from } ?: return
        if (call.phase == CallPhase.RINGING) {
            if (call.direction == CallDirection.INCOMING && env.from == call.peerUsername) {
                endActiveCall(EndReason.CANCELLED, showEnded = false)
                return
            }
            if (call.direction == CallDirection.OUTGOING) {
                val updated = call.copy(members = call.members.map {
                    if (it.username == env.from) it.copy(state = GroupMemberState.LEFT) else it
                })
                currentCall = updated
                listener.onCallChanged(updated)
                if (updated.pendingInvites == 0 && updated.joinedCount <= 1) {
                    endActiveCall(EndReason.DECLINED, showEnded = true)
                } else {
                    broadcastGroupUpdate(updated)
                }
            }
            return
        }
        if (call.phase != CallPhase.CONNECTED) return
        mesh?.closePeer(env.from)
        peerMediaStates.remove(env.from)
        peerPaths.remove(env.from)
        val updated = call.copy(members = call.members.map {
            if (it.username == env.from) it.copy(state = GroupMemberState.LEFT) else it
        })
        currentCall = updated
        listener.onCallChanged(updated)
        if (updated.joinedCount <= 1) {
            endActiveCall(EndReason.ENDED, showEnded = true)
            return
        }
        if (call.direction == CallDirection.OUTGOING) broadcastGroupUpdate(updated)
    }

    private fun onGroupEndMsg(env: SignalingProtocol.Envelope) {
        val call = currentCall ?: return
        if (!call.isGroup || call.callId != env.callId) return
        if (call.direction == CallDirection.OUTGOING) return
        if (env.from != call.peerUsername) return
        val reason = env.payload.optString("reason")
        when (call.phase) {
            CallPhase.RINGING -> endActiveCall(
                if (reason == "timeout") EndReason.MISSED else EndReason.CANCELLED,
                showEnded = false
            )
            CallPhase.CONNECTED -> endActiveCall(
                if (reason == "error") EndReason.AUDIO_ERROR else EndReason.ENDED,
                showEnded = true
            )
            else -> {}
        }
    }

    private fun onGroupPeerOffline(call: CallInfo, user: String) {
        val member = call.members.firstOrNull { it.username == user } ?: return
        if (call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING &&
            user == call.peerUsername
        ) {
            endActiveCall(EndReason.CANCELLED, showEnded = false)
            return
        }
        if (member.state != GroupMemberState.INVITED && member.state != GroupMemberState.JOINED) return
        val updated = call.copy(members = call.members.map {
            if (it.username == user) it.copy(state = GroupMemberState.LEFT) else it
        })
        if (call.phase == CallPhase.RINGING) {
            currentCall = updated
            listener.onCallChanged(updated)
            if (updated.pendingInvites == 0 && updated.joinedCount <= 1) {
                endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            } else if (call.direction == CallDirection.OUTGOING) {
                broadcastGroupUpdate(updated)
            }
            return
        }
        if (call.phase == CallPhase.CONNECTED) {
            mesh?.closePeer(user)
            peerMediaStates.remove(user)
            peerPaths.remove(user)
            currentCall = updated
            listener.onCallChanged(updated)
            if (updated.joinedCount <= 1) {
                endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            } else if (call.direction == CallDirection.OUTGOING) {
                broadcastGroupUpdate(updated)
            }
        }
    }

    private fun ensureGroupPeer(call: CallInfo, remote: String) {
        if (call.phase != CallPhase.CONNECTED || remote == username) return
        val manager = mesh ?: return
        if (!manager.available) return
        // Deterministic offerer per pair avoids SDP glare in the full mesh.
        manager.ensurePeer(remote, offer = username < remote)
    }

    private fun sendParticipantLeave(call: CallInfo) {
        for (m in call.members) {
            if (m.username == username) continue
            if (m.state == GroupMemberState.INVITED || m.state == GroupMemberState.JOINED) {
                sendSignaling(
                    SignalingProtocol.Type.PARTICIPANT_LEAVE,
                    call.callId,
                    m.username,
                    JSONObject().put("reason", "left")
                )
            }
        }
    }

    private fun stateCode(state: GroupMemberState): String = when (state) {
        GroupMemberState.INVITED -> "invited"
        GroupMemberState.JOINED -> "joined"
        GroupMemberState.DECLINED -> "declined"
        GroupMemberState.LEFT -> "left"
        GroupMemberState.MISSED -> "missed"
        GroupMemberState.BUSY -> "busy"
    }

    private fun parseStateCode(code: String): GroupMemberState = when (code) {
        "joined" -> GroupMemberState.JOINED
        "declined" -> GroupMemberState.DECLINED
        "left" -> GroupMemberState.LEFT
        "missed" -> GroupMemberState.MISSED
        "busy" -> GroupMemberState.BUSY
        else -> GroupMemberState.INVITED
    }

    private fun rosterToJson(members: List<CallMember>): JSONArray {
        val arr = JSONArray()
        for (m in members) {
            arr.put(JSONObject().put("u", m.username).put("n", m.displayName).put("s", stateCode(m.state)))
        }
        return arr
    }

    private fun parseRoster(arr: JSONArray?): List<CallMember> {
        if (arr == null) return emptyList()
        val out = ArrayList<CallMember>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = normalizeUsername(o.optString("u"))
            if (!USERNAME_REGEX.matches(u) || !seen.add(u)) continue
            out.add(CallMember(u, sanitizeDisplayName(o.optString("n"), u), parseStateCode(o.optString("s"))))
            if (out.size >= MAX_GROUP_MEMBERS) break
        }
        return out
    }

    private fun broadcastGroupUpdate(call: CallInfo) {
        val roster = rosterToJson(call.members)
        for (m in call.members) {
            if (m.username == username) continue
            if (m.state == GroupMemberState.INVITED || m.state == GroupMemberState.JOINED) {
                sendSignaling(
                    SignalingProtocol.Type.GROUP_UPDATE,
                    call.callId,
                    m.username,
                    JSONObject().put("members", roster)
                )
            }
        }
    }

    private fun sendGroupEnd(call: CallInfo, reason: String) {
        for (m in call.members) {
            if (m.username == username) continue
            if (m.state == GroupMemberState.INVITED || m.state == GroupMemberState.JOINED) {
                sendSignaling(
                    SignalingProtocol.Type.GROUP_END,
                    call.callId,
                    m.username,
                    JSONObject().put("reason", reason)
                )
            }
        }
    }

    private fun clearEndedCall(callId: String) {
        val call = currentCall ?: return
        if (call.callId == callId && call.phase == CallPhase.ENDED) {
            clearCallJob?.cancel(); clearCallJob = null
            currentCall = null
            listener.onCallChanged(null)
        }
    }

    private fun endActiveCall(reason: EndReason, showEnded: Boolean) {
        val call = currentCall ?: return
        callTimeoutJob?.cancel(); callTimeoutJob = null
        clearCallJob?.cancel(); clearCallJob = null
        stopAlert()
        releaseMedia()
        if (!showEnded) {
            currentCall = null
            listener.onCallChanged(null)
        } else {
            val ended = call.copy(phase = CallPhase.ENDED, endReason = reason)
            currentCall = ended
            listener.onCallChanged(ended)
            clearCallJob = scope.launch {
                delay(ENDED_OVERLAY_MS)
                clearEndedCall(call.callId)
            }
        }
    }

    // ------------------------------------------------------------------ WebRTC media

    private fun ensureMesh(): MeshCallManager? {
        val call = currentCall ?: return null
        mesh?.let { return it }
        if (mediaCallId != call.callId) {
            peerMediaStates.clear()
            peerPaths.clear()
            mediaCallId = call.callId
        }
        val created = MeshCallManager(appContext, call.muted, call.speakerOn, meshListener)
        if (!created.available) {
            created.closeAll()
            return null
        }
        created.start(call.speakerOn)
        mesh = created
        return created
    }

    private fun releaseMedia() {
        mediaConnectJob?.cancel(); mediaConnectJob = null
        peerMediaStates.clear()
        peerPaths.clear()
        mediaCallId = ""
        val manager = mesh
        mesh = null
        try { manager?.closeAll() } catch (_: Throwable) {}
        CallForegroundService.stop(appContext)
        listener.onAudioLevel(0f)
    }

    private fun updateCallMedia(updated: CallInfo) {
        if (currentCall?.callId != updated.callId) return
        currentCall = updated
        listener.onCallChanged(updated)
        if (updated.mediaState == MediaConnectionState.CONNECTED) {
            mediaConnectJob?.cancel(); mediaConnectJob = null
        }
    }

    private fun recomputeMediaState(call: CallInfo): MediaConnectionState? {
        val states = peerMediaStates.values
        return when {
            states.any { it == MediaConnectionState.CONNECTED } -> MediaConnectionState.CONNECTED
            states.any { it == MediaConnectionState.RECONNECTING } -> MediaConnectionState.RECONNECTING
            states.any { it == MediaConnectionState.CONNECTING || it == MediaConnectionState.NEW } ->
                MediaConnectionState.CONNECTING
            states.any { it == MediaConnectionState.FAILED } -> MediaConnectionState.FAILED
            else -> call.mediaState
        }
    }

    private fun armMediaConnectTimeout(callId: String) {
        mediaConnectJob?.cancel()
        mediaConnectJob = scope.launch {
            delay(20_000)
            val call = currentCall ?: return@launch
            if (call.callId != callId || call.phase != CallPhase.CONNECTED || call.isGroup) return@launch
            if (call.mediaState != MediaConnectionState.CONNECTED) {
                updateCallMedia(
                    call.copy(
                        mediaState = MediaConnectionState.FAILED,
                        mediaError = MediaFailureCode.SIGNALING_TIMEOUT.wire
                    )
                )
                sendCallError(call, call.peerUsername, MediaFailureCode.SIGNALING_TIMEOUT, "media_timeout")
                endActiveCall(EndReason.DIRECT_CONNECTION_FAILED, showEnded = true)
            }
        }
    }

    private fun sendCallError(call: CallInfo, to: String, code: MediaFailureCode, detail: String) {
        sendSignaling(
            SignalingProtocol.Type.CALL_ERROR,
            call.callId,
            to,
            JSONObject().put("code", code.wire).put("detail", detail)
        )
    }

    private fun handleMediaFailure(remote: String, code: MediaFailureCode, detail: String) {
        val call = currentCall ?: return
        if (call.callId != mediaCallId) return
        Log.w(TAG, "Direct media failed for $remote: ${code.wire} ($detail)")
        peerMediaStates[remote] = MediaConnectionState.FAILED
        if (!call.isGroup) {
            updateCallMedia(
                call.copy(mediaState = MediaConnectionState.FAILED, mediaError = code.wire)
            )
            sendCallError(call, remote, code, detail)
            endActiveCall(EndReason.DIRECT_CONNECTION_FAILED, showEnded = true)
            return
        }
        mesh?.closePeer(remote)
        val updated = call.copy(
            members = call.members.map {
                if (it.username == remote) it.copy(state = GroupMemberState.LEFT) else it
            },
            mediaError = code.wire
        )
        currentCall = updated
        listener.onCallChanged(updated)
        if (updated.joinedCount <= 1) {
            endActiveCall(EndReason.DIRECT_CONNECTION_FAILED, showEnded = true)
        } else if (call.direction == CallDirection.OUTGOING) {
            broadcastGroupUpdate(updated)
        }
    }

    private val meshListener = object : MeshCallManager.Listener {
        override fun onLocalSignal(remote: String, type: String, payload: JSONObject) {
            val call = currentCall ?: return
            if (call.callId != mediaCallId || call.phase != CallPhase.CONNECTED) return
            val signalingType = when (type) {
                "sdp_offer" -> SignalingProtocol.Type.SDP_OFFER
                "sdp_answer" -> SignalingProtocol.Type.SDP_ANSWER
                "ice_candidate" -> SignalingProtocol.Type.ICE_CANDIDATE
                "ice_complete" -> SignalingProtocol.Type.ICE_COMPLETE
                else -> return
            }
            sendSignaling(signalingType, call.callId, remote, payload)
        }

        override fun onPeerState(remote: String, state: MediaConnectionState) {
            val call = currentCall ?: return
            if (call.callId != mediaCallId) return
            Log.d(TAG, "WebRTC $remote state=$state")
            peerMediaStates[remote] = state
            val aggregate = recomputeMediaState(call) ?: return
            if (aggregate != call.mediaState) updateCallMedia(call.copy(mediaState = aggregate))
            if (state == MediaConnectionState.CONNECTED) mesh?.refreshStats()
        }

        override fun onPeerPath(remote: String, path: DirectPathType, detail: String) {
            val call = currentCall ?: return
            if (call.callId != mediaCallId) return
            peerPaths[remote] = path
            Log.i(TAG, "P2P direct path for $remote: ${path.label} ($detail)")
            val label = if (call.isGroup) {
                val distinct = peerPaths.values.map { it.label }.distinct().joinToString("/")
                "mesh ${mesh?.peerCount() ?: 0} • $distinct"
            } else {
                path.label
            }
            if (label != call.mediaPath || call.mediaState != MediaConnectionState.CONNECTED) {
                updateCallMedia(
                    call.copy(mediaPath = label, mediaState = MediaConnectionState.CONNECTED)
                )
            }
        }

        override fun onPeerFailure(remote: String, code: MediaFailureCode, detail: String) {
            handleMediaFailure(remote, code, detail)
        }

        override fun onRemoteTrack(remote: String, track: AudioTrack?) {
            Log.d(TAG, "Remote WebRTC audio track from $remote attached=${track != null}")
        }
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startAlert() {
        val a = alert ?: IncomingAlert(appContext).also { alert = it }
        a.start()
    }

    private fun stopAlert() {
        alert?.stop()
        alert = null
    }
}

/** Ringtone + repeating vibration for an incoming call while the app is in the foreground. */
private class IncomingAlert(private val context: Context) {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        try {
            val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (v != null && v.hasVibrator()) {
                vibrator = v
                val pattern = longArrayOf(0, 900, 700)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(pattern, 0)
                }
            }
        } catch (_: Throwable) {
        }
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) ?: return
            val r = RingtoneManager.getRingtone(context, uri) ?: return
            r.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            r.play()
            ringtone = r
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        started = false
        try { ringtone?.stop() } catch (_: Throwable) {}
        ringtone = null
        try { vibrator?.cancel() } catch (_: Throwable) {}
        vibrator = null
    }
}
