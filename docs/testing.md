# تست و اعتبارسنجی

## تست‌های انجام‌شده (این نسخه)

### ۱. بیلد
- `gradlew.bat --offline assembleDebug` → **BUILD SUCCESSFUL**
- APK: `app/build/outputs/apk/debug/app-debug.apk` (~۶۱ مگابایت شامل کتابخانهٔ WebRTC با ۴ ABI)
- نسخه: `1.3.0` (versionCode 4)

### ۲. تست loopback واقعی WebRTC روی دستگاه فیزیکی
برای اثبات کارکرد کتابخانه/ICE/DTLS/Opus/آمار مسیر روی دستگاه، یک تست debug با دو `PeerConnection` مستقل داخل برنامه (`WebRtcLoopback`) اجرا شد:

```bash
adb shell am start -n com.khaviar.call/.MainActivity --ez debug_webrtc_loop true
adb logcat -s KhaviarLoopback:* KhaviarPeer:*
```

نتیجه روی **Samsung Galaxy Tab A (SM-P205, Android 9)**:
```
Loopback test started; stun=[stun:stun.l.google.com:19302]
A -> local offer sdp (1208 chars)
Remote audio track attached from loop_a
ICE loop_a -> CHECKING
B -> local answer sdp (1153 chars)
Remote audio track attached from loop_b
ICE loop_a -> CONNECTED / ICE loop_b -> CONNECTED
Selected candidate pair for loop_a: local=host remote=host
Selected candidate pair for loop_b: local=host remote=prflx
RESULT: SUCCESS path=srflx detail=local=host remote=prflx states={"B":"CONNECTED","A":"CONNECTED"} sdp=2 ice=3 remoteTracks=2
```

نتیجه مشابه روی **POCO X3 GT (21061110AG, Android 12/13)**:
```
RESULT: SUCCESS path=prflx detail=local=host remote=prflx states={"B":"CONNECTED","A":"CONNECTED"} sdp=2 ice=2 remoteTracks=2
```
(در نسخهٔ نهایی دسته‌بندی prflx از srflx جدا شد و هر دو مسیر مستقیم/غیر relay پذیرفته می‌شوند.)

این تست **loopback تک‌دستگاهی** است و جای تست واقعی دو دستگاه/شبکه‌های مختلف را نمی‌گیرد.

### ۳. تست‌های واحد Signaling (JVM)
- `gradlew.bat testDebugUnitTest` → `SignalingProtocolTest` (۵ تست) موفق:
  - round-trip پیام با اختلاف ساعت ۶ ساعتهٔ گیرنده (سازگاری با عدم همگام‌سازی ساعت دستگاه‌ها)
  - رد نسخه/UUID/TTL نامعتبر و نوع پیام ناشناس
  - رد گیرنده/فرستنده اشتباه و پیام به خود
  - round-trip همهٔ ۱۴ نوع پیام
  - حذف پیام تکراری و کران‌دار بودن کش Deduplicator

### ۴. تست‌های Backend فاز ۲ (مستقل از تماس)
- `php artisan test` → ۱۶ تست / ۱۴۲ assertion موفق (جزئیات در `backend/README.md`).

### ۵. رفع اشکال «عدم برقراری تماس»
- علت شناسایی‌شده: در اعتبارسنجی اولیهٔ signaling، `timestamp/expiresAt` با ساعت محلی گیرنده مقایسه می‌شد. ساعت POCO X3 GT حدود ۳۰ دقیقه با کامپیوتر/دستگاه دیگر اختلاف داشت و در نتیجه پیام‌های `call_invite/call_accept/sdp/ice` رد می‌شدند.
- اصلاح: حذف مقایسه با ساعت محلی؛ اعتبارسنجی TTL نسبی (`expiresAt - timestamp ≤ 300s`) + کش `messageId` (۱۸۰ ثانیه) + تایم‌اوت‌های زنگ/رسانه. تست واحد مربوطه اضافه شد.
- لاگ‌های تشخیصی `KhaviarCall` برای send/recv/reject پیام‌ها اضافه شد (`adb logcat -s KhaviarCall:* KhaviarPeer:*`).

## تست‌های انجام‌نشده (باید انجام شود)
در زمان تهیهٔ این نسخه فقط **یک دستگاه** به‌صورت هم‌زمان در `adb devices` دیده می‌شد؛ بنابراین تست واقعی دو دستگاه/گروهی/شبکه‌های مختلف هنوز اجرا نشده است. موارد زیر باید با حداقل دو (و برای گروه ۳ تا ۸) دستگاه Android روی شبکه‌های مختلف انجام و نتایج با `getStats` ثبت شود:

### تماس دو نفره
1. دو گوشی روی یک Wi-Fi
2. دو گوشی روی دو Wi-Fi متفاوت
3. یک گوشی Wi-Fi و دیگری داده موبایل
4. هر دو داده موبایل
5. NAT سخت (بدون TURN احتمال `DIRECT_CONNECTION_FAILED` طبیعی است)
6. قطع/وصل اینترنت میانهٔ تماس (تست ICE restart / disconnect)
7. خاموش شدن صفحه (Foreground Service باید تماس را حفظ کند)
8. رفتن به پس‌زمینه / برگشت
9. رد تماس و پایان از هر دو طرف
10. اثبات مسیر: `getStats` باید candidate pair با نوع host/srflx/prflx و **بدون relay** نشان دهد (لاگ `KhaviarCall: P2P direct path ...`)

### تماس گروهی
- ۳، ۴، ۵، ۶، ۷، ۸ عضو؛ بررسی کیفیت صدا، تأخیر، میکس، خروج مستقل هر عضو (از جمله هماهنگ‌کننده)، خطای یک لینک بدون قطع گروه، مصرف CPU/RAM/باتری/دیتا.

### تست Serverless
- با توقف کامل سرور لاراول/حذف دسترسی Backend، تماس دو نفره و گروهی باید کار کند (کد تماس هیچ فراخوانی API لاراول ندارد).

### بررسی نبود صوت روی MQTT
- کد مسیرهای `khc/1/a/...` حذف شده‌اند؛ در تست واقعی می‌توان با یک MQTT subscriber روی `khc/1/#` بررسی کرد که هیچ بستهٔ صوتی (۳۲۰ بایتی/۴۰ms) روی تاپیک‌های `khc/1/a` منتشر نمی‌شود.

## روش تست واقعی دو دستگاه (وقتی هر دو متصل شدند)
1. نصب APK روی هر دو دستگاه.
2. اطمینان از مجوز میکروفون (`RECORD_AUDIO`) و در API 33+ اعلان‌ها.
3. ورود دو نام کاربری یکتا روی دو دستگاه و دیدن هر دو در فهرست آنلاین.
4. تماس از یک دستگاه و پذیرش در دستگاه دیگر.
5. بررسی لاگ‌ها: `adb logcat -s KhaviarCall:* KhaviarPeer:* KhaviarLoopback:*`
   - مسیر `P2P direct path for <user>: host|srflx|prflx (...)` بدون relay
   - وضعیت‌های `ICE -> CONNECTED`
   - عدم وجود خطا/کرش
6. برای تست خودکار می‌توان از debug extras استفاده کرد:
   ```bash
   adb -s <serialA> shell am start -n com.khaviar.call/.MainActivity \
     --es debug_user alice_1 --es debug_call bob_2
   adb -s <serialB> shell am start -n com.khaviar.call/.MainActivity \
     --es debug_user bob_2 --ez debug_accept true
   ```
   (این پرچم‌ها فقط در بیلد debuggable وجود دارند.)

## معیارهای پذیرش — وضعیت
| معیار | وضعیت |
|---|---|
| بیلد موفق اپ با WebRTC | ✅ |
| برقراری تماس دو نفره با WebRTC روی دو دستگاه واقعی | ⏳ تست نشده (فقط loopback) |
| عدم عبور صدا از MQTT | ✅ در کد (`CallAudio`/تاپیک صوتی حذف شد) — تأیید شبکه‌ای دو Device در تست واقعی |
| اتصال مستقیم بدون TURN | ✅ در loopback (host/prflx) — تست NAT واقعی ⏳ |
| تماس گروهی Mesh 3–8 عضو | ⏳ پیاده‌سازی شده، تست واقعی نشده |
| خروج مستقل هر عضو | ⏳ پیاده‌سازی شده، تست واقعی نشده |
| خاموشی صفحه/پس‌زمینه | ✅ Foreground Service پیاده شد؛ تست دو دستگاهی ⏳ |
| آزادسازی منابع | ✅ در کد و loopback (close/release) |
| بدون وابستگی Backend برای تماس | ✅ در کد |
| گزارش تست واقعی P2P | ⏳ نیازمند دو دستگاه هم‌زمان |
