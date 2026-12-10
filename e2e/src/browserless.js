/**
 * اتصال Playwright به مرورگرهای مدیریت‌شده Browserless.
 * روش پیشنهادی Browserless: connectOverCDP روی همین endpoint (بدون نیاز به
 * نصب مرورگر محلی). توکن فقط از متغیر محیطی BROWSERLESS_TOKEN خوانده می‌شود
 * و هرگز در کد نوشته نمی‌شود.
 */
import { chromium } from 'playwright-core';

const DEFAULT_ENDPOINT = 'wss://production-sfo.browserless.io';

/** ساخت endpoint با توکن؛ در صورت نبود توکن خطای روشن می‌دهد. */
export function browserlessWssEndpoint(env = process.env) {
  const token = env.BROWSERLESS_TOKEN?.trim();
  if (!token) {
    throw new Error(
      'BROWSERLESS_TOKEN تنظیم نشده است. مقدار را در e2e/.env (بر پایه .env.example) بگذارید ' +
        'یا آن را در محیط اجرا export کنید. توکن از https://browserless.io/account/ گرفته می‌شود.',
    );
  }

  const endpoint = new URL(env.BROWSERLESS_ENDPOINT?.trim() || DEFAULT_ENDPOINT);
  endpoint.searchParams.set('token', token);
  return endpoint.toString();
}

/** اتصال به مرورگر راه‌دور؛ فراخوان مسئول بستن مرورگر است. */
export async function connectBrowserless(env = process.env) {
  return chromium.connectOverCDP(browserlessWssEndpoint(env));
}
