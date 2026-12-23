# گزارش مهاجرت (فاز ۱ تا ۶)

## خلاصه
پروژه از «تماس صوتی روی MQTT با G.711» به «کنترل روی MQTT + صدای مستقیم WebRTC P2P (دو نفره و Mesh گروهی)» ارتقا یافت. قابلیت‌های فعلی UI، ورود با نام کاربری، حضور، زنگ/لرزش، تایم‌اوت، گروه، حساب ابری و درباره ما حفظ شدند. هیچ TURN/SFU/VPS/سروری به مسیر تماس اضافه نشد و حساب ابری Laravel مستقل باقی ماند.

## فازها
| فاز | محتوا | وضعیت |
|---|---|---|
| ۱ | بررسی پروژه، گزارش معماری و نقشهٔ مهاجرت | ✅ |
| ۲ | افزودن `stream-webrtc-android:1.3.10`، کلاس‌های WebRTC، تست loopback | ✅ |
| ۳ | Signaling v2 روی MQTT (`SignalingProtocol`)، ارتقای QoS1 در `MqttOverWs` | ✅ |
| ۴ | اتصال WebRTC به ماشین حالت تماس دو نفره، Foreground Service، مسیریابی صدا | ✅ (تست دو دستگاهی باقی) |
| ۵ | تماس گروهی Mesh با `MeshCallManager` و signaling گروهی | ✅ در کد (تست ۳–۸ دستگاهی باقی) |
| ۶ | حذف کامل انتقال صوت MQTT و `CallAudio.kt` | ✅ |
| ۷ | تست واقعی چنددستگاهی/شبکه‌ها/باتری | ⏳ نیازمند حداقل ۲ دستگاه هم‌زمان (گروه: ۳+) |
| ۸ | مستندسازی | ✅ (همین فایل‌ها + README) |

## فایل‌های ایجادشده
- `app/src/main/java/com/khaviar/call/SignalingProtocol.kt`
- `app/src/main/java/com/khaviar/call/CallForegroundService.kt`
- `app/src/main/java/com/khaviar/call/webrtc/WebRtcConfig.kt`
- `app/src/main/java/com/khaviar/call/webrtc/WebRtcManager.kt`
- `app/src/main/java/com/khaviar/call/webrtc/PeerConnectionManager.kt`
- `app/src/main/java/com/khaviar/call/webrtc/MeshCallManager.kt`
- `app/src/main/java/com/khaviar/call/webrtc/WebRtcLoopback.kt`
- `docs/architecture.md`، `docs/webrtc-implementation.md`، `docs/mqtt-signaling.md`، `docs/group-mesh.md`، `docs/security.md`، `docs/testing.md`، `docs/migration-report.md`

## فایل‌های اصلاح‌شده
- `KhaviarCallManager.kt`: signaling v2، حذف صوت MQTT، یکپارچه‌سازی WebRTC/Mesh، مدیریت خطا/مسیر/زمان‌بندها، FGS
- `MqttOverWs.kt`: QoS 1 برای PUBLISH/SUBSCRIBE/PUBACK
- `MainActivity.kt`: نمایش وضعیت WebRTC/مسیر/خطا، درخواست مجوز اعلان، قلاب تست debug
- `Strings.kt`: متن‌های WebRTC/خطاها/نسخه ۱.۳.۰
- `AndroidManifest.xml`: مجوزهای `FOREGROUND_SERVICE`، `FOREGROUND_SERVICE_MICROPHONE`، `POST_NOTIFICATIONS` و سرویس `CallForegroundService`
- `app/build.gradle.kts`: وابستگی WebRTC، `BuildConfig.STUN_URLS`، نسخه ۱.۳.۰ (versionCode 4)
- `README.md`، `docs/*`، `backend/README.md` (مستندات)

## فایل‌های حذف‌شده
- `app/src/main/java/com/khaviar/call/CallAudio.kt` (کدک G.711 μ-law و ضبط/پخش MQTT)

## آنچه حفظ شد
- ورود با نام کاربری یکتا و claim retained، presence ۵ ثانیه‌ای/TTL ۲۲ ثانیه، تازه‌سازی فهرست
- فهرست آنلاین و جست‌وجو، تماس دو نفره، زنگ/لرزش، تایم‌اوت ۳۵ ثانیه، دلایل پایان تماس
- تماس گروهی تا ۸ نفر و انتخاب آزاد اعضا، حساب من/خروج، درباره ما، حساب ابری فاز ۲ (Laravel مستقل)
- UI فارسی/انگلیسی RTL و تم فعلی

## رفع اشکال پس از اولین تست میدانی
- **عدم برقراری تماس به‌دلیل اختلاف ساعت دستگاه‌ها:** اعتبارسنجی اولیه `expiresAt <= now` و `timestamp > now + 5min` داشت؛ ساعت POCO با دستگاه/کامپیوتر دیگر ~۳۰ دقیقه اختلاف داشت و پیام‌های signaling رد می‌شدند. اعتبارسنجی به TTL نسبی + Deduplicator + تایم‌اوت‌های وضعیت تغییر کرد و تست واحد `SignalingProtocolTest` اضافه شد.
- لاگ‌های تشخیصی signaling در `KhaviarCallManager` اضافه شد.

## شکاف‌ها و ریسک‌های باقی‌مانده
1. **تست واقعی دو دستگاه/گروهی انجام نشده:** در زمان توسعه فقط یک دستگاه هم‌زمان در adb دیده شد؛ تست loopback (Samsung SM-P205 و POCO X3 GT) موفق بود اما جای تست شبکه‌ای دو دستگاه را نمی‌گیرد.
2. **NAT سخت:** چون TURN ممنوع است، تماس‌هایی که فقط با relay ممکن‌اند با `DIRECT_CONNECTION_FAILED` پایان می‌یابند؛ این رفتار مطابق سیاست است.
3. **امنیت signaling:** امضای پیام‌ها/تأیید کلید طرفین هنوز پیاده نشده؛ بروکر عمومی می‌تواند شاهد جعل باشد. برای انتشار عمومی تجاری نیاز به کلید ECDSA در Keystore + fingerprint verification است.
4. **پایداری پس‌زمینه:** Foreground Service اضافه شد اما رفتار در MIUI/باتری‌گیر و فرآیندکشی سیستم باید روی دستگاه‌های واقعی تست شود؛ تماس ورودی در پس‌زمینه همچنان به Push/Full-screen intent نیاز دارد (فاز بعدی).
5. **حجم APK:** افزودن WebRTC با ۴ ABI حجم debug را به ~۶۱MB رساند؛ می‌توان در release با ABI split/فیلتر (arm64-v8a و armeabi-v7a) کاهش داد.
6. **ناسازگاری نسخه:** نسخهٔ ۱.۳.۰ با ۱.۲.۰ (که صوت را از MQTT می‌فرستاد) تماس برقرار نمی‌کند؛ هر دو طرف باید نسخهٔ جدید را نصب کنند.
7. **تست خودکار Android:** هنوز Unit/Instrumentation tests برای `SignalingProtocol` و Mesh اضافه نشده؛ فقط تست debug loopback و تست‌های PHP بک‌اند اجرا شده‌اند.
