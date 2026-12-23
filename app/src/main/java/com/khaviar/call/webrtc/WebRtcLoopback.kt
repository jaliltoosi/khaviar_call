package com.khaviar.call.webrtc

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug-only self test: creates two independent PeerConnections on this device through the
 * real WebRtcManager/PeerConnectionManager stack, negotiates SDP/ICE like a real call and
 * reports the selected candidate pair from WebRTC getStats.
 *
 * It proves the library, Opus/DTLS/ICE stack and local host path work on the device, but it is
 * NOT a substitute for two-device network testing.
 */
object WebRtcLoopback {
    private const val TAG = "KhaviarLoopback"

    fun run(context: Context, onResult: (String) -> Unit = {}) {
        LoopbackSession(context, onResult).start()
    }

    private fun finish(result: String, onResult: (String) -> Unit) {
        Log.i(TAG, "RESULT: $result")
        try {
            onResult(result)
        } catch (_: Throwable) {
        }
    }

    private class LoopbackSession(
        context: Context,
        private val onResult: (String) -> Unit
    ) {
        private val main = Handler(Looper.getMainLooper())
        private val manager = WebRtcManager(context)
        private val done = AtomicBoolean(false)
        private val sdpCount = AtomicInteger(0)
        private val iceCount = AtomicInteger(0)
        private val remoteTracks = AtomicInteger(0)
        private val states = JSONObject()
        private var peerA: PeerConnectionManager? = null
        private var peerB: PeerConnectionManager? = null

        private val listenerA = object : PeerConnectionManager.Listener {
            override fun onLocalSdp(remote: String, type: String, sdp: String) {
                sdpCount.incrementAndGet()
                Log.i(TAG, "A -> local $type sdp (${sdp.length} chars)")
                if (type == "offer") peerB?.handleRemoteOffer(sdp) else peerB?.handleRemoteAnswer(sdp)
            }

            override fun onLocalIce(remote: String, candidate: JSONObject) {
                iceCount.incrementAndGet()
                peerB?.addRemoteCandidate(
                    candidate.optString("sdpMid", "0"),
                    candidate.optInt("sdpMLineIndex", 0),
                    candidate.optString("candidate")
                )
            }

            override fun onIceComplete(remote: String) {}
            override fun onRemoteTrack(remote: String, track: org.webrtc.AudioTrack?) {
                remoteTracks.incrementAndGet()
            }

            override fun onStateChanged(remote: String, state: MediaConnectionState) {
                states.put("A", state.name)
            }

            override fun onPathDetected(remote: String, path: DirectPathType, detail: String) {
                Log.i(TAG, "A path: ${path.label} ($detail)")
                if (done.compareAndSet(false, true)) {
                    val result = "SUCCESS path=${path.label} detail=$detail states=$states " +
                        "sdp=$sdpCount ice=$iceCount remoteTracks=$remoteTracks"
                    main.postDelayed({ closeAndFinish(result) }, 1500)
                }
            }

            override fun onFailure(remote: String, code: MediaFailureCode, detail: String) {
                fail("A", code, detail)
            }
        }

        private val listenerB = object : PeerConnectionManager.Listener {
            override fun onLocalSdp(remote: String, type: String, sdp: String) {
                sdpCount.incrementAndGet()
                Log.i(TAG, "B -> local $type sdp (${sdp.length} chars)")
                peerA?.handleRemoteAnswer(sdp)
            }

            override fun onLocalIce(remote: String, candidate: JSONObject) {
                iceCount.incrementAndGet()
                peerA?.addRemoteCandidate(
                    candidate.optString("sdpMid", "0"),
                    candidate.optInt("sdpMLineIndex", 0),
                    candidate.optString("candidate")
                )
            }

            override fun onIceComplete(remote: String) {}
            override fun onRemoteTrack(remote: String, track: org.webrtc.AudioTrack?) {
                remoteTracks.incrementAndGet()
            }

            override fun onStateChanged(remote: String, state: MediaConnectionState) {
                states.put("B", state.name)
            }

            override fun onPathDetected(remote: String, path: DirectPathType, detail: String) {
                Log.i(TAG, "B path: ${path.label} ($detail)")
            }

            override fun onFailure(remote: String, code: MediaFailureCode, detail: String) {
                fail("B", code, detail)
            }
        }

        fun start() {
            if (!manager.available) {
                WebRtcLoopback.finish("FAILED: webrtc_unavailable", onResult)
                return
            }
            manager.startAudio(false)
            peerA = manager.createPeerManager("loop_b", true, listenerA)
            peerB = manager.createPeerManager("loop_a", false, listenerB)
            if (peerA == null || peerB == null) {
                done.set(true)
                closeAndFinish("FAILED: peer_create_failed")
                return
            }
            main.postDelayed({
                if (done.compareAndSet(false, true)) {
                    closeAndFinish(
                        "TIMEOUT states=$states sdp=$sdpCount ice=$iceCount remoteTracks=$remoteTracks"
                    )
                }
            }, 25_000)
            peerA?.createOffer()
            Log.i(TAG, "Loopback test started; stun=${WebRtcConfig.stunUrls}")
        }

        private fun fail(side: String, code: MediaFailureCode, detail: String) {
            Log.w(TAG, "$side failure: ${code.wire} $detail")
            if (done.compareAndSet(false, true)) {
                closeAndFinish(
                    "FAILED: ${code.wire} ($detail) states=$states sdp=$sdpCount " +
                        "ice=$iceCount remoteTracks=$remoteTracks"
                )
            }
        }

        private fun closeAndFinish(result: String) {
            val a = peerA
            val b = peerB
            peerA = null
            peerB = null
            try {
                a?.close()
            } catch (_: Throwable) {
            }
            try {
                b?.close()
            } catch (_: Throwable) {
            }
            try {
                manager.release()
            } catch (_: Throwable) {
            }
            WebRtcLoopback.finish(result, onResult)
        }
    }
}
