// POST /api/admin/login  { username, password }  ->  sets a signed, HttpOnly session cookie.
import { send, body, method, ip, same, str } from '../_lib/http.js';
import { rateLimit, sweepRateLimits, storeConfigured } from '../_lib/db.js';
import { adminConfigured, issue, setCookie } from '../_lib/session.js';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

export default async function handler(req, res) {
  if (!method(req, res, ['POST'])) return;
  if (!adminConfigured()) return send(res, 503, { error: 'admin_not_configured' });
  if (req.headers['x-avx-admin'] !== '1') return send(res, 403, { error: 'forbidden' });

  // Slow down guessing: a few tries per address, and a ceiling for the whole site.
  if (storeConfigured()) {
    const mine = await rateLimit(`login:${ip(req)}`, 6, 900);
    const all = await rateLimit('login:all', 60, 900);
    if (Math.random() < 0.02) sweepRateLimits();
    if (!mine.allowed || !all.allowed) {
      const wait = Math.max(mine.allowed ? all.ttl : mine.ttl, 30);
      return send(res, 429, { error: 'locked', retryAfter: wait }, { 'Retry-After': String(wait) });
    }
  }

  const b = body(req) || {};
  const u = str(b.username, 100), p = typeof b.password === 'string' ? b.password.slice(0, 200) : '';
  // Both are always compared so the answer takes the same time whichever one was wrong.
  const okU = same(u, process.env.ADMIN_USERNAME), okP = same(p, process.env.ADMIN_PASSWORD);
  if (!(okU && okP)) { await sleep(700); return send(res, 401, { error: 'wrong_credentials' }); }
  return send(res, 200, { ok: true, username: process.env.ADMIN_USERNAME }, { 'Set-Cookie': setCookie(issue(process.env.ADMIN_USERNAME)) });
}
