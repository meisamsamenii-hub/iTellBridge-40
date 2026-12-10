# Samen Pro — Deploy on Free Tier (Cloudflare + Neon)

## 1. Neon PostgreSQL (free)
1. Create a free account at https://neon.tech (no credit card).
2. Create a project and database.
3. Run `database/schema.sql` in the Neon SQL editor.
4. Copy the connection string (DATABASE_URL).

## 2. Cloudflare Worker (backend)
1. Create a free Cloudflare account (no credit card).
2. `cd worker && npm install`
3. `npx wrangler login` (opens browser; one-time).
4. Set secrets:
   - `npx wrangler secret put DATABASE_URL`
   - `npx wrangler secret put JWT_SECRET`  (long random string)
   - `npx wrangler secret put BOOTSTRAP_SECRET` (long random string)
5. (Optional) set vars in `wrangler.toml` (CORS_ORIGIN).
6. `npx wrangler deploy` → backend URL: `https://samen-pro-api.<subdomain>.workers.dev`
7. Bootstrap admin (once): 
   `curl -X POST $URL/api/admin/bootstrap -H 'X-Bootstrap-Secret: <secret>' -H 'Content-Type: application/json' -d '{"username":"admin","password":"<strong>"}'`

## 3. Admin Panel (Cloudflare Pages/Assets)
1. `cd admin-panel`
2. Deploy via `npx wrangler pages deploy .` or connect the GitHub repo in Cloudflare Pages dashboard.
3. Open the panel; enter the backend URL when prompted (stored in browser).

## 4. Android APK
1. Update `DEFAULT_BACKEND_URL` in `LicenseManager.kt` if the worker URL differs.
2. Build: `VARIANT=release VERSION_NAME=10.0.0 VERSION_CODE=30 SAMEN_KEYSTORE=... SAMEN_STORE_PASSWORD=... ./scripts/build-apk.sh`
3. Install on J2 (Android 5.1) and S26 Ultra.

## 5. Free quota limits
- Cloudflare Workers: 100,000 requests/day (free). Warns before overuse; no auto-upgrade.
- Neon: 0.5 GB storage, limited compute hours (free).
- GitHub Actions: 2,000 minutes/month (free).
- No bank card is requested at any step.
EOF
echo done