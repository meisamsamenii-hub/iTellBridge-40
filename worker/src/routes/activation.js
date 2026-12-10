import { Hono } from 'hono';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { genCode, genCustomerCode, addMonths, audit, ok, fail } from '../utils.js';
import { sendWebhook, WEBHOOK_EVENTS } from '../webhooks.js';

const router = new Hono();

router.post('/request', async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { installationId, deviceUid, model, androidVersion, appVersion } = body || {};
    if (!installationId || !deviceUid) return fail(c, 400, 'installationId and deviceUid required');
    const existing = await query(c.env,
      `SELECT * FROM activation_requests WHERE device_uid=$1 AND status='pending' AND expires_at > now() ORDER BY created_at DESC LIMIT 1`,
      [deviceUid]
    );
    if (existing.rowCount) return ok(c, { request: existing.rows[0] });
    const code = genCode('SP');
    const expires = new Date(Date.now() + 24 * 60 * 60 * 1000);
    const r = await query(c.env,
      `INSERT INTO activation_requests (request_code, installation_id, device_uid, model, android_version, app_version, expires_at)
       VALUES ($1,$2,$3,$4,$5,$6,$7) RETURNING *`,
      [code, installationId, deviceUid, model || null, androidVersion || null, appVersion || null, expires]
    );
    return ok(c, { request: r.rows[0] });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/status/:code', async (c) => {
  try {
    const code = c.req.param('code');
    const r = await query(c.env, 'SELECT * FROM activation_requests WHERE request_code=$1', [code]);
    if (!r.rowCount) return fail(c, 404, 'not found');
    const ar = r.rows[0];
    if (ar.status === 'approved') {
      const dev = await query(c.env, 'SELECT * FROM devices WHERE device_uid=$1', [ar.device_uid]);
      const lic = await query(c.env, 'SELECT * FROM licenses WHERE customer_id=$1 ORDER BY created_at DESC LIMIT 1', [ar.customer_id]);
      return ok(c, { request: ar, device: dev.rows[0] || null, license: lic.rows[0] || null });
    }
    return ok(c, { request: ar });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/pending', requireAdmin(), async (c) => {
  const r = await query(c.env, "SELECT * FROM activation_requests WHERE status='pending' ORDER BY created_at DESC");
  return ok(c, { requests: r.rows });
});

router.get('/all', requireAdmin(), async (c) => {
  const r = await query(c.env, 'SELECT * FROM activation_requests ORDER BY created_at DESC LIMIT 200');
  return ok(c, { requests: r.rows });
});

router.post('/:id/approve', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { subscriptionMonths, isPermanent, startsNow, startDate, customerName, customerPhone, saleAmount, note } = body || {};
    const id = c.req.param('id');
    const ar = await query(c.env, 'SELECT * FROM activation_requests WHERE id=$1', [id]);
    if (!ar.rowCount) return fail(c, 404, 'not found');
    const reqRow = ar.rows[0];
    if (reqRow.status !== 'pending') return fail(c, 400, 'not pending');

    const code = genCustomerCode();
    const cust = await query(c.env,
      `INSERT INTO customers (customer_code, name, phone, sale_date, sale_amount, subscription_type, note)
       VALUES ($1,$2,$3,CURRENT_DATE,$4,$5,$6) RETURNING *`,
      [code, customerName || null, customerPhone || null, saleAmount || null, isPermanent ? 'permanent' : `${subscriptionMonths || 1}m`, note || null]
    );
    const customer = cust.rows[0];

    const dev = await query(c.env,
      `INSERT INTO devices (customer_id, device_role, device_uid, installation_id, model, android_version, app_version, status)
       VALUES ($1,'primary',$2,$3,$4,$5,$6,'active')
       ON CONFLICT (device_uid) DO UPDATE SET customer_id=EXCLUDED.customer_id, status='active', model=EXCLUDED.model
       RETURNING *`,
      [customer.id, reqRow.device_uid, reqRow.installation_id, reqRow.model, reqRow.android_version, reqRow.app_version]
    );
    const device = dev.rows[0];

    let startsAt = startsNow === false && startDate ? new Date(startDate) : new Date();
    let endsAt = null;
    const permanent = !!isPermanent;
    if (!permanent) {
      const months = subscriptionMonths || 1;
      endsAt = addMonths(startsAt, months);
    }
    const status = startsAt > new Date() ? 'scheduled' : 'active';
    const lic = await query(c.env,
      `INSERT INTO licenses (customer_id, primary_device_id, status, starts_at, ends_at, is_permanent)
       VALUES ($1,$2,$3,$4,$5,$6) RETURNING *`,
      [customer.id, device.id, status, startsAt, endsAt, permanent]
    );
    const license = lic.rows[0];

    await query(c.env, "UPDATE activation_requests SET status='approved', customer_id=$1 WHERE id=$2", [customer.id, reqRow.id]);
    await query(c.env, `INSERT INTO license_events (license_id, event_type, actor, metadata) VALUES ($1,'created',$2,$3)`,
      [license.id, c.get('admin').username, JSON.stringify({ subscriptionMonths, isPermanent, startsAt, endsAt })]);
    await audit(c.env, c.get('admin').sub, 'approve_activation', 'activation_request', reqRow.id, { customerId: customer.id, licenseId: license.id }, clientIp(c));
    await sendWebhook(c.env, WEBHOOK_EVENTS.licenseCreated, customer, {
      customerCode: customer.customer_code,
      licenseId: license.id,
      status: license.status,
      startsAt: license.starts_at,
      endsAt: license.ends_at,
      isPermanent: license.is_permanent,
    });
    return ok(c, { customer, device, license });
  } catch (e) { return fail(c, 500, e.message); }
});

router.post('/:id/reject', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { reason } = body || {};
    const id = c.req.param('id');
    await query(c.env, "UPDATE activation_requests SET status='rejected' WHERE id=$1", [id]);
    await audit(c.env, c.get('admin').sub, 'reject_activation', 'activation_request', id, { reason }, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

function clientIp(c) { return c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || null; }

export default router;
