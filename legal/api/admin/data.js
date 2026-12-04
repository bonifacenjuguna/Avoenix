// GET /api/admin/data  -> every figure the dashboard shows, plus the user list.
import { send, method } from '../_lib/http.js';
import { storeConfigured } from '../_lib/db.js';
import { requireAdmin } from '../_lib/session.js';
import { overview } from '../_lib/store.js';

export default async function handler(req, res) {
  if (!method(req, res, ['GET'])) return;
  if (!requireAdmin(req, res, send)) return;
  if (!storeConfigured()) return send(res, 503, { error: 'store_not_configured' });
  try { send(res, 200, { generatedAt: Date.now(), google: Boolean(process.env.GOOGLE_WEB_CLIENT_ID), ...(await overview()) }); }
  catch { send(res, 503, { error: 'store_unavailable' }); }
}
