import express from 'express';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { genCode, addMonths, audit, ok, fail } from '../utils.js';
import jwt from 'jsonwebtoken';

const router = express.Router();

// Device creates an activation request (primary phone)
router.post('/request', async (req, res) => {
  try {
    const { installationId, deviceUid, model, androidVersion, appVersion } = req.body || {};
    if (!installationId || !deviceUid) return fail(res, 400, 'installationId and deviceUid required');
    // reuse existing pending request for same device/installation
    const existing = await query(
      `SELECT * FROM activation_requests WHERE device_uid=$1 AND status='pending' AND expires_at > now() ORDER BY created_at DESC LIMIT 1`,
      [deviceUid]
    );
    if (existing.rowCount) return ok(res, { request: existing.rows[0] });
    const code = genCode('SP');
    const expires = new Date(Date.now() + 24 * 60 * 60 * 1000);
    const r = await query(
      `INSERT INTO activation_requests (request_code, installation_id, device_uid, model, android_version, app_version, expires_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7) RETURNING *`,
      [code, installationId, deviceUid, model || null, androidVersion || null, appVersion || null, expires]
    );
    ok(res, { request: r.rows[0] });
  } catch (e) { fail(res, 500, e.message); }
});

router.get('/status/:code', async (req, res) => {
  try {
    const r = await query('SELECT * FROM activation_requests WHERE request_code=$1', [req.params.code]);
    if (!r.rowCount) return fail(res, 404, 'not found');
    const ar = r.rows[0];
    // if approved, find device token
    if (ar.status === 'approved') {
      const dev = await query('SELECT * FROM devices WHERE device_uid=$1', [ar.device_uid]);
      const lic = await query('SELECT * FROM licenses WHERE customer_id=$1 ORDER BY created_at DESC LIMIT 1', [ar.customer_id]);
      return ok(res, { request: ar, device: dev.rows[0] || null, license: lic.rows[0] || null });
    }
    ok(res, { request: ar });
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: list pending
router.get('/pending', requireAdmin, async (req, res) => {
  const r = await query("SELECT * FROM activation_requests WHERE status='pending' ORDER BY created_at DESC");
  ok(res, { requests: r.rows });
});

router.get('/all', requireAdmin, async (req, res) => {
  const r = await query('SELECT * FROM activation_requests ORDER BY created_at DESC LIMIT 200');
  ok(res, { requests: r.rows });
});

// Admin approve: creates customer, device, license with subscription
router.post('/:id/approve', requireAdmin, async (req, res) => {
  try {
    const { subscriptionMonths, isPermanent, startsNow, startDate, customerName, customerPhone, saleAmount, note } = req.body || {};
    const ar = await query('SELECT * FROM activation_requests WHERE id=$1', [req.params.id]);
    if (!ar.rowCount) return fail(res, 404, 'not found');
    const reqRow = ar.rows[0];
    if (reqRow.status !== 'pending') return fail(res, 400, 'not pending');

    // create customer
    const code = (await import('../utils.js')).genCustomerCode();
    const cust = await query(
      `INSERT INTO customers (customer_code, name, phone, sale_date, sale_amount, subscription_type, note)
       VALUES ($1,$2,$3,CURRENT_DATE,$4,$5,$6) RETURNING *`,
      [code, customerName || null, customerPhone || null, saleAmount || null, isPermanent ? 'permanent' : `${subscriptionMonths || 1}m`, note || null]
    );
    const customer = cust.rows[0];

    // device
    const dev = await query(
      `INSERT INTO devices (customer_id, device_role, device_uid, installation_id, model, android_version, app_version, status)
       VALUES ($1,'primary',$2,$3,$4,$5,$6,'active')
       ON CONFLICT (device_uid) DO UPDATE SET customer_id=EXCLUDED.customer_id, status='active', model=EXCLUDED.model
       RETURNING *`,
      [customer.id, reqRow.device_uid, reqRow.installation_id, reqRow.model, reqRow.android_version, reqRow.app_version]
    );
    const device = dev.rows[0];

    // license dates
    let startsAt = startsNow === false && startDate ? new Date(startDate) : new Date();
    let endsAt = null;
    const permanent = !!isPermanent;
    if (!permanent) {
      const months = subscriptionMonths || 1;
      endsAt = addMonths(startsAt, months);
    }
    const status = startsAt > new Date() ? 'scheduled' : 'active';
    const lic = await query(
      `INSERT INTO licenses (customer_id, primary_device_id, status, starts_at, ends_at, is_permanent)
       VALUES ($1,$2,$3,$4,$5,$6) RETURNING *`,
      [customer.id, device.id, status, startsAt, endsAt, permanent]
    );
    const license = lic.rows[0];

    await query("UPDATE activation_requests SET status='approved', customer_id=$1 WHERE id=$2", [customer.id, reqRow.id]);
    await query(`INSERT INTO license_events (license_id, event_type, actor, metadata) VALUES ($1,'created',$2,$3)`,
      [license.id, req.admin.username, JSON.stringify({ subscriptionMonths, isPermanent, startsAt, endsAt })]);
    await audit(req.admin.sub, 'approve_activation', 'activation_request', reqRow.id, { customerId: customer.id, licenseId: license.id }, req.ip);
    ok(res, { customer, device, license });
  } catch (e) { fail(res, 500, e.message); }
});

router.post('/:id/reject', requireAdmin, async (req, res) => {
  try {
    const { reason } = req.body || {};
    await query("UPDATE activation_requests SET status='rejected' WHERE id=$1", [req.params.id]);
    await audit(req.admin.sub, 'reject_activation', 'activation_request', req.params.id, { reason }, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

export default router;