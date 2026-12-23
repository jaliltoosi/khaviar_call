# معماری خاویار کال (نسخه ۱.۳.۰ — WebRTC P2P)

## ۱) معماری قبل و بعد

| بخش | قبل (۱.۲.۰) | بعد (۱.۳.۰) |
|---|---|---|
| Control Plane | MQTT روی WSS به HiveMQ عمومی | همان MQTT/WSS؛ حضور، claim نام کاربری، signaling نسخهٔ ۲ با QoS 1 |
| Media Plane | G.711 μ-law روی تاپیک‌های `khc/1/a/<callId>/<user>` از طریق بروکر | WebRTC direct P2P: Opus + DTLS-SRTP + ICE/STUN |
| تماس دو نفره | رلهٔ صوت از MQTT | یک `PeerConnection` بین دو دستگاه |
| تماس گروهی | هر عضو روی تاپیک خودش منتشر می‌کرد (mesh روی بروکر) | WebRTC full mesh؛ هر دستگاه N−1 اتصال مستقل |
| TURN / رله | فقط بروکر MQTT | هیچ TURN/SFU/MCU/VPS؛ فقط STUN |
| Background | Activity فقط پیش‌زمینه | `CallForegroundService` برای حفظ تماس در پس‌زمینه/صفحهٔ خاموش |
| Backend لاراول | حساب کاربری ابری مستقل | بدون تغییر و کاملاً مستقل از مسیر تماس |

## ۲) سه لایهٔ اصلی

### A. Control Plane (MQTT روی WSS)
- `MqttOverWs` (مینیمال 3.1.1 روی OkHttp) اکنون QoS 0/1 برای PUBLISH و SUBSCRIBE دارد.
- تاپیک‌ها:
  - `khc/1/r/<username>` (retained): سند مالکیت نام کاربری (بدون تغییر)
  - `khc/1/p/<username>`: presence هر ۵ ثانیه، TTL ۲۲ ثانیه (بدون تغییر)
  - `khc/1/q`: تازه‌سازی فهرست آنلاین (بدون تغییر)
  - `khc/1/s/<username>`: صندوق پیام signaling نسخهٔ ۲ (QoS 1، هرگز retained)
  - `khc/1/a/...`: **حذف شد**؛ هیچ صوت یا داده‌ای از MQTT عبور نمی‌کند.

### B. Media Plane (WebRTC)
- کتابخانه: `io.getstream:stream-webrtc-android:1.3.10` (بستهٔ نگه‌داری‌شده و بیلدشده از `org.webrtc`؛ minSdk 21، شامل ABIهای arm64-v8a / armeabi-v7a / x86 / x86_64).
- کلاس‌ها:
  - `webrtc/WebRtcConfig.kt`: STUN-only config، صحت‌سنجی `stun:` و رد `turn:`/credentials، ساخت `RTCConfiguration`، تشخیص candidate از نوع relay
  - `webrtc/WebRtcManager.kt`: `PeerConnectionFactoryProvider`، ساخت `PeerConnectionFactory` + `JavaAudioDeviceModule` + یک `AudioSource` مشترک، مدیریت `AudioTrack`ها، Audio Focus و مسیریابی Speaker/Earpiece/Bluetooth/Headset
  - `webrtc/PeerConnectionManager.kt`: مدیریت مستقل هر peer: SDP، trickle ICE، بافر candidateهای زودرس، حذف تکراری/منقضی، رد relay، ICE restart یک‌باره، `getStats` برای تشخیص مسیر، کدهای خطا، آزادسازی کامل
  - `webrtc/MeshCallManager.kt`: نگاشت `remote → PeerConnectionManager`، هماهنگی full mesh، اتصال یک رویداد signaling به peer مربوطه
  - `webrtc/WebRtcLoopback.kt`: تست self-loopback فقط debug
- مسیر رسانه: `AudioRecord (داخل ADM)` → Opus → DTLS-SRTP → ICE candidate pair (host یا srflx/prflx) → دستگاه مقابل → Opus → `AudioTrack`/WebRTC mixer. یک میکروفن مشترک؛ هر peer فقط یک AudioTrack محلی سبک روی همان AudioSource دارد.

### C. Network Discovery
- ICE با `iceTransportsType = ALL` اما **فقط** `IceServer`های `stun:` (پیش‌فرض `stun:stun.l.google.com:19302`).
- هیچ credential/TURN در کد نیست؛ relay candidate نه تولید و نه پذیرفته می‌شود.
- مسیرهای قابل استفاده: Host (شبکهٔ محلی/مستقیم) و Server-Reflexive/Peer-Reflexive (NAT traversal مستقیم).
- اگر اتصال مستقیم ممکن نباشد: `DIRECT_CONNECTION_FAILED` (یا کد دقیق‌تر) و پایان تماس؛ هیچ fallback به MQTT/TURN وجود ندارد.

## ۳) جریان تماس دو نفره (خلاصه)
1. `call_invite` (MQTT) → زنگ/لرزش در مقصد
2. `call_accept` → فراخوان `PeerConnection` می‌سازد و `sdp_offer` را روی `khc/1/s/<callee>` می‌فرستد
3. `sdp_answer` → ICE trickle هر دو طرف از `ice_candidate` و پایان جمع‌آوری با `ice_complete`
4. با `CONNECTED` شدن ICE، `getStats` مسیر انتخابی را استخراج و در UI نمایش می‌دهد (`host` / `srflx` / `prflx`)
5. `call_end` / `call_cancel` / `call_error` پایان یا خطا را اعلام می‌کند

## ۴) چرخهٔ حیات و منابع
- آغاز تماس: `CallForegroundService` (type `microphone`) + NotificationChannel + Audio Focus (voice communication) + درخواست مجوز `POST_NOTIFICATIONS` (API 33+).
- پایان تماس یا خروج از حساب: بستن همهٔ PeerConnectionها، dispose کردن AudioTrackهای محلی، dispose کردن AudioSource/Factory/ADM، توقف Audio Focus، آزادسازی مسیر صوتی، حذف Notification.
- ICe restart: فقط طرف offerer و حداکثر یک بار در قطعی/خطا.

## ۵) ساختار فایل‌ها (تغییرات ۱.۳.۰)
```
app/src/main/java/com/khaviar/call/
  KhaviarCallManager.kt      # control plane، presence، signaling v2، orchestration تماس/گروه + WebRTC media
  MqttOverWs.kt              # QoS 0/1، PUBACK، SUBSCRIBE QoS 1
  SignalingProtocol.kt       # envelope v2، اعتبارسنجی، dedup
  CallForegroundService.kt   # foreground service + notification
  webrtc/WebRtcConfig.kt
  webrtc/WebRtcManager.kt
  webrtc/PeerConnectionManager.kt
  webrtc/MeshCallManager.kt
  webrtc/WebRtcLoopback.kt
  MainActivity.kt            # UI + نمایش وضعیت/مسیر WebRTC و خطاها
  CallAudio.kt               # حذف شد
```
