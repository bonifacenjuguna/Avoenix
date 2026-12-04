// POST /api/app/delete  - the person removes their own record from the Avoenix server.
import { send, body, method, UUID } from '../_lib/http.js';
import { storeConfigured, rateLimit } from '../_lib/db.js';
import { deleteByInstall, hashKey } from '../_lib/store.js';

export default async function handler(req, res) {
  if (!method(req, res, ['POST'])) return;
  if (!storeConfigured()) return send(res, 503, { error: 'store_not_configured' });
  const b = body(req);
  const id = String(b?.localUserId || '').toLowerCase();
  if (!b || !UUID.test(id) || typeof b.key !== 'string' || b.key.length < 16 || b.key.length > 128) return send(res, 400, { error: 'bad_request' });
  if (!(await rateLimit(`del:${id}`, 10, 3600)).allowed) return send(res, 429, { error: 'slow_down' });
  let ok;
  try { ok = await deleteByInstall(id, hashKey(b.key)); } catch { return send(res, 503, { error: 'store_unavailable' }); }
  return send(res, ok ? 200 : 401, ok ? { ok: true } : { error: 'unknown_install' });
}
