# فاز ۲ — معماری و طراحی جدید Samen Pro

تاریخ: ۹ دسامبر ۲۰۲۶
شاخه: `feature/samen-9.1-downlink` (commit `3ef77ae`)
پیش‌نیاز: `docs/AUDIT-REBUILD.md`

---

## ۱. خلاصهٔ تصمیم‌های تأییدشده

1. **Root Audio**: تست واقعی روی J2 الزامی؛ بدون تست، هیچ ادعایی معتبر نیست.
2. **Call Waiting**: UI حرفه‌ای (iPhone-like) + تشخیص تماس دوم؛ Hold/Swap واقعی فقط پس از اثبات روی API 22. بدون USSD fallback.
3. **Audio Engine**: WebRTC APM روی S26 (AEC/NS/AGC) + NLMS سبک روی J2. دو مسیر جدا: داخلی و بلوتوث هدست.
4. **اولویت**: فاز ۴ (Connection Engine) اول، سپس فاز ۵ (Audio).
5. **مجوزها**: لایسنس غیرفعال باقی می‌ماند. Backup حفظ می‌شود. کدنویسی device-specific.

---

## ۲. سیستم طراحی UI (Design System)

### ۲.۱ پالت رنگ

| توکن | Dark Mode | Light Mode | کاربرد |
|---|---|---|---|
| `colorBackground` | `#0A0F1E` | `#F2F2F7` | پس‌زمینهٔ اصلی |
| `colorSurface` | `#1C2333` | `#FFFFFF` | کارت‌ها |
| `colorSurfaceElevated` | `#252D40` | `#F8F8FC` | سطوح مرتفع |
| `colorPrimary` | `#38BDF8` | `#0284C7` | اکسنت اصلی |
| `colorSuccess` | `#10B981` | `#059669` | موفقیت/متصل |
| `colorDanger` | `#EF4444` | `#DC2626` | رد/قطع |
| `colorWarning` | `#F59E0B` | `#D97706` | هشدار |
| `colorTextPrimary` | `#F8FAFC` | `#111827` | متن اصلی |
| `colorTextSecondary` | `#94A3B8` | `#6B7280` | متن ثانویه |

### ۲.۲ تایپوگرافی

- فونت اصلی: `Vazirmatn` (فارسی) + `Inter` (انگلیسی/اعداد) — هر دو OFL، قابل embed.
- مقیاس: 11/13/15/18/22/28 sp.
- وزن: Regular (400), Medium (500), Bold (700).

### ۲.۳ فاصله و شبکه

- واحد پایه: 4 dp. فواصل: 4/8/12/16/24/32.
- گوشه‌ها: 8/12/16/24 dp (کارت 16، دکمه 12، بابل 18).
- elevation: 2/4/8 dp (Material 1 compat).

### ۲.۴ کامپوننت‌های کلیدی

- **GlassKeypad**: دکمه‌های گرد با backdrop-blur (روی API 22 بدون blur، gradient ساده).
- **CallBubble**: بابل‌های پیامک با tail، timestamp، وضعیت delivery.
- **StatusPill**: کپسول وضعیت (متصل/قطع/در حال اتصال) با رنگ.
- **ContactRow**: avatar + نام + شماره + action buttons.
- **CallOverlay**: صفحهٔ تمام‌صفحهٔ تماس با عکس تماس‌گیرنده، نام، شماره، timer، کنترل‌ها.

### ۲.۵ تم Dark/Light

- تشخیص از `Configuration.uiMode` + override دستی در Settings.
- ذخیره در SharedPreferences (`theme_mode`: auto/light/dark).

### ۲.۶ iPhone-like Call/SMS

- **SMS**: بابل‌های چپ (دریافتی، خاکستری) / راست (ارسالی، آبی). timestamp زیر هر بابل. search bar بالا. conversation list با avatar + آخرین پیام + زمان.
- **Call**: صفحهٔ تمام‌صفحه با عکس بزرگ، نام، شماره، مدت، کنترل‌های پایین (mute, speaker, keypad, hold, end). تماس پشت خطی: overlay دوم با caller info + answer/decline/hold.

### ۲.۷ دسترسی‌پذیری

- حداقل touch target 48dp.
- contentDescription برای همهٔ آیکون‌ها.
- contrast ratio ≥ 4.5:1.

---

## ۳. معماری اپلیکیشن (Application Architecture)

### ۳.۱ لایه‌ها

```
┌─────────────────────────────────────┐
│  UI Layer (Activities, Views)       │  MainActivity, fragments
├─────────────────────────────────────┤
│  ViewModel / State (manual)         │  observable state, no LiveData dep
├─────────────────────────────────────┤
│  Domain (UseCases)                  │  ConnectUseCase, SendSmsUseCase, ...
├─────────────────────────────────────┤
│  Data / Repository                  │  ConnectionRepo, SmsRepo, ContactRepo
├─────────────────────────────────────┤
│  Service / Transport                │  HostBridgeService, ClientBridgeService
├─────────────────────────────────────┤
│  Platform (Android APIs, Root)      │  Telephony, Bluetooth, Network, Audio
└─────────────────────────────────────┘
```

### ۳.۲ ماژول‌ها (packages)

- `com.bridge.itell.ui` — Activities, Views, adapters
- `com.bridge.itell.domain` — UseCases, models
- `com.bridge.itell.data` — Repositories, SharedPreferences, DB
- `com.bridge.itell.service` — Foreground services
- `com.bridge.itell.transport` — WiFi/BT/Hotspot transports, discovery
- `com.bridge.itell.audio` — Audio engine, AEC, codec
- `com.bridge.itell.telephony` — Call, SMS, USSD
- `com.bridge.itell.platform` — Android API wrappers, root, compat
- `com.bridge.itell.compat` — API 22 compatibility layer

### ۳.۳ Dependency Injection

بدون Hilt (سنگین برای API 22). استفاده از Service Locator ساده (`AppContainer` singleton) با lazy init. تست‌پذیری از طریق interfaceها.

### ۳.۴ State Management

- `StateFlow`-like با `MutableLiveData`? نه — برای API 22 از `ObservableField` یا callback-based state استفاده می‌کنیم. ساده‌تر: `StateHolder` با listener interface.
- اتصال: `ConnectionState` sealed class با state machine.

### ۳.5 threading

- IO: `ExecutorService` (fixed pool 4) + `Handler` برای UI.
- بدون coroutines (Kotlin coroutines روی API 22 کار می‌کند اما debugging سخت). در فازهای بعدی بررسی می‌شود.

---

## ۴. پروتکل ارتباطی دستگاه‌ها

### ۴.۱ فرمت پیام

```json
{
  "v": 1,
  "id": "uuid",
  "type": "CMD_PING",
  "ts": 1733740800000,
  "seq": 42,
  "payload": { ... }
}
```

- `v`: نسخهٔ پروتکل (برای backward compat).
- `id`: UUID پیام (dedup).
- `type`: نوع پیام (CMD_*, EVT_*, SYNC_*).
- `ts`: timestamp (ms).
- `seq`: شمارهٔ ترتیب (برای ordering).
- `payload`: دادهٔ اختصاصی.

### ۴.۲ انواع پیام

| دسته | مثال‌ها |
|---|---|
| Connection | HELLO, PING, PONG, GOODBYE |
| Sync | SYNC_SMS, SYNC_CALLLOG, SYNC_CONTACTS, SYNC_STATUS |
| Command | CMD_CALL, CMD_HANGUP, CMD_SEND_SMS, CMD_USSD |
| Event | EVT_INCOMING_CALL, EVT_SMS_RECEIVED, EVT_CALL_ENDED |
| Audio | AUDIO_START, AUDIO_STOP, AUDIO_FRAME (UDP) |

### ۴.۳ Transport Abstraction

```kotlin
interface Transport {
    val type: TransportType // WIFI, HOTSPOT, BLUETOOTH
    fun connect(endpoint: Endpoint): Result<Unit>
    fun disconnect()
    fun send(msg: Message): Result<Unit>
    val isConnected: Boolean
    val onMessage: (Message) -> Unit
    val onStateChange: (TransportState) -> Unit
}
```

پیاده‌سازی‌ها: `WifiTransport`, `HotspotTransport`, `BluetoothTransport`. هر کدام `Transport` را implement می‌کنند. `ConnectionManager` بهترین را انتخاب می‌کند.

### ۴.۴ State Machine اتصال

```
DISCONNECTED
  → (user action / auto) → DISCOVERING
DISCOVERING
  → (host found) → CONNECTING
  → (timeout 10s) → DISCOVERING (retry with backoff)
CONNECTING
  → (handshake OK) → CONNECTED
  → (fail) → DISCOVERING
CONNECTED
  → (heartbeat timeout 15s) → RECONNECTING
  → (user disconnect) → DISCONNECTED
RECONNECTING
  → (try current transport) → CONNECTED
  → (fail, try next transport) → DISCOVERING
  → (all fail, max retries) → DISCONNECTED
```

### ۴.5 Heartbeat

- هر 5 ثانیه PING ارسال.
- اگر 3 PING متوالی بدون PONG → heartbeat timeout → RECONNECTING.
- PONG باید در < 2 ثانیه برگردد (latency monitoring).

### ۴.6 Reconnection Backoff

- اولین retry: 1s
- دوم: 2s
- سوم: 4s
- چهارم: 8s
- پنجم+: 16s (cap)
- بعد از 10 retry ناموفق → DISCONNECTED + notify user.

### ۴.7 Transport Priority

1. Bluetooth (اگر paired و در دسترس) — پایدارترین روی J2
2. WiFi (اگر هر دو روی یک شبکه)
3. Hotspot (اگر J2 hotspot فعال)

### ۴.8 VPN Handling

- روی S26: bind socket به شبکهٔ محلی (WiFi/hotspot) با `socket.bind()` به `NetworkInterface`.
- روی API 22 (J2): `ConnectivityManager.setProcessDefaultNetwork()` (deprecated but works).
- بلوتوث: از VPN تأثیر نمی‌پذیرد → fallback طبیعی.
- تشخیص VPN: `NetworkCapabilities.TRANSPORT_VPN` (API 21+). روی API 22: بررسی `NetworkInfo` type.

### ۴.9 Discovery

- Multicast UDP روی 239.255.42.99:50004 (beacon هر 2s).
- Bluetooth: `BluetoothAdapter.startDiscovery()` + paired devices list.
- Hotspot: اسکن IP range (192.168.43.x) با TCP probe.
- Discovery مداوم در حالت DISCONNECTED/DISCOVERING.

---

## ۵. معماری صدا (Audio Architecture)

### ۵.1 دو مسیر

| مسیر | ورودی | خروجی | AEC | NS | AGC |
|---|---|---|---|---|---|
| A: داخلی | S26 mic | S26 speaker | WebRTC APM | WebRTC APM | WebRTC APM |
| B: بلوتوث هدست | BT headset mic | BT headset speaker | WebRTC APM (S26 side) + NLMS (J2 side) | WebRTC APM | WebRTC APM |

### ۵.2 J2 Side (Root Audio)

- `RootAudioHelper`: `app_process` با uid=0 برای ضبط `VOICE_DOWNLINK`.
- اگر root کار نکند: fallback به `VOICE_COMMUNICATION` (میکروفون) — کیفیت پایین‌تر، به کاربر اطلاع داده می‌شود.
- Uplink: ضبط میکروفون J2 (اگر cellular call فعال باشد، میکروفون توسط مودم اشغال است → نیاز به root یا `VOICE_UPLINK`).
- **تست الزامی**: قبل از هر ادعایی، RootAudioHelper روی J2 تست شود.

### ۵.3 S26 Side (WebRTC APM)

- WebRTC Audio Processing Module (APM) برای AEC3, NS, AGC.
- وابستگی: `libwebrtc` (native) — حجم ~2-3 MB. سازگاری با API 22: WebRTC APM روی S26 (API 34) اجرا می‌شود، روی J2 نه.
- Fallback: اگر WebRTC APM load نشد → NLMS سبک (موجود).

### ۵.4 جریان صدا

```
J2 cellular call audio
  → RootAudioHelper (downlink) → PCM 16kHz/16bit
  → UDP → S26
  → WebRTC APM (AEC/NS/AGC) → AudioTrack → speaker/BT headset

S26 mic/BT headset mic
  → AudioRecord → WebRTC APM (AEC/NS/AGC) → UDP → J2
  → AudioTrack → J2 speaker (یا root injection)
```

### ۵.5 Jitter Buffer

- Adaptive: 3-8 frames (60-160ms).
- PLC: تکرار فریم قبلی با کاهش تدریجی.
- ترتیب بسته‌ها: seq number.

### ۵.6 اندازه‌گیری Latency

- Timestamp در هر فریم audio.
- محاسبه round-trip time (RTT) برای هر مسیر.
- گزارش در UI (دیباگ) و لاگ.
- هدف: < 200ms end-to-end.

### ۵.7 تشخیص هدست بلوتوث

- `BluetoothProfile.HEADSET` (API 11+) + `BluetoothHeadset` listener.
- رویداد `ACTION_ACL_CONNECTED` / `ACTION_ACL_DISCONNECTED`.
- تغییر مسیر خودکار: اگر هدست متصل شد → مسیر B، اگر قطع شد → مسیر A.
- روی API 22: `BluetoothHeadset.startVoiceRecognition()` / `stopVoiceRecognition()`.

---

## ۶. استراتژی سرویس‌های پس‌زمینه

### ۶.1 Foreground Services

- `HostBridgeService` و `ClientBridgeService` با `foregroundServiceType="dataSync|microphone"`.
- روی API 22: `foregroundServiceType` نادیده گرفته می‌شود (بدون crash).
- Notification persistent با وضعیت اتصال.

### ۶.2 Recovery

- `onTaskRemoved`: restart service با AlarmManager.
- `BootReceiver`: شروع service اگر `was_host_running=true`.
- `stopWithTask=false`.
- WakeLock برای جلوگیری از sleep در حین تماس.

### ۶.3 Doze / Battery Optimization

- درخواست `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.
- روی API 22: Doze وجود ندارد اما Samsung battery optimization aggressive.
- `WakeLock` (PARTIAL_WAKE_LOCK) در حین تماس.

### ۶.4 Process Death

- ذخیرهٔ state در SharedPreferences.
- بازیابی خودکار پس از restart.

---

## ۷. لایهٔ سازگاری API 22 (Compatibility Layer)

### ۷.1 Permission Handling

```kotlin
object CompatPermissions {
    fun hasPermission(ctx: Context, perm: String): Boolean
    fun requestPermissions(activity: Activity, perms: Array<String>, code: Int)
    // BLUETOOTH_CONNECT/SCAN → fallback به BLUETOOTH/BLUETOOTH_ADMIN روی API < 31
}
```

### ۷.2 Network

```kotlin
object CompatNetwork {
    fun bindSocketToNetwork(socket: Socket, network: Network?) // API 23+ bind, API 22 setProcessDefaultNetwork
    fun isVpnActive(ctx: Context): Boolean
    fun getActiveNetworkType(ctx: Context): Int
}
```

### ۷.3 Bluetooth

```kotlin
object CompatBluetooth {
    fun hasConnectPermission(ctx: Context): Boolean // API 31+ check, API < 31 always true if BLUETOOTH
    fun startDiscovery(adapter: BluetoothAdapter): Boolean
}
```

### ۷.4 Telephony

```kotlin
object CompatTelephony {
    fun canAnswerCalls(ctx: Context): Boolean // API 26+ check
    fun answerCall(telecom: TelecomManager?) // API 26+ answer, API < 26 reflection/root fallback
}
```

### ۷.5 Reflection Boundaries

- Reflection فقط در `compat` package.
- هر reflection call در try/catch.
- مستندسازی: کدام method، کدام API level، fallback چیست.

---

## ۸. Root Integration (J2)

### ۸.1 دسترسی Root

- بررسی `su` با `Runtime.exec("su -c id")`.
- SuperSU: permission grant prompt.
- ذخیرهٔ وضعیت root در SharedPreferences.

### ۸.2 Root-Assisted Operations

| عملیات | API بدون root | با root |
|---|---|---|
| ضبط downlink | ❌ (CAPTURE_AUDIO_OUTPUT) | ✅ (app_process uid=0) |
| ضبط uplink در تماس | ❌ (میکروفون اشغال) | ✅ (root) |
| پاسخ تماس | ❌ (API < 26) | ✅ (ITelephony reflection/root) |
| Hold/Swap | ❌ (API < 23) | ⚠️ (reflection، ناپایدار) |
| Service recovery | ⚠️ | ✅ (am startservice) |

### ۸.3 Fallback

- اگر root نباشد: همهٔ قابلیت‌های root-dependent غیرفعال، UI به کاربر اطلاع می‌دهد.
- هیچ crash ناشی از عدم root.

---

## ۹. تنظیمات (Settings)

### ۹.1 گروه‌بندی

- **اتصال**: transport priority, auto-reconnect, VPN handling.
- **صدا و هدست**: مسیر صدا (auto/internal/bluetooth), volume, AEC toggle.
- **اعلان‌ها**: تماس، پیامک، باتری.
- **ظاهر**: تم (auto/light/dark), زبان.
- **دربارهٔ برنامه**: نسخه، شناسهٔ دستگاه، گزارش.
- **پیشرفته** (اختیاری): diagnostics, crash log, network debug.

### ۹.2 سادگی

- تنظیمات پیشرفته پنهان (expandable).
- هر تنظیم با توضیح یک‌خطی.
- Default values sensible.

---

## ۱۰. امنیت

- AES-256-GCM برای پیام‌های ارتباطی (کلید مشترک فعلی → در فاز بعدی key exchange).
- بدون کلید hardcoded در release (در حال حاضر کلید در کد است → باید به Keystore منتقل شود).
- HTTPS برای license.json (غیرفعال شده).
- Permission minimal: حذف CAMERA اگر استفاده نمی‌شود.

---

## ۱۱. ساختار فایل‌ها (Target)

```
repo/
├── compat/          # API 22 compatibility
├── ui/              # Activities, views, adapters
├── domain/          # UseCases, models
├── data/            # Repositories, prefs
├── service/         # Foreground services
├── transport/       # WiFi, BT, Hotspot
├── audio/           # Audio engine, AEC
├── telephony/       # Call, SMS, USSD
├── platform/        # Android API wrappers, root
├── docs/
└── ...
```

بدون تغییر نام پکیج (`com.bridge.itell`) برای حفظ update.

---

## ۱۲. خروجی‌های فاز ۲

- ✅ این سند (معماری و طراحی).
- ✅ تصمیم‌های تأییدشده مستند.
- ✅ سیستم طراحی UI.
- ✅ پروتکل ارتباطی.
- ✅ معماری صدا.
- ✅ لایهٔ سازگاری.
- ✅ استراتژی سرویس‌ها.

**گام بعدی**: فاز ۳ — بازطراحی UI (پس از تأیید این سند).

---

## ۱۳. محدودیت‌های شناخته‌شده

- WebRTC APM وابستگی native سنگین (~2-3MB). سازگاری با API 22: WebRTC APM روی S26 (API 34) اجرا می‌شود، روی J2 نه. J2 از NLMS استفاده می‌کند.
- Root audio روی J2 تضمینی نیست — نیاز به تست فاز ۵.
- Call Waiting Hold/Swap روی API 22 بدون root غیرممکن — نیاز به تست.
- Keystore migration برای کلید رمزنگاری: نیاز به migration path برای نصب‌های موجود.
