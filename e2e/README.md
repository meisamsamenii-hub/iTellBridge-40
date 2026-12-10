# تست مرورگری با Browserless (e2e)

این پوشه یک پروژه Playwright بسیار کوچک است که مرورگر را **محلی اجرا نمی‌کند**؛ به مرورگر
مدیریت‌شده Browserless وصل می‌شود. فقط برای تست‌های وب (مثل `admin_panel.html`) استفاده می‌شود و
هیچ ارتباطی با APK اندروید ندارد.

## پیش‌نیاز

- Node.js ۲۲.۹ یا بالاتر (`--env-file-if-exists` لازم است)
- یک توکن Browserless از <https://browserless.io/account/>

## راه‌اندازی

```bash
cd e2e
npm install                      # فقط playwright-core
cp .env.example .env             # سپس BROWSERLESS_TOKEN را در .env بگذارید
npm test                         # node --env-file-if-exists=.env --test tests/
```

`.env` در `.gitignore` است و توکن هرگز در مخزن نوشته نمی‌شود. اگر متغیر را در محیط شل export
کنید، همان مقدار بر `.env` اولویت دارد.

## نحوه اتصال

`src/browserless.js`:

- `BROWSERLESS_TOKEN` را از محیط می‌خواند (اجباری، بدون پیش‌فرض در کد).
- endpoint پیش‌فرض `wss://production-sfo.browserless.io` است؛ برای منطقه دیگر
  `BROWSERLESS_ENDPOINT` را تنظیم کنید (مثلاً `wss://production-lon.browserless.io`).
- اتصال با `chromium.connectOverCDP()` انجام می‌شود؛ نیازی به `npx playwright install` نیست.
- از `browser.contexts()[0]` استفاده می‌کنیم، چون `newContext()` تنظیمات اتصال را ارث نمی‌برد.

## افزودن تست جدید

```bash
# منوی پنل مدیریت را در مرورگر Browserless باز کنید (سرور محلی را خودتان بالا بیاورید):
BROWSERLESS_TOKEN=... node --env-file-if-exists=.env --test tests/
```

تست‌های جدید را با پسوند `.test.js` در `tests/` بگذارید و از `connectBrowserless()` استفاده کنید.
مرورگر را در `finally` ببندید تا session در Browserless آزاد شود.

## عیب‌یابی

| نشانه | علت | راه‌حل |
|---|---|---|
| `BROWSERLESS_TOKEN تنظیم نشده است` | `.env` وجود ندارد یا خالی است | توکن را در `e2e/.env` بگذارید |
| `401` / `Unauthorized` هنگام اتصال | توکن نامعتبر یا منقضی | توکن تازه از داشبورد بگیرید |
| `429` / `Too many sessions` | سقف پلن | sessionهای باز را ببندید یا پلن را ارتقا دهید |
| `Timeout` هنگام `goto` | سایت هدف کند یا مسدود | `timeout` تست را بالا ببرید یا `BROWSERLESS_ENDPOINT` منطقه نزدیک‌تر را انتخاب کنید |
