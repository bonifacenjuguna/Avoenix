// Pure helpers for the Avoenix release tool: parsing, rendering and text surgery. No file or network access here,
// so everything in this file can be unit-tested (see release.test.mjs). The CLI is release.mjs.

// ---------- small utilities ----------
export const fill = (t, v) => t.replaceAll('{version}', v);
export const semver = (v) => v.split('.').map((n) => parseInt(n, 10) || 0);
export const cmp = (a, b) => { const x = semver(a), y = semver(b); for (let i = 0; i < 3; i++) if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) - (y[i] || 0); return 0; };
export const sorted = (db) => [...db.releases].sort((a, b) => cmp(b.version, a.version)); // newest first
export const mb = (n) => (n / 1048576).toFixed(1) + ' MB';
export const isHex64 = (s) => /^[0-9a-f]{64}$/.test(s || '');
export const hexOnly = (s) => String(s || '').replace(/[^0-9a-f]/gi, '').toLowerCase();
export const colonHex = (s) => (hexOnly(s).match(/../g) || []).join(':').toUpperCase();
export const published = (r) => isHex64(r.sha256);
export const latestPublished = (db) => sorted(db).find(published);
export const assetOf = (db, r) => r.asset || fill(db.assetName, r.version);
export const tagOf = (db, r) => fill(db.tag, r.version);
export const relUrl = (db, r) => `../../releases/download/${tagOf(db, r)}/${assetOf(db, r)}`;
export const absUrl = (db, r) => (db.repo ? `https://github.com/${db.repo}/releases/download/${tagOf(db, r)}/${assetOf(db, r)}` : null);
const shield = (s) => String(s).replace(/-/g, '--').replace(/_/g, '__').replace(/ /g, '_');

const ANDROID = { 26: '8.0', 27: '8.1', 28: '9', 29: '10', 30: '11', 31: '12', 32: '12L', 33: '13', 34: '14', 35: '15', 36: '16' };
export const androidName = (sdk) => ANDROID[sdk] ?? null;

// Plain descriptions of what each permission is. Only what the permission is, never a guess at why the app asks for it.
const PERM = {
  SYSTEM_ALERT_WINDOW: 'Display over other apps',
  FOREGROUND_SERVICE: 'Run a foreground service',
  FOREGROUND_SERVICE_SPECIAL_USE: 'Foreground service (special use)',
  FOREGROUND_SERVICE_MEDIA_PROJECTION: 'Foreground service (screen capture)',
  FOREGROUND_SERVICE_MICROPHONE: 'Foreground service (microphone)',
  POST_NOTIFICATIONS: 'Show notifications',
  RECEIVE_BOOT_COMPLETED: 'Start after the phone restarts',
  SCHEDULE_EXACT_ALARM: 'Schedule exact alarms',
  USE_EXACT_ALARM: 'Use exact alarms',
  INTERNET: 'Network access',
  RECORD_AUDIO: 'Record audio (microphone)',
  READ_MEDIA_IMAGES: 'Read photos',
  READ_MEDIA_VIDEO: 'Read videos',
  READ_EXTERNAL_STORAGE: 'Read shared storage (Android 12 and older)',
  WRITE_EXTERNAL_STORAGE: 'Write shared storage (Android 9 and older)',
  QUERY_ALL_PACKAGES: 'See all installed apps',
  VIBRATE: 'Vibrate',
  WAKE_LOCK: 'Keep the phone awake'
};
export const permLabel = (name) => {
  if (!name.startsWith('android.')) return "The app's own internal permission (not asked from you)";
  const short = name.replace(/^android\.permission\./, ''); return PERM[short] ?? short;
};

// ---------- parsers for the Android SDK tools ----------
// `aapt2 dump badging app.apk`
export function parseBadging(text) {
  const pkg = text.match(/^package:\s.*$/m)?.[0] ?? '';
  const q = (re, s = text) => s.match(re)?.[1];
  const perms = [...text.matchAll(/^uses-permission:\s.*?name='([^']+)'/gm)].map((m) => m[1]);
  const abis = q(/^native-code:\s*(.+)$/m)?.match(/'([^']+)'/g)?.map((s) => s.slice(1, -1)) ?? [];
  const num = (s) => (s === undefined ? undefined : parseInt(s, 10));
  return {
    package: q(/\bname='([^']+)'/, pkg),
    versionCode: num(q(/\bversionCode='(\d+)'/, pkg)),
    versionName: q(/\bversionName='([^']*)'/, pkg),
    minSdk: num(q(/^sdkVersion:'(\d+)'/m)),
    targetSdk: num(q(/^targetSdkVersion:'(\d+)'/m)),
    label: q(/^application-label:'([^']*)'/m),
    permissions: [...new Set(perms)].sort(),
    abis
  };
}

// `apksigner verify --print-certs app.apk`
export function parseApksigner(text) {
  // Android Build Tools versions format signer lines differently:
  //   Signer #1 certificate SHA-256 digest: ...
  //   V2 Signer: certificate SHA-256 digest: ...
  // Match each format explicitly; keep signer-count and certificate checks strict.
  const grab = (algo) => {
    const patterns = [
      new RegExp('^Signer #\\d+ certificate ' + algo + ' digest:\\s*([0-9a-fA-F:]+)', 'gm'),
      new RegExp('^V\\d+(?:\\.\\d+)? Signer: certificate ' + algo + ' digest:\\s*([0-9a-fA-F:]+)', 'gm')
    ];
    return patterns.flatMap((pattern) => [...text.matchAll(pattern)])
      .map((match) => hexOnly(match[1]))
      .filter((value) => value.length > 0);
  };
  const sha256 = grab('SHA-256'), sha1 = grab('SHA-1');
  return { signers: sha256.length, sha256: sha256[0], sha1: sha1[0] };
}

// ---------- CHANGELOG ----------
export function changelogSection(md, version) {
  const re = new RegExp(`^## \\[${version.replace(/\./g, '\\.')}\\][^\\n]*\\n`, 'm');
  const m = re.exec(md);
  if (!m) return null;
  const rest = md.slice(m.index + m[0].length);
  const next = rest.search(/^## /m);
  return (next < 0 ? rest : rest.slice(0, next)).trim();
}
export function changelogLead(md, version) {
  const sec = changelogSection(md, version);
  if (!sec) return null;
  return sec.split(/\n\s*\n/).map((p) => p.trim()).find((p) => p && !p.startsWith('#')) ?? null;
}

// ---------- version consistency ----------
// Decides whether the version in app/build.gradle.kts agrees with releases.json and CHANGELOG.md.
//
//  * Gradle version == newest recorded release: the normal case; versionCode must match the recorded APK when it is known.
//  * Gradle version  > newest recorded release: a PENDING release (documented, APK not published yet). Accepted only when
//    CHANGELOG.md has a real "## [x.y.z]" entry for it and its versionCode is higher than the published one.
//  * Anything else is refused: a version that is not x.y.z, one older than a recorded release, or a newer one that nobody documented.
export const hasChangelogEntry = (md, version) => new RegExp(`^## \\[${version.replace(/\./g, '\\.')}\\]`, 'm').test(md || '');
export const isSemver = (v) => /^\d+\.\d+\.\d+$/.test(v || '');

export function gradleVersion(text) {
  const name = (text || '').match(/versionName\s*=\s*"([^"]+)"/)?.[1];
  const code = parseInt((text || '').match(/versionCode\s*=\s*(\d+)/)?.[1], 10);
  return { name, code: Number.isNaN(code) ? undefined : code };
}

export function versionProblems(db, changelog, gradleText) {
  const problems = [], newest = sorted(db)[0];
  let pending = null;
  if (newest && !hasChangelogEntry(changelog, newest.version)) problems.push(`CHANGELOG.md has no "## [${newest.version}]" entry`);
  if (!gradleText) return { problems, pending };
  const g = gradleVersion(gradleText);
  if (!newest) return { problems, pending };
  if (!isSemver(g.name)) { problems.push(`app/build.gradle.kts versionName is ${g.name ?? 'missing'}, which is not a version like 1.2.3`); return { problems, pending }; }
  const order = cmp(g.name, newest.version);
  if (order === 0) {
    if (newest.versionCode !== undefined && newest.versionCode !== null && g.code !== newest.versionCode)
      problems.push(`app/build.gradle.kts versionCode is ${g.code}, but the published APK has ${newest.versionCode}`);
  } else if (order > 0) {
    const documented = hasChangelogEntry(changelog, g.name), before = problems.length;
    if (!documented) problems.push(`app/build.gradle.kts versionName is ${g.name}, newer than the newest release ${newest.version}, but CHANGELOG.md has no "## [${g.name}]" entry, so it is not a documented upcoming release`);
    const lastCode = sorted(db).map((r) => r.versionCode).find((c) => typeof c === 'number');
    if (g.code === undefined || (lastCode !== undefined && g.code <= lastCode)) problems.push(`app/build.gradle.kts versionCode is ${g.code}, but the pending release ${g.name} needs a number higher than ${lastCode ?? 'the previous one'}`);
    if (problems.length === before) pending = g.name;
  } else problems.push(`app/build.gradle.kts versionName is ${g.name}, older than the newest release ${newest.version}`);
  return { problems, pending };
}

// ---------- regions inside README.md ----------
const marks = (n) => ({ start: `<!-- ${n}:start (generated by tools/release/release.mjs, do not edit by hand) -->`, end: `<!-- ${n}:end -->` });
export const wrap = (n, body) => `${marks(n).start}\n${body}\n${marks(n).end}`;
export function regionOf(text, n) {
  const a = text.indexOf(`<!-- ${n}:start`), e = marks(n).end, b = text.indexOf(e);
  return a < 0 || b < 0 || b < a ? null : text.slice(a, b + e.length);
}
export function replaceRegion(text, n, body) {
  const cur = regionOf(text, n);
  if (!cur) throw new Error(`README.md is missing the ${n}:start / ${n}:end markers`);
  return text.replace(cur, () => wrap(n, body));
}

// ---------- renderers ----------
export function renderBadges(db) {
  const r = latestPublished(db);
  if (!r) return '';
  const b = (label, value, link, extra = '') => `[![${label}](https://img.shields.io/badge/${shield(label.toLowerCase())}-${shield(value)}-18181B?style=flat-square&labelColor=3F3F46${extra})](${link})`;
  const out = [b('Version', r.version, 'CHANGELOG.md')];
  out.push(b('Size', mb(r.size), '#-releases'), b('SHA-256', 'verified on release', '#-releases', '&logo=gnuprivacyguard&logoColor=white'));
  if (db.repo) out.push(`[![Downloads](https://img.shields.io/github/downloads/${db.repo}/total?style=flat-square&labelColor=3F3F46&color=18181B)](../../releases)`);
  return out.join('\n');
}

export function renderLatest(db, changelog) {
  const r = latestPublished(db);
  if (!r) return '> **No APK is published yet.** The download and its checksum appear here automatically when the first release is published.';
  const lead = changelogLead(changelog, r.version) || r.summary;
  const lines = [
    `> [!NOTE]`,
    `> **Latest: v${r.version}** · released ${r.date} · ${mb(r.size)} · Android ${r.minAndroid}+`,
    ...(lead ? ['>', `> ${lead.replace(/\n/g, ' ')}`] : []),
    '>',
    `> **[⬇️ Download ${assetOf(db, r)}](${relUrl(db, r)})** &nbsp;·&nbsp; SHA-256 \`${r.sha256.slice(0, 16)}…\` &nbsp;·&nbsp; [Verify it](#-releases) &nbsp;·&nbsp; [Changelog](CHANGELOG.md)`
  ];
  return lines.join('\n');
}

export function renderReleases(db) {
  const rel = sorted(db).filter(published), latest = latestPublished(db); // unreleased versions never appear
  const rows = rel.map((r) => {
    const tag = latest && r.version === latest.version ? ' 🟢 **latest**' : '';
    return `| **v${r.version}**${tag} | ${r.date} | Android ${r.minAndroid}+ | ${mb(r.size)} | \`${r.sha256.slice(0, 16)}…\` | [⬇️ ${assetOf(db, r)}](${relUrl(db, r)}) |`;
  });
  const out = ['| Version | Released | Requires | Size | SHA-256 | Download |', '|---|---|---|---|---|---|', ...rows].join('\n');
  if (!latest) return '_No release has been published yet._';
  const parts = [out, `\n**Full SHA-256 of v${latest.version}:**\n\n\`\`\`text\n${latest.sha256}  ${assetOf(db, latest)}\n\`\`\``];

  const info = [['File', `\`${assetOf(db, latest)}\` · ${mb(latest.size)}`], ['Package', `\`${latest.package ?? db.packageName}\``]];
  if (latest.versionCode !== undefined) info.push(['Version code', String(latest.versionCode)]);
  const sdk = latest.minSdk ? `API ${latest.minSdk}` + (latest.targetSdk ? `, built for API ${latest.targetSdk}` : '') : '';
  info.push(['Android', `${latest.minAndroid}+${sdk ? ` (${sdk})` : ''}`]);
  if (latest.abis?.length) info.push(['CPU', latest.abis.join(', ')]);
  if (latest.publishedAt) info.push(['Published', latest.publishedAt.replace('T', ' ').replace(/:\d\d(\.\d+)?Z$/, ' UTC')]);
  const sha1 = latest.certSha1 ? colonHex(latest.certSha1) : db.signingSha1;
  if (sha1) info.push(['Signing certificate SHA-1', `\`${sha1}\``]);
  const sha256 = latest.certSha256 ?? db.signingSha256;
  if (sha256) info.push(['Signing certificate SHA-256', `\`${colonHex(sha256)}\``]);
  parts.push(`\n**App info (v${latest.version})**\n\n| | |\n|---|---|\n${info.map(([k, v]) => `| ${k} | ${v} |`).join('\n')}`);

  if (latest.permissions?.length) {
    parts.push(`\n<details>\n<summary><b>Permissions declared by this APK (${latest.permissions.length})</b></summary>\n\n<br/>\n\n` +
      `Read straight from the published file, so this list cannot drift from what you install. Android asks you for the sensitive ones; the Permission Centre in the app explains each before it asks.\n\n` +
      `| Permission | Meaning |\n|---|---|\n${latest.permissions.map((p) => `| \`${p.replace(/^android\.permission\./, '')}\` | ${permLabel(p)} |`).join('\n')}\n\n</details>`);
  }
  return parts.join('\n');
}

function verifyCommands(db, r) {
  const f = assetOf(db, r), u = absUrl(db, r);
  const lines = [];
  if (u) {
    lines.push('Download and check in one step (Linux, macOS):', '', '```bash', `curl -fLO ${u}`, `echo "${r.sha256}  ${f}" | sha256sum -c -        # Linux`, `echo "${r.sha256}  ${f}" | shasum -a 256 -c -    # macOS`, '```', '');
  } else {
    lines.push('Compare your file with the value above:', '', '```bash', `sha256sum ${f}          # Linux`, `shasum -a 256 ${f}      # macOS`, '```', '');
  }
  lines.push('Windows (PowerShell), prints `True` when it matches:', '', '```powershell', `(Get-FileHash .\\${f} -Algorithm SHA256).Hash -eq "${r.sha256.toUpperCase()}"`, '```');
  return lines.join('\n');
}

export function renderVerify(db) {
  const r = latestPublished(db);
  if (!r) return '<details>\n<summary><b>🔐 Verify your download</b></summary>\n\n<br/>\n\nChecksums appear here as soon as an APK is published.\n\n</details>';
  const sha1 = r.certSha1 ? colonHex(r.certSha1) : db.signingSha1;
  return [
    '<details>', `<summary><b>🔐 Verify your download (v${r.version})</b></summary>`, '', '<br/>', '',
    `Expected SHA-256 of \`${assetOf(db, r)}\` (also in [\`releases/SHA256SUMS\`](releases/README.md)):`, '', '```text', r.sha256, '```', '',
    verifyCommands(db, r), '',
    `Then check the signing certificate with \`apksigner verify --print-certs ${assetOf(db, r)}\`${sha1 ? `. Its SHA-1 must be \`${sha1}\`` : ''}.`,
    'If either value differs, do not install the file.', '', '</details>'
  ].join('\n');
}

export const renderSums = (db) => sorted(db).filter(published).map((r) => `${r.sha256}  ${assetOf(db, r)}`).join('\n');

// What the website's Download and verify page needs (legal/release.json, read by legal/site/build.mjs).
export function renderSiteJson(db) {
  const r = latestPublished(db);
  return JSON.stringify(r
    ? { latestVersion: r.version, latestApk: assetOf(db, r), latestSha256: r.sha256, latestSize: mb(r.size), latestDate: r.date }
    : { latestVersion: 'not yet published', latestApk: fill(db.assetName, 'x.y.z'), latestSha256: 'shown once the first APK is published', latestSize: '', latestDate: '' }, null, 2) + '\n';
}

// A small machine-readable manifest, handy for an in-app "check for updates" or any script.
export function renderLatestJson(db) {
  const r = latestPublished(db);
  if (!r) return JSON.stringify({ app: db.app, published: false }, null, 2) + '\n';
  return JSON.stringify({
    app: db.app, package: r.package ?? db.packageName, version: r.version, versionCode: r.versionCode ?? null, date: r.date,
    minAndroid: r.minAndroid, minSdk: r.minSdk ?? null, targetSdk: r.targetSdk ?? null,
    file: assetOf(db, r), size: r.size, sha256: r.sha256,
    url: absUrl(db, r), signingCertSha1: r.certSha1 ? colonHex(r.certSha1) : db.signingSha1 ?? null,
    signingCertSha256: r.certSha256 ? colonHex(r.certSha256) : db.signingSha256 ? colonHex(db.signingSha256) : null,
    permissions: r.permissions ?? null
  }, null, 2) + '\n';
}

// ---------- GitHub release body ----------
const NOTE_START = '<!-- avoenix-verify:start -->', NOTE_END = '<!-- avoenix-verify:end -->';
export function renderNotes(db, r, existingBody, changelog) {
  const f = assetOf(db, r), u = absUrl(db, r);
  const rows = [['File', `\`${f}\``], ['Size', mb(r.size)], ['SHA-256', `\`${r.sha256}\``], ['Package', `\`${r.package ?? db.packageName}\``]];
  if (r.versionCode !== undefined) rows.push(['Version code', String(r.versionCode)]);
  rows.push(['Requires', `Android ${r.minAndroid}+`]);
  const sha1 = r.certSha1 ? colonHex(r.certSha1) : db.signingSha1;
  if (sha1) rows.push(['Signing certificate SHA-1', `\`${sha1}\``]);
  const block = [NOTE_START, '### 🔐 Verify this download', '', '| | |', '|---|---|', ...rows.map(([k, v]) => `| ${k} | ${v} |`), '',
    '```bash', ...(u ? [`curl -fLO ${u}`] : []), `echo "${r.sha256}  ${f}" | sha256sum -c -`, '```', '',
    '_Generated automatically from the uploaded file. If your checksum differs, do not install it._', NOTE_END].join('\n');
  let body = (existingBody ?? '').replace(new RegExp(`${NOTE_START}[\\s\\S]*?${NOTE_END}\\n*`), '').trim();
  if (!body) body = changelogSection(changelog, r.version) ?? r.summary ?? '';
  return (body ? body + '\n\n' : '') + block + '\n';
}
