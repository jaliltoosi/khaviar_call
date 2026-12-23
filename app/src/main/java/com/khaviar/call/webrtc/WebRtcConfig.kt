package com.khaviar.call.webrtc

import com.khaviar.call.BuildConfig
import org.webrtc.PeerConnection

/** Independent media connection state for every remote peer. */
enum class MediaConnectionState { NEW, CONNECTING, CONNECTED, RECONNECTING, FAILED, CLOSED }

/** Direct-connection failure codes surfaced to the UI and signaling `call_error`. */
enum class MediaFailureCode(val wire: String) {
    STUN_UNREACHABLE("STUN_UNREACHABLE"),
    ICE_FAILED("ICE_FAILED"),
    NETWORK_RESTRICTED("NETWORK_RESTRICTED"),
    PEER_UNREACHABLE("PEER_UNREACHABLE"),
    SIGNALING_TIMEOUT("SIGNALING_TIMEOUT"),
    DIRECT_CONNECTION_FAILED("DIRECT_CONNECTION_FAILED")
}

/** Type of the selected ICE candidate pair. Relay is never allowed. */
enum class DirectPathType(val label: String) {
    HOST("host"),
    SRFLX("srflx"),
    PRFLX("prflx"),
    UNKNOWN("unknown")
}

/**
 * STUN-only WebRTC configuration.
 *
 * Rules enforced here:
 *  - only `stun:`/`stuns:` URLs are accepted (TURN/credential URLs are rejected),
 *  - no ICE username/password/credential exists anywhere,
 *  - ICE transport policy is ALL with host/server-reflexive direct paths; there is no relay server
 *    to allocate relay candidates even if one were requested,
 *  - relay candidates are rejected both when sending and receiving candidates.
 */
object WebRtcConfig {
    private val DEFAULT_STUN = listOf("stun:stun.l.google.com:19302")

    @Volatile
    var stunUrls: List<String> = parseStunUrls(BuildConfig.STUN_URLS)
        private set

    /** Configure additional/alternative public STUN servers. TURN entries are rejected. */
    fun setStunUrls(urls: List<String>) {
        val clean = sanitize(urls)
        require(clean.isNotEmpty()) { "At least one stun: URL is required" }
        stunUrls = clean
    }

    private fun sanitize(urls: List<String>): List<String> = urls
        .map { it.trim() }
        .filter { it.startsWith("stun:", ignoreCase = true) || it.startsWith("stuns:", ignoreCase = true) }
        .distinct()

    private fun parseStunUrls(raw: String): List<String> =
        sanitize(raw.split(",")).ifEmpty { DEFAULT_STUN }

    fun iceServers(): List<PeerConnection.IceServer> =
        stunUrls.map { PeerConnection.IceServer.builder(it).createIceServer() }

    fun rtcConfiguration(): PeerConnection.RTCConfiguration =
        PeerConnection.RTCConfiguration(iceServers()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // ALL still only uses direct candidates because no TURN server is configured.
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            // Never configure a relay; TURN is forbidden in Khaviar Call.
        }

    fun isRelayCandidate(candidateSdp: String): Boolean {
        val lower = candidateSdp.lowercase()
        return lower.contains("typ relay")
    }

    fun candidateType(candidateSdp: String): DirectPathType = when {
        candidateSdp.lowercase().contains("typ host") -> DirectPathType.HOST
        candidateSdp.lowercase().contains("typ srflx") -> DirectPathType.SRFLX
        candidateSdp.lowercase().contains("typ prflx") -> DirectPathType.PRFLX
        else -> DirectPathType.UNKNOWN
    }

    fun failureLabel(code: MediaFailureCode): String = code.wire
}
