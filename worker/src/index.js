import { Hono } from 'hono';
import { cors } from 'hono/cors';
import { secureHeaders } from 'hono/secure-headers';
import { logger } from 'hono/logger';

import adminRoutes from './routes/admin.js';
import activationRoutes from './routes/activation.js';
import licenseRoutes from './routes/license.js';
import deviceRoutes from './routes/device.js';
import customerRoutes from './routes/customer.js';

const app = new Hono();

// Security headers
app.use('*', secureHeaders());

// CORS
app.use('*', async (c, next) => {
  const origin = c.env.CORS_ORIGIN || '*';
  // delegate to hono cors with configured origin
  const mw = cors({ origin, allowMethods: ['GET','POST','PUT','DELETE','OPTIONS'], allowHeaders: ['Content-Type','Authorization','X-Bootstrap-Secret'] });
  return mw(c, next);
});

app.use('*', logger());

// Simple in-memory rate limiter (per isolate). Cloudflare rate limiting rules recommended on top.
const buckets = new Map();
app.use('/api/*', async (c, next) => {
  const ip = c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || 'unknown';
  const now = Date.now();
  const windowMs = 60_000;
  const max = 120;
  let b = buckets.get(ip);
  if (!b || now - b.start > windowMs) { b = { start: now, count: 0 }; buckets.set(ip, b); }
  b.count++;
  if (b.count > max) {
    return c.json({ ok: false, error: 'rate limited' }, 429);
  }
  // cleanup occasionally
  if (buckets.size > 5000) {
    for (const [k,v] of buckets) if (now - v.start > windowMs) buckets.delete(k);
  }
  await next();
});

app.get('/health', async (c) => {
  try {
    const { query } = await import('./db.js');
    await query(c.env, 'SELECT 1');
    return c.json({ ok: true, db: 'up' });
  } catch (e) {
    return c.json({ ok: false, error: e.message }, 500);
  }
});

app.route('/api/admin', adminRoutes);
app.route('/api/activation', activationRoutes);
app.route('/api/license', licenseRoutes);
app.route('/api/device', deviceRoutes);
app.route('/api/customer', customerRoutes);

app.notFound((c) => c.json({ ok: false, error: 'not found' }, 404));
app.onError((err, c) => {
  console.error(err);
  return c.json({ ok: false, error: err.message || 'server error' }, 500);
});

export default app;
