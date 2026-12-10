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
   - `npx wrangler secret put SVIX_API_KEY` (optional, for webhooks — see section 6)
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

## 6. Webhooks (Svix, optional)

License events are sent to your customers' endpoints through Svix
(`worker/src/webhooks.js`). Svix signs each delivery with the Standard Webhooks
headers (`svix-id`, `svix-timestamp`, `svix-signature`), retries failed
deliveries and keeps the delivery log.

1. Create a Svix account (free tier) and copy an API key from the dashboard.
2. Store it as a Worker secret: `npx wrangler secret put SVIX_API_KEY`.
   Without this key the Worker sends nothing and the API behaves as before.
3. For each customer, create an application in Svix with the uid
   `samen-<customer id>` (the Worker creates it on first event), then add the
   customer's endpoint URL and its event types.
4. Event types: `license.created`, `license.renewed`, `license.suspended`,
   `license.revoked`.

Customers verify a delivery by checking the `svix-signature` header with the
endpoint's signing secret from Svix (see the Svix "verify webhooks" docs).
