# تغییرات Samen Pro

## 10.6.1 — ۱۱ دسامبر ۲۰۲۶

- **کاهش سطح دسترسی نسخهٔ Main:** `AndroidManifest.main.xml` جداگانه ساخته شد.
  مجوزهای SMS، MMS، Call Log، معافیت باتری و سرویس دسترس‌پذیری از این نسخه
  حذف شد. پیامک، سابقهٔ تماس و USSD از گوشی اول همگام می‌شوند.
- درخواست مجوز در `MainActivity` و `SamenPro93Ui` بر اساس نسخه انجام می‌شود؛
  دیگر مجوزی که در manifest نیست درخواست نمی‌شود.
- «معافیت باتری» روی Main به صفحهٔ تنظیمات باتری منتقل شد.
- «نقش برنامهٔ پیامک» فقط روی نسخهٔ گوشی اول درخواست می‌شود.
- مستند `docs/SECURITY-PERMISSIONS.md` با فهرست کامل مجوزها و توضیح هشدار
  Play Protect.

## 10.6.0 — ۱۱ دسامبر ۲۰۲۶

- **دو اپلیکیشن مستقل:** `Samen Pro Bridge Lite` برای گوشی اول (بستهٔ
  `com.bridge.itell.lite`) و `Samen Pro Main` برای گوشی دوم (بستهٔ
  `com.bridge.itell`). هر دو از یک کد و یک پروتکل ساخته می‌شوند.
- نقش هر نسخه ثابت شد: Lite همیشه Host و Main همیشه Client. ویزارد انتخاب
  نقش حذف شد؛ `RoleOnboardingManager.getEffectiveRole()` نقش را تعیین می‌کند.
- `scripts/build-apk.sh` متغیر `EDITION` گرفت و `scripts/build-all.sh` هر دو
  نسخه را در یک اجرا می‌سازد. `SHA256SUMS` دیگر با بیلد دوم پاک نمی‌شود.
- برچسب آیکون هر نسخه جداگانه است (`Samen Pro Bridge Lite` / `Samen Pro Main`).
- مستندات: `docs/TWO-APPS.md`.
