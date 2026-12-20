package com.khaviar.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * G.711 mu-law voice engine for a call.
 *
 * Audio is captured at 8 kHz mono in 40 ms frames (320 samples -> 320 mu-law bytes), sent over
 * the MQTT relay by the manager, and played back through a small jitter queue per remote
 * participant. In a group call all incoming queues are decoded and summed into one output
 * frame. Using 8 kHz companded audio keeps one stream around 64 kbit/s, which is friendly to
 * mobile data and to the relay, while still giving classic telephone voice quality.
 */
class CallAudio(
    context: Context,
    muted: Boolean,
    speakerOn: Boolean,
    private val onFrame: (ByteArray) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onError: (String) -> Unit
) {
    companion object {
        const val SAMPLE_RATE = 8000
        const val FRAME_SAMPLES = 320 // 40 ms
        const val FRAME_PCM_BYTES = FRAME_SAMPLES * 2
        const val FRAME_BYTES = FRAME_SAMPLES // one mu-law byte per sample
        private const val TAG = "KhaviarCallAudio"
        private const val MAX_QUEUE_DEPTH = 8

        private val DECODE_TABLE = ShortArray(256) { i -> decodeUlawRaw(i) }

        /** Standard ITU G.711 mu-law encoder for a 16-bit linear PCM sample. */
        fun encodeUlaw(sample: Int): Int {
            var pcm = sample
            var sign = 0
            if (pcm < 0) {
                pcm = -pcm
                sign = 0x80
            }
            if (pcm > 32635) pcm = 32635
            pcm += 0x84
            var exponent = 7
            var mask = 0x4000
            while (exponent > 0 && (pcm and mask) == 0) {
                exponent--
                mask = mask shr 1
            }
            val mantissa = (pcm shr (exponent + 3)) and 0x0F
            return (sign or (exponent shl 4) or mantissa).inv() and 0xFF
        }

        private fun decodeUlawRaw(value: Int): Short {
            val v = value.inv() and 0xFF
            val sign = v and 0x80
            val exponent = (v shr 4) and 0x07
            val mantissa = v and 0x0F
            var sample = ((mantissa shl 3) + 0x84) shl exponent
            sample -= 0x84
            if (sign != 0) sample = -sample
            return sample.coerceIn(-32768, 32767).toShort()
        }

        private fun decodeUlawFrame(frame: ByteArray, out: ByteArray) {
            var i = 0
            var o = 0
            while (i < FRAME_BYTES) {
                val s = DECODE_TABLE[frame[i].toInt() and 0xFF].toInt()
                out[o] = (s and 0xFF).toByte()
                out[o + 1] = ((s shr 8) and 0xFF).toByte()
                i++
                o += 2
            }
        }
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val running = AtomicBoolean(false)
    // One jitter queue per remote participant so a group call can mix their decoded frames.
    private val senderLock = Any()
    private val senderQueues = HashMap<String, ArrayBlockingQueue<ByteArray>>()
    private val silenceUlaw = ByteArray(FRAME_BYTES) { 0xFF.toByte() }
    private val silencePcm = ByteArray(FRAME_PCM_BYTES)

    @Volatile private var isMuted = muted
    @Volatile private var useSpeaker = speakerOn

    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var captureThread: Thread? = null
    private var playbackThread: Thread? = null

    fun isRunning(): Boolean = running.get()

    /** Initializes audio devices and starts capture/playback threads. Returns false on failure. */
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            applyRoute(useSpeaker)

            val rec = createRecord() ?: throw IllegalStateException("AudioRecord unavailable")
            record = rec
            val trk = createTrack() ?: throw IllegalStateException("AudioTrack unavailable")
            track = trk

            setupEffects(rec.audioSessionId)
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw IllegalStateException("Microphone did not start")
            }
            trk.play()
            if (trk.playState != AudioTrack.PLAYSTATE_PLAYING) {
                throw IllegalStateException("AudioTrack did not start")
            }

            playbackThread = Thread({ playbackLoop(trk) }, "khc-playback").also {
                it.isDaemon = true
                it.start()
            }
            captureThread = Thread({ captureLoop(rec) }, "khc-capture").also {
                it.isDaemon = true
                it.start()
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Could not start audio", t)
            stop()
            false
        }
    }

    /** Stops both threads and releases all audio resources. Safe to call repeatedly. */
    fun stop() {
        val wasRunning = running.getAndSet(false)
        if (wasRunning) {
            try { record?.stop() } catch (_: Throwable) {}
            try {
                track?.pause()
                track?.flush()
            } catch (_: Throwable) {}
        }
        synchronized(senderLock) { senderQueues.clear() }
        val ct = captureThread
        val pt = playbackThread
        captureThread = null
        playbackThread = null
        joinQuietly(ct)
        joinQuietly(pt)
        cleanup()
    }

    fun setMuted(value: Boolean) {
        isMuted = value
        if (value) {
            // Avoid stale level bars while muted; the capture loop will publish zeros.
            onLevel(0f)
        }
    }

    fun setSpeaker(on: Boolean) {
        useSpeaker = on
        if (running.get()) applyRoute(on)
    }

    /** Queues one voice frame received from [sender]; frames from different senders are mixed. */
    fun enqueueIncoming(sender: String, payload: ByteArray) {
        if (!running.get() || payload.size != FRAME_BYTES) return
        val queue = synchronized(senderLock) {
            senderQueues.getOrPut(sender) { ArrayBlockingQueue(MAX_QUEUE_DEPTH + 2) }
        }
        queue.offer(payload)
        while (queue.size > MAX_QUEUE_DEPTH) queue.poll()
    }

    private fun captureLoop(rec: AudioRecord) {
        val pcm = ShortArray(FRAME_SAMPLES)
        val encoded = ByteArray(FRAME_BYTES)
        var levelTick = 0
        while (running.get()) {
            val read = try {
                rec.read(pcm, 0, FRAME_SAMPLES, AudioRecord.READ_BLOCKING)
            } catch (t: Throwable) {
                if (running.get()) onError("read:${t.message}")
                break
            }
            if (read <= 0) {
                if (!running.get()) break
                if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                    onError("read:$read")
                    break
                }
                continue
            }

            if (isMuted) {
                System.arraycopy(silenceUlaw, 0, encoded, 0, FRAME_BYTES)
            } else {
                var sum = 0.0
                for (i in 0 until FRAME_SAMPLES) {
                    val s = if (i < read) pcm[i].toInt() else 0
                    encoded[i] = encodeUlaw(s).toByte()
                    sum += s.toDouble() * s.toDouble()
                }
                levelTick++
                if (levelTick >= 3) {
                    levelTick = 0
                    val rms = sqrt(sum / FRAME_SAMPLES) / 32768.0
                    onLevel((rms * 5.0).coerceIn(0.0, 1.0).toFloat())
                }
            }

            if (isMuted) {
                levelTick++
                if (levelTick >= 3) {
                    levelTick = 0
                    onLevel(0f)
                }
            }
            onFrame(encoded.copyOf())
        }
    }

    private fun playbackLoop(trk: AudioTrack) {
        val mixPcm = ShortArray(FRAME_SAMPLES)
        val mixed = ByteArray(FRAME_PCM_BYTES)
        while (running.get()) {
            val queues = synchronized(senderLock) { senderQueues.values.toList() }
            java.util.Arrays.fill(mixPcm, 0.toShort())
            var hasAudio = false
            for (queue in queues) {
                val frame = queue.poll() ?: continue
                hasAudio = true
                for (i in 0 until FRAME_SAMPLES) {
                    val sample = DECODE_TABLE[frame[i].toInt() and 0xFF].toInt()
                    val sum = mixPcm[i] + sample
                    mixPcm[i] = sum.coerceIn(-32768, 32767).toShort()
                }
            }
            val buffer: ByteArray
            if (!hasAudio) {
                // Underrun: keep the AudioTrack clock running with comfort silence.
                buffer = silencePcm
            } else {
                var o = 0
                for (i in 0 until FRAME_SAMPLES) {
                    val s = mixPcm[i].toInt()
                    mixed[o] = (s and 0xFF).toByte()
                    mixed[o + 1] = ((s shr 8) and 0xFF).toByte()
                    o += 2
                }
                buffer = mixed
            }
            val written = try {
                trk.write(buffer, 0, buffer.size, AudioTrack.WRITE_BLOCKING)
            } catch (t: Throwable) {
                if (running.get()) onError("write:${t.message}")
                break
            }
            if (written < 0) {
                if (running.get()) onError("write:$written")
                break
            }
        }
    }

    private fun createRecord(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(if (min > 0) min else 0, FRAME_PCM_BYTES * 3)
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val rec = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .build()
            } catch (t: Throwable) {
                Log.d(TAG, "AudioRecord source $source failed: ${t.message}")
                null
            }
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) return rec
            try { rec?.release() } catch (_: Throwable) {}
        }
        return null
    }

    private fun createTrack(): AudioTrack? {
        val min = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSize = maxOf(if (min > 0) min else 0, FRAME_PCM_BYTES * 2)
        val trk = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (t: Throwable) {
            Log.d(TAG, "AudioTrack creation failed: ${t.message}")
            null
        }
        if (trk != null && trk.state == AudioTrack.STATE_INITIALIZED) return trk
        try { trk?.release() } catch (_: Throwable) {}
        return null
    }

    private fun setupEffects(sessionId: Int) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.also {
                    it.enabled = true
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "AEC unavailable: ${t.message}")
        }
        try {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.also {
                    it.enabled = true
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Noise suppressor unavailable: ${t.message}")
        }
    }

    private fun applyRoute(on: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wanted = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                val devices = audioManager.availableCommunicationDevices
                val chosen = devices.firstOrNull { it.type == wanted }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    ?: devices.firstOrNull()
                if (chosen != null) {
                    audioManager.setCommunicationDevice(chosen)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = on
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = on
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Audio route change failed: ${t.message}")
        }
    }

    private fun cleanup() {
        try { echoCanceler?.release() } catch (_: Throwable) {}
        try { noiseSuppressor?.release() } catch (_: Throwable) {}
        echoCanceler = null
        noiseSuppressor = null
        try { record?.release() } catch (_: Throwable) {}
        try { track?.release() } catch (_: Throwable) {}
        record = null
        track = null
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (t: Throwable) {
            Log.d(TAG, "Audio cleanup failed: ${t.message}")
        }
    }

    private fun joinQuietly(thread: Thread?) {
        if (thread == null || thread === Thread.currentThread()) return
        try {
            thread.join(500)
        } catch (_: InterruptedException) {
        }
    }
}
