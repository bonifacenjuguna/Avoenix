#!/usr/bin/env node
// Avoenix release tool. No dependencies. One source of truth: releases/releases.json.
// Normally you never run this by hand: .github/workflows/release.yml runs `ingest` when you publish a GitHub release.
//
//   ingest --apk <file> --tag v0.0.2 [--repo owner/name] [--published-at ISO] [--expect-sha256 hex]
//          [--aapt2 <path>] [--apksigner <path>] [--require-tools]
//        Hashes the real uploaded APK, reads its package, version, SDK levels and permissions (aapt2) and its signing
//        certificate (apksigner), refuses a file that is the wrong app, wrong version or signed with another key, then
//        records it and regenerates every derived file (see `sync`).
//   add <apk> [--version 0.0.2] [--date ..] [--summary ".."]    Local fallback: same as ingest, without the SDK tools.
//   sync      Regenerates README regions, releases/SHA256SUMS, releases/latest.json and legal/release.json from releases.json.
//   notes <version> [--body-file f]   Prints the GitHub release body: your notes (or the CHANGELOG entry) + a generated verify block.
//   check     Fails if any generated file is stale, the newest version has no CHANGELOG entry or disagrees with build.gradle.kts.
//   verify    Compares releases.json with the real GitHub releases (needs `gh`): same files, sizes and SHA-256, nothing unrecorded.
import { readFileSync, writeFileSync, existsSync, statSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { join, dirname, basename } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';
import * as L from './lib.mjs';

const ROOT = process.env.AVOENIX_ROOT || join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const P = {
  db: join(ROOT, 'releases', 'releases.json'), sums: join(ROOT, 'releases', 'SHA256SUMS'), latest: join(ROOT, 'releases', 'latest.json'),
  site: join(ROOT, 'legal', 'release.json'), readme: join(ROOT, 'README.md'), changelog: join(ROOT, 'CHANGELOG.md'), gradle: join(ROOT, 'app', 'build.gradle.kts')
};
const REGIONS = ['badges', 'latest', 'releases', 'verify'];

const fail = (m) => { console.error('error: ' + m); process.exit(1); };
const read = (p) => readFileSync(p, 'utf8');
const readOr = (p, d = '') => (existsSync(p) ? read(p) : d);
const load = () => JSON.parse(read(P.db));
const save = (db) => writeFileSync(P.db, JSON.stringify(db, null, 2) + '\n');
const flag = (args, name) => { const i = args.indexOf('--' + name); return i >= 0 ? args[i + 1] : undefined; };
const has = (args, name) => args.includes('--' + name);
const sh = (bin, args) => { const r = spawnSync(bin, args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 }); return { ok: r.status === 0, out: (r.stdout || '') + (r.stderr || ''), missing: r.error?.code === 'ENOENT' }; };

function regionBodies(db) {
  const changelog = readOr(P.changelog);
  return { badges: L.renderBadges(db), latest: L.renderLatest(db, changelog), releases: L.renderReleases(db), verify: L.renderVerify(db) };
}

// Everything derived from releases.json. Returns [path, expected content] pairs; `check` compares, `sync` writes.
function derived(db) {
  const out = [];
  let readme = readOr(P.readme);
  if (readme) {
    const bodies = regionBodies(db);
    for (const n of REGIONS) readme = L.replaceRegion(readme, n, bodies[n]);
    out.push([P.readme, readme]);
  }
  const sums = L.renderSums(db);
  if (sums) out.push([P.sums, sums + '\n']);
  out.push([P.latest, L.renderLatestJson(db)]);
  if (existsSync(dirname(P.site))) out.push([P.site, L.renderSiteJson(db)]);
  return out;
}

function sync(db) {
  let n = 0;
  for (const [p, content] of derived(db)) { if (readOr(p, null) !== content) { writeFileSync(p, content); n++; } }
  console.log(`sync: ${n} file(s) updated, ${db.releases.length} release(s) in releases.json`);
}

// ---------- ingest ----------
function ingest(args) {
  const apk = flag(args, 'apk') ?? args.find((a) => !a.startsWith('--') && existsSync(a));
  if (!apk || !existsSync(apk)) fail('give the APK: ingest --apk path/to/Avoenix_v0.0.2.apk --tag v0.0.2');
  const db = load();
  const tag = flag(args, 'tag');
  const tagVersion = tag?.match(/^v?(\d+\.\d+\.\d+)$/)?.[1];
  const version = flag(args, 'version') ?? tagVersion ?? basename(apk).match(/(\d+\.\d+\.\d+)/)?.[1];
  if (!version || !/^\d+\.\d+\.\d+$/.test(version)) fail('could not work out the version; pass --tag v1.2.3');
  if (tagVersion && tagVersion !== version) fail(`tag ${tag} does not match --version ${version}`);

  // 1. The hash of the real file. Never typed in, never copied from anywhere else.
  const bytes = readFileSync(apk);
  const sha256 = createHash('sha256').update(bytes).digest('hex');
  const expect = flag(args, 'expect-sha256');
  const want = expect && L.hexOnly(expect.replace(/^sha256:/i, '')); // GitHub reports digests as "sha256:<hex>"
  if (want && want !== sha256) fail(`downloaded file hashes to ${sha256}, but GitHub reports ${want}; the download is corrupt, run again`);
  if (bytes.length < 1024 || bytes.readUInt32LE(0) !== 0x04034b50) fail(`${basename(apk)} is not a zip/APK file`);

  const prev = db.releases.find((r) => r.version === version);
  const entry = { ...(prev ?? {}), version };
  const needTools = has(args, 'require-tools');
  const warn = (m) => console.warn('warning: ' + m);

  // 2. What the APK says about itself.
  const aapt2 = flag(args, 'aapt2');
  if (aapt2) {
    const r = sh(aapt2, ['dump', 'badging', apk]);
    if (!r.ok) fail(`aapt2 could not read the APK:\n${r.out.slice(0, 600)}`);
    const b = L.parseBadging(r.out);
    if (!b.package || !b.versionName) fail('aapt2 output had no package or versionName');
    if (db.packageName && b.package !== db.packageName) fail(`this APK is package ${b.package}, expected ${db.packageName}. Wrong file uploaded?`);
    if (b.versionName !== version) fail(`this APK says versionName ${b.versionName}, but the release tag is v${version}. Wrong file or wrong tag?`);
    Object.assign(entry, { package: b.package, versionCode: b.versionCode, minSdk: b.minSdk, targetSdk: b.targetSdk, permissions: b.permissions });
    if (b.abis.length) entry.abis = b.abis; else delete entry.abis;
    const an = b.minSdk && L.androidName(b.minSdk);
    if (an) entry.minAndroid = an;
  } else if (needTools) fail('--require-tools was given but --aapt2 is missing'); else warn('no --aapt2: version, permissions and SDK levels were not read from the APK');

  // 3. Who signed it. A file signed with any other key is refused, not published.
  const apksigner = flag(args, 'apksigner');
  if (apksigner) {
    const r = sh(apksigner, ['verify', '--print-certs', apk]);
    if (!r.ok) fail(`apksigner says the signature is not valid:\n${r.out.slice(0, 600)}`);
    const c = L.parseApksigner(r.out);
    if (c.signers !== 1) fail(`expected exactly one signing certificate, found ${c.signers}`);
    if (db.signingSha1 && L.hexOnly(db.signingSha1) !== c.sha1) fail(`signing certificate SHA-1 is ${L.colonHex(c.sha1)}, expected ${db.signingSha1}. This APK is not signed with the Avoenix release key, so it was NOT recorded.`);
    if (db.signingSha256 && L.hexOnly(db.signingSha256) !== c.sha256) fail(`signing certificate SHA-256 is ${L.colonHex(c.sha256)}, expected ${L.colonHex(db.signingSha256)}. NOT recorded.`);
    if (!db.signingSha256) db.signingSha256 = L.colonHex(c.sha256); // pinned on first sight, enforced from then on
    if (!db.signingSha1) db.signingSha1 = L.colonHex(c.sha1);
    Object.assign(entry, { certSha1: c.sha1, certSha256: c.sha256 });
  } else if (needTools) fail('--require-tools was given but --apksigner is missing'); else warn('no --apksigner: the signing certificate was not checked');

  // 4. Bookkeeping.
  const changelog = readOr(P.changelog);
  Object.assign(entry, {
    date: flag(args, 'date') ?? flag(args, 'published-at')?.slice(0, 10) ?? prev?.date ?? new Date().toISOString().slice(0, 10),
    minAndroid: flag(args, 'min-android') ?? entry.minAndroid ?? prev?.minAndroid ?? '8.0',
    sha256, size: bytes.length, asset: basename(apk),
    summary: flag(args, 'summary') ?? prev?.summary ?? L.changelogLead(changelog, version) ?? ''
  });
  const pub = flag(args, 'published-at'); if (pub) entry.publishedAt = pub;
  const repo = flag(args, 'repo'); if (repo) db.repo = repo;
  db.releases = prev ? db.releases.map((r) => (r.version === version ? entry : r)) : [...db.releases, entry];
  save(db); sync(db);
  console.log(`v${version}  ${basename(apk)}  ${L.mb(bytes.length)}  sha256 ${sha256}`);
  return db;
}

// ---------- check ----------
function check() {
  const db = load(), problems = [];
  const newest = L.sorted(db)[0];
  for (const [p, want] of derived(db)) if (readOr(p, null) !== want) problems.push(`${p.replace(ROOT + '/', '')} is stale: run "node tools/release/release.mjs sync"`);
  for (const r of db.releases) {
    if (r.sha256 && !L.isHex64(r.sha256)) problems.push(`v${r.version}: sha256 is not 64 hex characters`);
    if (r.sha256 && !(r.size > 0)) problems.push(`v${r.version}: has a checksum but no size`);
  }
  if (!new RegExp(`^## \\[${newest.version.replace(/\./g, '\\.')}\\]`, 'm').test(readOr(P.changelog))) problems.push(`CHANGELOG.md has no "## [${newest.version}]" entry`);
  const g = readOr(P.gradle);
  const gv = g.match(/versionName\s*=\s*"([^"]+)"/)?.[1], gc = parseInt(g.match(/versionCode\s*=\s*(\d+)/)?.[1], 10);
  if (g && gv !== newest.version) problems.push(`app/build.gradle.kts versionName is ${gv}, but the newest release is ${newest.version}`);
  if (g && newest.versionCode !== undefined && gc !== newest.versionCode) problems.push(`app/build.gradle.kts versionCode is ${gc}, but the published APK has ${newest.versionCode}`);
  if (problems.length) { problems.forEach((p) => console.error('- ' + p)); process.exit(1); }
  const pub = L.latestPublished(db);
  console.log(`ok: ${pub ? `v${pub.version} is the published release` : 'no APK published yet'}; README, SHA256SUMS, latest.json and the website data match releases.json` + (pub && pub.version !== newest.version ? `; v${newest.version} is pending` : ''));
}

// ---------- verify against GitHub ----------
async function verify() {
  const db = load(); const repo = flag(process.argv.slice(2), 'repo') ?? db.repo ?? process.env.GITHUB_REPOSITORY;
  if (!repo) fail('no repository known: pass --repo owner/name');
  const gh = process.env.GH_BIN || 'gh', problems = [];
  const api = (path) => { const r = sh(gh, ['api', path]); if (!r.ok) throw new Error(`gh api ${path} failed: ${r.out.slice(0, 300)}`); return JSON.parse(r.out); };
  const rels = api(`repos/${repo}/releases?per_page=100`).filter((r) => !r.draft && !r.prerelease);
  for (const r of db.releases.filter(L.published)) {
    const gr = rels.find((x) => x.tag_name === L.tagOf(db, r));
    if (!gr) { problems.push(`v${r.version}: no GitHub release with tag ${L.tagOf(db, r)}`); continue; }
    const a = gr.assets.find((x) => x.name === L.assetOf(db, r));
    if (!a) { problems.push(`v${r.version}: the release has no asset named ${L.assetOf(db, r)} (the README link would be broken)`); continue; }
    if (a.size !== r.size) problems.push(`v${r.version}: size on GitHub is ${a.size}, README says ${r.size}`);
    let remote = a.digest?.startsWith('sha256:') ? a.digest.slice(7) : null;
    if (!remote) { const res = await fetch(a.browser_download_url); remote = createHash('sha256').update(Buffer.from(await res.arrayBuffer())).digest('hex'); }
    if (remote !== r.sha256) problems.push(`v${r.version}: SHA-256 on GitHub is ${remote}, README says ${r.sha256}`);
    else console.log(`ok  v${r.version}  ${a.name}  ${r.sha256.slice(0, 16)}…`);
  }
  for (const gr of rels) {
    const apk = gr.assets.find((x) => x.name.endsWith('.apk')); const v = gr.tag_name.replace(/^v/, '');
    if (apk && !db.releases.some((r) => r.version === v && L.published(r))) problems.push(`GitHub release ${gr.tag_name} has an APK that is not recorded in releases.json (the automation did not run or failed)`);
  }
  if (problems.length) { problems.forEach((p) => console.error('- ' + p)); process.exit(1); }
  console.log('verify: releases.json matches GitHub');
}

// ---------- main ----------
const [cmd, ...args] = process.argv.slice(2);
if (cmd === 'ingest') ingest(args);
else if (cmd === 'add') {
  const apk = args.find((a) => !a.startsWith('--') && existsSync(a));
  if (!apk) fail('give the path to the APK: node tools/release/release.mjs add path/to/Avoenix_v0.0.2.apk');
  ingest(['--apk', apk, ...args.filter((a) => a !== apk)]);
  console.log(`Next: tag v${args.includes('--version') ? flag(args, 'version') : basename(apk).match(/(\d+\.\d+\.\d+)/)?.[1]}, create the GitHub release and attach this file under the same name.`);
} else if (cmd === 'sync') sync(load());
else if (cmd === 'check') check();
else if (cmd === 'verify') await verify();
else if (cmd === 'notes') {
  const db = load(); const v = args.find((a) => /^\d+\.\d+\.\d+$/.test(a)); const r = db.releases.find((x) => x.version === v);
  if (!r || !L.published(r)) fail(`v${v} is not recorded with a checksum yet`);
  const bf = flag(args, 'body-file');
  process.stdout.write(L.renderNotes(db, r, bf && existsSync(bf) ? read(bf) : '', readOr(P.changelog)));
} else { console.log('usage: node tools/release/release.mjs <ingest | add | sync | notes | check | verify>   (see the comments at the top of the file)'); process.exit(cmd ? 1 : 0); }
