# فرآیند ساخت، بسته‌بندی و انتشار — Samen Pro

مخزن: `meisamsamenii-hub/iTellBridge-40` • شاخه توسعه: `feature/samen-9.0-full` (main دست‌نخورده)

## اصل جداسازی

| مرحله | چه چیزی ساخته می‌شود | آیا در GitHub منتشر می‌شود؟ |
|---|---|---|
| Build (CI یا محلی) | APK + Release Notes + SHA256 | ❌ فقط Artifact موقت |
| `PREPARE_DOWNLOAD` | APK نسخه‌دار در `dist/` + بررسی امضا | ❌ |
| `PUBLISH_GITHUB_RELEASE` | GitHub Release + تگ `vX.Y.Z` + لینک دانلود | ✅ فقط با دستور دستی |

## نام‌گذاری و محل نگهداری

```
dist/SamenPro-<version>-<debug|release>-<YYYYMMDD>-<sha7>.apk
dist/release-notes.md
dist/build-info.env        # ماشین‌خوان: نسخه، SHA256، امضا، وضعیت تست
dist/SHA256SUMS
```

`dist/` در `.gitignore` است (APK وارد مخزن نمی‌شود؛ فقط Release Asset).

---

## دستور ۱ — `PREPARE_DOWNLOAD`

**چه کار می‌کند:** آخرین تغییرات شاخه توسعه را می‌گیرد، بیلد می‌کند، APK نسخه‌دار می‌سازد، وجود فایل و صحت امضا را بررسی می‌کند و بسته آماده انتشار را در `dist/` می‌گذارد. **هیچ چیزی در GitHub منتشر نمی‌کند.**

معادل دستی:

```bash
export ANDROID_HOME=$ANDROID_HOME
export VARIANT=release VERSION_NAME=9.0.0 VERSION_CODE=15
export SAMEN_KEYSTORE=<مسیر keystore> SAMEN_STORE_PASSWORD=<از فایل محلی>
export SAMEN_KEY_ALIAS=samenpro SAMEN_KEY_PASSWORD=<از فایل محلی>
export DEVICE_TEST_STATUS=not-tested
bash scripts/build-apk.sh
```

خروجی نهایی روی کنسول:

```
APK_PATH=.../dist/SamenPro-9.0.0-release-20261208-abc1234.apk
APK_SHA256=...
SIGNED=yes
SIGNER_SHA256=...
READY_FOR_RELEASE=yes
```

قواعد:
- اگر `VARIANT=release` و APK امضا نشده باشد → اسکریپت با کد ۵ متوقف می‌شود.
- اگر `EXPECTED_SIGNER_SHA256` تنظیم شده باشد و اثر انگشت فرق کند → کد ۶ (جلوگیری از انتشار APK با کلید اشتباه).
- بیلد شکست‌خورده → کد ۴ و هیچ فایلی در `dist/` ساخته نمی‌شود.

---

## دستور ۲ — `PUBLISH_GITHUB_RELEASE`

**چه کار می‌کند:** APK آماده‌شده را با شماره نسخه مشخص در GitHub Releases منتشر می‌کند، Release Notes می‌سازد و لینک دانلود مستقیم + صفحه Release را برمی‌گرداند.

مکانیزم: workflow `Publish GitHub Release` (فقط `workflow_dispatch`) با ورودی `confirm=PUBLISH`. این workflow:

1. اگر `confirm != PUBLISH` → لغو.
2. بدون `SIGNING_KEYSTORE_BASE64` یا با APK بدون امضا → لغو.
3. اگر تگ `vX.Y.Z` وجود داشته باشد → لغو (جلوگیری از بازنویسی نسخه).
4. `gh release create vX.Y.Z` با APK، `SHA256SUMS` و `release-notes.md`.

اجرا از وب: **Actions → Publish GitHub Release → Run workflow** روی شاخه `feature/samen-9.0-full` با `version_name`, `version_code`, `confirm=PUBLISH`.

**برای اینکه من هم بتوانم از این چت منتشر کنم**، به یکی از این دو نیاز است (هیچ‌کدام را در چت یا کد ننویسید):

- یک Fine-grained PAT با دسترسی `Contents: Read and write` روی همین مخزن، ذخیره‌شده در **Settings → Project settings → Secrets** با نام `GITHUB_TOKEN_CHAT`؛ یا
- اجرای دستی workflow توسط خودتان (توصیه‌شده؛ هیچ توکن اضافه لازم نیست).

در حال حاضر در این محیط **هیچ توکن GitHub و هیچ `gh` CLI نصب نیست**؛ بنابراین انتشار واقعی از چت ممکن نیست مگر یکی از دو مورد بالا فراهم شود.

لینک‌های خروجی:

```
https://github.com/meisamsamenii-hub/iTellBridge-40/releases/tag/v<version>
https://github.com/meisamsamenii-hub/iTellBridge-40/releases/download/v<version>/<apk-name>
```

---

## دستور ۳ — `DOWNLOAD_STATUS`

**چه کار می‌کند:** فقط گزارش می‌دهد؛ هیچ Build یا انتشار انجام نمی‌دهد:

- آخرین APK آماده در `dist/` (از `build-info.env`)
- آخرین نسخه منتشرشده (تگ/Release در GitHub، اگر دسترسی باشد)
- لینک دانلود مستقیم
- وضعیت Build و وضعیت تست J2/S26 (از `DEVICE_TEST_STATUS` و Release Notes)

---

## Secrets لازم (در GitHub → Settings → Secrets and variables → Actions)

| نام | مقدار | الزامی؟ |
|---|---|---|
| `SIGNING_KEYSTORE_BASE64` | `base64 -w0 samen_signing.jks` | برای Release بله |
| `SIGNING_STORE_PASSWORD` | رمز keystore | بله |
| `SIGNING_KEY_ALIAS` | `samenpro` | بله |
| `SIGNING_KEY_PASSWORD` | رمز کلید | بله |
| `EXPECTED_SIGNER_SHA256` | اثر انگشت گواهی فعلی (زیر) | توصیه‌شده |

اثر انگشت گواهی فعلی (کلید تعویض نشده است):

```
SHA256: A5:81:20:B3:B6:8C:FF:97:37:A9:B0:6F:F3:E9:D1:4E:E7:6B:9C:CD:68:C9:A4:12:98:43:A7:08:F5:2F:76:20
```

> نکته امنیتی: فایل `samen_signing.jks` و رمز آن قبلاً داخل مخزن/Workflow بوده‌اند. فایل از مخزن حذف و در `backups/` (خارج از Git) نگه داشته شد، اما **تاریخچه Git پاک نمی‌شود**. تعویض کلید اکنون ممنوع است (به‌روزرسانی روی گوشی‌های نصب‌شده می‌شکند)؛ برای آینده باید یک برنامه مهاجرت (نصب نسخه امضاشده با کلید جدید + انتقال داده) طراحی شود.

---

## حفظ نسخه‌ها

- APK نسخه‌های قبلی: `backups/SamenPro-5.2-baseline.apk`، `build/SamenPro-9.0-UI-debug.apk`، `build/SamenPro-9.0-Phase2-debug.apk` — حذف نمی‌شوند.
- هر Release تگ جدا و Asset جدا دارد؛ نسخه قبلی بازنویسی نمی‌شود.
