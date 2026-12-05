// GET /api/admin/session  -> tells the page only whether this browser is signed in. It says nothing about how the server is set up.
import { send, method } from '../_lib/http.js';
import { storeConfigured } from '../_lib/db.js';
import { adminConfigured, read } from '../_lib/session.js';

export default function handler(req, res) {
  if (!method(req, res, ['GET'])) return;
  // Setup problems are for the owner only: they go to the function log (Vercel -> project -> Logs), never to the visitor.
  const missing = [];
  if (!process.env.ADMIN_USERNAME) missing.push('ADMIN_USERNAME');
  if (!process.env.ADMIN_PASSWORD) missing.push('ADMIN_PASSWORD');
  if (!storeConfigured()) missing.push('DATABASE_URL');
  if (!process.env.GOOGLE_WEB_CLIENT_ID) missing.push('GOOGLE_WEB_CLIENT_ID');
  if (missing.length) console.warn(`[avoenix-admin] missing environment variables: ${missing.join(', ')}`);
  const s = adminConfigured() ? read(req) : null;
  send(res, 200, { signedIn: !!s, username: s?.u || null });
}
