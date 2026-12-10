import { Hono } from 'hono';
import { query } from '../db.js';
import { requireAdmin } from '../auth.js';
import { audit, ok, fail, genCustomerCode } from '../utils.js';

const router = new Hono();

router.get('/', requireAdmin(), async (c) => {
  const q = c.req.query('q');
  const status = c.req.query('status');
  const r = await query(c.env, `SELECT c.*, l.status AS license_status, l.ends_at, l.is_permanent, l.license_version
             FROM customers c LEFT JOIN licenses l ON l.customer_id=c.id
             ORDER BY c.created_at DESC LIMIT 500`);
  let rows = r.rows;
  if (q) {
    const lower = String(q).toLowerCase();
    rows = rows.filter(x => (x.name||'').toLowerCase().includes(lower) || (x.customer_code||'').toLowerCase().includes(lower) || (x.phone||'').includes(lower));
  }
  if (status) rows = rows.filter(x => x.license_status === status);
  return ok(c, { customers: rows });
});

router.get('/:id', requireAdmin(), async (c) => {
  const id = c.req.param('id');
  const cc = await query(c.env, 'SELECT * FROM customers WHERE id=$1', [id]);
  if (!cc.rowCount) return fail(c, 404, 'not found');
  const licenses = await query(c.env, 'SELECT * FROM licenses WHERE customer_id=$1 ORDER BY created_at DESC', [id]);
  const devices = await query(c.env, 'SELECT * FROM devices WHERE customer_id=$1', [id]);
  const history = await query(c.env, 'SELECT sh.* FROM subscription_history sh JOIN licenses l ON l.id=sh.license_id WHERE l.customer_id=$1 ORDER BY sh.created_at DESC', [id]);
  return ok(c, { customer: cc.rows[0], licenses: licenses.rows, devices: devices.rows, history: history.rows });
});

router.post('/', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { name, phone, saleDate, saleAmount, note } = body || {};
    const code = genCustomerCode();
    const r = await query(c.env,
      `INSERT INTO customers (customer_code, name, phone, sale_date, sale_amount, note) VALUES ($1,$2,$3,$4,$5,$6) RETURNING *`,
      [code, name || null, phone || null, saleDate || null, saleAmount || null, note || null]
    );
    await audit(c.env, c.get('admin').sub, 'create_customer', 'customer', r.rows[0].id, null, clientIp(c));
    return ok(c, { customer: r.rows[0] });
  } catch (e) { return fail(c, 500, e.message); }
});

router.put('/:id', requireAdmin(), async (c) => {
  try {
    const body = await c.req.json().catch(() => ({}));
    const { name, phone, note } = body || {};
    const id = c.req.param('id');
    await query(c.env, 'UPDATE customers SET name=COALESCE($1,name), phone=COALESCE($2,phone), note=COALESCE($3,note), updated_at=now() WHERE id=$4', [name, phone, note, id]);
    await audit(c.env, c.get('admin').sub, 'update_customer', 'customer', id, body, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

router.delete('/:id', requireAdmin(), async (c) => {
  try {
    const id = c.req.param('id');
    await query(c.env, 'DELETE FROM customers WHERE id=$1', [id]);
    await audit(c.env, c.get('admin').sub, 'delete_customer', 'customer', id, null, clientIp(c));
    return ok(c, {});
  } catch (e) { return fail(c, 500, e.message); }
});

router.get('/export/csv', requireAdmin(), async (c) => {
  const r = await query(c.env, `SELECT c.customer_code, c.name, c.phone, c.sale_date, c.sale_amount, l.status, l.starts_at, l.ends_at, l.is_permanent FROM customers c LEFT JOIN licenses l ON l.customer_id=c.id ORDER BY c.created_at DESC`);
  const header = 'customer_code,name,phone,sale_date,sale_amount,status,starts_at,ends_at,is_permanent\n';
  const lines = r.rows.map(x => [x.customer_code, x.name, x.phone, x.sale_date, x.sale_amount, x.status, x.starts_at, x.ends_at, x.is_permanent].map(v => `"${(v==null?'':v)}"`).join(',')).join('\n');
  c.header('Content-Type', 'text/csv');
  c.header('Content-Disposition', 'attachment; filename="customers.csv"');
  return c.text(header + lines);
});

function clientIp(c) { return c.req.header('cf-connecting-ip') || c.req.header('x-forwarded-for') || null; }

export default router;
