#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# Samen Pro — ساخت نسخه قابل انتشار
#
# این اسکریپت هرگز به فایل‌های مخزن دست نمی‌زند: ساختار Gradle در یک پوشه
# موقت ساخته می‌شود و خروجی در dist/ قرار می‌گیرد.
#
# ورودی‌ها (همه از طریق محیط، هیچ رمزی در فایل نیست):
#   VARIANT              debug | release          (پیش‌فرض: debug)
#   EDITION              lite | main             (پیش‌فرض: main)
#                          lite = Samen Pro Bridge Lite (گوشی اول)
#                          main = Samen Pro Main (گوشی دوم)
#   VERSION_NAME         نام نسخه                  (پیش‌فرض: 9.0.0)
#   VERSION_CODE         شماره نسخه                (پیش‌فرض: 15)
#   SAMEN_KEYSTORE       مسیر فایل keystore        (اختیاری)
#   SAMEN_STORE_PASSWORD رمز keystore              (اختیاری)
#   SAMEN_KEY_ALIAS      نام کلید                  (پیش‌فرض: samenpro)
#   SAMEN_KEY_PASSWORD   رمز کلید                  (اختیاری)
#   DEVICE_TEST_STATUS   وضعیت تست دستگاه          (پیش‌فرض: not-tested)
#   EXPECTED_SIGNER_SHA256  اثر انگشت مورد انتظار  (اختیاری، بررسی می‌شود)
#
# خروجی: dist/SamenPro-<ver>-<variant>-<date>-<sha>.apk
#         dist/release-notes.md , dist/build-info.env , dist/SHA256SUMS
# ---------------------------------------------------------------------------
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VARIANT="${VARIANT:-debug}"
VERSION_NAME="${VERSION_NAME:-9.0.0}"
VERSION_CODE="${VERSION_CODE:-15}"
KEY_ALIAS="${SAMEN_KEY_ALIAS:-samenpro}"
DEVICE_TEST_STATUS="${DEVICE_TEST_STATUS:-not-tested}"
DATE_UTC="$(date -u +%Y%m%d)"
BUILD_STAMP="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
GIT_SHA="$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo nogit)"
GIT_BRANCH="$(git -C "$ROOT" rev-parse --abbrev-ref HEAD 2>/dev/null || echo unknown)"

case "$VARIANT" in
  debug)   GRADLE_TASK="assembleDebug" ;;
  release) GRADLE_TASK="assembleRelease" ;;
  *) echo "VARIANT نامعتبر: $VARIANT (debug یا release)" >&2; exit 2 ;;
esac

# BUNDLE=yes خروجی AAB می‌سازد (برای Google Play Console).
BUNDLE="${BUNDLE:-no}"
if [ "$BUNDLE" = "yes" ]; then
  [ "$VARIANT" = "release" ] || { echo "BUNDLE فقط با VARIANT=release معنا دارد" >&2; exit 2; }
  GRADLE_TASK="bundleRelease"
  ARTIFACT_EXT="aab"
else
  ARTIFACT_EXT="apk"
fi

# نسخه ابزارها؛ با متغیر محیطی قابل تغییر است.
AGP_VERSION="${AGP_VERSION:-8.9.2}"
KOTLIN_VERSION="${KOTLIN_VERSION:-2.1.20}"
COMPILE_SDK="${COMPILE_SDK:-36}"
TARGET_SDK="${TARGET_SDK:-36}"

EDITION="${EDITION:-main}"
case "$EDITION" in
  lite)
    APP_ID="com.bridge.itell.lite"
    APP_LABEL="Samen Pro Bridge Lite"
    OTHER_LABEL="Samen Pro Main"
    EDITION_TAG="Bridge-Lite"
    EDITION_IS_LITE="true"
    MANIFEST_SRC="$ROOT/AndroidManifest.xml"
    ;;
  main)
    APP_ID="com.bridge.itell"
    APP_LABEL="Samen Pro Main"
    OTHER_LABEL="Samen Pro Bridge Lite"
    EDITION_TAG="Main"
    EDITION_IS_LITE="false"
    MANIFEST_SRC="$ROOT/AndroidManifest.main.xml"
    ;;
  *) echo "EDITION نامعتبر: $EDITION (lite یا main)" >&2; exit 2 ;;
esac

: "${ANDROID_HOME:?ANDROID_HOME تنظیم نشده است}"
WORK="${WORK_DIR:-$(mktemp -d)}"
trap 'rm -rf "$WORK"' EXIT
echo "==> پوشه ساخت: $WORK"

# --- 1) بازسازی ساختار پروژه در پوشه موقت --------------------------------
mkdir -p "$WORK/app/src/main/assets"
mkdir -p "$WORK/app/src/main/java/com/bridge/itell"
mkdir -p "$WORK/app/src/main/res/mipmap-xxxhdpi"
mkdir -p "$WORK/app/src/main/res/xml"
cp "$ROOT"/*.kt "$WORK/app/src/main/java/com/bridge/itell/"

# Edition.kt پس از کپی بازنویسی می‌شود تا هر APK نقش ثابت خودش را داشته باشد.
cat > "$WORK/app/src/main/java/com/bridge/itell/Edition.kt" << KTEOF
package com.bridge.itell

/** تولیدشده در زمان بیلد — scripts/build-apk.sh */
object Edition {
    const val NAME: String = "${EDITION}"
    const val IS_LITE: Boolean = ${EDITION_IS_LITE}
    const val LABEL: String = "${APP_LABEL}"
    const val OTHER_LABEL: String = "${OTHER_LABEL}"
}
KTEOF

[ -f "$ROOT/assets/tinymix" ] && cp "$ROOT/assets/tinymix" "$WORK/app/src/main/assets/tinymix"
[ -f "$ROOT/assets/tinycap" ] && cp "$ROOT/assets/tinycap" "$WORK/app/src/main/assets/tinycap"
[ -f "$ROOT/assets/tinyplay" ] && cp "$ROOT/assets/tinyplay" "$WORK/app/src/main/assets/tinyplay"
cp "$MANIFEST_SRC" "$WORK/app/src/main/AndroidManifest.xml"

# برچسب آیکون و نام برنامه در منوی گوشی
sed -i "s|android:label=\"Samen Pro\"|android:label=\"${APP_LABEL}\"|" "$WORK/app/src/main/AndroidManifest.xml"
grep -q "android:label=\"${APP_LABEL}\"" "$WORK/app/src/main/AndroidManifest.xml" || {
  echo "!! برچسب برنامه در AndroidManifest تنظیم نشد" >&2
  exit 7
}
[ -f "$ROOT/ic_launcher.png" ] && cp "$ROOT/ic_launcher.png" "$WORK/app/src/main/res/mipmap-xxxhdpi/"
# تصاویر راهنمای تصویری
mkdir -p "$WORK/app/src/main/res/drawable"
for f in "$ROOT"/assets/guide_step*.jpg; do
  [ -f "$f" ] && cp "$f" "$WORK/app/src/main/res/drawable/"
done
# فونت فارسی (Vazirmatn) — بسته‌شده داخل برنامه تا بدون اینترنت هم درست نمایش داده شود
mkdir -p "$WORK/app/src/main/assets/fonts"
[ -f "$ROOT/assets/fonts/Vazirmatn.ttf" ] && cp "$ROOT/assets/fonts/Vazirmatn.ttf" "$WORK/app/src/main/assets/fonts/Vazirmatn.ttf"
[ -f "$ROOT/ussd_accessibility_config.xml" ] && cp "$ROOT/ussd_accessibility_config.xml" "$WORK/app/src/main/res/xml/"
[ -f "$ROOT/file_paths.xml" ] && cp "$ROOT/file_paths.xml" "$WORK/app/src/main/res/xml/"

if [ -n "${SAMEN_KEYSTORE:-}" ] && [ -f "${SAMEN_KEYSTORE}" ]; then
  cp "$SAMEN_KEYSTORE" "$WORK/app/samen_signing.jks"
  HAS_KEYSTORE=yes
else
  HAS_KEYSTORE=no
fi

cat > "$WORK/settings.gradle.kts" << 'EOF'
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "SamenPro"
include(":app")
EOF

cat > "$WORK/build.gradle.kts" << EOF
plugins {
    id("com.android.application") version "${AGP_VERSION}" apply false
    id("org.jetbrains.kotlin.android") version "${KOTLIN_VERSION}" apply false
}
EOF

cat > "$WORK/gradle.properties" << 'EOF'
org.gradle.jvmargs=-Xmx2048m
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
EOF

# نسخه و امضا از محیط خوانده می‌شوند؛ هیچ رمزی در این فایل نوشته نمی‌شود.
cat > "$WORK/app/build.gradle.kts" << EOF
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.bridge.itell"
    compileSdk = ${COMPILE_SDK}

    defaultConfig {
        applicationId = "${APP_ID}"
        minSdk = 21
        targetSdk = ${TARGET_SDK}
        versionCode = ${VERSION_CODE}
        versionName = "${VERSION_NAME}"
    }

    val ksFile = file("samen_signing.jks")
    val ksStorePass = System.getenv("SAMEN_STORE_PASSWORD")
    val ksAlias = System.getenv("SAMEN_KEY_ALIAS") ?: "samenpro"
    val ksKeyPass = System.getenv("SAMEN_KEY_PASSWORD") ?: ksStorePass
    val canSign = ksFile.exists() && !ksStorePass.isNullOrBlank()

    signingConfigs {
        if (canSign) {
            create("samen") {
                storeFile = ksFile
                storePassword = ksStorePass
                keyAlias = ksAlias
                keyPassword = ksKeyPass
            }
        }
    }

    buildTypes {
        debug {
            if (canSign) signingConfig = signingConfigs.getByName("samen")
        }
        release {
            isMinifyEnabled = false
            if (canSign) signingConfig = signingConfigs.getByName("samen")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    // socket.io-client یک org.json همراه دارد که با کلاس‌های پلتفرم هم‌نام است.
    // حذف آن وابستگی می‌تواند رفتار runtime را (که روی دستگاه تست نشده) تغییر دهد،
    // بنابراین فقط همین هشدار بسته‌بندی غیرمرگبار می‌شود؛ سایر خطاهای Lint همچنان fatal هستند.
    lint {
        disable += "DuplicatePlatformClasses"
        abortOnError = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("io.socket:socket.io-client:2.1.0")
    implementation("com.google.zxing:core:3.5.3")
}
EOF

# --- 2) Build -------------------------------------------------------------
echo "==> gradle $GRADLE_TASK (version=$VERSION_NAME/$VERSION_CODE variant=$VARIANT)"
( cd "$WORK" && gradle "$GRADLE_TASK" --no-daemon )

if [ "$BUNDLE" = "yes" ]; then
  SRC_APK="$(find "$WORK/app/build/outputs/bundle/release" -name '*.aab' | head -1)"
else
  SRC_APK="$(find "$WORK/app/build/outputs/apk/$VARIANT" -name '*.apk' | head -1)"
fi
[ -n "$SRC_APK" ] || { echo "فایل خروجی ساخته نشد" >&2; exit 4; }

# --- 3) بررسی امضا --------------------------------------------------------
SIGNER_SHA256=""
SIGNED="no"
if [ "$ARTIFACT_EXT" = "aab" ]; then
  JARSIGNER="$JAVA_HOME/bin/jarsigner"
  [ -x "$JARSIGNER" ] || JARSIGNER="$(command -v jarsigner || true)"
  if [ -n "$JARSIGNER" ] && "$JARSIGNER" -verify "$SRC_APK" > /tmp/jarsigner_out.txt 2>&1; then
    SIGNED="yes"
  fi
  grep -i "verified\|unsigned\|error" /tmp/jarsigner_out.txt | head -5 || true
  KEYTOOL="$JAVA_HOME/bin/keytool"
  [ -x "$KEYTOOL" ] || KEYTOOL="$(command -v keytool || true)"
  CERT_SHA=$("$KEYTOOL" -printcert -jarfile "$SRC_APK" 2>/dev/null | grep -m1 'SHA256:' | sed 's/.*SHA256: *//' | tr -d '\r' || true)
  SIGNER_SHA256="$CERT_SHA"
else
  APKSIGNER="$(ls -1 "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)"
  if [ -n "$APKSIGNER" ]; then
    if "$APKSIGNER" verify --verbose --print-certs "$SRC_APK" > /tmp/apksigner_out.txt 2>&1; then
      SIGNED="yes"
    else
      SIGNED="no"
    fi
    grep -vE "^WARNING: META-INF" /tmp/apksigner_out.txt | tail -20 || true
    SIGNER_SHA256="$(grep -i "certificate SHA-256 digest" /tmp/apksigner_out.txt | head -1 | sed 's/.*digest: *//' | tr -d '\r')"
  fi
fi

if [ "$VARIANT" = "release" ] && [ "$SIGNED" != "yes" ]; then
  echo "!! نسخه release امضا نشده است؛ انتشار ممنوع. کلید/رمز امضا را تنظیم کنید." >&2
  exit 5
fi
if [ -n "${EXPECTED_SIGNER_SHA256:-}" ] && [ "$SIGNED" = "yes" ]; then
  if [ "$(echo "$SIGNER_SHA256" | tr -d ':' | tr 'A-F' 'a-f')" != "$(echo "$EXPECTED_SIGNER_SHA256" | tr -d ':' | tr 'A-F' 'a-f')" ]; then
    echo "!! اثر انگشت امضا با مقدار مورد انتظار مطابقت ندارد؛ انتشار ممنوع." >&2
    exit 6
  fi
fi

# --- 4) بسته‌بندی ---------------------------------------------------------
DIST="$ROOT/dist"
mkdir -p "$DIST"
APK_NAME="SamenPro-${EDITION_TAG}-${VERSION_NAME}-${VARIANT}-${DATE_UTC}-${GIT_SHA}.${ARTIFACT_EXT}"
cp "$SRC_APK" "$DIST/$APK_NAME"
SHA256="$(sha256sum "$DIST/$APK_NAME" | awk '{print $1}')"
SIZE="$(stat -c%s "$DIST/$APK_NAME")"

cat > "$DIST/release-notes-${EDITION}.md" << EOF
# ${APP_LABEL} ${VERSION_NAME} (${VARIANT})

| مورد | مقدار |
|---|---|
| نسخه | ${APP_LABEL} — ${VERSION_NAME} (versionCode ${VERSION_CODE}) |
| بسته | \`${APP_ID}\` |
| نوع بیلد | ${VARIANT} |
| تاریخ (UTC) | ${BUILD_STAMP} |
| شاخه | \`${GIT_BRANCH}\` |
| Commit | \`${GIT_SHA}\` |
| فایل | \`${APK_NAME}\` |
| حجم | ${SIZE} بایت |
| SHA-256 | \`${SHA256}\` |
| امضا | $([ "$SIGNED" = yes ] && echo "تأییدشده" || echo "بدون امضا") |
| اثر انگشت گواهی | ${SIGNER_SHA256:-—} |

## وضعیت تست دستگاه

- تلفن اول (J2 / Android 5.1 / Exynos 3475): **${DEVICE_TEST_STATUS}**
- تلفن دوم (S26 Ultra): **${DEVICE_TEST_STATUS}**

> تست واقعی روی سخت‌افزار فقط زمانی «انجام‌شده» اعلام می‌شود که کاربر نتیجه را تأیید کند.
> موتور صوتی دوطرفه در این نسخه اثبات‌شده نیست؛ جزئیات در گزارش Phase 1.

## تغییرات

$(git -C "$ROOT" log --oneline -15 2>/dev/null || echo "- تاریخچه Git در دسترس نیست")
EOF

cat > "$DIST/build-info-${EDITION}.env" << EOF
EDITION=${EDITION}
APP_ID=${APP_ID}
APP_LABEL=${APP_LABEL}
VERSION_NAME=${VERSION_NAME}
VERSION_CODE=${VERSION_CODE}
VARIANT=${VARIANT}
BUILD_UTC=${BUILD_STAMP}
GIT_SHA=${GIT_SHA}
GIT_BRANCH=${GIT_BRANCH}
APK_NAME=${APK_NAME}
APK_PATH=${DIST}/${APK_NAME}
APK_SIZE=${SIZE}
APK_SHA256=${SHA256}
SIGNED=${SIGNED}
SIGNER_SHA256=${SIGNER_SHA256}
DEVICE_TEST_STATUS=${DEVICE_TEST_STATUS}
EOF

# هر نسخه یک خط اضافه می‌کند؛ فایل نباید با بیلد دوم پاک شود.
( cd "$DIST" && sha256sum "$APK_NAME" >> SHA256SUMS && sort -u -o SHA256SUMS SHA256SUMS )

echo
echo "EDITION=$EDITION APP_ID=$APP_ID"
echo "APK_PATH=$DIST/$APK_NAME"
echo "APK_SHA256=$SHA256"
echo "SIGNED=$SIGNED"
echo "SIGNER_SHA256=$SIGNER_SHA256"
echo "READY_FOR_RELEASE=$([ "$SIGNED" = yes ] && echo yes || echo no)"
