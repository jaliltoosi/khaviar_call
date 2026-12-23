package com.khaviar.call

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Small MQTT 3.1.1 client running over a secure WebSocket (WSS).
 *
 * Only the subset needed by Khaviar Call is implemented: CONNECT (clean session, no auth),
 * QoS 0/1 PUBLISH with PUBACK, SUBSCRIBE/SUBACK, UNSUBSCRIBE, PINGREQ and DISCONNECT. Using WSS
 * means the app works through ordinary HTTPS port 443/8884 firewalls on mobile networks.
 * Media never passes through MQTT; only control/presence/signaling do.
 */
class MqttOverWs(
    private val url: String,
    private val clientId: String,
    private val keepAliveSeconds: Int = 30,
    private val onConnected: () -> Unit,
    private val onDisconnected: (String) -> Unit,
    private val onMessage: (topic: String, payload: ByteArray, retained: Boolean) -> Unit,
    private val onSubAck: (packetId: Int) -> Unit = {}
) {
    companion object {
        private const val TAG = "KhaviarMqtt"
        private const val MAX_BUFFER = 512 * 1024
        private const val MAX_PACKET = 128 * 1024
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val sendLock = Any()
    private val inboxLock = Any()
    private val inbox = ByteArrayOutputStream()

    private var webSocket: WebSocket? = null
    @Volatile private var stopped = false
    @Volatile private var connected = false
    private val dropNotified = AtomicBoolean(false)
    private var nextPacketId = 0

    fun connect() {
        stopped = false
        dropNotified.set(false)
        val request = Request.Builder()
            .url(url)
            .header("Sec-WebSocket-Protocol", "mqtt")
            .build()
        synchronized(sendLock) {
            webSocket = http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (stopped) {
                        try { webSocket.close(1000, "bye") } catch (_: Throwable) {}
                        return
                    }
                    val ok = synchronized(sendLock) {
                        webSocket.send(packet(0x10, connectBody()).toByteString())
                    }
                    if (!ok) notifyDrop("connect_send_failed")
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    onBytes(bytes.toByteArray())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    // The broker only speaks binary MQTT frames; ignore anything else.
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    try { webSocket.close(1000, null) } catch (_: Throwable) {}
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    notifyDrop("closed:$code")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.d(TAG, "WebSocket failure: ${t.message}")
                    notifyDrop(t.message ?: "failure")
                }
            })
        }
    }

    fun stop() {
        stopped = true
        val wasConnected = connected
        connected = false
        val ws = synchronized(sendLock) {
            if (wasConnected) {
                try {
                    webSocket?.send(byteArrayOf(0xE0.toByte(), 0x00).toByteString())
                } catch (_: Throwable) {}
            }
            webSocket
        }
        try { ws?.close(1000, "bye") } catch (_: Throwable) {}
    }

    fun subscribe(topic: String, qos: Int = 1): Int {
        synchronized(sendLock) {
            if (!connected) return -1
            val id = newPacketIdLocked()
            val body = ByteArrayOutputStream()
            writeShort(body, id)
            writeString(body, topic)
            body.write(qos.coerceIn(0, 1)) // requested QoS 0/1
            if (!sendLocked(packet(0x82, body.toByteArray()))) return -1
            return id
        }
    }

    fun unsubscribe(topic: String) {
        synchronized(sendLock) {
            if (!connected) return
            val id = newPacketIdLocked()
            val body = ByteArrayOutputStream()
            writeShort(body, id)
            writeString(body, topic)
            sendLocked(packet(0xA2, body.toByteArray()))
        }
    }

    fun publish(topic: String, payload: ByteArray, retained: Boolean = false, qos: Int = 0): Boolean {
        synchronized(sendLock) {
            if (!connected) return false
            val q = qos.coerceIn(0, 1)
            val body = ByteArrayOutputStream()
            writeString(body, topic)
            if (q > 0) writeShort(body, newPacketIdLocked()) // PUBLISH packet identifier
            body.write(payload)
            val header = 0x30 or (q shl 1) or (if (retained) 0x01 else 0x00)
            return sendLocked(packet(header, body.toByteArray()))
        }
    }

    fun ping() {
        synchronized(sendLock) {
            if (!connected) return
            sendLocked(byteArrayOf(0xC0.toByte(), 0x00))
        }
    }

    private fun sendLocked(bytes: ByteArray): Boolean {
        return try {
            webSocket?.send(bytes.toByteString()) ?: false
        } catch (t: Throwable) {
            Log.d(TAG, "send failed: ${t.message}")
            false
        }
    }

    private fun newPacketIdLocked(): Int {
        nextPacketId = if (nextPacketId >= 0xFFFF) 1 else nextPacketId + 1
        return nextPacketId
    }

    private fun connectBody(): ByteArray {
        val body = ByteArrayOutputStream()
        writeString(body, "MQTT")
        body.write(0x04) // protocol level 3.1.1
        body.write(0x02) // clean session, no will, no username/password
        writeShort(body, keepAliveSeconds)
        writeString(body, clientId)
        return body.toByteArray()
    }

    private fun notifyDrop(reason: String) {
        if (stopped) return
        connected = false
        if (dropNotified.compareAndSet(false, true)) {
            onDisconnected(reason)
        }
    }

    private fun onBytes(data: ByteArray) {
        val packets = ArrayList<Pair<Int, ByteArray>>()
        synchronized(inboxLock) {
            try {
                inbox.write(data)
            } catch (_: Throwable) {
                inbox.reset()
                return
            }
            if (inbox.size() > MAX_BUFFER) {
                inbox.reset()
                return
            }
            val buf = inbox.toByteArray()
            var pos = 0
            while (pos < buf.size) {
                val header = buf[pos].toInt() and 0xFF
                val type = header ushr 4
                if (type == 0 || type == 15) {
                    inbox.reset()
                    return
                }
                var mult = 1
                var remaining = 0
                var i = pos + 1
                var lengthComplete = false
                var tooLarge = false
                while (i < buf.size) {
                    val b = buf[i].toInt() and 0xFF
                    remaining += (b and 0x7F) * mult
                    i++
                    if ((b and 0x80) == 0) {
                        lengthComplete = true
                        break
                    }
                    mult *= 128
                    if (mult > 128 * 128 * 128) {
                        tooLarge = true
                        break
                    }
                }
                if (tooLarge || remaining > MAX_PACKET) {
                    inbox.reset()
                    return
                }
                if (!lengthComplete) break
                if (i + remaining > buf.size) break
                packets.add(header to buf.copyOfRange(i, i + remaining))
                pos = i + remaining
            }
            val rest = if (pos < buf.size) buf.copyOfRange(pos, buf.size) else ByteArray(0)
            inbox.reset()
            if (rest.isNotEmpty()) inbox.write(rest)
        }
        for ((header, body) in packets) handlePacket(header, body)
    }

    private fun handlePacket(header: Int, body: ByteArray) {
        when (header ushr 4) {
            2 -> { // CONNACK
                val rc = if (body.size >= 2) body[1].toInt() and 0xFF else 255
                if (rc == 0) {
                    if (stopped) return
                    connected = true
                    onConnected()
                } else {
                    Log.w(TAG, "CONNACK refused: $rc")
                    try { webSocket?.close(1000, "refused") } catch (_: Throwable) {}
                    notifyDrop("connack:$rc")
                }
            }
            3 -> { // PUBLISH
                if (body.size < 2) return
                val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                if (topicLen <= 0 || body.size < 2 + topicLen) return
                val topic = String(body, 2, topicLen, Charsets.UTF_8)
                val qos = (header shr 1) and 0x03
                var idx = 2 + topicLen
                var packetId = 0
                if (qos > 0) {
                    if (body.size < idx + 2) return
                    packetId = ((body[idx].toInt() and 0xFF) shl 8) or (body[idx + 1].toInt() and 0xFF)
                    idx += 2
                }
                val payload = if (idx < body.size) body.copyOfRange(idx, body.size) else ByteArray(0)
                val retained = (header and 0x01) != 0
                try {
                    onMessage(topic, payload, retained)
                } catch (t: Throwable) {
                    Log.w(TAG, "message handler failed: ${t.message}")
                }
                if (qos == 1 && packetId > 0) {
                    // PUBACK for inbound QoS 1 control messages.
                    try {
                        synchronized(sendLock) {
                            if (connected) {
                                sendLocked(
                                    packet(
                                        0x40,
                                        byteArrayOf((packetId shr 8).toByte(), (packetId and 0xFF).toByte())
                                    )
                                )
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            9 -> { // SUBACK
                if (body.size >= 2) {
                    val id = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                    onSubAck(id)
                }
            }
            else -> {
                // PUBACK / PINGRESP / UNSUBACK carry no information we need.
            }
        }
    }

    private fun packet(header: Int, body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(body.size + 5)
        out.write(header)
        var value = body.size
        do {
            var encoded = value % 128
            value /= 128
            if (value > 0) encoded = encoded or 0x80
            out.write(encoded)
        } while (value > 0)
        out.write(body)
        return out.toByteArray()
    }

    private fun writeString(out: ByteArrayOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeShort(out, bytes.size)
        out.write(bytes)
    }

    private fun writeShort(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
