import { createHash } from 'node:crypto';
import { cmd, pipeline } from './redis.js';

export const hashKey = (k) => createHash('sha256').update(String(k)).digest('hex');
const uk = (sub) => `u:${sub}`;

export async function getUser(sub) {
  const raw = await cmd('GET', uk(sub));
  return raw ? JSON.parse(raw) : null;
}
export async function saveUser(u) {
  await pipeline([['SET', uk(u.sub), JSON.stringify(u)], ['SADD', 'users', u.sub]]);
}
export async function subForLocalId(localId) { return cmd('GET', `uid:${localId}`); }
export async function linkLocalId(localId, sub) { await cmd('SET', `uid:${localId}`, sub); }

export async function allUsers(limit = 20000) {
  const subs = (await cmd('SMEMBERS', 'users')) || [];
  const out = [];
  for (let i = 0; i < Math.min(subs.length, limit); i += 200) {
    const chunk = subs.slice(i, i + 200);
    const vals = await cmd('MGET', ...chunk.map(uk));
    for (const v of vals) if (v) { try { out.push(JSON.parse(v)); } catch { /* skip a damaged record */ } }
  }
  return out;
}

export async function removeUser(sub) {
  const u = await getUser(sub);
  if (!u) return false;
  const cmds = [['DEL', uk(sub)], ['SREM', 'users', sub]];
  for (const d of u.devices || []) cmds.push(['DEL', `uid:${d.id}`]);
  await pipeline(cmds);
  return true;
}

/** What the admin may see. The per-device secret hashes never leave the server. */
export function publicUser(u) {
  return {
    sub: u.sub, email: u.email || '', emailVerified: !!u.emailVerified, name: u.displayName || u.name || '', googleName: u.name || '',
    createdAt: u.createdAt, lastSeen: u.lastSeen, signIns: u.signIns || 0, country: u.country || '',
    devices: (u.devices || []).map(({ keyHash, ...d }) => d),
  };
}
