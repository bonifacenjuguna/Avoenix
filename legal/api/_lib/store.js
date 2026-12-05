// Every database question the API asks lives here, so the endpoints stay short.
import { createHash } from 'node:crypto';
import { db } from './db.js';

export const hashKey = (k) => createHash('sha256').update(String(k)).digest('hex');
const ms = (v) => (v == null ? 0 : typeof v === 'number' ? v : Date.parse(v));

/** Creates the user (or updates them) and records this install. Returns whether the user is new. */
export async function registerSignIn(r) {
  const sql = await db();
  const [users] = await sql.transaction([
    sql`/* reg.user */ insert into users (sub, email, email_verified, google_name, display_name, country, sign_ins)
      values (${r.sub}, ${r.email}, ${r.emailVerified}, ${r.name}, ${r.displayName}, ${r.country}, 1)
      on conflict (sub) do update set
        email = excluded.email, email_verified = excluded.email_verified, google_name = excluded.google_name,
        display_name = case when excluded.display_name <> '' then excluded.display_name else users.display_name end,
        country = case when excluded.country <> '' then excluded.country else users.country end,
        sign_ins = users.sign_ins + 1, last_seen = now()
      returning (xmax = 0) as is_new`,
    sql`/* reg.install */ insert into installs (id, user_sub, key_hash, model, android, app_version, app_code)
      values (${r.localId}::uuid, ${r.sub}, ${r.keyHash}, ${r.model}, ${r.android}, ${r.appVersion}, ${r.appCode}::int)
      on conflict (id) do update set
        user_sub = excluded.user_sub, key_hash = excluded.key_hash, model = excluded.model, android = excluded.android,
        app_version = excluded.app_version, app_code = excluded.app_code, opens = installs.opens + 1, last_seen = now()`,
    sql`/* reg.trim */ delete from installs where user_sub = ${r.sub}
      and id in (select id from installs where user_sub = ${r.sub} order by last_seen desc offset 10)`,
  ]);
  return users[0].is_new === true;
}

/** A "still here" signal. True only when the install exists and its key matches. */
export async function pingInstall(p) {
  const sql = await db();
  const rows = await sql`/* ping */ with i as (
      update installs set last_seen = now(), opens = opens + 1,
        app_version = case when ${p.appVersion} <> '' then ${p.appVersion} else app_version end,
        app_code = case when ${p.appCode}::int > 0 then ${p.appCode}::int else app_code end
      where id = ${p.localId}::uuid and key_hash = ${p.keyHash}
      returning user_sub)
    update users set last_seen = now(),
      display_name = case when ${p.displayName} <> '' then ${p.displayName} else display_name end
    where sub in (select user_sub from i) returning sub`;
  return rows.length > 0;
}

/** The person removes their own record. True only when the install exists and its key matches. */
export async function deleteByInstall(localId, keyHash) {
  const sql = await db();
  const rows = await sql`/* del.install */ delete from users
    where sub in (select user_sub from installs where id = ${localId}::uuid and key_hash = ${keyHash}) returning sub`;
  return rows.length > 0;
}

/** The admin removes someone. */
export async function deleteUser(sub) {
  const sql = await db();
  return (await sql`/* del.user */ delete from users where sub = ${sub} returning sub`).length > 0;
}

/** Everything the dashboard shows, in one round trip. Key hashes are never selected. */
export async function overview() {
  const sql = await db();
  const [tot, inst, days, vers, andr, models, countries, users] = await sql.transaction([
    sql`/* ov.totals */ select count(*)::int as users,
      (count(*) filter (where created_at >= now() - interval '1 day'))::int as new24h,
      (count(*) filter (where created_at >= now() - interval '7 days'))::int as new7d,
      (count(*) filter (where created_at >= now() - interval '30 days'))::int as new30d,
      (count(*) filter (where last_seen >= now() - interval '1 day'))::int as active24h,
      (count(*) filter (where last_seen >= now() - interval '7 days'))::int as active7d,
      (count(*) filter (where last_seen >= now() - interval '30 days'))::int as active30d,
      (count(*) filter (where email_verified))::int as verified,
      coalesce(sum(sign_ins), 0)::int as sign_ins from users`,
    sql`/* ov.installs */ select count(*)::int as n from installs`,
    sql`/* ov.days */ select to_char((created_at at time zone 'utc')::date, 'YYYY-MM-DD') as d, count(*)::int as n from users
      where (created_at at time zone 'utc')::date >= (now() at time zone 'utc')::date - 29 group by 1`,
    sql`/* ov.versions */ select app_version as label, count(*)::int as count from installs where app_version <> '' group by 1 order by 2 desc, 1 limit 8`,
    sql`/* ov.android */ select 'Android ' || android as label, count(*)::int as count from installs where android <> '' group by 1 order by 2 desc, 1 limit 8`,
    sql`/* ov.models */ select model as label, count(*)::int as count from installs where model <> '' group by 1 order by 2 desc, 1 limit 8`,
    sql`/* ov.countries */ select country as label, count(*)::int as count from users where country <> '' group by 1 order by 2 desc, 1 limit 8`,
    sql`/* ov.users */ select u.sub, u.email, u.email_verified, u.google_name, u.display_name, u.country, u.sign_ins,
      floor(extract(epoch from u.created_at) * 1000)::float8 as created_at,
      floor(extract(epoch from u.last_seen) * 1000)::float8 as last_seen,
      coalesce(json_agg(json_build_object(
        'id', i.id, 'model', i.model, 'android', i.android, 'appVersion', i.app_version, 'appCode', i.app_code, 'opens', i.opens,
        'firstSeen', floor(extract(epoch from i.first_seen) * 1000), 'lastSeen', floor(extract(epoch from i.last_seen) * 1000))
        order by i.last_seen desc) filter (where i.id is not null), '[]'::json) as devices
      from users u left join installs i on i.user_sub = u.sub
      group by u.sub order by u.created_at desc limit 20000`,
  ]);
  const t = tot[0];
  const DAY = 86400000, today = Math.floor(Date.now() / DAY);
  const counts = new Map(days.map((r) => [r.d, r.n]));
  const byDay = Array.from({ length: 30 }, (_, i) => {
    const day = (today - 29 + i) * DAY;
    return { day, count: counts.get(new Date(day).toISOString().slice(0, 10)) || 0 };
  });
  return {
    totals: { users: t.users, new24h: t.new24h, new7d: t.new7d, new30d: t.new30d, active24h: t.active24h, active7d: t.active7d, active30d: t.active30d, verified: t.verified, signIns: t.sign_ins, installs: inst[0].n },
    byDay, versions: vers, android: andr, models, countries,
    users: users.map((u) => ({
      sub: u.sub, email: u.email, emailVerified: u.email_verified, name: u.display_name || u.google_name, googleName: u.google_name,
      createdAt: ms(u.created_at), lastSeen: ms(u.last_seen), signIns: u.sign_ins, country: u.country,
      devices: (typeof u.devices === 'string' ? JSON.parse(u.devices) : u.devices).map((d) => ({ ...d, firstSeen: ms(d.firstSeen), lastSeen: ms(d.lastSeen) })),
    })),
  };
}
