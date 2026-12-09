# گزارش فنی حسابرسی و نقشهٔ راه بازسازی Samen Pro

تاریخ: ۹ دسامبر ۲۰۲۶
شاخهٔ مبدأ: `feature/samen-9.1-downlink` (commit `3ef77ae`)
پشتیبان: `backup/original-3ef77ae` و `backup/pre-rebuild-20261209`

---

## ۱. خلاصهٔ اجرایی

Samen Pro یک اپلیکیشن تک‑APK است که روی دو گوشی (J2 به‌عنوان میزبان SIM و S26 Ultra به‌عنوان کلاینت) اجرا می‌شود و پل ارتباطی تماس، پیامک، مخاطبین و صدا را فراهم می‌کند. کد موجود کار می‌کند اما معماری آن تک‌فایلی، شکننده و وابسته به حالت سراسری است. تغییرات اخیر (۹.۳) کیفیت صدا، VPN و keep‑alive را بهبود داده‌اند اما پایداری اتصال و صدای دوطرفه هنوز روی دستگاه واقعی تأیید نشده است.

## ۲. معماری موجود

- **UI**: تک Activity (`MainActivity.kt`، ~۱۳۰۰ خط) که کل صفحات (داشبورد، تماس، پیامک، مخاطبین، بیشتر) را به صورت View/LinearLayout دستی می‌سازد. هیچ Fragment/ViewModel/Repository ندارد.
- **سرویس‌ها**: `HostBridgeService` (میزبان) و `ClientBridgeService` (کلاینت) به‌عنوان Foreground Service. ارتباط از طریق TCP Socket روی پورت ۵۰۰۰۵ با رمزنگاری AES.
- **کشف دستگاه**: `DiscoveryManager` (multicast/broadcast) + اتصال دستی IP/Bluetooth.
- **صدا**: `CallAudioRouter` + `EchoCanceller` (NLMS) + `RootAudioHelper` (root روی J2 برای ضبط downlink). UDP برای انتقال PCM.
- **پیامک**: `SmsReceiver` (broadcast) + `BulkSmsManager` + `SmsUiManager`.
- **تماس**: `CallReceiver` (PHONE_STATE) + `CallWaitingManager` + `CallLogProManager`.
- **مجوز/لایسنس**: `LicenseManager` (غیرفعال شده در تغییرات اخیر).
- **Role**: `RoleOnboardingManager` (یک‌بار انتخاب Host/Client).

## ۳. ویژگی‌های موجود و وضعیت

| ویژگی | وضعیت |
|---|---|
| UI ۹.۰ (داشبورد، تماس، پیامک، مخاطبین، تنظیمات) | پیاده‌سازی شده، Build OK، تست دستگاه نشده |
| Wi‑Fi / هات‌اسپات / بلوتوث / IP دستی | پیاده‌سازی شده، تست نشده |
| همگام‌سازی پیامک/سابقهٔ تماس/مخاطبین | پیاده‌سازی شده، تست نشده |
| ارسال/دریافت پیامک، USSD، OTP | پیاده‌سازی شده |
| تماس ورودی/خروجی | پیاده‌سازی شده |
| صدای دوطرفه واقعی (Downlink/Uplink) | موتور پیاده‌سازی شده، تست دستگاه نشده |
| تماس پشت خطی (Call Waiting) | فقط رابط، نیازمند بررسی مودم/اپراتور |
| ابزار تشخیص صدا (فقط‑خواندن) | پیاده‌سازی شده |
| Pairing/رمزنگاری مبتنی بر دستگاه | ❌ کلید مشترک فعلی |
| لایسنس/فعال‌سازی | حذف شده (تغییرات اخیر) |

## ۴. علل ناپایداری اتصال (ریشه‌یابی)

1. **سرویس‌های Foreground بدون `onTaskRemoved` قابل اعتماد**: `stopWithTask=false` اضافه شده اما بازیابی کامل (Alarm + `was_host_running`) تازه اضافه شده و تست نشده.
2. **عدم state machine اتصال**: فقط boolean `isConnected`. بدون heartbeat/timeout/reconnect backoff. قطعی کوتاه → قطع کامل.
3. **Discovery تک‌بار**: `startAutoDiscovery` فقط در onCreate. بعد از قطعی، discovery دوباره شروع نمی‌شود.
4. **عدم تشخیص تغییر شبکه**: `ConnectivityManager` callback روی API 22 محدود است؛ نیاز به polling/legacy.
5. **پورت ثابت ۵۰۰۰۵**: در صورت اشغال، اتصال شکست می‌خورد.
6. **VPN**: bind socket به شبکه محلی اضافه شده اما fallback بلوتوث و مانیتور VPN تست نشده.

## ۵. ضعف‌های معماری صدا

1. **RootAudioHelper**: فرض می‌کند `app_process` با uid=0 به `CAPTURE_AUDIO_OUTPUT` دسترسی دارد. روی J2 با SuperSU ممکن است کار کند اما تضمینی نیست. نیاز به تست.
2. **بدون اندازه‌گیری latency واقعی**: jitter buffer تطبیقی اضافه شده اما مقدار واقعی تست نشده.
3. **AEC نرم‌افزاری (NLMS)**: روی J2 (Exynos 3475، CPU ضعیف) ممکن است CPU را اشباع کند. نیاز به پروفایل‌بندی.
4. **بدون WebRTC APM**: فقط NLMS ساده. WebRTC AEC3/NS/AGC کیفیت بهتری دارد اما وابستگی native سنگین.
5. **دو مسیر صدا (داخلی vs بلوتوث)**: تشخیص اتصال هدست بلوتوث و تغییر مسیر پویا تست نشده.
6. **Uplink (J2 mic → S26)**: ضبط میکروفون J2 و ارسال. اگر J2 در تماس cellular باشد، میکروفون توسط مودم اشغال است → نیاز به `VOICE_COMMUNICATION` یا root.

## ۶. محدودیت‌های Android 5.1.1 (API 22) برای J2

- `ConnectivityManager.NetworkCallback` (API 21+) وجود دارد اما ناپایدار روی Samsung.
- `Foreground Service` با `foregroundServiceType` (API 29+) — باید بدون type یا با `dataSync` (سازگار).
- `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN` (API 31+) — روی API 22 باید permissions قدیمی استفاده شود.
- `ANSWER_PHONE_CALLS` (API 26+) — روی API 22 نمی‌توان تماس را برنامه‌ای پاسخ داد؛ نیاز به `TelephonyManager` legacy یا root.
- Background execution restrictions (Doze) روی API 22 محدودتر اما Samsung باتری aggressive دارد.
- `NotificationListenerService` روی API 22 کار می‌کند.
- Root از طریق SuperSU: `su` command. دسترسی به `/dev/snd` و audio HAL فقط با uid=0.

## ۷. محدودیت‌های تماس پشت خطی (Call Waiting)

- Android `TelecomManager` و `InCallService` (API 23+) برای مدیریت hold/swap/merge لازم است.
- روی API 22 (J2) `InCallService` وجود ندارد. Hold/Swap باید از طریق reflection روی `ITelephony` (پنهان) یا USSD (`*43#`) انجام شود — غیرقابل اعتماد.
- S26 Ultra (API 34+) می‌تواند `InCallService` داشته باشد اما J2 است که SIM را دارد.
- **نتیجه**: Hold/Swap واقعی روی J2 با API 22 بدون root/ reflection غیرممکن است. بهترین جایگزین: تشخیص تماس دوم از طریق `PHONE_STATE` broadcast و نمایش UI، با امکان پاسخ/رد از طریق root-assisted یا USSD. باید به کاربر توضیح داده شود.

## ۸. VPN و مسیریابی محلی

- Android VPN (VpnService) تمام ترافیک را capture می‌کند. برای حفظ ارتباط محلی باید از `VpnService.Builder.addRoute()` برای subnet محلی استفاده نکرد (exclude) یا از `protect()` socket.
- `ConnectivityManager.bindProcessToNetwork()` / `socket.bind()` به شبکهٔ محلی.
- روی API 22 `bindProcessToNetwork` (API 23+) وجود ندارد؛ باید از `socket.bind()` به `NetworkInterface` یا `ConnectivityManager.setProcessDefaultNetwork` (API 21 deprecated) استفاده شود.
- بلوتوث (RFCOMM) از VPN تأثیر نمی‌پذیرد — fallback طبیعی.

## ۹. ریسک‌های فنی کلیدی

1. **صدای cellular روی J2**: Android 5.1 به اپلیکیشن‌های third‑party دسترسی به audio stream تماس را نمی‌دهد. Root + `app_process` تنها راه ممکن است و تضمینی نیست. **بدون تست روی J2 نمی‌توان ادعا کرد کار می‌کند.**
2. **AEC روی CPU ضعیف J2**: NLMS با frame 20ms روی Cortex‑A7 ممکن است latency اضافه کند. نیاز به benchmark.
3. **بلوتوث HFP روی API 22**: `BluetoothHeadset` API (API 11+) کار می‌کند اما audio routing روی Samsung J2 ممکن است نیاز به `startVoiceRecognition`/`stopVoiceRecognition` داشته باشد.
4. **Reconnection loop**: بدون backoff و state machine، باتری J2 را تخلیه می‌کند.
5. **Root ناپایدار**: SuperSU ممکن است بعد از reboot permission را revoke کند.

## ۱۰. نقشهٔ راه پیاده‌سازی (فازها)

### فاز ۱ — حسابرسی (✅ انجام شد)
- بررسی کامل مخزن، شناسایی معماری، ویژگی‌ها، مشکلات.
- ایجاد شاخهٔ پشتیبان.

### فاز ۲ — معماری و طراحی (۱‑۲ هفته)
- تعریف پروتکل ارتباطی (JSON messages + versioning).
- تعریف state machine اتصال (DISCONNECTED, DISCOVERING, CONNECTING, CONNECTED, RECONNECTING).
- تعریف معماری صدا (دو مسیر: داخلی و بلوتوث).
- طراحی UI system (theme، رنگ، typography، spacing).
- لایهٔ سازگاری API 22.

### فاز ۳ — بازطراحی UI (۲‑۳ هفته)
- Dashboard جدید (وضعیت اتصال، باتری، سیگنال، حمل و نقل).
- Dialer با keypad glass، T9، +۹۸.
- Contacts (لیست، جستجو، جزئیات).
- Call screen (تماس ورودی/فعال/پشت خطی).
- Messages (bubble UI، گروهی).
- Settings (ساده + پیشرفته).

### فاز ۴ — موتور اتصال (۲‑۳ هفته)
- Heartbeat + timeout.
- Reconnect state machine + exponential backoff.
- Network change detection (API 22 compatible).
- VPN bind + fallback بلوتوث.
- Discovery مداوم.
- Duplicate connection prevention.

### فاز ۵ — موتور صدا (۳‑۴ هفته)
- Benchmark latency روی J2 و S26.
- Root-assisted downlink capture (تست واقعی).
- Uplink (mic J2 → S26).
- AEC/NS/AGC (NLMS یا WebRTC APM).
- جیتر buffer تطبیقی.
- تشخیص و تغییر مسیر بلوتوث هدست.

### فاز ۶ — ویژگی‌های پیشرفته (۲ هفته)
- تماس پشت خطی (تشخیص + UI + root/USSD).
- پیامک گروهی (پیاده‌سازی شده، تست).
- VPN compatibility (تست).
- Root recovery (تست).

### فاز ۷ — Build/Test/Release (۱‑۲ هفته)
- تست روی J2 و S26.
- Build debug + release.
- Source ZIP.
- GitHub Release.

## ۱۱. تغییرات انجام‌شده در این شاخه (پیش از حسابرسی)

- حذف سیستم لایسنس/فعال‌سازی (LicenseManager همیشه فعال).
- CrashLogger + ثبت کامل stack trace.
- CallReceiver در try/catch.
- محافظت viewهای تماس (isInitialized).
- پنل تماس در انتظار در MainActivity.
- keep‑alive میزبان (stopWithTask=false, onTaskRemoved + Alarm).
- مانیتور VPN + bind socket به شبکه محلی.
- تشخیص هات‌اسپات (IP host == gateway).
- پیامک گروهی جدید (SmsUiManager).
- حذف بخش «دستگاه‌ها» از داشبورد.
- برچسب نسخه ۹.۳.۳.

## ۱۲. تصمیم‌گیری مورد نیاز از کاربر

1. **صدای cellular**: آیا J2 root دسترسی واقعی به audio stream تماس دارد؟ نیاز به تست Phase 3. بدون تست، ادعای صدای دوطرفه نامعتبر است.
2. **Hold/Swap**: روی API 22 بدون root غیرممکن. آیا root-assisted USSD (`*43#`) یا reflection روی `ITelephony` قابل قبول است؟
3. **WebRTC APM**: اضافه کردن وابستگی native (libwebrtc) حجم APK را افزایش می‌دهد. آیا NLMS کافی است؟
4. **minSdk**: حفظ API 22 (J2) به معنی عدم استفاده از APIهای مدرن. تأیید شود.
5. **اولویت**: آیا ابتدا پایداری اتصال (فاز ۴) یا صدا (فاز ۵)؟

## ۱۳. محدودیت‌های گزارش‌دهی

- هیچ تست روی دستگاه فیزیکی انجام نشده است.
- ادعاهای «پیاده‌سازی شده» فقط به کد موجود اشاره دارند، نه به رفتار تأییدشده.
- صدای دوطرفه، call waiting، VPN و reconnection نیاز به تست فیزیکی دارند.

---

**گام بعدی**: پس از تأیید کاربر، شروع فاز ۲ (معماری و طراحی) با تعریف پروتکل و state machine.
