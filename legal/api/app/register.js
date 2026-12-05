// POST /api/app/register  - called by the app right after a successful Google sign-in.
// Verifies the Google ID token, creates or updates the user, and hands the install a private key for later pings.
import { randomBytes } from 'node:crypto';
import { send, body, method, ip, country, str, UUID } from '../_lib/http.js';
import { storeConfigured, rateLimit } from '../_lib/db.js';
import { verifyIdToken } from '../_lib/google.js';
import { registerSignIn, hashKey } from '../_lib/store.js';

export default async function handler(req, res) {
  if (!method(req, res, ['POST'])) return;
  if (!storeConfigured()) return send(res, 503, { error: 'store_not_configured' });
  const rl = await rateLimit(`rl:reg:${ip(req)}`, 30, 3600);
  if (!rl.allowed) return send(res, 429, { error: 'slow_down' });

  const b = body(req);
  if (!b || !UUID.test(String(b.localUserId || ''))) return send(res, 400, { error: 'bad_request' });

  let g;
  try { g = await verifyIdToken(b.idToken); }
  catch (e) { return send(res, e.code === 'google_client_not_configured' ? 503 : 401, { error: e.code || 'token_rejected' }); }

  const localId = String(b.localUserId).toLowerCase();
  const dev = b.device && typeof b.device === 'object' ? b.device : {};
  const app = b.app && typeof b.app === 'object' ? b.app : {};
  const key = randomBytes(24).toString('hex');
  const code = Number(app.code);

  let isNew;
  try {
    isNew = await registerSignIn({
      sub: g.sub, email: g.email, emailVerified: g.emailVerified, name: g.name,
      displayName: str(b.displayName, 40), country: country(req),
      localId, keyHash: hashKey(key), model: str(`${dev.manufacturer || ''} ${dev.model || ''}`, 60), android: str(dev.android, 12),
      appVersion: str(app.version, 20), appCode: Number.isFinite(code) && code >= 0 && code < 2147483647 ? Math.trunc(code) : 0,
    });
  } catch { return send(res, 503, { error: 'store_unavailable' }); }
  return send(res, 200, { ok: true, key, isNew });
}
