# انتشار در Google Play — راهنمای مرحله‌به‌مرحله

این راهنما می‌گوید چطور Samen Pro Main را در Play Console بگذارید تا نصب از
Play انجام شود و هشدار «App blocked» تمام شود.

> فقط نسخهٔ **Main** برای Play است. نسخهٔ **Bridge Lite** روی گوشی روت‌شده و
> با سرویس دسترس‌پذیری کار می‌کند و برای Play مناسب نیست؛ آن را با کابل نصب
> کنید.

## ۱. پیش‌نیازها

- حساب Google Play Console (یک‌بار ۲۵ دلار).
- فایل `SamenPro-Main-<نسخه>.aab` که با `BUNDLE=yes` ساخته شده است.
- تصویر آیکون ۵۱۲×۵۱۲ (PNG) و تصویر Feature graphic با اندازهٔ ۱۰۲۴×۵۰۰.
- یک توضیح کوتاه فارسی و انگلیسی از برنامه.
- سیاست حریم خصوصی (لینک عمومی). Play برای برنامه‌ای که مخاطبین و میکروفون
  می‌خواهد، آن را الزامی می‌داند.

## ۲. ساخت فایل AAB

```bash
VARIANT=release BUNDLE=yes EDITION=main \
  VERSION_NAME=10.6.2 VERSION_CODE=47 \
  SAMEN_KEYSTORE=path/to/samen_signing_v2.jks \
  SAMEN_STORE_PASSWORD=... SAMEN_KEY_ALIAS=samenpro SAMEN_KEY_PASSWORD=... \
  bash scripts/build-apk.sh
```

خروجی در `dist/` با پسوند `.aab` است. اسکریپت خودش امضا را با `jarsigner`
بررسی می‌کند. اگر `SIGNED=no` بود، فایل را آپلود نکنید.

## ۳. ساخت برنامه در Console

1. Play Console → **Create app**.
2. نام: `Samen Pro`.
3. زبان پیش‌فرض: فارسی.
4. نوع: App، رایگان.
5. اعلام کنید برنامه تبلیغ ندارد و برای کودکان نیست.

## ۴. تنظیمات اجباری قبل از آپلود

| بخش | مقدار پیشنهادی |
|---|---|
| App access | «All functionality is available without special access» لازم نیست؛ **بله** بزنید و توضیح دهید برای تماس به سرویس پیش‌زمینه نیاز است |
| Ads | No ads |
| Content rating | پرسش‌نامه را پر کنید (رده‌بندی معمولاً ۳+) |
| Target audience | ۱۸+ یا ۱۳+، بدون کودکان |
| Data safety | شماره تماس و مخاطبین «در دستگاه جمع‌آوری و ذخیره می‌شود، ارسال به سرور نمی‌شود» |
| Government apps | No |
| Financial features | No |
| Health | No |

**مهم:** در Data safety بنویسید داده‌ها فقط بین دو گوشی خود کاربر و روی
شبکهٔ محلی جابه‌جا می‌شوند.

## ۵. آپلود در Internal testing

1. **Testing → Internal testing → Create new release**.
2. فایل `.aab` را آپلود کنید.
3. Play یک «App signing key» می‌سازد. کلید آپلود همان کلید فعلی شما است؛ نیازی
   به تغییر نیست.
4. نام نسخه: `10.6.2`، یادداشت انتشار را بنویسید.
5. **Review release → Start rollout**.

## ۶. نصب روی S26

1. در Internal testing، تب **Testers** → ایمیل حساب گوگل گوشی را اضافه کنید.
2. لینک **Join** را روی همان گوشی باز کنید و بپذیرید.
3. از لینک **Download it on Google Play** برنامه را نصب کنید.

از این مسیر، Play Protect پیام «App blocked» نمی‌دهد، چون فایل از خود Play
می‌آید.

## ۷. اگر Play رد کرد

| پیام | علت | راه‌حل |
|---|---|---|
| `Target API level requirement` | targetSdk کمتر از مقدار لازم | اسکریپت با `TARGET_SDK=36` می‌سازد؛ دوباره بیلد کنید |
| `Sensitive permissions` | مجوز SMS یا Call Log | نسخهٔ Main این مجوزها را ندارد؛ manifest را بررسی کنید |
| `Accessibility API` | سرویس دسترس‌پذیری | نسخهٔ Main این سرویس را ندارد |
| `Foreground service` | توضیح نوع سرویس | در Console فرم «Foreground service permissions» را پر کنید: dataSync برای اتصال و microphone برای مکالمه |

## ۸. محدودیت واقعی

- اولین بررسی Play چند ساعت تا چند روز طول می‌کشد. تا تأیید نشدن، لینک
  Internal testing هم ممکن است در دسترس نباشد.
- این راهنما تضمین نمی‌کند Play قبول کند. تصمیم نهایی با بازبینی گوگل است.
