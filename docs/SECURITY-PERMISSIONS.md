# مجوزها، امضا و یادداشت Play Protect

این سند فهرست نهایی مجوزهای هر دو نسخه را توضیح می‌دهد و می‌گوید چرا هر مجوز
لازم است. مرجع هر نسخه، فایل manifest همان نسخه است:

- **Bridge Lite (گوشی اول):** `AndroidManifest.xml`
- **Main (گوشی دوم):** `AndroidManifest.main.xml`

## ۱. علت هشدار «App blocked to protect your device»

پیام Play Protect («این برنامه می‌تواند به داده‌های حساس دسترسی بگیرد») برای
برنامه‌ای نمایش داده می‌شود که از بیرون نصب می‌شود و هم‌زمان این‌ها را دارد:

1. **مجوزهای محدود گوگل:** `SEND_SMS`, `READ_SMS`, `RECEIVE_SMS`,
   `READ_CALL_LOG`, `WRITE_CALL_LOG`. گوگل این دو گروه را فقط برای برنامهٔ
   پیش‌فرض پیامک یا برنامهٔ تلفن یا با تأیید جداگانه می‌دهد.
2. **سرویس دسترس‌پذیری (Accessibility)** و **Notification Listener** روی
   همان بسته.
3. **نمایش روی برنامه‌های دیگر** (`SYSTEM_ALERT_WINDOW`) و
   **معافیت باتری**.
4. **امضای شخصی و توزیع خارج از فروشگاه** (این تنها نیست، ولی هشدار را
   تشدید می‌کند).

هیچ‌کدام از این‌ها «بدافزار» نیست و Play Protect هم آن را بدافزار نمی‌نامد؛
پیام یک هشدار ریسک است، نه تشخیص ویروس.

## ۲. تغییر نسخهٔ ۱۰.۶.۱ برای گوشی دوم

نسخهٔ Main دیگر به داده‌های حساس گوشی دسترسی ندارد، چون همهٔ آن‌ها از گوشی
اول می‌آید:

حذف‌شده از `AndroidManifest.main.xml`:

| مورد | چرا حذف شد |
|---|---|
| `SEND_SMS`, `READ_SMS`, `RECEIVE_SMS` | پیامک روی J2 ارسال و دریافت می‌شود و با سرویس به S26 می‌آید |
| `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | همین دلیل |
| `READ_CALL_LOG`, `WRITE_CALL_LOG` | سابقهٔ تماس از J2 همگام می‌شود |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | کاربر از صفحهٔ تنظیمات باتری انجام می‌دهد |
| سرویس‌ها و گیرنده‌های پیامک | برنامه دیگر شبیه «برنامهٔ پیامک» نیست |
| `UssdAccessibilityService` | خواندن USSD روی J2 است |

## ۳. مجوزهای Bridge Lite (گوشی اول)

این نسخه روی J2 روت‌شده است و سیم‌کارت داخل آن است، پس مجوزهای حساس لازم
و دارند:

| مجوز | کاربرد واقعی |
|---|---|
| `SEND_SMS`, `READ_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS` | ارسال و دریافت پیامک و همگام‌سازی با گوشی دوم |
| `READ_CALL_LOG`, `WRITE_CALL_LOG` | حذف و همگام‌سازی سابقهٔ تماس |
| `CALL_PHONE`, `ANSWER_PHONE_CALLS`, `READ_PHONE_STATE` | برقراری، پاسخ و پایان تماس سیم‌کارت |
| `READ_CONTACTS` | ارسال مخاطبین به گوشی دوم و نمایش نام در تماس |
| `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` | مسیر صوتی تماس (Uplink/Downlink) |
| `FOREGROUND_SERVICE*`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` | زنده ماندن سرویس اتصال در تماس |
| `SYSTEM_ALERT_WINDOW` | نمایش سریع صفحهٔ تماس روی صفحهٔ قفل |
| `ACCESSIBILITY` (سرویس USSD) | خواندن پاسخ کدهای USSD |
| `BLUETOOTH*`, `CHANGE_WIFI_*` | مسیرهای جایگزین اتصال |

## ۴. مجوزهای Main (گوشی دوم)

| مجوز | کاربرد واقعی |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | اتصال به گوشی اول |
| `CALL_PHONE` | درخواست تماس از گوشی دوم |
| `ANSWER_PHONE_CALLS`, `READ_PHONE_STATE` | نمایش و مدیریت تماس در حال انجام |
| `READ_CONTACTS` | نمایش نام مخاطب در شماره‌گیر و تماس‌ها |
| `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS` | میکروفون و بلندگوی همین گوشی برای مکالمه |
| `FOREGROUND_SERVICE*`, `WAKE_LOCK` | پایدار ماندن اتصال هنگام مکالمه |
| `POST_NOTIFICATIONS`, `USE_FULL_SCREEN_INTENT` | نمایش تماس ورودی |
| `SYSTEM_ALERT_WINDOW` | باز شدن صفحهٔ تماس روی صفحهٔ قفل |
| `CAMERA` | اسکن QR برای فعال‌سازی |
| `BLUETOOTH_CONNECT`, `BLUETOOTH_SCAN` | هندزفری و مسیر جایگزین |
| Notification Listener | خواندن اعلان تماس و کد یک‌بارمصرف از اعلان |
| Call Redirection | هدایت تماس به سرویس برنامه (Android 10+) |

## ۵. امضا

- هر دو APK با یک کلید Release ثابت امضا می‌شوند: اثر انگشت گواهی
  `8f030d2a4a23e5babcda9bf199555b57b090ccdeae3bbf4ce4c1d57a55bbfa36`.
- کلید و رمز آن در مخزن نیست.
- `scripts/build-apk.sh` بعد از ساخت، امضا را با `apksigner verify` بررسی
  می‌کند و اگر نسخهٔ release امضا نداشته باشد، بیلد را متوقف می‌کند.

## ۶. چه چیزی هنوز هشدار می‌دهد

حتی با این تغییرها، برنامه از بیرون از فروشگاه نصب می‌شود و مجوزهایی مثل
`SYSTEM_ALERT_WINDOW` و Notification Listener دارد. Play Protect ممکن است
باز هم پیام «برنامهٔ ناشناس» را نشان دهد و کاربر باید «Install anyway» را
بزند. **هیچ‌کس نمی‌تواند تضمین کند این پیام کامل حذف شود، مگر برنامه از
Google Play نصب شود.**

## ۷. کارهایی که انجام نمی‌دهیم

- پنهان‌کردن رفتار برنامه یا دور زدن Play Protect
- دانلود و اجرای کد ناشناس (Dynamic Code Loading)
- درخواست مجوزی که در کد استفاده نمی‌شود
