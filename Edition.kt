package com.bridge.itell

/**
 * نسخهٔ ساخت (Edition).
 *
 * پروژه دو اپلیکیشن مستقل از یک کد مشترک می‌سازد:
 *
 *  - `lite` → **Samen Pro Bridge Lite** برای گوشی اول (J2 / دارای سیم‌کارت).
 *  - `main` → **Samen Pro Main** برای گوشی دوم (S26 Ultra).
 *
 * این فایل در زمان بیلد توسط `scripts/build-apk.sh` بازنویسی می‌شود؛ مقدار
 * پیش‌فرض همان `main` است تا ساخت دستی بدون متغیر محیطی هم درست باشد.
 */
object Edition {

    /** شناسه نسخه: `lite` یا `main`. */
    const val NAME: String = "main"

    /** اگر درست باشد، این APK نسخهٔ سبک گوشی اول است. */
    const val IS_LITE: Boolean = false

    /** نام نمایشی نسخه (همان برچسب آیکون). */
    const val LABEL: String = "Samen Pro Main"

    /** نام نسخهٔ دیگر؛ برای راهنمای نصب در تنظیمات. */
    const val OTHER_LABEL: String = "Samen Pro Bridge Lite"
}
