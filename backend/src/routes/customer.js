import express from 'express';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { audit, ok, fail, genCustomerCode } from '../utils.js';

const router = express.Router();

router.get('/', requireAdmin, async (req, res) => {
  const { q, status } = req.query;
  let sql = `SELECT c.*, l.status AS license_status, l.ends_at, l.is_permanent, l.license_version
             FROM customers c LEFT JOIN licenses l ON l.customer_id=c.id
             ORDER BY c.created_at DESC LIMIT 500`;
  const r = await query(sql);
  let rows = r.rows;
  if (q) {
    const lower = String(q).toLowerCase();
    rows = rows.filter(x => (x.name||'').toLowerCase().includes(lower) || (x.customer_code||'').toLowerCase().includes(lower) || (x.phone||'').includes(lower));
  }
  if (status) rows = rows.filter(x => x.license_status === status);
  ok(res, { customers: rows });
});

router.get('/:id', requireAdmin, async (req, res) => {
  const c = await query('SELECT * FROM customers WHERE id=$1', [req.params.id]);
  if (!c.rowCount) return fail(res, 404, 'not found');
  const licenses = await query('SELECT * FROM licenses WHERE customer_id=$1 ORDER BY created_at DESC', [req.params.id]);
  const devices = await query('SELECT * FROM devices WHERE customer_id=$1', [req.params.id]);
  const history = await query('SELECT sh.* FROM subscription_history sh JOIN licenses l ON l.id=sh.license_id WHERE l.customer_id=$1 ORDER BY sh.created_at DESC', [req.params.id]);
  ok(res, { customer: c.rows[0], licenses: licenses.rows, devices: devices.rows, history: history.rows });
});

router.post('/', requireAdmin, async (req, res) => {
  try {
    const { name, phone, saleDate, saleAmount, note } = req.body || {};
    const code = genCustomerCode();
    const r = await query(
      `INSERT INTO customers (customer_code, name, phone, sale_date, sale_amount, note) VALUES ($1,$2,$3,$4,$5,$6) RETURNING *`,
      [code, name || null, phone || null, saleDate || null, saleAmount || null, note || null]
    );
    await audit(req.admin.sub, 'create_customer', 'customer', r.rows[0].id, null, req.ip);
    ok(res, { customer: r.rows[0] });
  } catch (e) { fail(res, 500, e.message); }
});

router.put('/:id', requireAdmin, async (req, res) => {
  try {
    const { name, phone, note } = req.body || {};
    await query('UPDATE customers SET name=COALESCE($1,name), phone=COALESCE($2,phone), note=COALESCE($3,note), updated_at=now() WHERE id=$4', [name, phone, note, req.params.id]);
    await audit(req.admin.sub, 'update_customer', 'customer', req.params.id, req.body, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

router.delete('/:id', requireAdmin, async (req, res) => {
  try {
    await query('DELETE FROM customers WHERE id=$1', [req.params.id]);
    await audit(req.admin.sub, 'delete_customer', 'customer', req.params.id, null, req.ip);
    ok(res, {});
  } catch (e) { fail(res, 500, e.message); }
});

router.get('/export/csv', requireAdmin, async (req, res) => {
  const r = await query(`SELECT c.customer_code, c.name, c.phone, c.sale_date, c.sale_amount, l.status, l.starts_at, l.ends_at, l.is_permanent FROM customers c LEFT JOIN licenses l ON l.customer_id=c.id ORDER BY c.created_at DESC`);
  const header = 'customer_code,name,phone,sale_date,sale_amount,status,starts_at,ends_at,is_permanent\n';
  const lines = r.rows.map(x => [x.customer_code, x.name, x.phone, x.sale_date, x.sale_amount, x.status, x.starts_at, x.ends_at, x.is_permanent].map(v => `"${(v==null?'':v)}"`).join(',')).join('\n');
  res.setHeader('Content-Type', 'text/csv');
  res.setHeader('Content-Disposition', 'attachment; filename="customers.csv"');
  res.send(header + lines);
});

export default router;