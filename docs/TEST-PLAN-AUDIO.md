# Phase 3 — پروتکل آزمون صوتی روی J2 (Exynos 3475)

هدف: اثبات جداگانه **Downlink** (صدای مخاطب از J2 به S26) و **Uplink** (صدای S26 به مودم J2).
همه دستورهای این سند فقط-خواندن هستند مگر در «مرحله D» که صریحاً با تأیید شما انجام می‌شود.

## پیش‌نیاز
- J2: Root فعال (SuperSU)، APK نصب‌شده، سیم‌کارت فعال، مجوز `RECORD_AUDIO`.
- یک گوشی سوم برای تماس آزمایشی.
- S26 با APK نصب‌شده و متصل به J2.

## مرحله A — تشخیص درون‌برنامه‌ای (بدون ADB)
1. J2 → «بیشتر → ابزار تشخیص صدا → شروع تست».
2. ثبت خروجی: منابع چه وضعیتی دارند، آیا `tinymix` وجود دارد، `/proc/asound/pcm` چه دستگاه‌هایی دارد، رشته‌های HAL چه نام مسیری دارند، SELinux چیست.
3. همان کار را یک‌بار **در حین تماس واقعی** تکرار کنید (برای منابع VOICE_*).
4. «تست خروجی صدا» را بزنید: اگر تُن از گوشی شنیده شد، مسیر خروجی سالم است.

## مرحله B — شواهد ADB
```bash
adb devices -l
adb shell getprop ro.board.platform ; adb shell getprop ro.hardware
adb shell getenforce
adb shell su -c id
adb shell su -c 'tinymix'                    > tinymix.txt
adb shell su -c 'cat /proc/asound/cards'     > cards.txt
adb shell su -c 'cat /proc/asound/pcm'       > pcm.txt
adb shell su -c 'ls -l /dev/snd'             > snd.txt
adb shell 'ls /system/lib/hw | grep -i audio'
adb shell su -c 'strings /system/lib/hw/audio.primary.*.so | grep -iE "incall|voice|downlink|uplink|slim|mixer" | sort -u' > hal.txt
adb shell dumpsys media.audio_policy > policy_idle.txt
```
در تماس:
```bash
adb logcat -c
# تماس برقرار شود
adb shell dumpsys audio > audio_call.txt
adb shell dumpsys media.audio_flinger > aflinger_call.txt
adb shell dumpsys media.audio_flinger | sed -n '/Input threads/,/Output threads/p' > inputs_call.txt
adb logcat -d -v time | grep -iE "AudioRecord|AudioFlinger|CAPTURE_AUDIO_OUTPUT|AudioTrack|incall|voice" > call_log.txt
adb shell su -c 'dmesg | grep -i avc | tail -30' > avc.txt
```

## مرحله C — آزمون عملکردی (بدون ابزار اضافه)
J2 تماس فعال + S26 متصل + صدای شبکه روشن. چهار سؤال:
1. مخاطب (گوشی سوم) صدای S26 را می‌شنود؟ → Uplink
2. صدای S26 از بلندگوی J2 شنیده می‌شود؟ → تزریق نشده
3. S26 صدای مخاطب را می‌شنود؟ → Downlink
4. S26 صدای خودش را با تأخیر می‌شنود؟ → منبع `VOICE_CALL` است نه Downlink

## مرحله D — تزریق (فقط با تأیید)
1. `adb shell su -c 'tinymix' > tinymix_before.txt`
2. یک کنترل واقعی کشف‌شده در مرحله A را با مقدار ۱ فعال کنید (فقط همان یکی).
3. تماس بگیرید، صدای S26 را در مخاطب بررسی کنید، بلافاصله مقدار قبلی را برگردانید.
4. `tinymix_before.txt` را برای مقایسه نگه دارید.

## معیارها
| آزمون | GO | NO-GO |
|---|---|---|
| Downlink | فقط صدای مخاطب، بدون صدای اتاق J2، کیفیت قابل فهم | سکوت یا فقط میکروفون |
| Uplink | صدای S26 به مخاطب می‌رسد، بلندگوی J2 ساکت، میکروفون J2 قطع | صدا فقط از بلندگو پخش می‌شود |
| کیفیت | تأخیر یک‌طرفه < ۱۵۰ms، بدون echo، ۳۰ دقیقه پایدار | echo/قطع مکرر |

---

# Phase 4 — آزمون موتور Downlink نسخه ۹.۱

این مرحله برخلاف مراحل قبل، «تغییردهنده» است ولی فقط در محدوده خود برنامه: هیچ کنترل
Mixer و هیچ تنظیم سیستمی را تغییر نمی‌دهد و هیچ صدایی به مسیر تماس تزریق نمی‌کند.

## پیش‌نیاز
- J2: Root فعال و اجازه SuperSU برای برنامه، مجوز `RECORD_AUDIO`.
- تماس واقعی برقرار (بدون تماس، جریان Downlink وجود ندارد).

## آزمون ۱ — ضبط Downlink روی J2 (بدون S26)
1. J2 → «بیشتر → ابزار تشخیص صدا → تست Downlink».
2. در حین اجرا با گوشی سوم به J2 زنگ بزنید و پاسخ دهید؛ مخاطب باید صحبت کند.
3. خط‌های «وضعیت» و «نتیجه» را ثبت کنید:
   - «فعال: VOICE_DOWNLINK (Root)» و «ضبط از مسیر واقعی تماس انجام شد» = موفق.
   - «فعال (جایگزین): MIC…» = ضبط تماس در دسترس نیست؛ خروجی کامل را ارسال کنید.

## آزمون ۲ — پخش روی S26
1. هر دو گوشی به یک شبکه Wi‑Fi/هات‌اسپات وصل باشند؛ روی S26 نقش «گوشی دوم».
2. از S26 شماره‌گیری کنید و تماس را برقرار کنید.
3. معیارها:
   - صدای مخاطب از S26 شنیده شود (Downlink).
   - بلندگوی J2 صدای مخاطب را پخش نکند.
   - صدای S26 با تأخیر به خودش برنگردد (نشانه استفاده از `VOICE_CALL` به‌جای Downlink).
   - قطع و وصل یا سکوت طولانی رخ ندهد.

## آزمون ۳ — پایداری
- ۵ دقیقه تماس پیوسته؛ شمارنده «افت» در صفحه تماس S26 باید پایین بماند.
- پایان تماس: هیچ سرویس/پروسه ضبطی باقی نماند (`ps | grep app_process` روی J2 خالی باشد).

## معیار نهایی
| مورد | GO |
|---|---|
| ضبط | منبع گزارش‌شده = VOICE_DOWNLINK (Root) با سیگنال غیرصفر |
| پخش | صدای مخاطب روی S26، بدون صدای اتاق J2 |
| Uplink | صدای S26 به مخاطب برسد (بدون تغییر نسبت به ۹.۰) |
