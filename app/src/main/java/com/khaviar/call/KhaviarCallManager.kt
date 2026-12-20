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
enum class EndReason { ENDED, DECLINED, BUSY, NO_ANSWER, CANCELLED, MISSED, CONNECTION_LOST, AUDIO_ERROR, PEER_OFFLINE }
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
    val members: List<CallMember> = emptyList()
) {
    val joinedCount: Int get() = members.count { it.state == GroupMemberState.JOINED }
    val pendingInvites: Int get() = members.count { it.state == GroupMemberState.INVITED }
}

/**
 * Application-level call client.
 *
 * Architecture: a public MQTT-over-WSS relay carries presence, call signalling and G.711 voice
 * frames. Usernames are made unique with a retained claim per username under [TOPIC_ROOT].
 * No account database or private server is required, and no secret is embedded in the app.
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
        private const val INBOX_PREFIX = "$TOPIC_ROOT/s/"
        private const val AUDIO_PREFIX = "$TOPIC_ROOT/a/"
        private const val QUERY_TOPIC = "$TOPIC_ROOT/q"
        private const val PRESENCE_WILDCARD = "$TOPIC_ROOT/p/+"

        private const val PRESENCE_INTERVAL_SECONDS = 5
        private const val PRESENCE_TTL_MS = 22_000L
        private const val RING_TIMEOUT_MS = 35_000L
        private const val ENDED_OVERLAY_MS = 1_700L
        private const val RECONNECT_DELAY_MS = 2_000L

        val USERNAME_REGEX = Regex("^[a-z0-9_]{3,20}$")
        private val CALL_ID_REGEX = Regex("^[a-f0-9]{16}$")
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
    @Volatile private var audio: CallAudio? = null
    /** Audio topics this device is subscribed to, mapped to the username that publishes on them. */
    @Volatile private var audioInboundTopics: Map<String, String> = emptyMap()
    @Volatile private var audioOutTopic: String = ""
    @Volatile private var activeAudioCallId: String = ""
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
        stopAudioEngine()
        audioInboundTopics = emptyMap()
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
                    if (!handleAudioFrame(topic, payload)) {
                        mainHandler.post {
                            if (!stopped && gen == generation) handleMessage(topic, payload, retained)
                        }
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
        m.subscribe(PRESENCE_WILDCARD)
        m.subscribe(INBOX_PREFIX + username)
        m.subscribe(QUERY_TOPIC)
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
                sendSignal(
                    call.peerUsername,
                    JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "cancel")
                )
                endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            }
            call.phase == CallPhase.CONNECTED -> {
                sendSignal(
                    call.peerUsername,
                    JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "ended")
                )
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

    private fun handleAudioFrame(topic: String, payload: ByteArray): Boolean {
        if (!topic.startsWith(AUDIO_PREFIX)) return false
        val sender = audioInboundTopics[topic]
        if (sender != null) {
            audio?.enqueueIncoming(sender, payload)
        }
        return true
    }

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

    private fun audioTopic(callId: String, user: String): String = "$AUDIO_PREFIX$callId/$user"

    private fun sendSignal(to: String, signal: JSONObject): Boolean {
        if (!loggedIn || brokerState != BrokerState.CONNECTED || !USERNAME_REGEX.matches(to)) return false
        val out = JSONObject(signal.toString())
        out.put("from", username)
        out.put("to", to)
        return mqtt?.publish(INBOX_PREFIX + to, out.toString().toByteArray(Charsets.UTF_8)) ?: false
    }

    private fun handleSignal(payload: ByteArray) {
        val obj = try {
            JSONObject(String(payload, Charsets.UTF_8))
        } catch (_: Throwable) {
            return
        }
        val to = normalizeUsername(obj.optString("to"))
        if (to != username) return
        val from = normalizeUsername(obj.optString("from"))
        if (!USERNAME_REGEX.matches(from) || from == username) return
        val callId = obj.optString("callId")
        if (!CALL_ID_REGEX.matches(callId)) return
        when (obj.optString("t")) {
            "invite" -> onInvite(callId, from, obj.optString("name"))
            "accept" -> onAccept(callId, from)
            "decline" -> onDecline(callId, from, obj.optString("reason"))
            "hangup" -> onRemoteHangup(callId, from, obj.optString("reason"))
            "ginvite" -> onGroupInvite(callId, from, obj)
            "gaccept" -> onGroupAccept(callId, from)
            "gdecline" -> onGroupDecline(callId, from, obj.optString("reason"))
            "gupdate" -> onGroupUpdate(callId, from, obj.optJSONArray("members"))
            "gleave" -> onGroupLeave(callId, from)
            "gend" -> onGroupEnd(callId, from, obj.optString("reason"))
        }
    }

    // ------------------------------------------------------------------ calls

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
        val existing = currentCall
        if (existing != null) {
            if (existing.phase == CallPhase.ENDED) {
                clearCallJob?.cancel(); clearCallJob = null
                currentCall = null
                listener.onCallChanged(null)
            } else {
                listener.onNotice(Notice.ALREADY_IN_CALL)
                return
            }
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

        val callId = randomHex(8)
        val call = CallInfo(
            callId = callId,
            peerUsername = peer,
            peerName = entry.displayName,
            direction = CallDirection.OUTGOING,
            phase = CallPhase.RINGING
        )
        currentCall = call
        subscribeAudioTopic(callId, peer)
        listener.onCallChanged(call)

        val invite = JSONObject()
            .put("t", "invite")
            .put("callId", callId)
            .put("name", displayName)
        if (!sendSignal(peer, invite)) {
            endActiveCall(EndReason.CONNECTION_LOST, showEnded = true)
            return
        }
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
        if (call.isGroup) {
            val connected = call.copy(
                phase = CallPhase.CONNECTED,
                connectedAt = System.currentTimeMillis(),
                members = call.members.map {
                    if (it.username == username) it.copy(state = GroupMemberState.JOINED) else it
                }
            )
            currentCall = connected
            listener.onCallChanged(connected)
            sendSignal(
                connected.peerUsername,
                JSONObject().put("t", "gaccept").put("callId", connected.callId)
            )
            subscribeGroupAudio(connected)
            if (!startAudioFor(connected)) {
                sendSignal(
                    connected.peerUsername,
                    JSONObject().put("t", "gleave").put("callId", connected.callId)
                )
                endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
            }
            return
        }
        val connected = call.copy(phase = CallPhase.CONNECTED, connectedAt = System.currentTimeMillis())
        currentCall = connected
        listener.onCallChanged(connected)

        subscribeAudioTopic(connected.callId, connected.peerUsername)
        sendSignal(
            connected.peerUsername,
            JSONObject().put("t", "accept").put("callId", connected.callId)
        )
        if (!startAudioFor(connected)) {
            sendSignal(
                connected.peerUsername,
                JSONObject().put("t", "hangup").put("callId", connected.callId).put("reason", "error")
            )
            endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
        }
    }

    fun declineCall() {
        val call = currentCall ?: return
        if (call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING) {
            sendSignal(
                call.peerUsername,
                JSONObject()
                    .put("t", if (call.isGroup) "gdecline" else "decline")
                    .put("callId", call.callId)
                    .put("reason", "declined")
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
                sendSignal(
                    call.peerUsername,
                    JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "cancel")
                )
                endActiveCall(EndReason.CANCELLED, showEnded = false)
            }
            call.phase == CallPhase.CONNECTED -> {
                sendSignal(
                    call.peerUsername,
                    JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "ended")
                )
                endActiveCall(EndReason.ENDED, showEnded = true)
            }
        }
    }

    fun setMuted(value: Boolean) {
        val call = currentCall ?: return
        if (call.phase != CallPhase.CONNECTED) return
        val updated = call.copy(muted = value)
        currentCall = updated
        audio?.setMuted(value)
        listener.onCallChanged(updated)
    }

    fun setSpeaker(value: Boolean) {
        val call = currentCall ?: return
        if (call.phase != CallPhase.CONNECTED) return
        val updated = call.copy(speakerOn = value)
        currentCall = updated
        audio?.setSpeaker(value)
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
                sendSignal(
                    call.peerUsername,
                    JSONObject().put("t", "hangup").put("callId", callId).put("reason", "timeout")
                )
                endActiveCall(EndReason.NO_ANSWER, showEnded = true)
            } else {
                endActiveCall(EndReason.MISSED, showEnded = false)
            }
        }
    }

    private fun onInvite(callId: String, from: String, rawName: String) {
        val existing = currentCall
        if (existing != null) {
            if (existing.callId != callId) {
                sendSignal(
                    from,
                    JSONObject().put("t", "decline").put("callId", callId).put("reason", "busy")
                )
            }
            return
        }
        if (brokerState != BrokerState.CONNECTED) return
        val peerName = sanitizeDisplayName(rawName, from)
        val call = CallInfo(
            callId = callId,
            peerUsername = from,
            peerName = peerName,
            direction = CallDirection.INCOMING,
            phase = CallPhase.RINGING
        )
        currentCall = call
        startAlert()
        armRingTimeout(callId)
        listener.onCallChanged(call)
    }

    private fun onAccept(callId: String, from: String) {
        val call = currentCall ?: return
        if (call.direction != CallDirection.OUTGOING || call.phase != CallPhase.RINGING ||
            call.callId != callId || call.peerUsername != from
        ) return
        callTimeoutJob?.cancel(); callTimeoutJob = null
        val connected = call.copy(phase = CallPhase.CONNECTED, connectedAt = System.currentTimeMillis())
        currentCall = connected
        listener.onCallChanged(connected)
        if (!startAudioFor(connected)) {
            sendSignal(from, JSONObject().put("t", "hangup").put("callId", callId).put("reason", "error"))
            endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
        }
    }

    private fun onDecline(callId: String, from: String, reason: String) {
        val call = currentCall ?: return
        if (call.direction != CallDirection.OUTGOING || call.phase != CallPhase.RINGING ||
            call.callId != callId || call.peerUsername != from
        ) return
        val endReason = when (reason) {
            "busy" -> EndReason.BUSY
            "timeout" -> EndReason.NO_ANSWER
            else -> EndReason.DECLINED
        }
        endActiveCall(endReason, showEnded = true)
    }

    private fun onRemoteHangup(callId: String, from: String, reason: String) {
        val call = currentCall ?: return
        if (call.callId != callId || call.peerUsername != from) return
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
        val existing = currentCall
        if (existing != null) {
            if (existing.phase == CallPhase.ENDED) {
                clearCallJob?.cancel(); clearCallJob = null
                currentCall = null
                listener.onCallChanged(null)
            } else {
                listener.onNotice(Notice.ALREADY_IN_CALL)
                return
            }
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

        val callId = randomHex(8)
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
        currentCall = call
        listener.onCallChanged(call)

        var sent = 0
        for (member in invitees) {
            val invite = JSONObject()
                .put("t", "ginvite")
                .put("callId", callId)
                .put("name", displayName)
                .put("members", rosterToJson(roster))
            if (sendSignal(member.username, invite)) sent++
        }
        if (sent == 0) {
            endActiveCall(EndReason.CONNECTION_LOST, showEnded = true)
            return
        }
        armRingTimeout(callId)
    }

    private fun hangupGroup(call: CallInfo) {
        when {
            call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING -> declineCall()
            call.direction == CallDirection.OUTGOING && call.phase == CallPhase.RINGING -> {
                sendGroupEnd(call, "cancel")
                endActiveCall(EndReason.CANCELLED, showEnded = false)
            }
            call.phase == CallPhase.CONNECTED && call.direction == CallDirection.OUTGOING -> {
                sendGroupEnd(call, "ended")
                endActiveCall(EndReason.ENDED, showEnded = true)
            }
            call.phase == CallPhase.CONNECTED -> {
                sendSignal(call.peerUsername, JSONObject().put("t", "gleave").put("callId", call.callId))
                endActiveCall(EndReason.ENDED, showEnded = true)
            }
        }
    }

    /** Signals sent when the local user signs out or the app tears down mid-call. */
    private fun sendExitSignals(call: CallInfo) {
        val ringingIncoming = call.direction == CallDirection.INCOMING && call.phase == CallPhase.RINGING
        val ringingOutgoing = call.direction == CallDirection.OUTGOING && call.phase == CallPhase.RINGING
        if (call.isGroup) {
            when {
                call.direction == CallDirection.OUTGOING ->
                    sendGroupEnd(call, if (call.phase == CallPhase.CONNECTED) "ended" else "cancel")
                ringingIncoming ->
                    sendSignal(call.peerUsername, JSONObject().put("t", "gdecline").put("callId", call.callId).put("reason", "declined"))
                call.phase == CallPhase.CONNECTED ->
                    sendSignal(call.peerUsername, JSONObject().put("t", "gleave").put("callId", call.callId))
            }
            return
        }
        when {
            ringingIncoming ->
                sendSignal(call.peerUsername, JSONObject().put("t", "decline").put("callId", call.callId).put("reason", "declined"))
            call.phase == CallPhase.CONNECTED ->
                sendSignal(call.peerUsername, JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "ended"))
            ringingOutgoing ->
                sendSignal(call.peerUsername, JSONObject().put("t", "hangup").put("callId", call.callId).put("reason", "cancel"))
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
                    sendSignal(m.username, JSONObject().put("t", "gend").put("callId", call.callId).put("reason", "timeout"))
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

    private fun onGroupInvite(callId: String, from: String, obj: JSONObject) {
        val existing = currentCall
        if (existing != null) {
            if (existing.callId == callId) return
            if (existing.phase != CallPhase.ENDED) {
                sendSignal(from, JSONObject().put("t", "gdecline").put("callId", callId).put("reason", "busy"))
                return
            }
            clearCallJob?.cancel(); clearCallJob = null
            currentCall = null
        }
        if (brokerState != BrokerState.CONNECTED) return
        val hostName = sanitizeDisplayName(obj.optString("name"), from)
        val parsed = parseRoster(obj.optJSONArray("members"))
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

        val call = CallInfo(
            callId = callId,
            peerUsername = from,
            peerName = hostName,
            direction = CallDirection.INCOMING,
            phase = CallPhase.RINGING,
            isGroup = true,
            members = roster
        )
        currentCall = call
        startAlert()
        armRingTimeout(callId)
        listener.onCallChanged(call)
    }

    private fun onGroupAccept(callId: String, from: String) {
        val call = currentCall ?: return
        if (!call.isGroup || call.direction != CallDirection.OUTGOING || call.callId != callId) return
        if (call.phase != CallPhase.RINGING && call.phase != CallPhase.CONNECTED) return
        val member = call.members.firstOrNull { it.username == from } ?: return
        if (member.state != GroupMemberState.INVITED && member.state != GroupMemberState.MISSED) return

        var updated = call.copy(
            members = call.members.map {
                if (it.username == from) it.copy(state = GroupMemberState.JOINED) else it
            }
        )
        if (updated.phase == CallPhase.RINGING) {
            updated = updated.copy(phase = CallPhase.CONNECTED, connectedAt = System.currentTimeMillis())
            currentCall = updated
            listener.onCallChanged(updated)
            subscribeGroupAudio(updated)
            if (!startAudioFor(updated)) {
                sendGroupEnd(updated, "error")
                endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
                return
            }
        } else {
            currentCall = updated
            listener.onCallChanged(updated)
        }
        broadcastGroupUpdate(updated)
    }

    private fun onGroupDecline(callId: String, from: String, reason: String) {
        val call = currentCall ?: return
        if (!call.isGroup || call.direction != CallDirection.OUTGOING || call.callId != callId) return
        if (call.phase != CallPhase.RINGING && call.phase != CallPhase.CONNECTED) return
        val member = call.members.firstOrNull { it.username == from } ?: return
        if (member.state != GroupMemberState.INVITED) return
        val newState = if (reason == "busy") GroupMemberState.BUSY else GroupMemberState.DECLINED
        val updated = call.copy(
            members = call.members.map {
                if (it.username == from) it.copy(state = newState) else it
            }
        )
        currentCall = updated
        listener.onCallChanged(updated)
        broadcastGroupUpdate(updated)
        if (updated.phase == CallPhase.RINGING && updated.pendingInvites == 0 && updated.joinedCount <= 1) {
            val anyBusy = updated.members.any { it.state == GroupMemberState.BUSY }
            endActiveCall(if (anyBusy) EndReason.BUSY else EndReason.DECLINED, showEnded = true)
        }
    }

    private fun onGroupUpdate(callId: String, from: String, membersArr: JSONArray?) {
        val call = currentCall ?: return
        if (!call.isGroup || call.direction != CallDirection.INCOMING || call.callId != callId) return
        if (from != call.peerUsername || call.phase == CallPhase.ENDED) return
        val roster = parseRoster(membersArr)
        if (roster.isEmpty()) return
        if (roster.none { it.username == call.peerUsername } || roster.none { it.username == username }) return
        val updated = call.copy(members = roster)
        currentCall = updated
        listener.onCallChanged(updated)
    }

    private fun onGroupLeave(callId: String, from: String) {
        val call = currentCall ?: return
        if (!call.isGroup || call.direction != CallDirection.OUTGOING || call.callId != callId) return
        if (call.phase != CallPhase.CONNECTED && call.phase != CallPhase.RINGING) return
        val member = call.members.firstOrNull { it.username == from } ?: return
        if (member.state != GroupMemberState.JOINED) return
        val updated = call.copy(
            members = call.members.map {
                if (it.username == from) it.copy(state = GroupMemberState.LEFT) else it
            }
        )
        currentCall = updated
        listener.onCallChanged(updated)
        if (updated.joinedCount <= 1) {
            sendGroupEnd(updated, "ended")
            endActiveCall(EndReason.ENDED, showEnded = true)
            return
        }
        broadcastGroupUpdate(updated)
    }

    private fun onGroupEnd(callId: String, from: String, reason: String) {
        val call = currentCall ?: return
        if (!call.isGroup || call.callId != callId) return
        if (call.direction == CallDirection.INCOMING && from != call.peerUsername) return
        when {
            call.phase == CallPhase.RINGING && call.direction == CallDirection.INCOMING -> {
                endActiveCall(
                    if (reason == "timeout") EndReason.MISSED else EndReason.CANCELLED,
                    showEnded = false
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

    private fun onGroupPeerOffline(call: CallInfo, user: String) {
        if (call.direction == CallDirection.INCOMING) {
            if (user == call.peerUsername) {
                when (call.phase) {
                    CallPhase.RINGING -> endActiveCall(EndReason.CANCELLED, showEnded = false)
                    CallPhase.CONNECTED -> endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
                    else -> {}
                }
                return
            }
            val member = call.members.firstOrNull { it.username == user } ?: return
            if (member.state == GroupMemberState.INVITED || member.state == GroupMemberState.JOINED) {
                val updated = call.copy(
                    members = call.members.map {
                        if (it.username == user) it.copy(state = GroupMemberState.LEFT) else it
                    }
                )
                currentCall = updated
                listener.onCallChanged(updated)
            }
            return
        }
        // Coordinator: update the roster and keep the call alive while at least two people remain.
        val member = call.members.firstOrNull { it.username == user } ?: return
        if (member.state != GroupMemberState.INVITED && member.state != GroupMemberState.JOINED) return
        val wasJoined = member.state == GroupMemberState.JOINED
        val updated = call.copy(
            members = call.members.map {
                if (it.username == user) it.copy(state = GroupMemberState.LEFT) else it
            }
        )
        currentCall = updated
        listener.onCallChanged(updated)
        if (call.phase == CallPhase.RINGING && updated.pendingInvites == 0 && updated.joinedCount <= 1) {
            endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            return
        }
        if (wasJoined && updated.joinedCount <= 1) {
            sendGroupEnd(updated, "ended")
            endActiveCall(EndReason.PEER_OFFLINE, showEnded = true)
            return
        }
        broadcastGroupUpdate(updated)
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
                sendSignal(
                    m.username,
                    JSONObject().put("t", "gupdate").put("callId", call.callId).put("members", roster)
                )
            }
        }
    }

    private fun sendGroupEnd(call: CallInfo, reason: String) {
        for (m in call.members) {
            if (m.username == username) continue
            if (m.state == GroupMemberState.INVITED || m.state == GroupMemberState.JOINED) {
                sendSignal(
                    m.username,
                    JSONObject().put("t", "gend").put("callId", call.callId).put("reason", reason)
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
        stopAudioEngine()
        unsubscribeAllAudioTopics()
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

    // ------------------------------------------------------------------ audio

    /** Subscribes to a remote participant's audio topic and remembers who publishes there. */
    private fun subscribeAudioTopic(callId: String, sender: String) {
        val topic = audioTopic(callId, sender)
        val current = audioInboundTopics
        if (current.containsKey(topic)) return
        mqtt?.subscribe(topic)
        val updated = HashMap(current)
        updated[topic] = sender
        audioInboundTopics = updated
    }

    /** In a group call every other roster member gets a stream; silent ones simply send nothing. */
    private fun subscribeGroupAudio(call: CallInfo) {
        for (member in call.members) {
            if (member.username != username) subscribeAudioTopic(call.callId, member.username)
        }
    }

    private fun unsubscribeAllAudioTopics() {
        val topics = audioInboundTopics.keys.toList()
        audioInboundTopics = emptyMap()
        if (brokerState == BrokerState.CONNECTED) {
            for (topic in topics) mqtt?.unsubscribe(topic)
        }
    }

    private fun startAudioFor(call: CallInfo): Boolean {
        val callId = call.callId
        // Each device publishes on its own audio topic; peers subscribe to it.
        audioOutTopic = audioTopic(callId, username)
        activeAudioCallId = callId
        val engine = CallAudio(
            context = appContext,
            muted = call.muted,
            speakerOn = call.speakerOn,
            onFrame = { frame ->
                if (activeAudioCallId == callId) {
                    mqtt?.publish(audioOutTopic, frame)
                }
            },
            onLevel = { level ->
                mainHandler.post {
                    if (!stopped && currentCall?.callId == callId) listener.onAudioLevel(level)
                }
            },
            onError = { error ->
                mainHandler.post {
                    if (!stopped && currentCall?.callId == callId) handleAudioFailure(callId, error)
                }
            }
        )
        val started = engine.start()
        if (!started) {
            activeAudioCallId = ""
            audioOutTopic = ""
            return false
        }
        audio = engine
        return true
    }

    private fun stopAudioEngine() {
        activeAudioCallId = ""
        val engine = audio
        audio = null
        audioOutTopic = ""
        try { engine?.stop() } catch (_: Throwable) {}
        listener.onAudioLevel(0f)
    }

    private fun handleAudioFailure(callId: String, error: String) {
        Log.w(TAG, "Audio engine failure: $error")
        val call = currentCall ?: return
        if (call.callId != callId || call.phase != CallPhase.CONNECTED) return
        if (call.isGroup) {
            if (call.direction == CallDirection.OUTGOING) {
                sendGroupEnd(call, "error")
            } else {
                sendSignal(call.peerUsername, JSONObject().put("t", "gleave").put("callId", callId))
            }
        } else {
            sendSignal(
                call.peerUsername,
                JSONObject().put("t", "hangup").put("callId", callId).put("reason", "error")
            )
        }
        endActiveCall(EndReason.AUDIO_ERROR, showEnded = true)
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
