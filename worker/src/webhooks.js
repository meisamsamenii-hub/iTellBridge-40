import { Svix } from 'svix';
import { query } from './db.js';

/**
 * Outbound webhooks for license events, delivered by Svix.
 *
 * Svix signs every request with the Standard Webhooks spec (svix-id,
 * svix-timestamp, svix-signature headers), retries failed deliveries and keeps
 * the delivery log. Customer endpoints are managed in the Svix dashboard.
 *
 * One Svix application per customer, so a customer endpoint only receives that
 * customer's events. Sending with `application` creates the app on first use.
 *
 * Off by default: without SVIX_API_KEY nothing is sent and the API works as
 * before.
 */

/** Event types this server sends. Keep in sync with the Svix event catalog. */
export const WEBHOOK_EVENTS = Object.freeze({
  licenseCreated: 'license.created',
  licenseRenewed: 'license.renewed',
  licenseSuspended: 'license.suspended',
  licenseRevoked: 'license.revoked',
});

let cachedClient = null;
let cachedKey = null;

/** Build (and reuse) the Svix client for this isolate. */
export function svixClient(env) {
  const key = env.SVIX_API_KEY;
  if (!key) return null;
  if (!cachedClient || cachedKey !== key) {
    const options = env.SVIX_SERVER_URL ? { serverUrl: env.SVIX_SERVER_URL } : undefined;
    cachedClient = new Svix(key, options);
    cachedKey = key;
  }
  return cachedClient;
}

export function customerAppId(customerId) {
  return `samen-${customerId}`;
}

/** Load what a webhook needs to address the customer's Svix application. */
export async function loadCustomer(env, customerId) {
  if (!customerId) return null;
  const r = await query(env, 'SELECT id, name, customer_code FROM customers WHERE id=$1', [customerId]);
  return r.rows[0] || null;
}

/**
 * Send one event to the customer's Svix application.
 * Never throws: a webhook failure must not break the API response.
 * Returns the Svix message, or null when webhooks are off or the send failed.
 */
export async function sendWebhook(env, eventType, customer, data) {
  const svix = svixClient(env);
  if (!svix || !customer?.id) return null;
  const appId = customerAppId(customer.id);
  try {
    return await svix.message.create(appId, {
      eventType,
      payload: { type: eventType, sentAt: new Date().toISOString(), ...data },
      application: { name: customer.name || customer.customer_code || appId, uid: appId },
    });
  } catch (e) {
    console.error(`svix message ${eventType} failed: ${e?.message || e}`);
    return null;
  }
}
