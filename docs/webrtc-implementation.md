# پیاده‌سازی WebRTC

## کتابخانه
- وابستگی: `io.getstream:stream-webrtc-android:1.3.10`
- از مخازن Aliyun/Maven Central دریافت شد (AAR حدود ۲۰.۶ مگابایت با چهار ABI؛ APK دباگ حدود ۶۱ مگابایت).
- بررسی AAR: `minSdkVersion=21`، کلاس‌های `org.webrtc.*` شامل `PeerConnectionFactory`، `PeerConnection`، `AudioSource`، `AudioTrack`، `org.webrtc.audio.JavaAudioDeviceModule` و `RTCStatsReport`.
- `org.webrtc:google-webrtc` قدیمی/JCenter استفاده نشد.

## تنظیمات STUN و منع TURN (`WebRtcConfig.kt`)
- `BuildConfig.STUN_URLS` از پراپرتی Gradle `khaviar.stunUrls` (پیش‌فرض `stun:stun.l.google.com:19302`).
- `WebRtcConfig.setStunUrls()` ورودی‌ها را پاک‌سازی می‌کند و فقط `stun:`/`stuns:` را می‌پذیرد؛ هر ورودی `turn:` رد می‌شود.
- `iceServers()` هیچ username/password/credential ندارد.
- `RTCConfiguration`: `sdpSemantics = UNIFIED_PLAN`, `iceTransportsType = ALL`, `continualGatheringPolicy = GATHER_CONTINUALLY`, `bundlePolicy = MAXBUNDLE`, `rtcpMuxPolicy = REQUIRE`.
- `isRelayCandidate()` هر candidate با `typ relay` را در دو نقطه فیلتر می‌کند: هنگام ارسال `onIceCandidate` و هنگام دریافت/افزودن candidate. علاوه بر آن چون هیچ TURN serverی پیکربندی نشده، relay candidate تولید نمی‌شود.

## `WebRtcManager`
- `PeerConnectionFactoryProvider.ensureInitialized()` یک بار `PeerConnectionFactory.initialize` را صدا می‌زند.
- `JavaAudioDeviceModule.builder(context)` با:
  - `setUseHardwareAcousticEchoCanceler(true)`
  - `setUseHardwareNoiseSuppressor(true)`
  - `AudioAttributes(USAGE_VOICE_COMMUNICATION, CONTENT_TYPE_SPEECH)`
- یک `AudioSource` مشترک با constraintهای AEC/AGC/NS/Highpass؛ برای هر peer یک `AudioTrack` محلی با ID یکتا ساخته و به `PeerConnection` اضافه می‌شود (یک `AudioRecord` مشترک، بدون ضبط تکراری).
- `setMuted()` همهٔ trackهای محلی را `setEnabled(false)` می‌کند.
- `startAudio()`/`setSpeaker()` مسیر صوتی را از طریق `WebRtcAudioRouter` مدیریت می‌کند:
  - Audio Focus با `AUDIOFOCUS_GAIN_TRANSIENT` (API 26+ با `AudioFocusRequest`، قبل از آن legacy)
  - `mode = MODE_IN_COMMUNICATION`
  - API 31+: `availableCommunicationDevices` + `setCommunicationDevice` با اولویت Bluetooth/Headset در حالت غیر Speaker و Speaker/Earpiece در حالت‌های مربوط
  - قبل از API 31: `isSpeakerphoneOn`
- `release()`: توقف router، dispose همهٔ trackهای محلی، AudioSource، Factory و `JavaAudioDeviceModule.release()`.

## `PeerConnectionManager` (یک اتصال مستقل برای هر peer)
- ایجاد `PeerConnection` با `WebRtcConfig.rtcConfiguration()` و افزودن track محلی به stream `khc_stream`.
- **Offerer/Answerer**: `createOffer(iceRestart)` → `setLocalDescription` → ارسال `sdp_offer`؛ در سمت مقابل `setRemoteDescription(offer)` → `createAnswer` → `setLocalDescription(answer)` → ارسال `sdp_answer`.
- **Trickle ICE**:
  - candidate محلی بلافاصله به‌صورت `{sdpMid, sdpMLineIndex, candidate}` فرستاده می‌شود؛ relay فیلتر می‌شود.
  - candidate دریافتی: relay رد می‌شود، تکراری‌ها با Set حذف می‌شوند، اگر `remoteDescription` هنوز ست نشده باشد در `pendingCandidates` با TTL ۳۰ ثانیه ذخیره و بعد از ست شدن remote description افزوده می‌شوند.
  - در `MeshCallManager` نیز candidateهای زودرس (قبل از ساخت PeerConnection) تا ۶۴ مورد بافر و پس از ساخت peer تخلیه می‌شوند.
- **وضعیت‌ها**: `NEW → CONNECTING → CONNECTED`؛ `DISCONNECTED → RECONNECTING`؛ `FAILED`؛ `CLOSED`. هر peer مستقل است.
- **ICE restart**: در `DISCONNECTED` پس از ۶ ثانیه یا `FAILED`، اگر این سمت offerer باشد و قبلاً restart نکرده باشد، `restartIce()` + `createOffer(iceRestart=true)` و مهلت ۷ ثانیه؛ در غیر این صورت خطا اعلام می‌شود.
- **کدهای خطا**: `STUN_UNREACHABLE`، `ICE_FAILED`، `NETWORK_RESTRICTED`، `PEER_UNREACHABLE`، `SIGNALING_TIMEOUT`، `DIRECT_CONNECTION_FAILED`.
  - `localCandidateCount == 0` → `NETWORK_RESTRICTED`
  - `remoteCandidateCount == 0` → `PEER_UNREACHABLE`
  - شکست بدون srflx و وجود خطای STUN → `STUN_UNREACHABLE`
  - در غیر این صورت → `DIRECT_CONNECTION_FAILED`
  - عدم برقراری media تا ۲۰ ثانیه در تماس دو نفره → `SIGNALING_TIMEOUT`
- **getStats و مسیر**: پس از `CONNECTED`، گزارش `RTCStatsReport` بررسی و جفت‌candidate با `state=succeeded`/`nominated` انتخاب می‌شود؛ `candidateType` محلی/راه دور استخراج و در صورت `relay` بودن، اتصال با `DIRECT_CONNECTION_FAILED` رد می‌شود. مسیر قابل نمایش: `host`، `srflx` یا `prflx`.
- **آزادسازی**: `close()` → `peerConnection.close()` + `dispose()`، dispose کردن `AudioTrack` محلی و حذف از مجموعهٔ manager، پاک‌سازی صف‌ها و تایمرها.

## صدا و میکس در تماس گروهی
- ضبط: تنها یک `AudioSource`/`AudioRecord` مشترک از طریق ADM.
- پخش: WebRTC چند `AudioTrack` راه دور (یکی به ازای هر peer) را در لایهٔ native خودش میکس و به ADM تحویل می‌دهد؛ هر peer فقط `AudioTrack` محلی مخصوص خود را به PC اضافه می‌کند.
- در تست loopback دو peer هم‌زمان دو remote track را دریافت کردند (`remoteTracks=2`) و صدا روی مسیر مستقیم برقرار شد.
- در صورت نیاز به میکس سفارشی در آینده، باید در یک ماژول مستقل با تست جداگانه بررسی شود (فعلاً میکس native WebRTC استفاده می‌شود).

## حذف مسیر قدیمی
- `CallAudio.kt` (G.711 μ-law، AudioRecord/AudioTrack سفارشی، صف‌های MQTT) حذف شد.
- `AUDIO_PREFIX`، `audioTopic()`، `handleAudioFrame`، `subscribeAudioTopic`، `subscribeGroupAudio`، `unsubscribeAllAudioTopics`، `startAudioFor`، `stopAudioEngine`، `handleAudioFailure` و تمام انتشار/اشتراک‌های `khc/1/a/...` حذف شدند.
