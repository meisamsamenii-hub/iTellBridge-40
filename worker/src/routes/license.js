import { Hono } from 'hono';
import { query } from '../db.js';
import { requireAdmin, requireDevice, signDeviceToken } from '../auth.js';
import { audit, ok, fail, addMonths } from '../utils.js';
import { loadCustomer, sendWebhook, WEBHOOK_EVENTS } from '../webhooks.js';

const router = new Hono();

function requireDeviceMiddleware() { return requireDevice(); }

router.post('/token', async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { deviceUid, installationId } = body || {};
    const dev = await query(c.env, 'SELECT * FROM devices WHERE device_uid=$1', [deviceUid]);
    if (!dev.rowCount) return fail(c, 404, 'device not found');
    const d = dev.rows[0];
    if (d.status !== 'active') return fail(c, 403, 'device not active');
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE primary_device_id=$1 ORDER BY created_at DESC LIMIT 1', [d.id]);
    const license = lic.rows[0] || null;
    const token = await signDeviceToken(c.env, {
      deviceUid: d.device_uid, deviceId: d.id, customerId: d.customer_id,
      licenseId: license ? license.id : null, role: d.device_role,
    });
    return ok(c, { token, device: d, license });
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/status', requireDevice(), async (c) => {
  try {
    const devPayload = c.get('device');
    const d = await query(c.env, 'SELECT * FROM devices WHERE device_uid=$1', [devPayload.deviceUid]);
    if (!d.rowCount) return fail(c, 404, 'device not found');
    const device = d.rows[0];
    if (device.status === 'suspended' || device.status === 'revoked' || device.status === 'removed') {
      await query(c.env, 'UPDATE devices SET last_seen_at=now() WHERE id=$1', [device.id]);
      return ok(c, { status: device.status.toUpperCase(), licenseVersion: 0, revoked: true, message: 'دسترسی Samen Pro برای این دستگاه توسط مدیر غیرفعال شده است. برای فعال‌سازی مجدد با پشتیبانی تماس بگیرید.' });
    }
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [devPayload.licenseId]);
    if (!lic.rowCount) return fail(c, 404, 'license not found');
    const license = lic.rows[0];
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
      await query(c.env, 'UPDATE licenses SET status=$1, updated_at=now() WHERE id=$2', [status, license.id]);
      license.status = status;
    }
    await query(c.env, 'UPDATE devices SET last_seen_at=now() WHERE id=$1', [device.id]);
    const warnings = [];
    if (!license.is_permanent && license.ends_at) {
      const msLeft = new Date(license.ends_at).getTime() - now.getTime();
      if (msLeft <= 0) warnings.push('expired');
      else if (msLeft <= 1 * 24 * 60 * 60 * 1000) warnings.push('1day');
      else if (msLeft <= 3 * 24 * 60 * 60 * 1000) warnings.push('3day');
      else if (msLeft <= 7 * 24 * 60 * 60 * 1000) warnings.push('7day');
    }
    const usable = ['active','expiring_soon'].includes(license.status);
    return ok(c, {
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
  } catch (e) { return fail(c, 500, e.message); }
});

// Admin: suspend
router.post('/:id/suspend', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { reason } = body || {};
    const id = c.req.param('id');
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [id]);
    if (!lic.rowCount) return fail(c, 404, 'not found');
    await query(c.env, "UPDATE licenses SET status='suspended', suspended_reason=$1, license_version=license_version+1, updated_at=now() WHERE id=$2", [reason || null, id]);
    await query(c.env, "UPDATE devices SET status='suspended' WHERE id=$1", [lic.rows[0].primary_device_id]);
    await query(c.env, `INSERT INTO license_events (license_id, event_type, actor, reason) VALUES ($1,'suspended',$2,$3)`, [id, c.get('admin').username, reason || null]);
    await audit(c.env, c.get('admin').sub, 'suspend_license', 'license', id, { reason }, clientIp(c));
    await sendWebhook(c.env, WEBHOOK_EVENTS.licenseSuspended, await loadCustomer(c.env, lic.rows[0].customer_id), {
      licenseId: id,
      reason: reason || null,
    });
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

// Admin: revoke
router.post('/:id/revoke', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { reason } = body || {};
    const id = c.req.param('id');
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [id]);
    if (!lic.rowCount) return fail(c, 404, 'not found');
    await query(c.env, "UPDATE licenses SET status='revoked', revoked_reason=$1, revoked_at=now(), revoked_by=$2, license_version=license_version+1, updated_at=now() WHERE id=$3", [reason || null, c.get('admin').sub, id]);
    await query(c.env, "UPDATE devices SET status='revoked' WHERE id=$1", [lic.rows[0].primary_device_id]);
    await query(c.env, `INSERT INTO license_events (license_id, event_type, actor, reason) VALUES ($1,'revoked',$2,$3)`, [id, c.get('admin').username, reason || null]);
    await audit(c.env, c.get('admin').sub, 'revoke_license', 'license', id, { reason }, clientIp(c));
    await sendWebhook(c.env, WEBHOOK_EVENTS.licenseRevoked, await loadCustomer(c.env, lic.rows[0].customer_id), {
      licenseId: id,
      reason: reason || null,
    });
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

// Admin: reactivate
router.post('/:id/reactivate', requireAdmin(), async (c) => {
  try {
    const id = c.req.param('id');
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [id]);
    if (!lic.rowCount) return fail(c, 404, 'not found');
    const l = lic.rows[0];
    let status = 'active';
    if (!l.is_permanent && l.ends_at && new Date(l.ends_at) < new Date()) status = 'expired';
    if (l.starts_at && new Date(l.starts_at) > new Date()) status = 'scheduled';
    await query(c.env, "UPDATE licenses SET status=$1, suspended_reason=NULL, revoked_reason=NULL, revoked_at=NULL, revoked_by=NULL, license_version=license_version+1, updated_at=now() WHERE id=$2", [status, id]);
    await query(c.env, "UPDATE devices SET status='active' WHERE id=$1", [l.primary_device_id]);
    await query(c.env, `INSERT INTO license_events (license_id, event_type, actor) VALUES ($1,'reactivated',$2)`, [id, c.get('admin').username]);
    await audit(c.env, c.get('admin').sub, 'reactivate_license', 'license', id, null, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

// Admin: renew
router.post('/:id/renew', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { months, isPermanent, fromExpiry, customEnd, startsAt } = body || {};
    const id = c.req.param('id');
    const lic = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [id]);
    if (!lic.rowCount) return fail(c, 404, 'not found');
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
    await query(c.env,
      `UPDATE licenses SET is_permanent=$1, ends_at=$2, starts_at=COALESCE($3, starts_at), status='active', license_version=license_version+1, updated_at=now() WHERE id=$4`,
      [permanent, newEnds, startsAt ? new Date(startsAt) : null, id]
    );
    await query(c.env, `INSERT INTO subscription_history (license_id, action, old_ends_at, new_ends_at, actor) VALUES ($1,$2,$3,$4,$5)`,
      [id, 'renew', oldEnds, newEnds, c.get('admin').username]);
    await query(c.env, `INSERT INTO license_events (license_id, event_type, actor, metadata) VALUES ($1,'renewed',$2,$3)`,
      [id, c.get('admin').username, JSON.stringify({ months, isPermanent, fromExpiry, customEnd })]);
    await audit(c.env, c.get('admin').sub, 'renew_license', 'license', id, { oldEnds, newEnds }, clientIp(c));
    await sendWebhook(c.env, WEBHOOK_EVENTS.licenseRenewed, await loadCustomer(c.env, lic.rows[0].customer_id), {
      licenseId: id,
      previousEndsAt: oldEnds,
      endsAt: newEnds,
      isPermanent: permanent,
    });
    return ok(c, { oldEnds, newEnds });
  } catch (e) { return fail(c, 500, e.message); }
});

// Admin: list
router.get('/list', requireAdmin(), async (c) => {
  const r = await query(c.env, `SELECT l.*, c.customer_code, c.name FROM licenses l JOIN customers c ON c.id=l.customer_id ORDER BY l.created_at DESC LIMIT 200`);
  return ok(c, { licenses: r.rows });
});

router.get('/:id', requireAdmin(), async (c) => {
  const id = c.req.param('id');
  const r = await query(c.env, 'SELECT * FROM licenses WHERE id=$1', [id]);
  if (!r.rowCount) return fail(c, 404, 'not found');
  return ok(c, { license: r.rows[0] });
});

function clientIp(c) { return c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || null; }

export default router;
