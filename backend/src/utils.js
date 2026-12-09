import { randomBytes } from 'crypto';
import { query } from './db.js';

export function genCode(prefix = 'SP') {
  const chars = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
  let out = prefix + '-';
  for (let g = 0; g < 2; g++) {
    for (let i = 0; i < 4; i++) out += chars[Math.floor(Math.random() * chars.length)];
    if (g === 0) out += '-';
  }
  return out;
}

export function genCustomerCode() {
  return 'CUST-' + randomBytes(4).toString('hex').toUpperCase();
}

export function addMonths(date, months) {
  const d = new Date(date);
  const day = d.getDate();
  d.setMonth(d.getMonth() + months);
  if (d.getDate() < day) d.setDate(0);
  return d;
}

export async function audit(adminId, action, targetType, targetId, metadata, ip) {
  await query(
    `INSERT INTO audit_logs (admin_id, action, target_type, target_id, metadata, ip) VALUES ($1,$2,$3,$4,$5,$6)`,
    [adminId || null, action, targetType || null, targetId || null, metadata ? JSON.stringify(metadata) : null, ip || null]
  );
}

export function ok(res, data) { res.json({ ok: true, ...data }); }
export function fail(res, status, msg) { res.status(status).json({ ok: false, error: msg }); }