import { sign, verify } from 'hono/jwt';
import bcrypt from 'bcryptjs';

export function hashPassword(pw) { return bcrypt.hashSync(pw, 10); }
export function verifyPassword(pw, hash) { return bcrypt.compareSync(pw, hash); }

function parseDuration(s, fallback) {
  const m = String(s || '').match(/^(\d+)\s*(s|m|h|d)?$/i);
  if (!m) return fallback;
  const n = parseInt(m[1], 10);
  const unit = (m[2] || 's').toLowerCase();
  const mult = { s: 1, m: 60, h: 3600, d: 86400 }[unit] || 1;
  return n * mult;
}

export function jwtSecret(env) { return env?.JWT_SECRET || 'dev-secret-change-me'; }

export async function signToken(env, payload) {
  const sec = parseDuration(env?.JWT_EXPIRES, 43200) || 43200;
  const exp = Math.floor(Date.now() / 1000) + sec;
  return sign({ ...payload, exp }, jwtSecret(env), 'HS256');
}

export async function signDeviceToken(env, payload) {
  const exp = Math.floor(Date.now() / 1000) + 30 * 86400;
  return sign({ ...payload, exp }, jwtSecret(env), 'HS256');
}

export async function verifyToken(env, token) {
  try { return await verify(token, jwtSecret(env), 'HS256'); }
  catch { return null; }
}

export function requireAdmin() {
  return async (c, next) => {
    const h = c.req.header('authorization') || '';
    const token = h.startsWith('Bearer ') ? h.slice(7) : null;
    const payload = token ? await verifyToken(c.env, token) : null;
    if (!payload || payload.role !== 'admin') {
      return c.json({ ok: false, error: 'unauthorized' }, 401);
    }
    c.set('admin', payload);
    await next();
  };
}

export function requireDevice() {
  return async (c, next) => {
    const h = c.req.header('authorization') || '';
    const token = h.startsWith('Bearer ') ? h.slice(7) : null;
    const payload = token ? await verifyToken(c.env, token) : null;
    if (!payload) return c.json({ ok: false, error: 'unauthorized' }, 401);
    c.set('device', payload);
    await next();
  };
}
