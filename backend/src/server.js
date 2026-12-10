import 'dotenv/config';
import express from 'express';
import cors from 'cors';
import helmet from 'helmet';
import rateLimit from 'express-rate-limit';
import { pool } from './db.js';
import { requireAdmin } from './auth.js';

import adminRoutes from './routes/admin.js';
import activationRoutes from './routes/activation.js';
import licenseRoutes from './routes/license.js';
import deviceRoutes from './routes/device.js';
import customerRoutes from './routes/customer.js';

const app = express();
app.use(helmet());
app.use(cors({ origin: process.env.CORS_ORIGIN || '*' }));
app.use(express.json({ limit: '1mb' }));

const limiter = rateLimit({ windowMs: 60_000, max: 120 });
app.use('/api/', limiter);

app.get('/health', async (req, res) => {
  try { await pool.query('SELECT 1'); res.json({ ok: true, db: 'up' }); }
  catch (e) { res.status(500).json({ ok: false, error: e.message }); }
});

app.use('/api/admin', adminRoutes);
app.use('/api/activation', activationRoutes);
app.use('/api/license', licenseRoutes);
app.use('/api/device', deviceRoutes);
app.use('/api/customer', customerRoutes);

const port = process.env.PORT || 3000;
app.listen(port, () => console.log(`Samen Pro license server listening on ${port}`));