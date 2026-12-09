import assert from 'node:assert/strict';
import test from 'node:test';

import { connectBrowserless } from '../src/browserless.js';

// مثال اجرایی: یک صفحه عمومی را در مرورگر Browserless باز می‌کند.
test('Browserless: عنوان صفحه example.com خوانده می‌شود', { timeout: 120_000 }, async () => {
  const browser = await connectBrowserless();

  try {
    // newContext از تنظیمات اتصال CDP ارث نمی‌برد؛ از context پیش‌فرض استفاده می‌کنیم.
    const context = browser.contexts()[0];
    const page = await context.newPage();

    await page.goto('https://example.com/', { waitUntil: 'domcontentloaded' });

    assert.equal(await page.title(), 'Example Domain');
    assert.equal((await page.locator('h1').innerText()).trim(), 'Example Domain');
  } finally {
    await browser.close();
  }
});
