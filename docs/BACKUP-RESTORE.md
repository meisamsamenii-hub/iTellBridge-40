# Samen Pro — Backup & Restore (Free Tier)

## Backup
- Database: Neon PostgreSQL (free). Use `scripts/backup-db.sh` or the GitHub Actions workflow `.github/workflows/db-backup.yml`.
- Backups are encrypted with AES-256-CBC (openssl, PBKDF2). Store the passphrase in a secret manager, never in the repo.
- Backup files must never be committed to the public repository.
- Admin panel and worker code are versioned in GitHub (free).

## Restore
1. Create a new Neon database (free) or use the existing one.
2. Decrypt the backup: `openssl enc -d -aes-256-cbc -pbkdf2 -in backup.sql.enc -out backup.sql -pass env:BACKUP_PASSPHRASE`
3. Run the schema (if needed): `psql "$DATABASE_URL" -f database/schema.sql`
4. Restore data: `psql "$DATABASE_URL" -f backup.sql`
5. Re-deploy the worker: `cd worker && npx wrangler deploy`
6. Set secrets again: `npx wrangler secret put DATABASE_URL` etc.
7. Update `DEFAULT_BACKEND_URL` in `LicenseManager.kt` if the worker URL changed, then rebuild APK.

## Notes
- Free tier limits: Neon 0.5 GB storage / compute hours; Cloudflare Workers 100,000 requests/day; GitHub Actions 2,000 minutes/month.
- If free quota is exhausted, the system warns and stops; no paid upgrade happens automatically.
EOF
echo done