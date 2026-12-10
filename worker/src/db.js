import { neon } from '@neondatabase/serverless';

export async function query(env, text, params = []) {
  if (!env || !env.DATABASE_URL) throw new Error('DATABASE_URL not configured');
  const sql = neon(env.DATABASE_URL);
  const rows = await sql(text, params);
  return { rows: rows || [], rowCount: (rows || []).length };
}

export function getSql(env) {
  return neon(env.DATABASE_URL);
}
