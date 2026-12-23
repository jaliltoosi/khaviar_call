# Signaling نسخهٔ ۲ روی MQTT

## اصول
- بروکر: `wss://broker.hivemq.com:8884/mqtt` (همان بروکر قبلی).
- تاپیک‌های presence/claim/query بدون تغییر حفظ شدند.
- تاپیک signaling: `khc/1/s/<username>` (JSON، **QoS 1**، **retained=false**).
- هیچ SDP/ICE روی تاپیک retained منتشر نمی‌شود و پیام‌ها فقط به صندوق کاربر مقصد (`to`) می‌روند.
- کلاینت `MqttOverWs` برای QoS 1 ارتقا یافت: شناسهٔ بسته در PUBLISH، ارسال PUBACK برای پیام‌های ورودی QoS 1 و درخواست QoS 1 در SUBSCRIBE.

## ساختار پاکت
```json
{
  "version": 2,
  "messageId": "UUIDv4",
  "type": "sdp_offer",
  "callId": "UUIDv4",
  "from": "alice_1",
  "to": "bob_2",
  "timestamp": 1790000000000,
  "expiresAt": 1790000060000,
  "payload": { }
}
```

## اعتبارسنجی (`SignalingProtocol.parse`)
- `version == 2`
- `type` در مجموعهٔ مجاز
- `messageId` و `callId` دقیقاً UUID معتبر
- `to == username` محلی؛ `from` نام کاربری معتبر و `from != to`
- `timestamp > 0`، `expiresAt > timestamp`، `expiresAt - timestamp ≤ 300s` (TTL نسبی)
- **سازگاری با اختلاف ساعت دستگاه‌ها:** گوشی‌های مستقل ساعت همگام ندارند (در تست واقعی ~۳۰ دقیقه اختلاف مشاهده شد). به همین دلیل `expiresAt`/`timestamp` با ساعت محلی گیرنده مقایسه نمی‌شود؛ انقضا از TTL نسبی پاکت + کش یک‌بارمصرف `messageId` (۱۸۰ ثانیه) + تایم‌اوت‌های وضعیت تماس (زنگ ۳۵ ثانیه، شروع رسانه ۲۰ ثانیه) اعمال می‌شود. پیش از این اصلاح، اختلاف ساعت باعث رد شدن همهٔ پیام‌های signaling و «عدم برقراری تماس» می‌شد.
- `Deduplicator`: کش حافظه‌ای محدود (۵۱۲ ورودی/۱۸۰ ثانیه) بر اساس `messageId`؛ پیام تکراری نادیده گرفته می‌شود.
- Zigzag: پیام متعلق به تماس دیگر (`callId` متفاوت) یا فرستندهٔ غیرعضو در handlerها رد می‌شود.

## انواع پیام‌ها و payload
| type | جهت | payload |
|---|---|---|
| `call_invite` | فراخوان → مخاطب / هماهنگ‌کننده → دعوت‌شدگان | `{name, media:"audio", codec:"opus", group:false}` یا برای گروه `{name, media, codec, group:true, members:[{u,n,s}]}` |
| `call_accept` | مخاطب → فراخوان / عضو → هماهنگ‌کننده | `{media:"audio"}` |
| `call_decline` | مخاطب → فراخوان | `{reason:"declined"|"busy"}` |
| `call_cancel` | فراخوان هنگام زنگ | `{reason:"cancel"}` |
| `sdp_offer` | offerer → peer | `{type:"offer", sdp:"v=0..."}` |
| `sdp_answer` | answerer → offerer | `{type:"answer", sdp:"v=0..."}` |
| `ice_candidate` | هر طرف | `{sdpMid, sdpMLineIndex, candidate}` (candidate از نوع relay پذیرفته نمی‌شود) |
| `ice_complete` | هر طرف | `{}` |
| `call_end` | هر طرف در تماس دو نفره | `{reason:"ended"|"timeout"|"error"}` |
| `call_error` | هر طرف | `{code:"DIRECT_CONNECTION_FAILED"|..., detail}` |
| `participant_join` | عضو تازه‌وارد → اعضای joined (به‌جز هماهنگ‌کننده) | `{name}` |
| `participant_leave` | عضو خارج‌شونده → سایر اعضا | `{reason:"left"}` |
| `group_update` | هماهنگ‌کننده → اعضای invited/joined | `{members:[{u,n,s}]}` |
| `group_end` | هماهنگ‌کننده → دعوت‌شدگان/اعضا | `{reason:"cancel"|"timeout"|"error"}` |

## جریان دو نفره
1. A `call_invite` به B (TTL = ۳۷ ثانیه)
2. B یا `call_decline` می‌فرستد یا `call_accept`
3. با دریافت `call_accept`، A یک PeerConnection می‌سازد و `sdp_offer` می‌فرستد
4. B `sdp_offer` را می‌گیرد، answer می‌سازد و `sdp_answer` می‌فرستد (هم‌زمان candidateها با `ice_candidate`)
5. هر دو طرف trickle ICE را کامل می‌کنند؛ در `CONNECTED` مسیر مستقیم از `getStats` استخراج می‌شود.
6. پایان/خطا با `call_end` یا `call_error`.

## جریان گروهی
- `call_invite` با `group:true` و فهرست اعضا به هر دعوت‌شده.
- دعوت‌شده با `call_accept` به هماهنگ‌کننده پاسخ می‌دهد و `participant_join` را برای اعضای joined قبلی می‌فرستد.
- هماهنگ‌کننده با `group_update` فهرست وضعیت‌ها را broadcast می‌کند.
- هر جفت عضو با قاعدهٔ قطعی (`username محلی < username راه دور` ⇒ offerer) مستقیماً SDP/ICE رد و بدل می‌کنند.
- خروج هر عضو با `participant_leave` به بقیه اطلاع داده می‌شود؛ تماس برای بقیه ادامه می‌یابد.
- `group_end` فقط برای لغو/پایان گروهی از طرف هماهنگ‌کننده در مرحلهٔ زنگ یا خطای هماهنگ‌کننده در شروع استفاده می‌شود.

## ناسازگاری با نسخهٔ ۱.۲.۰
- کلاینت‌های قدیمی پیام‌های `t:"invite"` می‌فرستند و نسخهٔ ۲ را نمی‌فهمند؛ در نتیجه با نسخهٔ جدید تماس برقرار نمی‌شود. این تغییر عمدی است چون تماس نسخهٔ قدیم روی صوت MQTT متکی بود که طبق نیازمندی باید حذف شود.
- تاپیک صوتی `khc/1/a/...` دیگر نه subscribe می‌شود و نه publish؛ پیام‌های آن نادیده گرفته می‌شوند.

## محدودیت امنیتی شناخته‌شده
- بروکر عمومی HiveMQ احراز هویت ندارد؛ `messageId/callId/expiry/dedup` جلوی خطای تصادفی و replay ساده را می‌گیرد اما جلوی جعل پیام توسط شخص ثالث با دسترسی به تاپیک‌ها را نمی‌گیرد. طراحی امضای ECDSA با کلید داخل Android Keystore به‌عنوان گام بعدی امنیتی پیشنهاد شده و هنوز پیاده نشده است.
