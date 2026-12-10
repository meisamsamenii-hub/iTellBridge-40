import express from 'express';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { verifyDeviceToken, signDeviceToken } from '../auth.js';
import { audit, ok, fail, addMonths } from '../utils.js';

const router = express.Router();

function requireDevice(req, res, next) {
  const h = req.headers.authorization || '';
  const token = h.startsWith('Bearer ') ? h.slice(7) : null;
  const payload = token ? verifyDeviceToken(token) : null;
  if (!payload) return res.status(401).json({ error: 'unauthorized' });
  req.device = payload;
  next();
}

// Issue device token after approval
router.post('/token', async (req, res) => {
  try {
    const { deviceUid, installationId } = req.body || {};
    const dev = await query('SELECT * FROM devices WHERE device_uid=$1', [deviceUid]);
    if (!dev.rowCount) return fail(res, 404, 'device not found');
    const d = dev.rows[0];
    if (d.status !== 'active') return fail(res, 403, 'device not active');
    const lic = await query('SELECT * FROM licenses WHERE primary_device_id=$1 ORDER BY created_at DESC LIMIT 1', [d.id]);
    const license = lic.rows[0];
    const token = signDeviceToken({
      deviceUid: d.device_uid, deviceId: d.id, customerId: d.customer_id,
      licenseId: license ? license.id : null, role: d.device_role,
    });
    ok(res, { token, device: d, license: license || null });
  } catch (e) { fail(res, 500, e.message); }
});

// Device checks license status
router.get('/status', requireDevice, async (req, res) => {
  try {
    const d = await query('SELECT * FROM devices WHERE device_uid=$1', [req.device.deviceUid]);
    if (!d.rowCount) return fail(res, 404, 'device not found');
    const device = d.rows[0];
    if (device.status === 'suspended' || device.status === 'revoked' || device.status === 'removed') {
      await query('UPDATE devices SET last_seen_at=now() WHERE id=$1', [device.id]);
      return ok(res, { status: device.status.toUpperCase(), licenseVersion: 0, revoked: true, message: 'دسترسی Samen Pro برای این دستگاه توسط مدیر غیرفعال شده است. برای فعال‌سازی مجدد با پشتیبانی تماس بگیرید.' });
    }
    const lic = await query('SELECT * FROM licenses WHERE id=$1', [req.device.licenseId]);
    if (!lic.rowCount) return fail(res, 404, 'license not found');
    const license = lic.rows[0];
    // recompute status based on dates
    let status = license.status;
    const now = new Date();
    if (!license.is_permanent && license.ends_at) {
      const ends = new Date(license.ends_at);
      const msLeft = ends.getTime() - now.getTime();
      if (msLeft <= 0) status = 'expired';
      else if (msLeft <= 7 * 24 * 60 * 60 * 1000) status = 'expiring_soon';
      else if (license.starts_at && new Date(license.starts_at) > now) status = 'scheduled';
      else if (status !== 'suspended' && status !== 'revoked') status = 'active';
    } else {
      if (license.starts_at && new Date(license.starts_at) > now) status = 'scheduled';
      else if (status !== 'suspended' && status !== 'revoked' && status !== 'expired') status = 'active';
    }
    if (status !== license.status) {
      await query('UPDATE licenses SET status=$1, updated_at=now() WHERE id=$2', [status, license.id]);
      license.status = status;
    }
    await query('UPDATE devices SET last_seen_at=now() WHERE id=$1', [device.id]);
    // warnings
    const warnings = [];
    if (!license.is_permanent && license.ends_at) {
      const msLeft = new Date(license.ends_at).getTime() - now.getTime();
      if (msLeft <= 0) warnings.push('expired');
      else if (msLeft <= 1 * 24 * 60 * 60 * 1000) warnings.push('1day');
      else if (msLeft <= 3 * 24 * 60 * 60 * 1000) warnings.push('3day');
      else if (msLeft <= 7 * 24 * 60 * 60 * 1000) warnings.push('7day');
    }
    const usable = ['active','expiring_soon'].includes(license.status);
    ok(res, {
      status: license.status.toUpperCase(),
      licenseVersion: license.license_version,
      usable,
      isPermanent: license.is_permanent,
      startsAt: license.starts_at,
      endsAt: license.ends_at,
      warnings,
      message: usable ? '' : (license.status === 'revoked' || license.status === 'suspended'
        ? 'دسترسی Samen Pro برای این دستگاه توسط مدیر غیرفعال شده است. برای فعال‌سازی مجدد با پشتیبانی تماس بگیرید.'
        : 'اشتراک شما منقضی شده است.'),
    });
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: suspend
router.post('/:id/suspend', requireAdmin, async (req, res) => {
  try {
    const { reason } = req.body || {};
    const lic = await query('SELECT * FROM licenses WHERE id=$1', [req.params.id]);
    if (!lic.rowCount) return fail(res, 404, 'not found');
    await query("UPDATE licenses SET status='suspended', suspended_reason=$1, license_version=license_version+1, updated_at=now() WHERE id=$2", [reason || null, req.params.id]);
    // suspend primary device
    await query("UPDATE devices SET status='suspended' WHERE id=$1", [lic.rows[0].primary_device_id]);
    await query(`INSERT INTO license_events (license_id, event_type, actor, reason) VALUES ($1,'suspended',$2,$3)`, [req.params.id, req.admin.username, reason || null]);
    await audit(req.admin.sub, 'suspend_license', 'license', req.params.id, { reason }, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: revoke
router.post('/:id/revoke', requireAdmin, async (req, res) => {
  try {
    const { reason } = req.body || {};
    const lic = await query('SELECT * FROM licenses WHERE id=$1', [req.params.id]);
    if (!lic.rowCount) return fail(res, 404, 'not found');
    await query("UPDATE licenses SET status='revoked', revoked_reason=$1, revoked_at=now(), revoked_by=$2, license_version=license_version+1, updated_at=now() WHERE id=$3", [reason || null, req.admin.sub, req.params.id]);
    await query("UPDATE devices SET status='revoked' WHERE id=$1", [lic.rows[0].primary_device_id]);
    await query(`INSERT INTO license_events (license_id, event_type, actor, reason) VALUES ($1,'revoked',$2,$3)`, [req.params.id, req.admin.username, reason || null]);
    await audit(req.admin.sub, 'revoke_license', 'license', req.params.id, { reason }, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: reactivate
router.post('/:id/reactivate', requireAdmin, async (req, res) => {
  try {
    const lic = await query('SELECT * FROM licenses WHERE id=$1', [req.params.id]);
    if (!lic.rowCount) return fail(res, 404, 'not found');
    const l = lic.rows[0];
    // determine status
    let status = 'active';
    if (!l.is_permanent && l.ends_at && new Date(l.ends_at) < new Date()) status = 'expired';
    if (l.starts_at && new Date(l.starts_at) > new Date()) status = 'scheduled';
    await query("UPDATE licenses SET status=$1, suspended_reason=NULL, revoked_reason=NULL, revoked_at=NULL, revoked_by=NULL, license_version=license_version+1, updated_at=now() WHERE id=$2", [status, req.params.id]);
    await query("UPDATE devices SET status='active' WHERE id=$1", [l.primary_device_id]);
    await query(`INSERT INTO license_events (license_id, event_type, actor) VALUES ($1,'reactivated',$2)`, [req.params.id, req.admin.username]);
    await audit(req.admin.sub, 'reactivate_license', 'license', req.params.id, null, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: renew subscription
router.post('/:id/renew', requireAdmin, async (req, res) => {
  try {
    const { months, isPermanent, fromExpiry, customEnd, startsAt } = req.body || {};
    const lic = await query('SELECT * FROM licenses WHERE id=$1', [req.params.id]);
    if (!lic.rowCount) return fail(res, 404, 'not found');
    const l = lic.rows[0];
    const oldEnds = l.ends_at;
    let base = new Date();
    if (fromExpiry && l.ends_at && new Date(l.ends_at) > new Date()) base = new Date(l.ends_at);
    if (startsAt) base = new Date(startsAt);
    let newEnds = null;
    const permanent = isPermanent === true || (isPermanent === undefined && l.is_permanent);
    if (!permanent) {
      if (customEnd) newEnds = new Date(customEnd);
      else newEnds = addMonths(base, months || 1);
    }
    await query(
      `UPDATE licenses SET is_permanent=$1, ends_at=$2, starts_at=COALESCE($3, starts_at), status='active', license_version=license_version+1, updated_at=now() WHERE id=$4`,
      [permanent, newEnds, startsAt ? new Date(startsAt) : null, req.params.id]
    );
    await query(`INSERT INTO subscription_history (license_id, action, old_ends_at, new_ends_at, actor) VALUES ($1,$2,$3,$4,$5)`,
      [req.params.id, 'renew', oldEnds, newEnds, req.admin.username]);
    await query(`INSERT INTO license_events (license_id, event_type, actor, metadata) VALUES ($1,'renewed',$2,$3)`,
      [req.params.id, req.admin.username, JSON.stringify({ months, isPermanent, fromExpiry, customEnd })]);
    await audit(req.admin.sub, 'renew_license', 'license', req.params.id, { oldEnds, newEnds }, req.ip);
    ok(res, { oldEnds, newEnds });
  } catch (e) { fail(res, 500, e.message); }
});

// Admin: list licenses
router.get('/list', requireAdmin, async (req, res) => {
  const r = await query(`SELECT l.*, c.customer_code, c.name FROM licenses l JOIN customers c ON c.id=l.customer_id ORDER BY l.created_at DESC LIMIT 200`);
  ok(res, { licenses: r.rows });
});

router.get('/:id', requireAdmin, async (req, res) => {
  const r = await query('SELECT * FROM licenses WHERE id=$1', [req.params.id]);
  if (!r.rowCount) return fail(res, 404, 'not found');
  ok(res, { license: r.rows[0] });
});

export default router;