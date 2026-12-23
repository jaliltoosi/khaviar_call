package com.khaviar.call.webrtc

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnectionFactory
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Initializes the native WebRTC library exactly once per process. */
object PeerConnectionFactoryProvider {
    @Volatile
    private var initialized = false

    fun ensureInitialized(context: Context): Boolean {
        if (initialized) return true
        synchronized(this) {
            if (initialized) return true
            return try {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                initialized = true
                true
            } catch (t: Throwable) {
                Log.e(TAG, "WebRTC initialization failed", t)
                false
            }
        }
    }

    private const val TAG = "KhaviarWebRtc"
}

/**
 * Owns the single PeerConnectionFactory, WebRTC AudioDeviceModule and shared AudioSource.
 * Every remote peer gets its own AudioTrack (same microphone capture, no duplicate AudioRecord).
 */
class WebRtcManager(private val context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioRouter = WebRtcAudioRouter(appContext)
    private val localTracks = CopyOnWriteArraySet<AudioTrack>()
    private val trackCounter = AtomicInteger(0)
    private val released = AtomicBoolean(false)

    private var factory: PeerConnectionFactory? = null
    private var adm: JavaAudioDeviceModule? = null
    private var audioSource: AudioSource? = null

    @Volatile
    var available: Boolean = false
        private set

    @Volatile
    var muted: Boolean = false
        private set

    @Volatile
    var speakerOn: Boolean = false
        private set

    init {
        available = try {
            if (!PeerConnectionFactoryProvider.ensureInitialized(appContext)) {
                false
            } else {
                val module = JavaAudioDeviceModule.builder(appContext)
                    .setUseHardwareAcousticEchoCanceler(true)
                    .setUseHardwareNoiseSuppressor(true)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .createAudioDeviceModule()
                val f = PeerConnectionFactory.builder()
                    .setAudioDeviceModule(module)
                    .createPeerConnectionFactory()
                val source = f.createAudioSource(audioConstraints()) ?: throw IllegalStateException("AudioSource unavailable")
                adm = module
                factory = f
                audioSource = source
                true
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Could not create WebRTC factory", t)
            false
        }
    }

    private fun audioConstraints(): MediaConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
    }

    /** Acquires audio focus and prepares routing; called once per active call. */
    fun startAudio(speaker: Boolean) {
        if (!available) return
        speakerOn = speaker
        audioRouter.start(speaker)
    }

    fun setMuted(value: Boolean) {
        muted = value
        for (track in localTracks) {
            try {
                track.setEnabled(!value)
            } catch (_: Throwable) {
            }
        }
    }

    fun setSpeaker(value: Boolean) {
        speakerOn = value
        audioRouter.setSpeaker(value)
    }

    fun createPeerManager(
        remote: String,
        isOfferer: Boolean,
        listener: PeerConnectionManager.Listener
    ): PeerConnectionManager? {
        val f = factory ?: return null
        val source = audioSource ?: return null
        if (released.get()) return null
        return try {
            val track = f.createAudioTrack(
                "khc_audio_${remote}_${trackCounter.incrementAndGet()}",
                source
            ) ?: return null
            track.setEnabled(!muted)
            localTracks.add(track)
            PeerConnectionManager(
                remote = remote,
                isOfferer = isOfferer,
                factory = f,
                localAudioTrack = track,
                onLocalTrackDisposed = { localTracks.remove(track) },
                listener = listener,
                mainHandler = mainHandler
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Could not create peer for $remote", t)
            null
        }
    }

    /** Releases the factory, shared audio source, tracks and audio routing. */
    fun release() {
        if (!released.compareAndSet(false, true)) return
        audioRouter.stop()
        for (track in localTracks.toList()) {
            try {
                track.dispose()
            } catch (_: Throwable) {
            }
        }
        localTracks.clear()
        runCatching { audioSource?.dispose() }
        audioSource = null
        runCatching { factory?.dispose() }
        factory = null
        runCatching { adm?.release() }
        adm = null
        available = false
    }

    companion object {
        private const val TAG = "KhaviarWebRtc"
    }
}

/**
 * Audio focus + output route controller for WebRTC calls:
 * voice communication mode, speaker/earpiece switching, and Bluetooth/headset when available.
 */
class WebRtcAudioRouter(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var legacyFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private var started = false

    fun start(speaker: Boolean) {
        started = true
        requestFocus()
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Throwable) {
        }
        applyRoute(speaker)
    }

    fun setSpeaker(speaker: Boolean) {
        if (started) applyRoute(speaker)
    }

    private fun requestFocus() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .build()
                focusRequest = request
                audioManager.requestAudioFocus(request)
            } else {
                @Suppress("DEPRECATION")
                val listener = AudioManager.OnAudioFocusChangeListener { }
                legacyFocusListener = listener
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    listener,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                )
            }
        } catch (t: Throwable) {
            Log.d("KhaviarWebRtc", "Audio focus request failed: ${t.message}")
        }
    }

    private fun applyRoute(speaker: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wanted = if (speaker) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val devices = audioManager.availableCommunicationDevices
                // Prefer a connected Bluetooth/headset output unless speaker is explicitly requested.
                val chosen = if (speaker) {
                    devices.firstOrNull { it.type == wanted }
                        ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                } else {
                    devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    } ?: devices.firstOrNull { it.type == wanted }
                } ?: devices.firstOrNull()
                if (chosen != null) audioManager.setCommunicationDevice(chosen)
            } else {
                @Suppress("DEPRECATION")
                val hasHeadset = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = if (hasHeadset && !speaker) false else speaker
            }
        } catch (t: Throwable) {
            Log.d("KhaviarWebRtc", "Audio route change failed: ${t.message}")
        }
    }

    fun stop() {
        if (!started) return
        started = false
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Throwable) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            } else {
                legacyFocusListener?.let {
                    @Suppress("DEPRECATION")
                    audioManager.abandonAudioFocus(it)
                }
            }
        } catch (_: Throwable) {
        }
        focusRequest = null
        legacyFocusListener = null
    }
}
