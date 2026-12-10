import { Hono } from 'hono';
import { query } from '../db.js';
import { hashPassword, verifyPassword, signToken, requireAdmin } from '../auth.js';
import { audit, ok, fail } from '../utils.js';

const router = new Hono();

// Brute-force protection (per isolate, in-memory)
const loginAttempts = new Map();
function checkLock(key) {
  const rec = loginAttempts.get(key);
  if (!rec) return null;
  if (rec.lockedUntil && Date.now() < rec.lockedUntil) return rec.lockedUntil;
  if (rec.lockedUntil && Date.now() >= rec.lockedUntil) loginAttempts.delete(key);
  return null;
}
function recordFailure(key) {
  const rec = loginAttempts.get(key) || { count: 0, lockedUntil: 0 };
  rec.count++;
  if (rec.count >= 5) rec.lockedUntil = Date.now() + 15 * 60 * 1000;
  loginAttempts.set(key, rec);
}
function clearAttempts(key) { loginAttempts.delete(key); }

router.post('/bootstrap', async (c) => {
  try {
    const secret = c.req.header('x-bootstrap-secret');
    if (!c.env.BOOTSTRAP_SECRET || secret !== c.env.BOOTSTRAP_SECRET) return fail(c, 403, 'forbidden');
    const body = await c.req.json().catch(() => ({}));
    const { username, password } = body || {};
    if (!username || !password) return fail(c, 400, 'username and password required');
    const exists = await query(c.env, 'SELECT 1 FROM admins LIMIT 1');
    if (exists.rowCount > 0) return fail(c, 409, 'admin already exists');
    const hash = hashPassword(password);
    const r = await query(c.env, 'INSERT INTO admins (username, password_hash) VALUES ($1,$2) RETURNING id, username', [username, hash]);
    await audit(c.env, r.rows[0].id, 'admin_bootstrap', 'admin', r.rows[0].id, null, clientIpSafe(c));
    return ok(c, { admin: r.rows[0] });
  } catch (e) { return fail(c, 500, e.message); }
});

function clientIpSafe(c) { return c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || null; }

router.post('/login', async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { username, password } = body || {};
    const ip = clientIpSafe(c);
    const key = `${username || ''}|${ip || ''}`;
    const locked = checkLock(key);
    if (locked) return fail(c, 429, 'too many attempts, try later');
    const r = await query(c.env, 'SELECT * FROM admins WHERE username=$1', [username]);
    if (!r.rowCount) { recordFailure(key); return fail(c, 401, 'invalid credentials'); }
    const admin = r.rows[0];
    if (!verifyPassword(password, admin.password_hash)) { recordFailure(key); return fail(c, 401, 'invalid credentials'); }
    clearAttempts(key);
    await query(c.env, 'UPDATE admins SET last_login_at=now() WHERE id=$1', [admin.id]);
    await audit(c.env, admin.id, 'admin_login', 'admin', admin.id, null, ip);
    const token = await signToken(c.env, { sub: admin.id, username: admin.username, role: admin.role });
    return ok(c, { token, admin: { id: admin.id, username: admin.username } });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/me', requireAdmin(), async (c) => {
  const admin = c.get('admin');
  const r = await query(c.env, 'SELECT id, username, role, created_at, last_login_at FROM admins WHERE id=$1', [admin.sub]);
  return ok(c, { admin: r.rows[0] });
});

router.get('/dashboard', requireAdmin(), async (c) => {
  try {
    const [
      totalCustomers, activeCustomers, pendingReqs, expiredSubs, expiringSoon, suspended, primaryDevices, secondaryDevices, revoked
    ] = await Promise.all([
      query(c.env, 'SELECT count(*)::int AS c FROM customers'),
      query(c.env, "SELECT count(*)::int AS c FROM licenses WHERE status IN ('active','expiring_soon')"),
      query(c.env, "SELECT count(*)::int AS c FROM activation_requests WHERE status='pending'"),
      query(c.env, "SELECT count(*)::int AS c FROM licenses WHERE status='expired'"),
      query(c.env, "SELECT count(*)::int AS c FROM licenses WHERE status='expiring_soon'"),
      query(c.env, "SELECT count(*)::int AS c FROM licenses WHERE status='suspended'"),
      query(c.env, "SELECT count(*)::int AS c FROM devices WHERE device_role='primary'"),
      query(c.env, "SELECT count(*)::int AS c FROM devices WHERE device_role='secondary'"),
      query(c.env, "SELECT count(*)::int AS c FROM licenses WHERE status='revoked'"),
    ]);
    return ok(c, {
      stats: {
        totalCustomers: totalCustomers.rows[0].c,
        activeCustomers: activeCustomers.rows[0].c,
        pendingRequests: pendingReqs.rows[0].c,
        expiredSubscriptions: expiredSubs.rows[0].c,
        expiringSoon: expiringSoon.rows[0].c,
        suspended: suspended.rows[0].c,
        revoked: revoked.rows[0].c,
        primaryDevices: primaryDevices.rows[0].c,
        secondaryDevices: secondaryDevices.rows[0].c,
      }
    });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/audit', requireAdmin(), async (c) => {
  const r = await query(c.env, 'SELECT * FROM audit_logs ORDER BY created_at DESC LIMIT 100');
  return ok(c, { logs: r.rows });
});

export default router;
