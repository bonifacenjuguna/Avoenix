import { createHmac, createHash } from 'node:crypto';
import { same } from './http.js';

const COOKIE = 'avx_admin';
const TTL_SEC = 8 * 60 * 60;

export const adminConfigured = () => Boolean(process.env.ADMIN_USERNAME && process.env.ADMIN_PASSWORD);

// The signing key comes from ADMIN_SESSION_SECRET, or is derived from the login itself, so changing the password
// also signs every open admin session out.
const key = () => process.env.ADMIN_SESSION_SECRET
  || createHash('sha256').update(`avx-admin|${process.env.ADMIN_USERNAME}|${process.env.ADMIN_PASSWORD}`).digest('hex');

const b64 = (b) => Buffer.from(b).toString('base64url');
const mac = (data) => createHmac('sha256', key()).update(data).digest('base64url');

export function issue(username) {
  const now = Math.floor(Date.now() / 1000);
  const payload = b64(JSON.stringify({ u: username, iat: now, exp: now + TTL_SEC }));
  return `v1.${payload}.${mac(`v1.${payload}`)}`;
}

export function read(req) {
  if (!adminConfigured()) return null;
  const raw = String(req.headers.cookie || '').split(';').map((s) => s.trim()).find((s) => s.startsWith(`${COOKIE}=`));
  if (!raw) return null;
  const token = decodeURIComponent(raw.slice(COOKIE.length + 1));
  const [v, payload, sig] = token.split('.');
  if (v !== 'v1' || !payload || !sig || !same(sig, mac(`v1.${payload}`))) return null;
  try {
    const p = JSON.parse(Buffer.from(payload, 'base64url').toString('utf8'));
    return p.exp > Math.floor(Date.now() / 1000) ? p : null;
  } catch { return null; }
}

export const setCookie = (token) => `${COOKIE}=${encodeURIComponent(token)}; Path=/; Max-Age=${TTL_SEC}; HttpOnly; Secure; SameSite=Strict`;
export const clearCookie = () => `${COOKIE}=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Strict`;

/** Guard for admin endpoints. Writes the error response itself and returns null when the caller may not continue. */
export function requireAdmin(req, res, send, { write = false } = {}) {
  if (!adminConfigured()) { send(res, 503, { error: 'admin_not_configured' }); return null; }
  const s = read(req);
  if (!s) { send(res, 401, { error: 'unauthorized' }); return null; }
  // A header a web page on another site cannot add, on top of SameSite=Strict.
  if (write && req.headers['x-avx-admin'] !== '1') { send(res, 403, { error: 'forbidden' }); return null; }
  return s;
}
