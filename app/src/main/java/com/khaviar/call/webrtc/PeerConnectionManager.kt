package com.khaviar.call.webrtc

import android.os.Handler
import android.util.Log
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.IceCandidateErrorEvent
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStats
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One independent WebRTC PeerConnection to one remote user.
 *
 * Used for both two-party calls and every leg of a group mesh. Host/srflx candidates are
 * exchanged via trickle ICE; relay candidates are never generated (STUN-only config) and are
 * filtered if a malicious peer sends one. ICE restarts are attempted once by the offerer side.
 */
class PeerConnectionManager(
    val remote: String,
    val isOfferer: Boolean,
    factory: PeerConnectionFactory,
    private val localAudioTrack: AudioTrack,
    private val onLocalTrackDisposed: () -> Unit,
    private val listener: Listener,
    private val mainHandler: Handler
) {
    interface Listener {
        fun onLocalSdp(remote: String, type: String, sdp: String)
        fun onLocalIce(remote: String, candidate: JSONObject)
        fun onIceComplete(remote: String)
        fun onRemoteTrack(remote: String, track: AudioTrack?)
        fun onStateChanged(remote: String, state: MediaConnectionState)
        fun onPathDetected(remote: String, path: DirectPathType, detail: String)
        fun onFailure(remote: String, code: MediaFailureCode, detail: String)
    }

    private data class PendingCandidate(
        val sdpMid: String,
        val sdpMLineIndex: Int,
        val sdp: String,
        val receivedAt: Long
    )

    companion object {
        private const val TAG = "KhaviarPeer"
        private const val CANDIDATE_TTL_MS = 30_000L
        private const val RECONNECT_TIMEOUT_MS = 6_000L
        private const val ICE_RESTART_TIMEOUT_MS = 7_000L
    }

    private val closed = AtomicBoolean(false)
    private val remoteDescriptionSet = AtomicBoolean(false)
    private val remoteCandidates = HashSet<String>()
    private val pendingCandidates = ArrayList<PendingCandidate>()
    private val knownRemoteTrackIds = HashSet<String>()
    private val remoteAudioTracks = CopyOnWriteArrayList<AudioTrack>()

    @Volatile
    private var peerConnection: PeerConnection? = null
    @Volatile
    private var state: MediaConnectionState = MediaConnectionState.NEW
    @Volatile
    private var everConnected = false
    @Volatile
    private var offerInFlight = false
    @Volatile
    private var iceRestartAttempted = false
    @Volatile
    private var localCandidateCount = 0
    @Volatile
    private var remoteCandidateCount = 0
    @Volatile
    private var sawLocalSrflx = false
    @Volatile
    private var sawRemoteSrflx = false
    @Volatile
    private var stunErrorCount = 0
    private var reconnectRunnable: Runnable? = null

    init {
        try {
            val pc = factory.createPeerConnection(WebRtcConfig.rtcConfiguration(), createObserver())
                ?: throw IllegalStateException("createPeerConnection returned null")
            pc.addTrack(localAudioTrack, listOf("khc_stream"))
            peerConnection = pc
        } catch (t: Throwable) {
            Log.e(TAG, "Peer connection creation failed for $remote", t)
            closed.set(true)
            mainHandler.post { listener.onFailure(remote, MediaFailureCode.ICE_FAILED, "pc_create_failed") }
        }
    }

    val currentState: MediaConnectionState get() = state

    /** Creates and sends an SDP offer (caller side in 1:1, lower username in mesh). */
    fun createOffer(iceRestart: Boolean = false) {
        if (closed.get()) return
        val pc = peerConnection ?: return
        if (offerInFlight) return
        offerInFlight = true
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            if (iceRestart) mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        try {
            pc.createOffer(object : SdpObserver {
                override fun onCreateSuccess(sdp: SessionDescription?) {
                    if (sdp == null || closed.get()) {
                        offerInFlight = false
                        return
                    }
                    val target = peerConnection ?: run {
                        offerInFlight = false
                        return
                    }
                    target.setLocalDescription(object : SdpObserver {
                        override fun onSetSuccess() {
                            offerInFlight = false
                            post { listener.onLocalSdp(remote, "offer", sdp.description) }
                        }

                        override fun onSetFailure(error: String?) {
                            offerInFlight = false
                            Log.w(TAG, "setLocalDescription(offer) failed for $remote: $error")
                        }

                        override fun onCreateSuccess(sdp: SessionDescription?) {}
                        override fun onCreateFailure(error: String?) {}
                    }, sdp)
                }

                override fun onCreateFailure(error: String?) {
                    offerInFlight = false
                    Log.w(TAG, "createOffer failed for $remote: $error")
                }

                override fun onSetSuccess() {}
                override fun onSetFailure(error: String?) {}
            }, constraints)
        } catch (t: Throwable) {
            offerInFlight = false
            Log.w(TAG, "createOffer exception for $remote: ${t.message}")
        }
    }

    fun handleRemoteOffer(sdp: String) {
        if (closed.get()) return
        val pc = peerConnection ?: return
        try {
            pc.setRemoteDescription(object : SdpObserver {
                override fun onSetSuccess() {
                    if (closed.get()) return
                    remoteDescriptionSet.set(true)
                    flushPendingCandidates()
                    val target = peerConnection ?: return
                    target.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            if (answer == null || closed.get()) return
                            val p = peerConnection ?: return
                            p.setLocalDescription(object : SdpObserver {
                                override fun onSetSuccess() {
                                    post { listener.onLocalSdp(remote, "answer", answer.description) }
                                }

                                override fun onSetFailure(error: String?) {
                                    Log.w(TAG, "setLocalDescription(answer) failed for $remote: $error")
                                }

                                override fun onCreateSuccess(sdp: SessionDescription?) {}
                                override fun onCreateFailure(error: String?) {}
                            }, answer)
                        }

                        override fun onCreateFailure(error: String?) {
                            Log.w(TAG, "createAnswer failed for $remote: $error")
                        }

                        override fun onSetSuccess() {}
                        override fun onSetFailure(error: String?) {}
                    }, MediaConstraints())
                }

                override fun onSetFailure(error: String?) {
                    Log.w(TAG, "setRemoteDescription(offer) failed for $remote: $error")
                    post { listener.onFailure(remote, MediaFailureCode.ICE_FAILED, "bad_remote_offer") }
                }

                override fun onCreateSuccess(sdp: SessionDescription?) {}
                override fun onCreateFailure(error: String?) {}
            }, SessionDescription(SessionDescription.Type.OFFER, sdp))
        } catch (t: Throwable) {
            Log.w(TAG, "handleRemoteOffer exception for $remote: ${t.message}")
        }
    }

    fun handleRemoteAnswer(sdp: String) {
        if (closed.get()) return
        val pc = peerConnection ?: return
        try {
            pc.setRemoteDescription(object : SdpObserver {
                override fun onSetSuccess() {
                    remoteDescriptionSet.set(true)
                    flushPendingCandidates()
                }

                override fun onSetFailure(error: String?) {
                    Log.w(TAG, "setRemoteDescription(answer) failed for $remote: $error")
                    post { listener.onFailure(remote, MediaFailureCode.ICE_FAILED, "bad_remote_answer") }
                }

                override fun onCreateSuccess(sdp: SessionDescription?) {}
                override fun onCreateFailure(error: String?) {}
            }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
        } catch (t: Throwable) {
            Log.w(TAG, "handleRemoteAnswer exception for $remote: ${t.message}")
        }
    }

    fun addRemoteCandidate(sdpMid: String, sdpMLineIndex: Int, candidate: String) {
        if (closed.get()) return
        if (candidate.isBlank()) return
        if (WebRtcConfig.isRelayCandidate(candidate)) {
            Log.w(TAG, "Dropped forbidden relay candidate from $remote")
            return
        }
        synchronized(remoteCandidates) {
            if (!remoteCandidates.add(candidate)) return
        }
        remoteCandidateCount++
        if (candidate.lowercase().contains("typ srflx")) sawRemoteSrflx = true
        val pc = peerConnection ?: return
        if (!remoteDescriptionSet.get()) {
            synchronized(pendingCandidates) {
                pendingCandidates.add(
                    PendingCandidate(
                        sdpMid.ifBlank { "0" },
                        sdpMLineIndex.coerceAtLeast(0),
                        candidate,
                        System.currentTimeMillis()
                    )
                )
            }
            return
        }
        addCandidateToPeer(pc, sdpMid.ifBlank { "0" }, sdpMLineIndex.coerceAtLeast(0), candidate)
    }

    private fun addCandidateToPeer(pc: PeerConnection, sdpMid: String, index: Int, candidate: String) {
        try {
            pc.addIceCandidate(IceCandidate(sdpMid, index, candidate))
        } catch (t: Throwable) {
            Log.w(TAG, "addIceCandidate failed for $remote: ${t.message}")
        }
    }

    private fun flushPendingCandidates() {
        val pc = peerConnection ?: return
        val now = System.currentTimeMillis()
        val toAdd = ArrayList<PendingCandidate>()
        synchronized(pendingCandidates) {
            val it = pendingCandidates.iterator()
            while (it.hasNext()) {
                val c = it.next()
                it.remove()
                if (now - c.receivedAt <= CANDIDATE_TTL_MS && !WebRtcConfig.isRelayCandidate(c.sdp)) {
                    toAdd.add(c)
                }
            }
        }
        for (c in toAdd) addCandidateToPeer(pc, c.sdpMid, c.sdpMLineIndex, c.sdp)
    }

    /** Refresh diagnostics once connected (path is also re-queried after ICE restart). */
    fun refreshStats() {
        queryStats()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        cancelReconnect()
        state = MediaConnectionState.CLOSED
        for (track in remoteAudioTracks) {
            try {
                track.setEnabled(false)
            } catch (_: Throwable) {
            }
        }
        remoteAudioTracks.clear()
        val pc = peerConnection
        peerConnection = null
        try {
            pc?.close()
            pc?.dispose()
        } catch (_: Throwable) {
        }
        try {
            localAudioTrack.dispose()
        } catch (_: Throwable) {
        }
        onLocalTrackDisposed()
        synchronized(pendingCandidates) { pendingCandidates.clear() }
    }

    private fun createObserver(): PeerConnection.Observer = object : PeerConnection.Observer {
        override fun onSignalingChange(newState: PeerConnection.SignalingState?) {}

        override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
            if (closed.get()) return
            Log.d(TAG, "ICE $remote -> $newState")
            when (newState) {
                PeerConnection.IceConnectionState.CONNECTED,
                PeerConnection.IceConnectionState.COMPLETED -> {
                    cancelReconnect()
                    everConnected = true
                    setState(MediaConnectionState.CONNECTED)
                    queryStats()
                }
                PeerConnection.IceConnectionState.CHECKING,
                PeerConnection.IceConnectionState.NEW -> {
                    if (!everConnected) setState(MediaConnectionState.CONNECTING)
                }
                PeerConnection.IceConnectionState.DISCONNECTED -> {
                    if (everConnected) {
                        setState(MediaConnectionState.RECONNECTING)
                        scheduleReconnectCheck()
                    }
                }
                PeerConnection.IceConnectionState.FAILED -> {
                    handleIceFailure()
                }
                PeerConnection.IceConnectionState.CLOSED -> {
                    if (state != MediaConnectionState.FAILED) setState(MediaConnectionState.CLOSED)
                }
                null -> {}
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) {}

        override fun onIceGatheringChange(newState: PeerConnection.IceGatheringState?) {
            if (closed.get()) return
            if (newState == PeerConnection.IceGatheringState.COMPLETE) {
                Log.d(TAG, "ICE gathering complete for $remote (localCandidates=$localCandidateCount)")
                post { listener.onIceComplete(remote) }
                if (localCandidateCount == 0) {
                    fail(MediaFailureCode.NETWORK_RESTRICTED, "no_local_candidates")
                }
            }
        }

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (closed.get() || candidate == null) return
            val sdp = candidate.sdp ?: return
            if (WebRtcConfig.isRelayCandidate(sdp)) {
                Log.w(TAG, "Suppressed relay candidate for $remote")
                return
            }
            localCandidateCount++
            val type = WebRtcConfig.candidateType(sdp)
            if (type == DirectPathType.SRFLX) sawLocalSrflx = true
            val json = try {
                JSONObject()
                    .put("sdpMid", candidate.sdpMid ?: "0")
                    .put("sdpMLineIndex", candidate.sdpMLineIndex)
                    .put("candidate", sdp)
            } catch (_: Throwable) {
                return
            }
            post { listener.onLocalIce(remote, json) }
        }

        override fun onIceCandidateError(event: IceCandidateErrorEvent?) {
            if (event == null) return
            stunErrorCount++
            Log.w(TAG, "ICE candidate error for $remote: ${event.errorCode} ${event.url} ${event.errorText}")
            // STUN failures are classified once ICE actually fails (see pickFailureCode) so that
            // local host candidates still get a chance to establish a direct LAN path.
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}

        override fun onAddStream(stream: MediaStream?) {
            stream?.audioTracks?.forEach { track -> attachRemoteTrack(track) }
        }

        override fun onRemoveStream(stream: MediaStream?) {}

        override fun onDataChannel(channel: DataChannel?) {}

        override fun onRenegotiationNeeded() {}

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            val track = receiver?.track()
            if (track is AudioTrack) attachRemoteTrack(track)
        }

        override fun onTrack(transceiver: RtpTransceiver?) {
            val track = transceiver?.receiver?.track()
            if (track is AudioTrack) attachRemoteTrack(track)
        }
    }

    private fun attachRemoteTrack(track: AudioTrack) {
        if (closed.get()) return
        synchronized(knownRemoteTrackIds) {
            if (!knownRemoteTrackIds.add(track.id())) return
        }
        try {
            track.setEnabled(true)
        } catch (_: Throwable) {
        }
        remoteAudioTracks.add(track)
        Log.d(TAG, "Remote audio track attached from $remote")
        post { listener.onRemoteTrack(remote, track) }
    }

    private fun setState(newState: MediaConnectionState) {
        if (state == newState) return
        state = newState
        post { listener.onStateChanged(remote, newState) }
    }

    private fun scheduleReconnectCheck() {
        cancelReconnect()
        val runnable = Runnable {
            if (closed.get()) return@Runnable
            if (state == MediaConnectionState.RECONNECTING) {
                if (isOfferer && !iceRestartAttempted) {
                    iceRestartAttempted = true
                    Log.d(TAG, "Attempting ICE restart for $remote")
                    try {
                        peerConnection?.restartIce()
                    } catch (_: Throwable) {
                    }
                    createOffer(iceRestart = true)
                    mainHandler.postDelayed({
                        if (!closed.get() && state == MediaConnectionState.RECONNECTING) {
                            fail(pickFailureCode(), "ice_reconnect_timeout")
                        }
                    }, ICE_RESTART_TIMEOUT_MS).also { reconnectRunnable = null }
                } else {
                    fail(pickFailureCode(), "ice_disconnected_timeout")
                }
            }
        }
        reconnectRunnable = runnable
        mainHandler.postDelayed(runnable, RECONNECT_TIMEOUT_MS)
    }

    private fun handleIceFailure() {
        if (closed.get()) return
        if (isOfferer && !iceRestartAttempted && everConnected) {
            iceRestartAttempted = true
            setState(MediaConnectionState.RECONNECTING)
            Log.d(TAG, "ICE failed for $remote, attempting restart")
            try {
                peerConnection?.restartIce()
            } catch (_: Throwable) {
            }
            createOffer(iceRestart = true)
            mainHandler.postDelayed({
                if (!closed.get() && state == MediaConnectionState.RECONNECTING) {
                    fail(pickFailureCode(), "ice_restart_failed")
                }
            }, ICE_RESTART_TIMEOUT_MS)
        } else {
            fail(pickFailureCode(), "ice_failed")
        }
    }

    private fun pickFailureCode(): MediaFailureCode = when {
        localCandidateCount == 0 -> MediaFailureCode.NETWORK_RESTRICTED
        remoteCandidateCount == 0 -> MediaFailureCode.PEER_UNREACHABLE
        !everConnected && !sawLocalSrflx && stunErrorCount > 0 -> MediaFailureCode.STUN_UNREACHABLE
        else -> MediaFailureCode.DIRECT_CONNECTION_FAILED
    }

    private fun fail(code: MediaFailureCode, detail: String) {
        if (closed.get()) return
        cancelReconnect()
        state = MediaConnectionState.FAILED
        post { listener.onFailure(remote, code, detail) }
    }

    private fun cancelReconnect() {
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectRunnable = null
    }

    private fun queryStats() {
        val pc = peerConnection ?: return
        if (closed.get()) return
        try {
            pc.getStats { report ->
                if (report == null || closed.get()) return@getStats
                try {
                    parseSelectedPath(report)
                } catch (t: Throwable) {
                    Log.d(TAG, "stats parse failed: ${t.message}")
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun parseSelectedPath(report: org.webrtc.RTCStatsReport) {
        val map: Map<String, RTCStats> = report.statsMap
        var chosen: RTCStats? = null
        for (s in map.values) {
            if (s.type != "candidate-pair") continue
            val m = s.members
            val stateValue = m["state"]?.toString()
            val nominated = m["nominated"] as? Boolean ?: false
            if (stateValue == "succeeded" && nominated) {
                chosen = s
                break
            }
            if (stateValue == "succeeded" && chosen == null) chosen = s
        }
        val pair = chosen ?: return
        val members = pair.members
        val localId = members["localCandidateId"]?.toString()
        val remoteId = members["remoteCandidateId"]?.toString()
        val localStats = localId?.let { map[it] }
        val remoteStats = remoteId?.let { map[it] }
        val localType = localStats?.members?.get("candidateType")?.toString()
        val remoteType = remoteStats?.members?.get("candidateType")?.toString()
        if (localType == "relay" || remoteType == "relay") {
            fail(MediaFailureCode.DIRECT_CONNECTION_FAILED, "relay_candidate_forbidden")
            return
        }
        val path = when {
            localType == "relay" || remoteType == "relay" -> DirectPathType.UNKNOWN
            localType == "srflx" || remoteType == "srflx" -> DirectPathType.SRFLX
            localType == "prflx" || remoteType == "prflx" -> DirectPathType.PRFLX
            localType == "host" || remoteType == "host" -> DirectPathType.HOST
            else -> DirectPathType.UNKNOWN
        }
        val detail = "local=$localType remote=$remoteType"
        Log.d(TAG, "Selected candidate pair for $remote: $detail")
        post { listener.onPathDetected(remote, path, detail) }
    }

    private fun post(block: () -> Unit) {
        if (closed.get()) return
        mainHandler.post {
            if (!closed.get()) {
                try {
                    block()
                } catch (t: Throwable) {
                    Log.w(TAG, "callback error: ${t.message}")
                }
            }
        }
    }
}
