#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# Samen Pro — ساخت هر دو نسخه در یک اجرا
#
# خروجی در dist/:
#   SamenPro-Bridge-Lite-<ver>-<variant>-<date>-<sha>.apk   (گوشی اول / J2)
#   SamenPro-Main-<ver>-<variant>-<date>-<sha>.apk          (گوشی دوم / S26)
#
# متغیرهای محیطی همان متغیرهای scripts/build-apk.sh هستند (VERSION_NAME,
# VERSION_CODE, VARIANT, SAMEN_KEYSTORE, ...).
#
# مثال:
#   VARIANT=release VERSION_NAME=10.6.0 VERSION_CODE=45 \
#     SAMEN_KEYSTORE=... SAMEN_STORE_PASSWORD=... \
#     SAMEN_KEY_ALIAS=samenpro SAMEN_KEY_PASSWORD=... \
#     bash scripts/build-all.sh
# ---------------------------------------------------------------------------
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

for EDITION in lite main; do
  echo "=============================================================="
  echo "==> ساخت نسخه: $EDITION"
  echo "=============================================================="
  EDITION="$EDITION" bash "$ROOT/scripts/build-apk.sh"
done

echo
echo "==> خروجی‌ها:"
ls -1 "$ROOT"/dist/SamenPro-Bridge-Lite-*.apk "$ROOT"/dist/SamenPro-Main-*.apk 2>/dev/null | tail -4
echo
echo "==> فایل‌های اطلاعات بیلد:"
ls -1 "$ROOT"/dist/build-info-lite.env "$ROOT"/dist/build-info-main.env 2>/dev/null
