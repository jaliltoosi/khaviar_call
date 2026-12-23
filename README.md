<p align="center">
  <img src="docs/icon.png" width="140" alt="Khaviar Call icon"/>
</p>

<h1 align="center">خاویار کال — Khaviar Call</h1>

<p align="center">
  تماس صوتی دوطرفه روی اینترنت؛ دو گوشی، هر کجای دنیا، با یک نام کاربری یکتا.
</p>

---

## فارسی

### معرفی
«خاویار کال» یک اپلیکیشن اندروید (Kotlin + Jetpack Compose) برای **تماس صوتی دوطرفه روی اینترنت** است. کافی است یک نام کاربری یکتا انتخاب کنی تا گوشی‌های دیگر بتوانند تو را در فهرست آنلاین‌ها پیدا کنند و با تو تماس بگیرند — بدون شمارهٔ تلفن، بدون ثبت‌نام با رمز و بدون نیاز به راه‌اندازی سرور خصوصی.

### امکانات
- **نام کاربری یکتا** — با ۳ تا ۲۰ حرف انگلیسی کوچک، عدد یا `_`؛ به همین نصب از برنامه گره می‌خورد و بعد از خروج از حساب هم محفوظ می‌ماند.
- **فهرست کاربران آنلاین و جست‌وجو** — همهٔ کسانی که الآن برنامه را باز کرده‌اند، با نام نمایشی، در فهرست دیده می‌شوند؛ جست‌وجو بر اساس نام کاربری یا نام نمایشی.
- **تماس صوتی دوطرفهٔ کامل (full-duplex)** — دعوت، زنگ، پذیرش/رد، تماس برقرار، قطع تماس، بی‌صدا کردن میکروفون، انتخاب بلندگو یا گوشی.
- **تماس گروهی تا ۸ نفر** — با دکمهٔ گروه در فهرست آنلاین‌ها حالت انتخاب را روشن کن، هر کسی را که می‌خواهی انتخاب کن (حداقل دو نفر) و تماس گروهی را شروع کن. هر عضو در فهرست اعضا وضعیت خودش (در حال زنگ زدن، متصل، رد کرد، خارج شد، بی‌پاسخ، مشغول) را می‌بیند؛ می‌توانی زنگ را پاسخ دهی یا رد کنی، و هر کس هر زمان بخواهد از تماس خارج شود بدون آنکه تماس بقیه قطع شود (تا وقتی حداقل دو نفر مانده باشند).
- **مکالمهٔ هم‌زمان ورودی و خروجی** با کدک فشردهٔ G.711 μ-law (۸ کیلوهرتز)، مناسب اینترنت موبایل. در تماس گروهی صدای همهٔ اعضا با هم ترکیب و پخش می‌شود.
- **زنگ و لرزش برای تماس ورودی**، قطع خودکار پس از ۳۵ ثانیه بی‌پاسخی، و نمایش علت پایان تماس (رد شد، مشغول، بی‌پاسخ، قطع ارتباط و…).
- **آفلاین‌شدن فوری:** به‌محض آفلاین‌شدن یا خروج یک کاربر، از فهرست حذف می‌شود؛ اگر در آن لحظه تماس یا زنگی با او در جریان باشد، تماس بلافاصله قطع/لغو می‌شود (بدون انتظار برای پایان زمان زنگ).
- **رابط کاربری دوزبانهٔ فارسی/انگلیسی** با تغییر زبان در همان لحظه و چیدمان کامل راست‌به‌چپ، هم‌خانواده با خاویار واکی (پس‌زمینهٔ سبز-آبی تیره، آیکون اختصاصی Adaptive + Monochrome).
- **صفحهٔ درباره ما** — معرفی برنامه، نسخه و ایمیل برنامه‌نویس (`sarbazvatan1136@gmail.com`)؛ با زدن روی ایمیل، برنامهٔ ایمیل دستگاه باز می‌شود و با دکمهٔ کپی می‌توان آدرس را کپی کرد. از صفحهٔ ورود و از «حساب من» در دسترس است.
- **حساب کاربری ابری (فاز ۲)** — Backend لاراول در پوشهٔ `backend/` با UUID کاربر/دستگاه/نشست، ثبت‌نام و ورود امن با توکن دستگاه، چند دستگاه برای یک حساب، کدهای بازیابی یک‌بارمصرف، جست‌وجوی کاربران با نام کاربری یا UUID، مخاطبین و مسدودسازی. از «حساب من ← حساب ابری» در دسترس است و تماس‌های فعلی MQTT را تغییر نمی‌دهد. توکن‌ها با Android Keystore رمزنگاری می‌شوند؛ WebRTC/پیام‌رسانی در فازهای بعدی اضافه می‌شوند.
- **مسیریابی هوشمند صدا** با اولویت منبع `VOICE_COMMUNICATION` و حذف اکو/نویز در صورت پشتیبانی دستگاه.

### نحوهٔ کار
ارتباط از طریق پروتکل MQTT 3.1.1 روی وب‌سوکت امن (WSS) و **بروکر عمومی HiveMQ** انجام می‌شود (`wss://broker.hivemq.com:8884/mqtt`). کلاینت MQTT به‌صورت سبک در خود برنامه (`MqttOverWs.kt`) پیاده‌سازی شده و وابستگی سنگینی به کتابخانه‌های MQTT ندارد.

| موضوع (Topic) | کاربرد |
|---|---|
| `khc/1/r/<username>` | سند مالکیت نام کاربری (retained) شامل هش SHA-256 راز نصب و نام نمایشی |
| `khc/1/p/<username>` | حضور آنلاین؛ هر ۵ ثانیه منتشر می‌شود و بعد از ۲۲ ثانیه بی‌خبری منقضی می‌شود (retained نیست) |
| `khc/1/q` | درخواست تازه‌سازی فهرست؛ کاربران آنلاین با تأخیر تصادفی ۰ تا ۲۵۰ میلی‌ثانیه حضور خود را اعلام می‌کنند |
| `khc/1/s/<username>` | پیام‌های کنترلی تماس (دعوت، پذیرش، رد، قطع) و پیام‌های گروهی (`ginvite`، `gaccept`، `gdecline`، `gupdate`، `gleave`، `gend`) به‌صورت JSON |
| `khc/1/a/<callId>/<username>` | بسته‌های صوتی هر کاربر؛ هر بسته ۳۲۰ بایت (۴۰ میلی‌ثانیه صدا). هر عضو روی موضوع خودش منتشر می‌کند و بقیه مشترک آن می‌شوند |

- **یکتایی نام کاربری:** هنگام ورود، برنامه ابتدا سند retained مربوط به نام را می‌خواند؛ اگر متعلق به نصب دیگری باشد، نام رد می‌شود. برای نام جدید، ادعانامه منتشر و دوباره خوانده می‌شود تا از ذخیره‌شدن آن مطمئن شویم.
- **صدا:** ضبط با `AudioRecord` در ۸ کیلوهرتز مونو، تبدیل هر نمونه به یک بایت μ-law، ارسال در بسته‌های ۴۰ میلی‌ثانیه‌ای با QoS صفر (حدود ۶۴ کیلوبیت بر ثانیه در هر جهت)، و پخش با `AudioTrack` از طریق صف لرزش‌گیر ۸ فریمه برای هر فرستنده (بسته‌های قدیمی‌تر در شلوغی شبکه حذف می‌شوند). در تماس گروهی، فریم‌های دریافتی از همهٔ اعضا جداگانه رمزگشایی و با هم جمع می‌شوند.
- **تماس گروهی:** شروع‌کنندهٔ تماس فهرست اعضا را انتخاب می‌کند و نقش هماهنگ‌کننده را دارد: دعوت‌ها را می‌فرستد، پذیرش/رد/خروج هر عضو را ثبت می‌کند و فهرست به‌روز اعضا را برای همه می‌فرستد. خودِ صدا مستقیم بین اعضا رد و بدل می‌شود (هر عضو روی موضوع صوتی خودش منتشر می‌کند و موضوع صوتی بقیه را گوش می‌دهد) و نیازی به سرور جداگانه نیست. اگر همه دعوت‌شده‌ها رد کنند یا بی‌پاسخ بمانند، تماس پایان می‌یابد؛ اگر یک عضو خارج شود، تماس برای بقیه ادامه دارد و فقط وقتی کمتر از دو نفر بمانند قطع می‌شود. خروج هماهنگ‌کننده (یا قطع ارتباط او) تماس گروهی را برای همه پایان می‌دهد.
- **قطع تماس:** با قطع ارتباط رله، تماس فعال پایان می‌یابد.

### بک‌اند فاز ۲ (حساب کاربری ابری)
سرویس Laravel 12 + Sanctum در `backend/` قرار دارد (مستندات کامل: `backend/README.md`). پیش‌نیاز تولید: PHP 8.2+، MySQL 8، Redis و HTTPS.
```bash
cd backend
composer install
cp .env.example .env   # در توسعهٔ محلی: DB_CONNECTION=sqlite
php artisan key:generate
php artisan migrate
php artisan test       # ۱۶ تست فاز ۲
php artisan serve --host=127.0.0.1 --port=8010
```
آدرس API در بیلد اندروید با پراپرتی Gradle تنظیم می‌شود (پیش‌فرض release: `https://api.khaviar.example/api/v1`؛ پیش‌فرض debug: `http://127.0.0.1:8010/api/v1`). پورت ۸۰۱۰ انتخاب شده تا با سرویس‌های محلی رایج روی پورت ۸۰۰۰ تداخل نکند:
```bash
gradlew.bat assembleDebug
gradlew.bat assembleDebug -Pkhaviar.debugApiBaseUrl=http://127.0.0.1:8010/api/v1
adb reverse tcp:8010 tcp:8010   # اتصال گوشی واقعی به سرور محلی
```
در بیلد debug ارتباط HTTP محلی مجاز است؛ در release فقط HTTPS فعال است.

### وضعیت فازها و نتایج تست
- **فاز ۱ (تحلیل پروژه):** انجام شد؛ گزارش معماری موجود و نقشهٔ مهاجرت ارائه شد.
- **فاز ۲ (سیستم کاربران):** انجام شد؛ پیاده‌سازی شامل Backend لاراول (هویت UUID، دستگاه‌ها، کدهای بازیابی، جست‌وجو، مخاطبین، مسدودسازی، Presence) و بخش «حساب ابری» در اندروید.
- **تست‌های خودکار Backend:** ۱۶ تست Feature و ۱۴۲ assertion همگی پاس شدند (Laravel 12.78.0، Sanctum 4.5، PHP 8.4.29، SQLite in-memory).
- **تست دستی سرتاسری روی گوشی واقعی (Xiaomi 21061110AG):** ثبت‌نام، ورود، ورود از دستگاه دوم (نمایش ۲ دستگاه آنلاین برای یک حساب)، heartbeat حضور، جست‌وجو و endpointهای مخاطبین/مسدودسازی با سرور محلی لاراول از طریق `adb reverse` انجام و در UI تأیید شد.
- **تست‌نشده/نیازمند زیرساخت:** اجرای واقعی MySQL و Redis در محیط تولید، HTTPS واقعی، Push و WebRTC هنوز راه‌اندازی/تست نشده‌اند (فازهای بعدی).
- **فازهای باقی‌مانده:** فاز ۳ (Signaling با WebSocket و WebRTC)، فاز ۴ (تماس صوتی/تصویری P2P)، فاز ۵ (پیام‌رسانی DataChannel، E2EE و پیام آفلاین)، فاز ۶ (Wi‑Fi Direct/LAN)، فاز ۷ (تست و بهینه‌سازی).
- **فقط بیلد debug (برای تست خودکار):** پرچم‌های `debug_cloud`، `debug_cloud_user`، `debug_cloud_pass`، `debug_cloud_register` و `debug_cloud_skip_recovery` در `adb shell am start` برای بازکردن خودکار حساب ابری در بیلد debuggable هستند و در release وجود ندارند.

### ساخت
پیش‌نیازها:
- JDK 17
- Android SDK Platform 35 و Build-Tools 35.0.0 (`ANDROID_HOME` یا فایل `local.properties`)
- اتصال به اینترنت برای دریافت وابستگی‌های Gradle (مخازن Aliyun و Google/Maven Central در `settings.gradle.kts` تنظیم شده‌اند)

```bash
./gradlew assembleDebug
# یا در ویندوز:
gradlew.bat assembleDebug
```

خروجی: `app/build/outputs/apk/debug/app-debug.apk`

نصب روی گوشی متصل:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

| مشخصه | مقدار |
|---|---|
| `applicationId` | `com.khaviar.call` |
| نسخه | `1.2.0` (versionCode 3) |
| minSdk / targetSdk | 24 / 35 |
| زبان | Kotlin 2.0.21، Jetpack Compose (Material 3)، OkHttp 4.12، Coroutines 1.9 |
| وابستگی سرور | فقط بروکر عمومی MQTT روی WSS (پورت ۸۸۸۴ خروجی) |

### مجوزها
- `INTERNET`، `ACCESS_NETWORK_STATE` — اتصال به رلهٔ اینترنتی و تشخیص وضعیت شبکه.
- `RECORD_AUDIO` — ضبط صدا فقط هنگام تماس (در زمان اجرا پرسیده می‌شود).
- `MODIFY_AUDIO_SETTINGS` — تغییر مسیر صدا بین گوشی و بلندگو و فعال‌کردن حذف اکو.
- `VIBRATE` — لرزش هنگام تماس ورودی.

### حریم خصوصی، محدودیت‌ها و نکات مهم
- **رلهٔ عمومی و بدون رمزنگاری سرتاسری:** صدا و پیام‌های کنترلی از طریق بروکر عمومی و رایگان HiveMQ رد می‌شوند. اتصال WSS در مسیر رمزنگاری می‌شود، اما خود بروکر (و هر کسی که به موضوع‌های `khc/1/#` دسترسی پیدا کند) می‌تواند صدا، نام کاربری، نام نمایشی و پیام‌های تماس را ببیند. **این برنامه برای تماس‌های خصوصی، محرمانه یا حساس ساخته نشده است.**
- **بدون احراز هویت روی بروکر:** هر کسی می‌تواند روی همان موضوع‌های عمومی منتشر کند؛ سند مالکیت نام کاربری فقط یک قرارداد نرم‌افزاری بین کاربران برنامه است، نه یک سازوکار امنیتی مقاوم در برابر حمله. ممکن است شخص ثالثی حضور جعلی منتشر کند یا با نوشتن روی سند retained نامی را تصاحب کند.
- **نام کاربری به نصب برنامه گره خورده است:** راز نصب فقط در حافظهٔ همان گوشی است. پاک‌کردن داده‌های برنامه یا حذف و نصب مجدد یعنی از دست رفتن نام کاربری (مگر آنکه سند retained با همان راز قبلی بازنویسی شود که دیگر در دسترس نیست). امکان بازیابی حساب یا انتقال نام به گوشی دیگر وجود ندارد.
- **هر کسی با دانستن نام کاربری می‌تواند در زمان آنلاین بودن با تو تماس بگیرد.**
- **فقط در پیش‌زمینه:** تماس فقط وقتی برقرار می‌شود یا دریافت می‌شود که برنامه در هر دو گوشی باز و در پیش‌زمینه باشد. اعلان تماس در پس‌زمینه، Push Notification، FCM و سرویس دائمی وجود ندارد. بستن برنامه یا رفتن به پس‌زمینه (بسته به رفتار باتری گوشی) تماس را قطع می‌کند.
- **کیفیت صدا:** بروکر عمومی برای تست و استفادهٔ سبک است؛ محدودیت نرخ، قطع ناگهانی یا افت بسته‌ها در ساعات شلوغی ممکن است رخ دهد. کدک ۸ کیلوهرتز برای مکالمهٔ گفتاری مناسب است، نه موسیقی.
- **باتری و صفحه‌نمایش:** در طول تماس صفحه روشن نگه داشته می‌شود (`FLAG_KEEP_SCREEN_ON`) و ارسال مداوم صدا باتری مصرف می‌کند.
- **بدون ضبط یا ذخیرهٔ صدا:** برنامه صدا را ضبط یا آرشیو نمی‌کند و هیچ سرور یا سرویس تحلیلی ندارد. تنظیمات محلی (راز نصب، نام کاربری، نام نمایشی، زبان) فقط روی همان گوشی در SharedPreferences ذخیره می‌شود.
- **بدون تاریخچهٔ تماس، تماس تصویری یا پیام متنی.**
- **تماس گروهی حداکثر ۸ نفره است** و هر عضو برای هر نفر دیگر یک جریان صوتی جدا (حدود ۶۴ کیلوبیت بر ثانیه) می‌فرستد؛ در گروه‌های بزرگ‌تر مصرف داده و بار بروکر عمومی بیشتر می‌شود.
- **امضای debug:** APK فعلی با کلید debug امضا شده است؛ برای انتشار عمومی باید کلید release خودتان را تنظیم کنید.
- **استفاده از بروکر اختصاصی:** می‌توانید `BROKER_URL` را در `KhaviarCallManager.kt` به بروکر خودتان تغییر دهید. کلاینت فعلی MQTT بدون نام کاربری/رمز و بدون گواهی سفارشی است؛ برای بروکر نیازمند احراز هویت باید پرچم‌های CONNECT را در `MqttOverWs.kt` گسترش دهید.

### ساختار پروژه
```
app/src/main/java/com/khaviar/call/
  MainActivity.kt          # رابط کاربری Compose (ورود، فهرست آنلاین‌ها، تماس، حساب کاربری)
  KhaviarCallManager.kt    # اتصال MQTT، ثبت/یکتایی نام کاربری، حضور، ماشین حالت تماس، زنگ
  MqttOverWs.kt            # کلاینت سبک MQTT 3.1.1 روی وب‌سوکت امن
  CallAudio.kt             # کدک G.711 μ-law و موتور ضبط/پخش صدا
  CloudApi.kt              # شناسه‌های UUID، ذخیرهٔ امن توکن با Keystore، کلاینت API بک‌اند و مدل‌ها
  Strings.kt               # همهٔ متن‌های فارسی و انگلیسی
app/src/debug/AndroidManifest.xml   # اجازهٔ HTTP محلی فقط در بیلد debug برای تست سرور محلی
app/src/main/res/
  drawable/                # آیکون تطبیقی و مونوکروم
  mipmap-*/                # آیکون‌های قدیمی PNG
  values/styles.xml        # تم تیره
  values/strings.xml       # نام برنامه
  values-fa/strings.xml    # نام برنامه (فارسی)
backend/                   # Laravel 12 API (فاز ۲): app/، database/migrations/، routes/api.php، tests/
```

### نسخه‌ها
- **1.2.0** — افزودن صفحهٔ «درباره ما» با ایمیل برنامه‌نویس و امکان ارسال ایمیل یا کپی آدرس.
- **1.1.0** — افزودن تماس گروهی تا ۸ نفر با انتخاب آزادانهٔ اعضا، فهرست زندهٔ وضعیت اعضا و ترکیب صدای همهٔ شرکت‌کننده‌ها.
- **1.0.0** — انتشار اولیه: ورود با نام کاربری یکتا، فهرست و جست‌وجوی کاربران آنلاین، تماس صوتی دوطرفه روی اینترنت، رابط دوزبانه.

---

## English

**Khaviar Call** is an Android app (Kotlin + Jetpack Compose) for **two-way voice calling over the internet**. Pick a unique username and other phones running the app can find you in the online list and call you — no phone number, no password sign-up, and no private server to deploy.

### Features
- **Unique username** — 3–20 lowercase English letters, digits or `_`; bound to this installation and kept reserved after sign-out.
- **Online user list and search** — everyone currently online, with display names; search by username or display name.
- **Full-duplex voice calls** — invite, ring, accept/decline, connect, hang up, mute microphone, and switch between speaker and earpiece.
- **Group calls for up to 8 people** — tap the group button in the online list, pick exactly who should be in the call (at least two people), and start it. Every participant sees the live roster with each member's state (ringing, joined, declined, left, no answer, busy), can accept or decline, and can leave at any time while the call continues for everyone else until fewer than two people remain.
- **Compact G.711 μ-law codec** (8 kHz mono, 40 ms / 320-byte frames, ~64 kbit/s per direction) suited to mobile data. In group calls all participants' audio is mixed locally.
- **Ringtone + vibration** for incoming calls, a 35-second ring timeout, and clear end reasons (declined, busy, no answer, connection lost, …).
- **Immediate offline handling:** when a user goes offline or signs out they are removed from the list at once; if a call or ring with that user is in progress, it is ended/cancelled immediately instead of waiting for the ring timeout.
- **Bilingual Persian/English UI** with instant in-app language switching and full RTL layout, in the same visual family as Khaviar Walkie (dark teal gradient, custom adaptive + monochrome icon).
- **About us page** — app intro, version, and the developer email (`sarbazvatan1136@gmail.com`); tapping the email opens the device mail app and a copy button copies the address. Reachable from the login screen and from "My account".
- **Cloud account (Phase 2)** — Laravel backend in `backend/` with user/device/call-session UUIDs, secure registration and device-bound tokens, multi-device accounts, single-use recovery codes, user search by username or UUID, contacts and blocking. Reachable from "My account → Cloud account"; it does not change the existing MQTT calls. Tokens are encrypted with Android Keystore; WebRTC/messaging arrive in later phases.
- Audio routing prefers `VOICE_COMMUNICATION` and enables echo cancellation / noise suppression when available.

### How it works
Traffic uses MQTT 3.1.1 over a secure WebSocket (WSS) to the **public HiveMQ broker** (`wss://broker.hivemq.com:8884/mqtt`). A small MQTT client is implemented in `MqttOverWs.kt` on top of OkHttp, so the app carries no heavy MQTT dependency.

| Topic | Purpose |
|---|---|
| `khc/1/r/<username>` | Retained username claim containing SHA-256 of the install secret and display name |
| `khc/1/p/<username>` | Presence heartbeat every 5 s; expires after 22 s of silence, on explicit offline publish, or when the relay connection drops; not retained (no stale online states) |
| `khc/1/q` | Discovery refresh request; online clients answer with their presence after a random 0–250 ms delay |
| `khc/1/s/<username>` | Call signaling JSON (invite, accept, decline, hangup) and group signaling (`ginvite`, `gaccept`, `gdecline`, `gupdate`, `gleave`, `gend`) |
| `khc/1/a/<callId>/<username>` | Voice frames for one user, 320 bytes per 40 ms packet. Each participant publishes on their own topic and the others subscribe to it |

- **Uniqueness:** before joining, the app reads the retained claim for the username and rejects it if owned by another installation. For a new name it publishes the claim and re-reads it to confirm the broker stored it.
- **Calls:** the caller sends an invite; the callee accepts or declines; each side subscribes to the other's audio topic and publishes μ-law frames at QoS 0. Playback uses an 8-frame drop-oldest jitter queue per sender; in group calls the decoded frames of all senders are summed into one output frame.
- **Group calls:** the initiator picks the roster and acts as the signaling coordinator — it fans out invites, tracks who accepted, declined or left, and broadcasts roster updates to the participants. Voice itself still flows directly between members over their per-user audio topics, with no extra server. If everyone declines or the ring times out before anyone answers, the call ends; when a member leaves, the call continues for the rest and only ends once fewer than two people remain. If the coordinator leaves (or goes offline), the group call ends for everyone.
- **Connection loss:** losing the relay ends any active call.
- **Offline peers:** a user disappears from the list on sign-out, on presence expiry (22 s without heartbeat), or when their relay connection drops. An outgoing ring, incoming ring or connected call with that user is ended right away and the user list is updated immediately.

### Phase 2 backend (cloud account)
The Laravel 12 + Sanctum service lives in `backend/` (full docs: `backend/README.md`). Production requires PHP 8.2+, MySQL 8, Redis and HTTPS.
```bash
cd backend
composer install
cp .env.example .env   # local development: DB_CONNECTION=sqlite
php artisan key:generate
php artisan migrate
php artisan test       # 16 Phase 2 tests
php artisan serve --host=127.0.0.1 --port=8010
```
The API base URL is injected into the Android build via Gradle properties (release default: `https://api.khaviar.example/api/v1`; debug default: `http://127.0.0.1:8010/api/v1`; port 8010 avoids clashing with common port-8000 dev servers):
```bash
gradlew.bat assembleDebug
gradlew.bat assembleDebug -Pkhaviar.apiBaseUrl=https://api.example.com/api/v1
adb reverse tcp:8010 tcp:8010   # physical phone → local server
```
Debug builds allow local HTTP; release builds only allow HTTPS.

### Phase status and test results
- **Phase 1 (analysis):** completed — current architecture and migration plan report delivered.
- **Phase 2 (user system):** completed — Laravel backend (UUID identity, devices, recovery codes, search, contacts, blocking, presence) plus the Android "Cloud account" UI.
- **Automated backend tests:** 16 feature tests / 142 assertions, all passing (Laravel 12.78.0, Sanctum 4.5, PHP 8.4.29, SQLite in-memory).
- **Manual end-to-end check on a real phone (Xiaomi 21061110AG):** registration, login, second-device login (2 online devices for one account), presence heartbeat, search and contacts/blocks endpoints verified against the local Laravel server via `adb reverse`.
- **Not yet provisioned/tested:** real MySQL + Redis production setup, HTTPS deployment, push notifications and WebRTC.
- **Remaining phases:** Phase 3 (WebSocket signaling + WebRTC), Phase 4 (P2P voice/video), Phase 5 (DataChannel messaging, E2EE, offline delivery), Phase 6 (Wi‑Fi Direct/LAN), Phase 7 (testing and optimization).
- **Debug builds only:** `debug_cloud`, `debug_cloud_user`, `debug_cloud_pass`, `debug_cloud_register`, `debug_cloud_skip_recovery` launch extras automate cloud-account checks on debuggable builds and are not compiled into release behavior.

### Build
Requirements:
- JDK 17
- Android SDK Platform 35 and Build-Tools 35.0.0 (`ANDROID_HOME` or `local.properties`)
- Internet access for Gradle dependencies (Aliyun mirrors plus Google/Maven Central are configured in `settings.gradle.kts`)

```bash
./gradlew assembleDebug
# Windows:
gradlew.bat assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

Install on a connected device:
```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

| Property | Value |
|---|---|
| `applicationId` | `com.khaviar.call` |
| Version | `1.2.0` (versionCode 3) |
| minSdk / targetSdk | 24 / 35 |
| Stack | Kotlin 2.0.21, Jetpack Compose (Material 3), OkHttp 4.12, Coroutines 1.9 |
| Server requirement | Public MQTT broker over WSS only (outbound port 8884) |

### Permissions
- `INTERNET`, `ACCESS_NETWORK_STATE` — reach the internet relay and observe connectivity.
- `RECORD_AUDIO` — capture voice only during calls (requested at runtime).
- `MODIFY_AUDIO_SETTINGS` — route audio between earpiece and speaker, enable echo cancellation.
- `VIBRATE` — vibrate for incoming calls.

### Privacy, limitations and caveats
- **Public relay, no end-to-end encryption.** Voice and signaling pass through HiveMQ's free public broker. WSS protects the transport hop, but the broker and anyone able to subscribe to `khc/1/#` can see usernames, display names, call signaling and call audio. **Do not use this app for private, confidential or sensitive calls.**
- **No broker authentication.** Anyone can publish to the public topics. The username claim is a convention between cooperating app users, not an attack-proof ownership mechanism; a third party could publish fake presence or overwrite a retained claim.
- **Usernames are tied to this installation.** The install secret lives only on the device. Clearing app data or reinstalling loses access to the username; there is no account recovery or migration to another phone.
- **Anyone who knows your username can call you while you are online.**
- **Foreground only.** Calls can only be placed or received while the app is open and in the foreground on both phones. There are no background call notifications, push/FCM wake-ups or persistent foreground service. Closing the app or backgrounding it (depending on battery optimizations) ends the call.
- **Voice quality:** the free public broker is intended for testing and light use; rate limits, disconnects, or packet loss may occur at busy times. 8 kHz speech codec is fine for conversation, not music.
- **Battery/screen:** the screen is kept on during a call (`FLAG_KEEP_SCREEN_ON`) and continuous audio publishing consumes battery.
- **No recording, no analytics.** The app does not record or store audio and has no tracking. Local settings (install secret, username, display name, language) are stored only in SharedPreferences on the device.
- **No call history, video calls, or text chat.**
- **Group calls are limited to 8 participants**, and each participant sends one ~64 kbit/s stream per other participant; larger groups cost more data and put more load on the free public broker.
- **Debug signing:** the current APK is debug-signed; configure your own release keystore before publishing.
- **Using your own broker:** change `BROKER_URL` in `KhaviarCallManager.kt`. The current MQTT client sends no username/password and uses system trust only; to use an authenticated broker, extend the CONNECT flags in `MqttOverWs.kt`.

### Project layout
```
app/src/main/java/com/khaviar/call/
  MainActivity.kt          # Compose UI (login, online list, call screens, account dialogs)
  KhaviarCallManager.kt    # MQTT session, unique-username claim, presence, call state machine, ringing
  MqttOverWs.kt            # Minimal MQTT 3.1.1 client over WSS
  CallAudio.kt             # G.711 mu-law codec and capture/playback engine
  CloudApi.kt              # UUID identity helpers, Keystore token store, backend API client and models
  Strings.kt               # All Persian and English copy
app/src/debug/AndroidManifest.xml    # Local HTTP allowed only in debug builds for local-server testing
app/src/main/res/
  drawable/                # Adaptive and monochrome launcher icon
  mipmap-*/                # Legacy PNG launcher icons
  values/styles.xml        # Dark theme
  values/strings.xml       # App label
  values-fa/strings.xml    # App label (Persian)
backend/                   # Laravel 12 API (Phase 2): app/, database/migrations/, routes/api.php, tests/
```

### Versions
- **1.2.0** — added the About us page with the developer email (`sarbazvatan1136@gmail.com`) and tap-to-email / copy-address actions.
- **1.1.0** — added group calls for up to 8 people with free member selection, a live participant roster, and local mixing of every participant's audio.
- **1.0.0** — first release: unique-username sign-in, online list/search, internet voice calls, bilingual UI.

## License
This project is provided as-is for personal/educational use.
