import express from 'express';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { verifyDeviceToken } from '../auth.js';
import { audit, ok, fail, genCode } from '../utils.js';

const router = express.Router();

function requireDevice(req, res, next) {
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : null;
  const payload = token ? verifyDeviceToken(token) : null;
  if (!payload) return res.status(401).json({ error: 'unauthorized' });
  req.device = payload;
  next();
}

// Register a secondary device (called by secondary phone after pairing approval)
router.post('/register-secondary', async (req, res) => {
  try {
    const { pairingToken, deviceUid, installationId, model, androidVersion, appVersion } = req.body || {};
    if (!pairingToken || !deviceUid) return fail(res, 400, 'pairingToken and deviceUid required');
    const pairing = await query('SELECT * FROM device_pairings WHERE pairing_token=$1 AND status=$2', [pairingToken, 'active']);
    if (!pairing.rowCount) return fail(res, 403, 'invalid or revoked pairing token');
    const p = pairing.rows[0];
    const primaryDev = await query('SELECT * FROM devices WHERE id=$1', [p.primary_device_id]);
    if (!primaryDev.rowCount) return fail(res, 404, 'primary device not found');
    const primary = primaryDev.rows[0];
    // license must be usable
    const lic = await query('SELECT * FROM licenses WHERE primary_device_id=$1 ORDER BY created_at DESC LIMIT 1', [primary.id]);
    if (!lic.rowCount) return fail(res, 404, 'license not found');
    const license = lic.rows[0];
    if (!['active','expiring_soon'].includes(license.status)) return fail(res, 403, 'primary license not active');

    // upsert secondary device
    const dev = await query(
      `INSERT INTO devices (customer_id, device_role, device_uid, installation_id, model, android_version, app_version, status)
       VALUES ($1,'secondary',$2,$3,$4,$5,$6,'active')
       ON CONFLICT (device_uid) DO UPDATE SET customer_id=EXCLUDED.customer_id, status='active', model=EXCLUDED.model
       RETURNING *`,
      [primary.customer_id, deviceUid, installationId || null, model || null, androidVersion || null, appVersion || null]
    );
    const secondary = dev.rows[0];
    // link pairing to secondary device
    await query('UPDATE device_pairings SET secondary_device_id=$1 WHERE id=$2', [secondary.id, p.id]);

    const token = (await import('../auth.js')).signDeviceToken({
      deviceUid: secondary.device_uid, deviceId: secondary.id, customerId: secondary.customer_id,
      licenseId: license.id, role: 'secondary',
    });
    ok(res, { device: secondary, license, token });
  } catch (e) { fail(res, 500, e.message); }
});

// Primary phone requests a pairing token for secondary
router.post('/pairing/create', requireDevice, async (req, res) => {
  try {
    if (req.device.role !== 'primary') return fail(res, 403, 'only primary can create pairing');
    const dev = await query('SELECT * FROM devices WHERE device_uid=$1', [req.device.deviceUid]);
    const primary = dev.rows[0];
    const token = genCode('PAIR') + '-' + Math.random().toString(36).slice(2, 8).toUpperCase();
    const pairing = await query(
      `INSERT INTO device_pairings (primary_device_id, secondary_device_id, pairing_token, status)
       VALUES ($1, $1, $2, 'active') RETURNING *`,
      [primary.id, token]
    );
    // secondary_device_id placeholder = primary; will be updated on registration. Fix: allow null? schema not null. Use primary as placeholder.
    ok(res, { pairing: pairing.rows[0], pairingToken: token });
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: list devices for customer
router.get('/customer/:customerId', requireAdmin, async (req, res) => {
  const r = await query('SELECT * FROM devices WHERE customer_id=$1 ORDER BY created_at', [req.params.customerId]);
  ok(res, { devices: r.rows });
});

// Admin: revoke secondary device
router.post('/:id/revoke', requireAdmin, async (req, res) => {
  try {
    const dev = await query('SELECT * FROM devices WHERE id=$1', [req.params.id]);
    if (!dev.rowCount) return fail(res, 404, 'not found');
    await query("UPDATE devices SET status='revoked' WHERE id=$1", [req.params.id]);
    await query("UPDATE device_pairings SET status='revoked', revoked_at=now() WHERE secondary_device_id=$1", [req.params.id]);
    await audit(req.admin.sub, 'revoke_device', 'device', req.params.id, null, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: remove secondary device (detach)
router.delete('/:id', requireAdmin, async (req, res) => {
  try {
    await query("UPDATE devices SET status='removed', customer_id=NULL WHERE id=$1", [req.params.id]);
    await audit(req.admin.sub, 'remove_device', 'device', req.params.id, null, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

export default router;