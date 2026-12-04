// Tiny Upstash/Vercel-KV client over REST. No dependencies.
// Env: UPSTASH_REDIS_REST_URL + UPSTASH_REDIS_REST_TOKEN  (or the KV_REST_API_URL / KV_REST_API_TOKEN names Vercel adds).
const URL_ = (process.env.UPSTASH_REDIS_REST_URL || process.env.KV_REST_API_URL || '').replace(/\/+$/, '');
const TOKEN = process.env.UPSTASH_REDIS_REST_TOKEN || process.env.KV_REST_API_TOKEN || '';

export const storeConfigured = () => Boolean(URL_ && TOKEN);

/** Runs several commands in one round trip. Returns their results in order. Throws if any command fails. */
export async function pipeline(commands) {
  if (!storeConfigured()) throw Object.assign(new Error('store_not_configured'), { code: 'store_not_configured' });
  const res = await fetch(`${URL_}/pipeline`, {
    method: 'POST',
    headers: { Authorization: `Bearer ${TOKEN}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(commands),
  });
  if (!res.ok) throw new Error(`store_http_${res.status}`);
  const out = await res.json();
  return out.map((r) => {
    if (r.error) throw new Error(`store_error: ${r.error}`);
    return r.result;
  });
}

export const cmd = async (...args) => (await pipeline([args]))[0];

/** Counts an attempt and says whether it is still allowed. Fails open if the store hiccups (never locks the owner out of the app). */
export async function rateLimit(key, max, windowSec) {
  try {
    const [n] = await pipeline([['INCR', key], ['EXPIRE', key, windowSec, 'NX']]);
    return { allowed: n <= max, count: n };
  } catch { return { allowed: true, count: 0 }; }
}
export async function ttl(key) { try { return await cmd('TTL', key); } catch { return -1; } }
