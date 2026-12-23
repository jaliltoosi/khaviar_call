# خاویار کال — Khaviar Call (v1.3.0)

اپلیکیشن Android مکالمهٔ صوتی مبتنی بر **WebRTC P2P** با Control Plane روی **MQTT (WSS)**.
تماس دو نفره و گروهی (تا ۸ نفر، Mesh کامل) مستقیماً بین دستگاه‌ها برقرار می‌شود:
Opus + DTLS-SRTP + ICE/STUN؛ **بدون TURN، بدون SFU/MCU، بدون VPS و بدون وابستگی تماس به Laravel**.
همهٔ قابلیت‌های قبلی (ورود با نام کاربری یکتا، حضور، زنگ/لرزش، تماس دو نفره/گروهی، حساب ابری مستقل، درباره ما، UI دوزبانه) حفظ شده‌اند.

---

## معماری (نسخه ۱.۳.۰)

| لایه | فناوری | توضیح |
|---|---|---|
| Control Plane | MQTT 3.1.1 روی WSS (`broker.hivemq.com:8884`) | presence، claim نام کاربری، signaling نسخهٔ ۲ (QoS 1، بدون retained برای SDP/ICE) |
| Media Plane | WebRTC P2P (`io.getstream:stream-webrtc-android:1.3.10` از `org.webrtc`) | صدا Opus، رمزنگاری DTLS-SRTP، ICE با STUN-only |
| Discovery | ICE host / srflx / prflx | هیچ TURN یا relay candidate پذیرفته نمی‌شود |
| تماس گروهی | Full mesh | هر دستگاه N−1 اتصال مستقل؛ کل لینک‌ها N(N−1)/2 (حداکثر ۸ عضو) |
| پس‌زمینه | `CallForegroundService` (type microphone) | NotificationChannel + Audio Focus + مسیریابی Speaker/Earpiece/Bluetooth/Headset |
| حساب ابری (اختیاری) | `backend/` Laravel 12 + Sanctum | کاملاً مستقل از تماس؛ بدون آن تماس‌ها کار می‌کنند |

### تاپیک‌های MQTT (`khc/1`)
| تاپیک | نقش |
|---|---|
| `khc/1/r/<username>` | سند retained مالکیت نام کاربری (بدون تغییر) |
| `khc/1/p/<username>` | heartbeat حضور هر ۵ ثانیه، TTL ۲۲ ثانیه (بدون تغییر) |
| `khc/1/q` | تازه‌سازی فهرست آنلاین (بدون تغییر) |
| `khc/1/s/<username>` | صندوق signaling نسخهٔ ۲ (JSON، QoS 1، بدون retained) |
| `khc/1/a/...` | **حذف شد** — هیچ صدایی از MQTT عبور نمی‌کند |

انواع پیام signaling: `call_invite`, `call_accept`, `call_decline`, `call_cancel`, `sdp_offer`,
`sdp_answer`, `ice_candidate`, `ice_complete`, `call_end`, `call_error`, `participant_join`,
`participant_leave`, `group_update`, `group_end`.

مستندات کامل: [`docs/architecture.md`](docs/architecture.md)، [`docs/webrtc-implementation.md`](docs/webrtc-implementation.md)،
[`docs/mqtt-signaling.md`](docs/mqtt-signaling.md)، [`docs/group-mesh.md`](docs/group-mesh.md)،
[`docs/security.md`](docs/security.md)، [`docs/testing.md`](docs/testing.md)، [`docs/migration-report.md`](docs/migration-report.md).

---

## امکانات
- **نام کاربری یکتا** (۳–۲۰ حرف کوچک/عدد/`_`) با سند retained و قفل به نصب.
- **فهرست آنلاین + جست‌وجو** و heartbeat/TTL ۲۲ ثانیه‌ای.
- **تماس صوتی WebRTC دو نفره**: زنگ/لرزش، Accept/Decline، تایم‌اوت ۳۵ ثانیه، Mute، Speaker، نمایش مسیر مستقیم (`host`/`srflx`/`prflx`) و کد خطاها.
- **تماس گروهی Mesh تا ۸ نفر**: انتخاب آزاد اعضا، roster زنده، خروج مستقل هر عضو (ادامهٔ تماس برای بقیه)، خطای یک peer بدون قطع کل گروه.
- **پایداری در پس‌زمینه/صفحهٔ خاموش** با Foreground Service.
- **حساب کاربری ابری (فاز ۲، اختیاری و مستقل)**: UUID کاربر/دستگاه/نشست، ثبت‌نام/ورود، چند دستگاه، کدهای بازیابی، جست‌وجو، مخاطبین، مسدودسازی.
- **درباره ما** با ایمیل برنامه‌نویس (`sarbazvatan1136@gmail.com`).
- UI فارسی/انگلیسی RTL.

## ساخت و نصب
پیش‌نیازها: JDK 17، Android SDK Platform 35 / Build-Tools 35.0.0، اینترنت برای بار اول (دریافت WebRTC AAR از Aliyun/Maven Central).
```bash
gradlew.bat assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- خروجی: `app/build/outputs/apk/debug/app-debug.apk` (حدود ۶۱ مگابایت شامل WebRTC برای ۴ ABI).
- STUN قابل تنظیم: `-Pkhaviar.stunUrls=stun:stun.l.google.com:19302,stun:stun1.l.google.com:19302` (فقط `stun:`/`stuns:` پذیرفته می‌شود؛ `turn:` رد می‌شود).
- تست واحد signaling: `gradlew.bat testDebugUnitTest`
- تست loopback WebRTC روی دستگاه (فقط debug):
```bash
adb shell am start -n com.khaviar.call/.MainActivity --ez debug_webrtc_loop true
adb logcat -s KhaviarLoopback:* KhaviarPeer:*
```

## بک‌اند فاز ۲ (اختیاری — مستقل از تماس)
`backend/` یک سرویس Laravel 12 + Sanctum با MySQL/Redis (تولید) است و هیچ نقشی در برقراری تماس ندارد. مستندات: [`backend/README.md`](backend/README.md).
```bash
cd backend && composer install && php artisan migrate && php artisan test
php artisan serve --host=127.0.0.1 --port=8010
adb reverse tcp:8010 tcp:8010
```
آدرس API با `-Pkhaviar.apiBaseUrl=...` (release) یا `-Pkhaviar.debugApiBaseUrl=...` (debug) تنظیم می‌شود.

## وضعیت تست
- بیلد `BUILD SUCCESSFUL`؛ تست‌های واحد `SignalingProtocolTest` (۵ تست) موفق؛ تست‌های بک‌اند ۱۶ تست/۱۴۲ assertion موفق.
- تست WebRTC loopback روی Galaxy Tab A (SM-P205) و POCO X3 GT (21061110AG) موفق: `sdp=2`، `ICE CONNECTED`، `remoteTracks=2`، مسیر `host`/`prflx` بدون relay.
- **تست واقعی دو دستگاه/گروهی هنوز انجام نشده** (در زمان توسعه فقط یک دستگاه هم‌زمان در adb بود؛ برای گروه ۳ تا ۸ دستگاه لازم است). جزئیات و چک‌لیست در `docs/testing.md`.
- مشکل «عدم برقراری تماس» ناشی از اختلاف ساعت دستگاه‌ها (۳۰+ دقیقه) برطرف شد: اعتبارسنجی انقضا دیگر به ساعت محلی گیرنده وابسته نیست و از TTL نسبی + dedup + تایم‌اوت‌های تماس استفاده می‌کند.

## محدودیت‌ها و نکات
- **TURN ممنوع است:** در NAT سخت تماس با خطای `DIRECT_CONNECTION_FAILED` پایان می‌یابد؛ هیچ fallback به رله/MQTT وجود ندارد.
- **امنیت signaling:** بروکر عمومی احراز هویت ندارد؛ پیام‌ها messageId/callId/expiry/dedup دارند اما امضای رمزنگاری‌شده و تأیید کلید طرفین هنوز پیاده نشده است (`docs/security.md`).
- **حساب ابری** نیازمند استقرار MySQL/Redis/HTTPS است و فعلاً فقط با سرور محلی تست شده.
- WebRTC فعلاً فقط صدا دارد (Opus)؛ ویدئو/DataChannel در دامنهٔ این نسخه نبودند.
- نصب نسخهٔ ۱.۳.۰ روی **هر دو دستگاه** الزامی است؛ نسخهٔ ۱.۲.۰ (صوت MQTT) با signaling نسخهٔ ۲ سازگار نیست.

## نسخه‌ها
- **1.3.0** — مهاجرت صوت به WebRTC P2P، signaling نسخهٔ ۲ روی MQTT، تماس گروهی Mesh، Foreground Service، حذف کامل صدای MQTT.
- **1.2.0** — صفحهٔ «درباره ما» و حساب کاربری ابری فاز ۲ (Laravel).
- **1.1.0** — تماس گروهی روی MQTT (تاریخی)؛ **1.0.0** — انتشار اولیه.

## License
This project is provided as-is for personal/educational use.
