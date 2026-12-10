# ممیزی پروژه Samen Pro — ۱۰ دسامبر ۲۰۲۶

ممیزی فقط-خواندنی روی مخزن `meisamsamenii-hub/iTellBridge-40`.
هیچ کدی در این مرحله تغییر نکرد.

## ۱. وضعیت مخزن

| مورد | مقدار |
|---|---|
| Branch فعال | `feature/samen-10.0-ios27-ui` |
| آخرین Commit | `a41495e` — fix(audio): route host playout into the call uplink |
| نسخهٔ سالم فعلی | 10.5.0 (versionCode 32) |
| Tagهای موجود | `v10.0.0`, `v9.1.0`, `v9.5.0`, `v9.5.1`, `v9.6.0` — **برای 10.5.0 Tag نیست** |
| Release آخر | `v10.5.0` (prerelease) با APK |
| Visibility مخزن | **عمومی** |
| حجم مخزن | ۷۳۰ MB روی GitHub، ۵۳۴ MB در workspace (شامل dist) |
| کل فایل‌های Kotlin | ۴۶ فایل (بدون `.kt.txt`) |
| تغییرات کامیت‌نشده | ۷ فایل: `worker/*` و `.github/workflows/build-apk.yml` |

### فایل‌های کامیت‌نشده و منشأ آن‌ها
- `worker/src/routes/activation.js`, `license.js`, `webhooks.js`, `package.json`, `package-lock.json`, `.env.example`
- `.github/workflows/build-apk.yml` (تغییر رمز به env؛ Push نمی‌شود چون توکن scope `workflow` ندارد)

این تغییرات از نشست قبلی مانده‌اند و تست نشده‌اند. نباید کورکورانه کامیت شوند.

## ۲. یافته‌های امنیتی

1. **مخزن عمومی است.** رمز فعال‌سازی آفلاین (`OFFLINE_SECRET` در `LicenseManager.kt`) اکنون عمومی است. هر کسی می‌تواند برای هر شناسهٔ دستگاه کد بسازد.
2. `licenses.json` در مخزن ترک شده (فعلاً خالی: `approved: []`, `revoked: []`) ولی مسیر انتشار عمومی برای اطلاعات لایسنس است.
3. `worker/.dev.vars` ترک نشده و در `.gitignore` است (خوب). شامل `DATABASE_URL`, `JWT_SECRET`, `BOOTSTRAP_SECRET`, `CORS_ORIGIN` است.
4. `admin-site/assets/index.html` لایسنس‌ها را با توکن GitHub از سمت مرورگر می‌خواند و می‌نویسد. این یعنی توکن مدیر در کلاینت است — طراحی ناامن.
5. دو پنل موازی وجود دارد: `repo/admin_panel.html` (۱۱.۶ KB) و `repo/admin-panel/index.html` (۱۱.۹ KB) و `download/SamenPro-Admin-Panel.html` (آفلاین). نگهداری سه نسخه خطر ناسازگاری دارد.
6. کلید امضای قدیمی از مخزن حذف شده (`a2d7f7c`). کلید فعال v2 در `secrets/` بیرون مخزن است.

## ۳. وضعیت Build و ابزار

- زنجیرهٔ ابزار در `/tmp/ab` موجود است: JDK، Android SDK، Gradle 8.7.
- بیلد release حدود ۶ دقیقه طول می‌کشد؛ باید در پس‌زمینه با لاگ اجرا شود.
- آخرین بیلد موفق: `10.5.0`, release, امضاشده، `READY_FOR_RELEASE=yes`, signer `8f030d…`.
- `getAppVersion()` در `LicenseManager.kt` مقدار ثابت `"10.3.0"` برمی‌گرداند؛ این با نسخهٔ 10.5.0 ناسازگار است (باگ کم‌خطر).
- GitHub Actions: `build-apk.yml` آماده است ولی کامیت نشده؛ توکن فعلی اجازهٔ Push فایل workflow را ندارد.

## ۴. وضعیت موتور صوتی (بررسی کد)

| مورد | وضعیت فعلی |
|---|---|
| انتقال صدا | UDP، پورت `50005` |
| کنترل و فرمان | TCP، پورت `8888` (`HostBridgeService` / `ClientBridgeService`) |
| هدر بستهٔ صدا | ۱۲ بایت، magic `0x534D4E39` ("SMN9") |
| Codec | بدون Codec — PCM خام ۱۶ بیت |
| Sample Rate | 16 kHz، مونو |
| اندازهٔ فریم | ۶۴۰ بایت = ۲۰ میلی‌ثانیه |
| Jitter Buffer | `ArrayBlockingQueue(8)`، هدف ۲ تا ۵ فریم، وابسته به نوسان تأخیر |
| Packet Loss Concealment | پیاده‌سازی اختصاصی وجود ندارد؛ `lostPacketsCount` شمرده می‌شود |
| شماره‌گذاری و Timestamp | بله، در هدر ۱۲ بایتی |
| AEC | `EchoCanceller.kt` — NLMS سبک روی 16 kHz، فقط سمت کلاینت |
| NS/AGC | `VoiceNoiseGate` و پروفایل کیفیت؛ AGC سخت‌افزاری سیستم استفاده نمی‌شود |
| مسیر Uplink روی J2 | تزریق با `tinymix` + `su`، نام کنترل‌ها از خروجی `tinymix` خوانده می‌شود |
| گارد ناسازگاری | ترک پخش با `USAGE_MEDIA` وقتی تزریق فعال است، وگرنه `USAGE_VOICE_COMMUNICATION` |

### نتیجهٔ فنی
- معماری فعلی از قبل ترکیبی TCP/UDP است و برای این کار درست است. تغییر به Codec فشرده (Opus) بدون تست واقعی دو گوشی ریسک بالایی دارد.
- تأخیر ثبت‌شده در کد (`playoutLatencyMs = (queue+4)*20`) با جیتر هدف ۲–۵ فریم یعنی ۱۲۰–۱۸۰ میلی‌ثانیه فقط برای بافر. این منبع اصلی تأخیر است.
- کیفیت 16 kHz مونو برای مکالمه کافی است؛ مشکل گزارش‌شده (اکو و کیفیت پایین) بیشتر از مسیر بلندگوی S26 و نبود AEC سمت میزبان می‌آید، نه از Codec.

### آنچه تأیید نشده
- مکالمهٔ دوطرفه روی گوشی واقعی تأیید نشده است.
- نام کنترل‌های میکسر J2 تأیید نشده؛ نیاز به خروجی `tinymix` از خود دستگاه.
- علت قطع ارتباط هنگام تماس با هات‌اسپات پیدا نشده است.

## ۵. وضعیت UI و تب‌ها

- تب‌های فعلی: داشبورد، تماس‌ها، شماره‌گیر (مستقل)، پیامک، مخاطبین، و تب «بیشتر» که تنظیمات و راهنما داخل آن است.
- خواستهٔ پروژه: تنظیمات و راهنمای هوشمند تب مستقل داشته باشند. الان داخل «بیشتر» هستند.
- تم روشن/تیره موجود است (`ThemeManager`)، RTL و فونت اعمال می‌شود.
- صفحهٔ تماس تمام‌صفحه و نوار تماس کوچک‌شده موجود است.

## ۶. وضعیت Backend، دیتابیس و لایسنس

| بخش | وضعیت |
|---|---|
| Backend | Cloudflare Worker در `worker/`، ۸۳۷ خط، مسیرهای activation/license/webhooks |
| دیتابیس | `database/schema.sql` با جدول‌های admins/customers/devices/licenses |
| آدرس Backend | `https://samen-pro-api.workers.dev` به‌صورت پیش‌فرض در `LicenseManager` |
| لایسنس آفلاین | فعال (کد ۱۰ کاراکتری وابسته به شناسهٔ دستگاه) |
| بررسی آنلاین لغو | `verifyRemoteRevocation` با فاصلهٔ ۶۰ ثانیه |
| سیاست Grace | کامل و قابل تنظیم نیست؛ مستند نشده |
| مقاومت به تغییر ساعت | بر پایهٔ بررسی سرور نیست؛ تضمین نشده |

## ۷. مستندات

موجود: `USER-MANUAL.md`, `AUDIT-REBUILD.md`, `PHASE2-ARCHITECTURE.md`, `RELEASE-PROCESS.md`, `TEST-PLAN-AUDIO.md`, `DEPLOY-FREE.md`, `BACKUP-RESTORE.md`.

نبود: `INSTALLATION-GUIDE.md`, `ADMIN-GUIDE.md`, `ARCHITECTURE.md`, `TROUBLESHOOTING.md`, `DEPLOYMENT-GUIDE.md`, `CHANGELOG.md`, `SECURITY.md`, `TEST-REPORT.md`, `AUDIO-QUALITY-AUDIT.md`, `FINAL-PROJECT-REPORT.md`.

## ۸. محدودیت‌های محیط

- شبیه‌ساز اندروید اجرا نمی‌شود (`/dev/kvm` نیست).
- گوشی J2 و S26 در دسترس این محیط نیستند. هر ادعای صوت فقط با تست کاربر معتبر است.
- توکن GitHub: بدون دسترسی Admin (تغییر visibility و ساخت ریپو ممکن نیست) و بدون scope `workflow`.

## ۹. ریسک‌های اصلی و اولویت

1. **بحرانی** — مخزن عمومی با رمز فعال‌سازی عمومی: سیستم لایسنس عملاً بی‌اثر است.
2. **بحرانی** — مکالمهٔ دوطرفه تأیید نشده.
3. **بالا** — پنل مدیریت با توکن در کلاینت و سه نسخهٔ موازی.
4. **بالا** — تغییرات کامیت‌نشدهٔ worker بدون تست.
5. **متوسط** — تأخیر بافر پخش و نبود PLC.
6. **متوسط** — مستندات ناقص و `getAppVersion` نادرست.
