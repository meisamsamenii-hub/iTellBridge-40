# راهنمای کامل Samen Pro 10.0

## بخش اول: راه‌اندازی اولیه Backend

1. پیش‌نیازها: Node.js 18+، PostgreSQL (یا Neon).
2. کپی `backend/` روی سرور.
3. `cd backend && npm install`
4. ایجاد دیتابیس و اجرای `psql $DATABASE_URL -f ../database/schema.sql`
5. کپی `.env.example` به `.env` و تنظیم:
   - `DATABASE_URL`
   - `JWT_SECRET` (رشته تصادفی بلند)
   - `BOOTSTRAP_SECRET`
   - `CORS_ORIGIN` (آدرس پنل)
6. اجرای `npm run migrate` (اختیاری، schema قبلاً اجرا شده).
7. اجرای `npm start` (پیش‌فرض پورت 3000).
8. ایجاد حساب مدیر اولیه:
   ```
   curl -X POST https://your-server/api/admin/bootstrap \
     -H "X-Bootstrap-Secret: <BOOTSTRAP_SECRET>" \
     -H "Content-Type: application/json" \
     -d '{"username":"admin","password":"CHANGE_ME"}'
   ```
9. ورود به پنل: https://samen-pro-admin-panel-fntqk8-preview.freebuff.site (یا آدرس مستقر شده) و ورود با admin.

## بخش دوم: فعال‌سازی مشتری

1. مشتری APK را نصب کند.
2. نقش «گوشی اول (دارای سیم‌کارت)» را انتخاب کند.
3. برنامه کد فعال‌سازی مانند `SP-XXXX-XXXX` تولید می‌کند.
4. کد را برای مدیر ارسال کند.
5. مدیر در پنل ← درخواست‌های فعال‌سازی ← کد را پیدا کند ← تأیید ← مدت اشتراک را انتخاب کند.
6. مشتری در برنامه «بررسی تأیید آنلاین» را بزند؛ برنامه فعال می‌شود.

## بخش سوم: اتصال گوشی دوم

1. نصب APK روی گوشی دوم.
2. انتخاب «گوشی دوم».
3. گوشی اول ← در برنامه «ایجاد کد Pairing» (یا از پنل) ← کد را به گوشی دوم بدهد.
4. گوشی دوم کد را وارد کند ← فعال می‌شود. هیچ کد فعال‌سازی مستقلی لازم نیست.

## بخش چهارم: مدیریت اشتراک

- گزینه‌ها: ۱، ۳، ۶، ۱۲ ماه، دائمی، تاریخ دلخواه.
- تمدید: از تاریخ انقضای قبلی یا تاریخ جاری.
- مدت باقی‌مانده در تمدید زودهنگام حفظ می‌شود (تمدید از تاریخ انقضا).

## بخش پنجم: کنترل از راه دور

- Suspend: تعلیق موقت.
- Revoke: لغو کامل. گوشی در اولین اتصال به اینترنت غیرفعال می‌شود.
- Reactivate: فعال‌سازی مجدد.
- قطع گوشی دوم: از پنل ← دستگاه‌ها ← حذف/لغو.

## بخش ششم: GitHub

- Branch: feature/samen-10.0-commercial
- Commit: 35cf7632276f0870edfbbf0d2ee55a078f088578
- Release: https://github.com/meisamsamenii-hub/iTellBridge-40/releases/tag/v10.0.0
- APK: https://github.com/meisamsamenii-hub/iTellBridge-40/releases/download/v10.0.0/SamenPro-10.0.0-release.apk

## مراحل نیازمند ورود/تأیید کاربر

- ساخت حساب Neon و دریافت DATABASE_URL.
- استقرار Backend روی هاست (Render/Railway/VPS).
- تنظیم دامنه و HTTPS.
- ایجاد حساب مدیر اولیه با BOOTSTRAP_SECRET.
- تنظیم آدرس Backend در APK (DEFAULT_BACKEND_URL در LicenseManager.kt) و rebuild.