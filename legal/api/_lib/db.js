// Neon Postgres over HTTP (stateless, made for serverless functions).
// Env: DATABASE_URL (Vercel's Neon integration adds it; POSTGRES_URL also works).
const url = () => process.env.DATABASE_URL || process.env.POSTGRES_URL || '';
export const storeConfigured = () => Boolean(url());

const SCHEMA = [
  `create table if not exists users (
     sub text primary key, email text not null default '', email_verified boolean not null default false,
     google_name text not null default '', display_name text not null default '', country text not null default '',
     sign_ins integer not null default 0, created_at timestamptz not null default now(), last_seen timestamptz not null default now())`,
  `create table if not exists installs (
     id uuid primary key, user_sub text not null references users(sub) on delete cascade, key_hash text not null,
     model text not null default '', android text not null default '', app_version text not null default '',
     app_code integer not null default 0, opens integer not null default 1,
     first_seen timestamptz not null default now(), last_seen timestamptz not null default now())`,
  `create index if not exists installs_user_idx on installs (user_sub)`,
  `create table if not exists rate_limits (key text primary key, count integer not null, reset_at timestamptz not null)`,
];

let ready = null;
let injected = null;
/** For tests only: supply a stand-in for the tagged `sql` function. */
export const setSql = (fn) => { injected = fn; };

/** Returns the `sql` tagged-template function, creating the tables the first time this instance runs. */
export async function db() {
  if (injected) return injected;
  if (!storeConfigured()) throw Object.assign(new Error('store_not_configured'), { code: 'store_not_configured' });
  if (!ready) {
    ready = (async () => {
      const { neon } = await import('@neondatabase/serverless');
      const sql = neon(url());
      for (const stmt of SCHEMA) await sql.query(stmt);
      return sql;
    })().catch((e) => { ready = null; throw e; });
  }
  return ready;
}

/** Counts an attempt and says whether it is still allowed. Fails open if the database hiccups (never locks the owner out of the app). */
export async function rateLimit(key, max, windowSec) {
  try {
    const sql = await db();
    const rows = await sql`/* rl */ insert into rate_limits (key, count, reset_at)
      values (${key}, 1, now() + (${windowSec}::int * interval '1 second'))
      on conflict (key) do update set
        count    = case when rate_limits.reset_at < now() then 1 else rate_limits.count + 1 end,
        reset_at = case when rate_limits.reset_at < now() then now() + (${windowSec}::int * interval '1 second') else rate_limits.reset_at end
      returning count, greatest(1, ceil(extract(epoch from (reset_at - now()))))::int as ttl`;
    const { count, ttl } = rows[0];
    return { allowed: count <= max, count, ttl };
  } catch { return { allowed: true, count: 0, ttl: 0 }; }
}

/** Housekeeping: forget expired counters. Called now and then; never throws. */
export async function sweepRateLimits() {
  try { const sql = await db(); await sql`/* rl.sweep */ delete from rate_limits where reset_at < now() - interval '1 day'`; } catch { /* harmless */ }
}
