import express from 'express';
import { query } from '../db.js';
import { hashPassword, verifyPassword, signToken, requireAdmin } from '../auth.js';
import { audit, ok, fail } from '../utils.js';

const router = express.Router();

// One-time bootstrap: requires BOOTSTRAP_SECRET header
router.post('/bootstrap', async (req, res) => {
  try {
    const secret = req.headers['x-bootstrap-secret'];
    if (!process.env.BOOTSTRAP_SECRET || secret !== process.env.BOOTSTRAP_SECRET) {
      return fail(res, 403, 'forbidden');
    }
    const { username, password } = req.body || {};
    if (!username || !password) return fail(res, 400, 'username and password required');
    const exists = await query('SELECT 1 FROM admins LIMIT 1');
    if (exists.rowCount > 0) return fail(res, 409, 'admin already exists');
    const hash = hashPassword(password);
    const r = await query('INSERT INTO admins (username, password_hash) VALUES ($1,$2) RETURNING id, username', [username, hash]);
    await audit(r.rows[0].id, 'admin_bootstrap', 'admin', r.rows[0].id, null, req.ip);
    ok(res, { admin: r.rows[0] });
  } catch (e) { fail(res, 500, e.message); }
});

router.post('/login', async (req, res) => {
  try {
    const { username, password } = req.body || {};
    const r = await query('SELECT * FROM admins WHERE username=$1', [username]);
    if (!r.rowCount) return fail(res, 401, 'invalid credentials');
    const admin = r.rows[0];
    if (!verifyPassword(password, admin.password_hash)) return fail(res, 401, 'invalid credentials');
    await query('UPDATE admins SET last_login_at=now() WHERE id=$1', [admin.id]);
    await audit(admin.id, 'admin_login', 'admin', admin.id, null, req.ip);
    const token = signToken({ sub: admin.id, username: admin.username, role: admin.role });
    ok(res, { token, admin: { id: admin.id, username: admin.username } });
  } catch (e) { fail(res, 500, e.message); }
});

router.get('/me', requireAdmin, async (req, res) => {
  const r = await query('SELECT id, username, role, created_at, last_login_at FROM admins WHERE id=$1', [req.admin.sub]);
  ok(res, { admin: r.rows[0] });
});

router.get('/dashboard', requireAdmin, async (req, res) => {
  try {
    const [
      totalCustomers, activeCustomers, pendingReqs, expiredSubs, expiringSoon, suspended, primaryDevices, secondaryDevices
    ] = await Promise.all([
      query('SELECT count(*)::int AS c FROM customers'),
      query("SELECT count(*)::int AS c FROM licenses WHERE status IN ('active','expiring_soon')"),
      query("SELECT count(*)::int AS c FROM activation_requests WHERE status='pending'"),
      query("SELECT count(*)::int AS c FROM licenses WHERE status='expired'"),
      query("SELECT count(*)::int AS c FROM licenses WHERE status='expiring_soon'"),
      query("SELECT count(*)::int AS c FROM licenses WHERE status='suspended'"),
      query("SELECT count(*)::int AS c FROM devices WHERE device_role='primary'"),
      query("SELECT count(*)::int AS c FROM devices WHERE device_role='secondary'"),
    ]);
    const revoked = await query("SELECT count(*)::int AS c FROM licenses WHERE status='revoked'");
    ok(res, {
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
  } catch (e) { fail(res, 500, e.message); }
});

router.get('/audit', requireAdmin, async (req, res) => {
  const r = await query('SELECT * FROM audit_logs ORDER BY created_at DESC LIMIT 100');
  ok(res, { logs: r.rows });
});

export default router;