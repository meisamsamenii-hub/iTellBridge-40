# Samen Pro 10.6 — دو اپلیکیشن مستقل (Bridge Lite + Main)

دو APK جدا از یک کد و یک پروتکل ساخته می‌شود. نقش هر نسخه ثابت است:

| نسخه | دستگاه | بستهٔ برنامه | کار |
|---|---|---|---|
| **Samen Pro Bridge Lite** | Samsung Galaxy J2 SM-J200F — Android 5.1 / API 22 — Exynos 3475 — Root | `com.bridge.itell.lite` | سیم‌کارت، تماس، پیامک، مخاطبین و صدا روی این گوشی است |
| **Samen Pro Main** | Samsung Galaxy S26 Ultra SM-S948B | `com.bridge.itell` | شماره‌گیر، تماس‌ها، پیامک، مخاطبین و پخش صدای تماس سیم‌کارت J2 |

جزئیات کامل: [docs/TWO-APPS.md](docs/TWO-APPS.md)

---

## وضعیت فعلی (شفاف)

| بخش | پیاده‌سازی | Build | تست روی دستگاه واقعی |
|---|---|---|---|
| UI نسخه ۹.۰ (داشبورد، تماس، پیامک، مخاطبین، تنظیمات، راه‌اندازی) | ✅ | ✅ | ❌ |
| اتصال Wi‑Fi / هات‌اسپات / بلوتوث / IP دستی | ✅ | ✅ | ❌ |
| همگام‌سازی پیامک، سابقه تماس، مخاطبین | ✅ | ✅ | ❌ |
| ارسال/دریافت پیامک، USSD، OTP | ✅ | ✅ | ❌ |
| تماس ورودی/خروجی و اتصال به تماس J2 | ✅ | ✅ | ❌ |
| **صدای دوطرفه واقعی (Downlink/Uplink)** | ✅ موتور Downlink با Root (Phase 4) | ✅ | ❌ — در انتظار اجرای تست روی J2/S26 |
| تماس پشت خطی (Call Waiting) واقعی | ⚠️ فقط رابط | ✅ | ❌ — نیازمند بررسی مودم/اپراتور |
| ابزار تشخیص صدا (فقط-خواندن) | ✅ | ✅ | ❌ |
| Pairing/رمزنگاری مبتنی بر دستگاه | ❌ (کلید مشترک فعلی) | — | — |

> هیچ موردی در ستون «تست روی دستگاه» تأیید نشده است. موفقیت صوتی فقط بعد از اجرای Phase 3 روی J2 اعلام می‌شود.

---

## ساخت و انتشار نسخه

- ساخت نسخه‌دار (بدون انتشار): `bash scripts/build-apk.sh` با متغیرهای محیطی `VARIANT`, `VERSION_NAME`, `VERSION_CODE` و متغیرهای امضا → خروجی در `dist/`
- انتشار فقط دستی: workflow «Publish GitHub Release» با `confirm=PUBLISH`
- راهنمای کامل، Secrets و سه دستور کنترلی: [docs/RELEASE-PROCESS.md](docs/RELEASE-PROCESS.md)

## ساخت APK

پروژه Gradle در مخزن نیست؛ ساخت در CI انجام می‌شود (`.github/workflows/build-apk.yml`). برای ساخت محلی همان ساختار CI بازسازی می‌شود:

```bash
bash build-check.sh          # خروجی: /tmp/ab/build.log و APK در /tmp/ab/project/build/outputs/apk/debug/
```

پیش‌نیاز محلی: JDK 17، Android SDK platform 34 + build-tools 34.0.0، Gradle 8.7.

نصب:

```bash
adb install -r SamenPro-9.1.0-release.apk
```

```bash
bash scripts/build-all.sh   # هر دو نسخه؛ متغیرها مثل scripts/build-apk.sh
```

`minSdk=21`، `targetSdk=34`. نام بسته: Main = `com.bridge.itell`، Bridge Lite = `com.bridge.itell.lite`.

---

## راه‌اندازی

1. **J2 (گوشی اول):** نصب **Bridge Lite** → دادن مجوزها (تماس، پیامک، مخاطبین، میکروفون) → Root را به SuperSU اجازه دهید → هات‌اسپات یا Wi‑Fi مشترک.
2. **S26 (گوشی دوم):** نصب **Main** → اتصال از «مدیریت اتصال» (اسکن/IP دستی) یا Bluetooth.
3. **همگام‌سازی اولیه:** «بیشتر → همگام‌سازی کامل».
4. **بررسی سلامت:** «بیشتر → وضعیت مجوزها و سرویس‌ها» (مجوزها، سرویس‌ها، باتری، آخرین خطا، لایسنس).

---

## عیب‌یابی

| نشانه | بررسی |
|---|---|
| اتصال برقرار نمی‌شود | هر دو روی یک شبکه باشند؛ IP گوشی اول را در «مدیریت اتصال» ببینید؛ پورت پیش‌فرض `50005`. |
| سرویس بعد از ری‌استارت بالا نمی‌آید | «وضعیت مجوزها و سرویس‌ها» → Host/ClientBridgeService؛ معافیت باتری را فعال کنید. |
| پیامک نمی‌آید | مجوز SMS روی J2 + نقش پیش‌فرض SMS؛ «گزارش زنده» در تب بیشتر. |
| تماس روی S26 زنگ نمی‌خورد | مجوز `READ_PHONE_STATE`/`ANSWER_PHONE_CALLS` و اتصال فعال؛ لاگ `CallReceiver`. |
| صدای مخاطب شنیده نمی‌شود | «بیشتر → ابزار تشخیص صدا» را روی J2 در حین تماس اجرا کنید (پایین). |
| کرش | متن «آخرین خطای ثبت‌شده» در صفحه وضعیت سیستم را ارسال کنید. |

---

## Phase 3 — آزمون صدای واقعی (روی J2)

ابزار درون‌برنامه‌ای: **بیشتر → ابزار تشخیص صدا → شروع تست**. فقط-خواندن است و هیچ Mixer/تنظیمی را تغییر نمی‌دهد. خروجی را کپی و ارسال کنید.

دستورهای ADB معادل (همه فقط-خواندن):

```bash
adb shell su -c 'tinymix' > tinymix_dump.txt
adb shell su -c 'cat /proc/asound/cards; echo ---; cat /proc/asound/pcm; echo ---; ls -l /dev/snd'
adb shell 'ls /system/lib/hw | grep -i audio'
adb shell su -c 'strings /system/lib/hw/audio.primary.*.so | grep -iE "incall|voice|downlink|uplink|slim|mixer" | sort -u'
adb logcat -c   # سپس تماس واقعی برقرار کنید
adb shell dumpsys media.audio_flinger | sed -n '/Input threads/,/Output threads/p' > input_threads.txt
adb logcat -d -v time | grep -iE "AudioRecord|AudioFlinger|CAPTURE_AUDIO_OUTPUT|AudioTrack" > call_log.txt
```

معیار Go/No-Go و تحلیل کامل در گزارش Phase 1 آمده است. **تا وقتی Downlink و Uplink هر دو روی دستگاه اثبات نشوند، موتور صوتی «تکمیل‌شده» اعلام نمی‌شود.**

جزئیات بیشتر: [docs/TEST-PLAN-AUDIO.md](docs/TEST-PLAN-AUDIO.md)

---

## Phase 4 — موتور واقعی Downlink (نسخه ۹.۱)

### علت مشکل قبلی
`AudioRecord` با منبع `VOICE_DOWNLINK` روی اندروید ۵.۱ نیازمند مجوز سیستمی `CAPTURE_AUDIO_OUTPUT` است. برنامه معمولی آن را ندارد؛ نتیجه یکی از این دو بود: ساخت ناموفق، یا ضبط کامل سکوت. کد قبلی در هر دو حالت بی‌صدا به `VOICE_COMMUNICATION` (میکروفون J2) برمی‌گشت، بنابراین S26 صدای مخاطب را نمی‌شنید.

### روش جدید (RootAudioHelper)
1. کلاس `RootAudioHelper` داخل همان APK قرار دارد.
2. با Root، همان APK از طریق `app_process` با `uid=0` اجرا می‌شود؛ سیاست صوتی اندروید برای `uid=0` مجوز ضبط خروجی را می‌پذیرد.
3. HAL واقعی Exynos 3475 جریان تماس را می‌دهد و PCM خام ۱۶ کیلوهرتز/۱۶ بیت از `stdout` خوانده می‌شود (بدون فایل موقت، بدون تغییر Mixer).
4. اگر `VOICE_DOWNLINK` ساکت باشد، به‌ترتیب `VOICE_CALL` و `VOICE_UPLINK` آزموده می‌شوند.
5. اگر هیچ‌کدام سیگنال ندهند، برنامه صریحاً «MIC (جایگزین)» را نشان می‌دهد و هرگز آن را Downlink اعلام نمی‌کند.

### سمت گوشی دوم (S26)
دریافت UDP و پخش صدا از هم جدا شدند (دو Thread)، بافر جیتر با ترتیب صحیح بسته‌ها، و برای بسته‌های گم‌شده تکرار کوتاه فریم قبلی با کاهش تدریجی (PLC) انجام می‌شود تا صدا تکه‌تکه نشود.

### آزمون روی دستگاه
1. روی J2: «بیشتر → ابزار تشخیص صدا → تست Downlink» و در حین تماس واقعی اجرا کنید. خط «نتیجه» باید بگوید «ضبط از مسیر واقعی تماس (Downlink) انجام شد».
2. سپس تماس را از S26 برقرار کنید؛ باید صدای مخاطب از S26 شنیده شود و بلندگوی J2 ساکت بماند.
3. اگر نتیجه «مسیر واقعی تماس به دست نیامد» بود، خروجی کامل ابزار را کپی و ارسال کنید (نام کنترل‌های tinymix و دستگاه‌های PCM لازم است).
