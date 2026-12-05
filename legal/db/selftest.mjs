// Checks the admin backend against your REAL Neon database, using the real API handlers.
//   cd legal && npm install && DATABASE_URL="postgres://..." node db/selftest.mjs
// It creates one clearly named test user, checks everything, then deletes it. Nothing else is touched.
import { randomUUID } from 'node:crypto';

if (!process.env.DATABASE_URL && !process.env.POSTGRES_URL) { console.error('Set DATABASE_URL to your Neon connection string first.'); process.exit(2); }
process.env.ADMIN_USERNAME = 'selftest'; process.env.ADMIN_PASSWORD = 'selftest-' + randomUUID();
process.env.GOOGLE_WEB_CLIENT_ID = 'selftest.apps.googleusercontent.com';

const SUB = 'selftest-' + randomUUID().slice(0, 8), LOCAL = randomUUID(), IP = '203.0.113.' + Math.floor(Math.random() * 200 + 1);
const realFetch = globalThis.fetch;
globalThis.fetch = (u, o) => String(u).startsWith('https://oauth2.googleapis.com/tokeninfo')
  ? Promise.resolve(new Response(JSON.stringify({ iss: 'https://accounts.google.com', aud: process.env.GOOGLE_WEB_CLIENT_ID, sub: SUB, exp: String(Math.floor(Date.now() / 1000) + 3000), email: 'selftest@example.com', email_verified: 'true', name: 'Self Test' }), { status: 200 }))
  : realFetch(u, o);

const call = async (mod, { method = 'POST', body, headers = {}, query = {} } = {}) => {
  const { default: h } = await import(new URL(`../api/${mod}.js`, import.meta.url));
  const hdr = {}; let status, out;
  const res = { setHeader: (k, v) => (hdr[k.toLowerCase()] = v), end: (s) => (out = s), set statusCode(v) { status = v; } };
  await h({ method, body, headers: { 'x-forwarded-for': IP, 'x-vercel-ip-country': 'KE', ...headers }, query, socket: {} }, res);
  return { status, json: JSON.parse(out), hdr };
};
let fails = 0;
const ok = (c, m) => { console.log((c ? 'ok   ' : 'FAIL ') + m); if (!c) fails++; };
const tok = 'a'.repeat(120) + '.' + 'b'.repeat(20) + '.' + 'c'.repeat(20);
const A = { 'x-avx-admin': '1' };

try {
  let r = await call('app/register', { body: { idToken: tok, localUserId: LOCAL, displayName: 'Self', device: { manufacturer: 'Test', model: 'Phone 1', android: '15' }, app: { version: '9.9.9', code: 99 } } });
  ok(r.status === 200 && r.json.isNew === true && r.json.key, 'register creates a new user (tables were created)');
  r = await call('app/register', { body: { idToken: tok, localUserId: LOCAL, device: { manufacturer: 'Test', model: 'Phone 1', android: '15' }, app: { version: '9.9.9', code: 99 } } });
  ok(r.status === 200 && r.json.isNew === false, 'second sign-in is recognised as the same user'); const key = r.json.key;
  r = await call('app/ping', { body: { localUserId: LOCAL, key, displayName: 'Self Test', app: { version: '9.9.10', code: 100 } } });
  ok(r.status === 200, 'ping with the right key');
  r = await call('app/ping', { body: { localUserId: LOCAL, key: 'z'.repeat(40) } });
  ok(r.status === 401, 'ping with a wrong key is refused');
  r = await call('admin/login', { body: { username: 'selftest', password: process.env.ADMIN_PASSWORD }, headers: A });
  ok(r.status === 200, 'admin login'); const cookie = r.hdr['set-cookie'].split(';')[0];
  r = await call('admin/data', { method: 'GET', headers: { cookie } });
  const me = r.json.users?.find((u) => u.sub === SUB);
  ok(r.status === 200 && me, 'dashboard data lists the test user');
  ok(me && me.email === 'selftest@example.com' && me.emailVerified === true && me.signIns === 2 && me.country === 'KE' && me.name === 'Self Test', 'user fields are right');
  ok(me && me.devices.length === 1 && me.devices[0].appVersion === '9.9.10' && me.devices[0].appCode === 100 && me.devices[0].opens === 3 && typeof me.devices[0].lastSeen === 'number', 'install fields are right');
  ok(r.json.totals.users >= 1 && r.json.totals.new24h >= 1 && r.json.byDay.length === 30 && r.json.byDay[29].count >= 1, 'totals and chart include the test user');
  ok(!JSON.stringify(r.json).includes('key_hash') && !JSON.stringify(r.json).includes('keyHash'), 'no key hashes leave the server');
  r = await call('app/delete', { body: { localUserId: LOCAL, key } });
  ok(r.status === 200, 'the user can delete their own record');
  r = await call('admin/data', { method: 'GET', headers: { cookie } });
  ok(!r.json.users.some((u) => u.sub === SUB), 'record is gone');
} catch (e) { fails++; console.error('FAIL unexpected error:', e.message); }
finally {
  try { // tidy up whatever is left of the test
    const { db } = await import(new URL('../api/_lib/db.js', import.meta.url)); const sql = await db();
    await sql`delete from users where sub = ${SUB}`; await sql`delete from rate_limits where key like ${'%' + IP + '%'}`;
  } catch { /* nothing to tidy */ }
}
console.log(fails ? `\n${fails} check(s) FAILED` : '\nAll checks passed. Neon is set up correctly.');
process.exit(fails ? 1 : 0);
