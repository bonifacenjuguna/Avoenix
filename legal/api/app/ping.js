// POST /api/app/ping  - a light "still here" signal from a registered install (at most a few times a day).
import { send, body, method, ip, str, UUID } from '../_lib/http.js';
import { storeConfigured, rateLimit } from '../_lib/db.js';
import { pingInstall, hashKey } from '../_lib/store.js';

export default async function handler(req, res) {
  if (!method(req, res, ['POST'])) return;
  if (!storeConfigured()) return send(res, 503, { error: 'store_not_configured' });
  const b = body(req);
  const id = String(b?.localUserId || '').toLowerCase();
  if (!b || !UUID.test(id) || typeof b.key !== 'string' || b.key.length < 16 || b.key.length > 128) return send(res, 400, { error: 'bad_request' });
  if (!(await rateLimit(`ping:${id}`, 20, 3600)).allowed || !(await rateLimit(`pingip:${ip(req)}`, 120, 3600)).allowed) return send(res, 429, { error: 'slow_down' });

  const app = b.app && typeof b.app === 'object' ? b.app : {};
  const code = Number(app.code);
  let ok;
  try {
    ok = await pingInstall({ localId: id, keyHash: hashKey(b.key), appVersion: str(app.version, 20), appCode: Number.isFinite(code) && code > 0 && code < 2147483647 ? Math.trunc(code) : 0, displayName: str(b.displayName, 40) });
  } catch { return send(res, 503, { error: 'store_unavailable' }); }
  return send(res, ok ? 200 : 401, ok ? { ok: true } : { error: 'unknown_install' });
}
