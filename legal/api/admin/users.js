// DELETE /api/admin/users?sub=<google id>  -> removes one user and their install links.
import { send, method } from '../_lib/http.js';
import { storeConfigured } from '../_lib/db.js';
import { requireAdmin } from '../_lib/session.js';
import { deleteUser } from '../_lib/store.js';

export default async function handler(req, res) {
  if (!method(req, res, ['DELETE'])) return;
  if (!requireAdmin(req, res, send, { write: true })) return;
  if (!storeConfigured()) return send(res, 503, { error: 'store_not_configured' });
  const sub = String(req.query?.sub || '');
  if (!/^[0-9A-Za-z_-]{1,64}$/.test(sub)) return send(res, 400, { error: 'bad_request' });
  let removed;
  try { removed = await deleteUser(sub); } catch { return send(res, 503, { error: 'store_unavailable' }); }
  send(res, removed ? 200 : 404, removed ? { ok: true } : { error: 'not_found' });
}
