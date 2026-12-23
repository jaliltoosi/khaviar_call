package com.khaviar.call.webrtc

import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.webrtc.AudioTrack
import java.util.concurrent.ConcurrentHashMap

/**
 * Full-mesh WebRTC media manager.
 *
 * For a call with N participants each device keeps N-1 independent PeerConnections (one per
 * remote participant) and a single shared microphone capture; total mesh links for N members
 * are N*(N-1)/2. There is no SFU/MCU/TURN: media flows directly between peers over host or
 * server-reflexive candidates, while MQTT carries only control/signaling.
 */
class MeshCallManager(
    context: Context,
    initialMuted: Boolean,
    initialSpeakerOn: Boolean,
    private val listener: Listener
) {
    interface Listener {
        /** Emits a v2 signaling payload for one remote peer (`sdp_offer`, `sdp_answer`, ...). */
        fun onLocalSignal(remote: String, type: String, payload: JSONObject)
        fun onPeerState(remote: String, state: MediaConnectionState)
        fun onPeerPath(remote: String, path: DirectPathType, detail: String)
        fun onPeerFailure(remote: String, code: MediaFailureCode, detail: String)
        fun onRemoteTrack(remote: String, track: AudioTrack?)
    }

    private val webRtc = WebRtcManager(context)
    private val peers = ConcurrentHashMap<String, PeerConnectionManager>()
    private val earlyCandidates = ConcurrentHashMap<String, MutableList<JSONObject>>()
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var started = false

    val available: Boolean get() = webRtc.available

    init {
        webRtc.setMuted(initialMuted)
    }

    /** Starts audio focus/routing once for the whole call. */
    fun start(speakerOn: Boolean) {
        if (closed.get() || started) return
        started = true
        webRtc.startAudio(speakerOn)
    }

    fun setMuted(muted: Boolean) {
        webRtc.setMuted(muted)
    }

    fun setSpeaker(speakerOn: Boolean) {
        webRtc.setSpeaker(speakerOn)
    }

    /**
     * Creates the PeerConnection for [remote] if it does not exist yet.
     * When [offer] is true this side immediately creates and sends the SDP offer.
     */
    fun ensurePeer(remote: String, offer: Boolean): PeerConnectionManager? {
        if (closed.get()) return null
        peers[remote]?.let { return it }
        if (!webRtc.available) return null
        val created = webRtc.createPeerManager(remote, offer, peerListener) ?: return null
        val existing = peers.putIfAbsent(remote, created)
        if (existing != null) {
            created.close()
            return existing
        }
        Log.i(TAG, "ensurePeer remote=$remote offer=$offer peers=${peers.size}")
        flushEarlyCandidates(remote, created)
        if (offer) created.createOffer()
        return created
    }

    fun handleOffer(remote: String, sdp: String) {
        if (closed.get()) return
        val peer = peers[remote] ?: ensurePeer(remote, offer = false) ?: return
        flushEarlyCandidates(remote, peer)
        peer.handleRemoteOffer(sdp)
    }

    fun handleAnswer(remote: String, sdp: String) {
        if (closed.get()) return
        peers[remote]?.handleRemoteAnswer(sdp)
    }

    fun handleCandidate(remote: String, payload: JSONObject) {
        if (closed.get()) return
        val candidate = payload.optString("candidate")
        if (candidate.isBlank() || WebRtcConfig.isRelayCandidate(candidate)) return
        val peer = peers[remote]
        if (peer == null) {
            val list = earlyCandidates.computeIfAbsent(remote) { ArrayList() }
            synchronized(list) { if (list.size < 64) list.add(JSONObject(payload.toString())) }
            return
        }
        peer.addRemoteCandidate(
            payload.optString("sdpMid", "0"),
            payload.optInt("sdpMLineIndex", 0),
            candidate
        )
    }

    private fun flushEarlyCandidates(remote: String, peer: PeerConnectionManager) {
        val list = earlyCandidates.remove(remote) ?: return
        synchronized(list) {
            for (c in list) {
                val candidate = c.optString("candidate")
                if (candidate.isBlank() || WebRtcConfig.isRelayCandidate(candidate)) continue
                peer.addRemoteCandidate(
                    c.optString("sdpMid", "0"),
                    c.optInt("sdpMLineIndex", 0),
                    candidate
                )
            }
            list.clear()
        }
    }

    fun closePeer(remote: String) {
        earlyCandidates.remove(remote)
        peers.remove(remote)?.close()
    }

    fun refreshStats() {
        for (peer in peers.values) peer.refreshStats()
    }

    fun peerCount(): Int = peers.size

    fun closeAll() {
        if (!closed.compareAndSet(false, true)) return
        earlyCandidates.clear()
        for (peer in peers.values.toList()) {
            try {
                peer.close()
            } catch (_: Throwable) {
            }
        }
        peers.clear()
        try {
            webRtc.release()
        } catch (t: Throwable) {
            Log.w(TAG, "WebRTC release failed: ${t.message}")
        }
    }

    private val peerListener = object : PeerConnectionManager.Listener {
        override fun onLocalSdp(remote: String, type: String, sdp: String) {
            val signalType = if (type == "offer") "sdp_offer" else "sdp_answer"
            listener.onLocalSignal(remote, signalType, JSONObject().put("type", type).put("sdp", sdp))
        }

        override fun onLocalIce(remote: String, candidate: JSONObject) {
            listener.onLocalSignal(remote, "ice_candidate", candidate)
        }

        override fun onIceComplete(remote: String) {
            listener.onLocalSignal(remote, "ice_complete", JSONObject())
        }

        override fun onRemoteTrack(remote: String, track: AudioTrack?) {
            listener.onRemoteTrack(remote, track)
        }

        override fun onStateChanged(remote: String, state: MediaConnectionState) {
            listener.onPeerState(remote, state)
        }

        override fun onPathDetected(remote: String, path: DirectPathType, detail: String) {
            listener.onPeerPath(remote, path, detail)
        }

        override fun onFailure(remote: String, code: MediaFailureCode, detail: String) {
            listener.onPeerFailure(remote, code, detail)
        }
    }

    companion object {
        private const val TAG = "KhaviarMesh"
    }
}
