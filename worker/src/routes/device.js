import { Hono } from 'hono';
import { query } from '../db.js';
import { requireAdmin, requireDevice, signDeviceToken } from '../auth.js';
import { audit, ok, fail, genCode } from '../utils.js';

const router = new Hono();

router.post('/register-secondary', async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { pairingToken, deviceUid, installationId, model, androidVersion, appVersion } = body || {};
    if (!pairingToken || !deviceUid) return fail(c, 400, 'pairingToken and deviceUid required');
    const pairing = await query(c.env, 'SELECT * FROM device_pairings WHERE pairing_token=$1 AND status=$2', [pairingToken, 'active']);
    if (!pairing.rowCount) return fail(c, 403, 'invalid or revoked pairing token');
    const p = pairing.rows[0];
    const primaryDev = await query(c.env, 'SELECT * FROM devices WHERE id=$1', [p.primary_device_id]);
    if (!primaryDev.rowCount) return fail(c, 404, 'primary device not found');
    const primary = primaryDev.rows[0];
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE primary_device_id=$1 ORDER BY created_at DESC LIMIT 1', [primary.id]);
    if (!lic.rowCount) return fail(c, 404, 'license not found');
    const license = lic.rows[0];
    if (!['active','expiring_soon'].includes(license.status)) return fail(c, 403, 'primary license not active');

    const dev = await query(c.env,
      `INSERT INTO devices (customer_id, device_role, device_uid, installation_id, model, android_version, app_version, status)
       VALUES ($1,'secondary',$2,$3,$4,$5,$6,'active')
       ON CONFLICT (device_uid) DO UPDATE SET customer_id=EXCLUDED.customer_id, status='active', model=EXCLUDED.model
       RETURNING *`,
      [primary.customer_id, deviceUid, installationId || null, model || null, androidVersion || null, appVersion || null]
    );
    const secondary = dev.rows[0];
    await query(c.env, 'UPDATE device_pairings SET secondary_device_id=$1 WHERE id=$2', [secondary.id, p.id]);

    const token = await signDeviceToken(c.env, {
      deviceUid: secondary.device_uid, deviceId: secondary.id, customerId: secondary.customer_id,
      licenseId: license.id, role: 'secondary',
    });
    return ok(c, { device: secondary, license, token });
  } catch (e) { return fail(c, 500, e.message); }
});

router.post('/pairing/create', requireDevice(), async (c) => {
  try {
    const devPayload = c.get('device');
    if (devPayload.role !== 'primary') return fail(c, 403, 'only primary can create pairing');
    const dev = await query(c.env, 'SELECT * FROM devices WHERE device_uid=$1', [devPayload.deviceUid]);
    const primary = dev.rows[0];
    const token = genCode('PAIR') + '-' + Math.random().toString(36).slice(2, 8).toUpperCase();
    const pairing = await query(c.env,
      `INSERT INTO device_pairings (primary_device_id, secondary_device_id, pairing_token, status)
       VALUES ($1, $1, $2, 'active') RETURNING *`,
      [primary.id, token]
    );
    return ok(c, { pairing: pairing.rows[0], pairingToken: token });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/customer/:customerId', requireAdmin(), async (c) => {
  const customerId = c.req.param('customerId');
  const r = await query(c.env, 'SELECT * FROM devices WHERE customer_id=$1 ORDER BY created_at', [customerId]);
  return ok(c, { devices: r.rows });
});

router.post('/:id/revoke', requireAdmin(), async (c) => {
  try {
    const id = c.req.param('id');
    const dev = await query(c.env, 'SELECT * FROM devices WHERE id=$1', [id]);
    if (!dev.rowCount) return fail(c, 404, 'not found');
    await query(c.env, "UPDATE devices SET status='revoked' WHERE id=$1", [id]);
    await query(c.env, "UPDATE device_pairings SET status='revoked', revoked_at=now() WHERE secondary_device_id=$1", [id]);
    await audit(c.env, c.get('admin').sub, 'revoke_device', 'device', id, null, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

router.delete('/:id', requireAdmin(), async (c) => {
  try {
    const id = c.req.param('id');
    await query(c.env, "UPDATE devices SET status='removed', customer_id=NULL WHERE id=$1", [id]);
    await audit(c.env, c.get('admin').sub, 'remove_device', 'device', id, null, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

function clientIp(c) { return c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || null; }

export default router;
