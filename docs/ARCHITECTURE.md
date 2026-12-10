# معماری Samen Pro

آخرین به‌روزرسانی: ۱۰ دسامبر ۲۰۲۶ — نسخهٔ 10.5.0

## ۱. نمای کلی

Samen Pro یک برنامهٔ اندروید نیتیو است که یک تماس GSM روی گوشی میزبان (J2) را به گوشی دوم (S26) منتقل می‌کند. گوشی دوم بدون سیم‌کارت، تماس را می‌شنود و از میکروفون و بلندگوی خودش در مکالمه شرکت می‌کند.

```
┌──────────────────┐      TCP 8888 (کنترل)      ┌──────────────────┐
│  گوشی اول (J2)   │ ◄────────────────────────► │  گوشی دوم (S26)  │
│  سیم‌کارت + Root  │      UDP 50005 (صدا)       │  بدون سیم‌کارت    │
└──────────────────┘ ◄────────────────────────► └──────────────────┘
        │                                              │
   تماس GSM واقعی                              میکروفون / بلندگو
```

## ۲. لایه‌های برنامه

| لایه | فایل‌ها | کار |
|---|---|---|
| UI | `MainActivity.kt`, `DashboardProManager.kt`, `SamenIOS27.kt`, `SamenGlassUi.kt`, `IOS27Dialer.kt`, `ThemeManager.kt` | داشبورد، تب‌ها، شماره‌گیر، تماس تمام‌صفحه |
| سرویس‌ها | `HostBridgeService.kt`, `ClientBridgeService.kt`, `BootReceiver.kt` | سرویس پیش‌زمینه، اتصال، فرمان‌ها |
| صوت | `CallAudioRouter.kt`, `RootDownlinkCapture.kt`, `EchoCanceller.kt`, `AudioEffectsHelper.kt`, `MediaPlaybackGuard.kt` | ضبط، ارسال UDP، پخش، تزریق Uplink |
| تماس | `CallReceiver.kt`, `CallWaitingManager.kt`, `CallNotificationHelper.kt`, `SamenCallRedirectionService.kt` | رویداد PHONE_STATE، تماس پشت‌خطی، اعلان |
| پیامک | `SmsReceiver.kt`, `SmsUiManager.kt`, `BulkSmsManager.kt`, `MmsReceiver.kt`, `HeadlessSmsSendService.kt` | دریافت، ارسال، گروهی |
| مخاطبین | `ContactsManager.kt` | خواندن، جستجو، شماره‌های تکراری |
| شبکه | `DiscoveryManager.kt`, `LocalNetworkGuard.kt`, `ConnectionManager.kt`, `BluetoothBridge.kt` | کشف خودکار، bind به شبکهٔ درست، heartbeat، بلوتوث |
| لایسنس | `LicenseManager.kt` | کد آفلاین، بررسی آنلاین لغو |
| ابزار | `CrashLogger.kt`, `AudioDiagnosticsUi.kt`, `SettingsProManager.kt` | لاگ کرش، تشخیص صوت، تنظیمات |

## ۳. پروتکل کنترل (TCP 8888)

- قالب: JSON تک‌خطی با فیلد `type`.
- نمونه‌ها: `HOST_STATUS`, `CALL_ACTIVE`, `CALL_ENDED`, `START_AUDIO`, `STOP_AUDIO`, `DIAL`, `SMS_SEND`.
- ضربان (heartbeat) توسط `ConnectionManager`؛ در صورت شکست، سوکت بسته و اتصال دوباره برقرار می‌شود.
- نقش‌ها: میزبان (J2) سرور TCP است، کلاینت (S26) به آن وصل می‌شود.

## ۴. پروتکل صدا (UDP 50005)

هدر ۱۲ بایتی:

| فیلد | بایت | توضیح |
|---|---|---|
| magic | ۰–۳ | `0x534D4E39` |
| sequence | ۴–۷ | شمارهٔ ترتیب بسته |
| timestamp | ۸–۱۱ | زمان ارسال، میلی‌ثانیه |
| payload | ۱۲ به بعد | PCM 16-bit مونو 16kHz |

- فریم ۶۴۰ بایت (۲۰ms).
- Jitter buffer: صف ۸ فریمی، هدف ۲–۵ فریم بر اساس نوسان.
- بستهٔ تکراری با شمارهٔ ترتیب رد می‌شود.
- آدرس مقصد از بستهٔ ورودی یاد گرفته می‌شود (`learnedRemoteAddress`).

## ۵. مسیر صوت روی گوشی میزبان

1. `RootDownlinkCapture` با `su` و `app_process` صدای Downlink تماس را ضبط می‌کند. اگر Root نباشد، `VOICE_COMMUNICATION` به‌عنوان جایگزین استفاده می‌شود.
2. صدای S26 از UDP دریافت و در `playbackQueue` قرار می‌گیرد.
3. `AudioTrack` با `USAGE_MEDIA` پخش می‌شود؛ فقط در این حالت صدا وارد مسیر ارسال تماس می‌شود.
4. کنترل‌های میکسر (`Incall_Music`, `Voice Tx Mixer`) با `tinymix` روی ۱ تنظیم و هر ۲۵۰۰ میلی‌ثانیه دوباره اعمال می‌شوند.

## ۶. Backend

- Cloudflare Worker در `worker/`، فریم‌ورک Hono.
- دیتابیس PostgreSQL سازگار با Neon؛ اتصال با `DATABASE_URL`.
- احراز هویت: توکن مدیر (JWT) و توکن دستگاه.
- مسیرها: `activation`, `license` (create/renew/suspend/revoke/verify), `webhooks`.
- پنل مدیریت: `admin-panel/index.html` (وب) و پنل آفلاین کدساز جدا.

## ۷. لایسنس

- کد آفلاین: `SHA-256(SALT|SECRET|deviceId)` و پنج کاراکتر اول و بعدی به شکل `XXXXX-XXXXX`.
- شناسهٔ دستگاه: `ITB-` + ۸ کاراکتر از هش `ANDROID_ID|BRAND|MODEL`.
- بررسی آنلاین لغو: هر ۶۰ ثانیه حداکثر یک بار، از طریق Worker.
- قفل: بدون فعال‌سازی، `MainActivity` فقط صفحهٔ قفل را نشان می‌دهد و سرویس‌ها بالا نمی‌آیند.

## ۸. محدودیت‌های شناخته‌شده

- نسخهٔ دوم اندروید ۱۳ به بالا برای مسیر ارتباطی از API جدید استفاده می‌کند؛ J2 (۵.۱) از API قدیمی.
- تزریق Uplink به Root و پشتیبانی HAL دستگاه وابسته است.
- تماس پشت‌خطی به پشتیبانی اپراتور و سیستم وابسته است.
