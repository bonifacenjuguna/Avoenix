// Avoenix legal site builder. No dependencies. Run: node site/build.mjs [--strict]
// Reads  legal/config.json, legal/app/*.md (in the app AND on the website), legal/web/*.md (website only)
// Writes legal/dist/  (this is what Vercel serves)
import { readFileSync, writeFileSync, readdirSync, mkdirSync, rmSync, copyFileSync, existsSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { createHash } from 'node:crypto';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const OUT = join(ROOT, 'dist');
const STRICT = process.argv.includes('--strict');
// Icon links carry a short hash of the icon files, so a changed logo reaches browsers at once instead of after their cache expires.
const ICON_FILES = ['favicon.ico', 'assets/favicon.png', 'assets/apple-touch-icon.png'];
const ICON_V = createHash('sha1').update(ICON_FILES.map((f) => readFileSync(join(ROOT, 'site', f))).join('|')).digest('hex').slice(0, 8);
// Admin assets use a content hash so browsers cannot keep an older dashboard after a deployment.
const ADMIN_FILES = ['admin.css', 'admin.js'];
const ADMIN_V = createHash('sha1').update(ADMIN_FILES.map((f) => readFileSync(join(ROOT, 'site', f))).join('|')).digest('hex').slice(0, 8);
const problems = [];
const warn = (m) => problems.push(m);

const config = JSON.parse(readFileSync(join(ROOT, 'config.json'), 'utf8'));
for (const [k, v] of Object.entries(config)) if (String(v).startsWith('REPLACE')) warn(`config.json "${k}" still says REPLACE`);

// The signing fingerprint is repeated in config.json because Vercel only sees the legal/ folder. Catch drift when the repo is whole.
const relFile = join(ROOT, '..', 'releases', 'releases.json');
if (existsSync(relFile)) {
  try { const r = JSON.parse(readFileSync(relFile, 'utf8')); if (r.signingSha1 && r.signingSha1 !== config.signingSha1) warn(`config.json signingSha1 differs from releases/releases.json`); } catch { /* ignore */ }
}

// ---------- helpers ----------
const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const slugify = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
// legal/release.json is written by tools/release/release.mjs when an APK is published (latest version, file name, SHA-256).
// It is kept out of config.json because config.json is bundled into the app.
let releaseVars = {};
try { releaseVars = JSON.parse(readFileSync(join(ROOT, 'release.json'), 'utf8')); } catch { /* optional */ }
const vars = { ...releaseVars, ...config };
const fill = (s) => s.replace(/\{\{(\w+)\}\}/g, (m, k) => (k in vars ? String(vars[k]) : (warn(`unknown placeholder ${m}`), m)));
const plain = (md) => md.replace(/```[\s\S]*?```/g, ' ').replace(/`([^`]+)`/g, '$1').replace(/\[([^\]]+)\]\([^)]*\)/g, '$1').replace(/[#>*|_-]{1,}/g, ' ').replace(/\s+/g, ' ').trim();

const GROUP_ORDER = ['Start here', 'Agreements', 'Privacy and data', 'Third parties', 'Open-source licenses', 'Support'];
const gRank = (g) => { const i = GROUP_ORDER.indexOf(g); return i < 0 ? GROUP_ORDER.length : i; };

// ---------- icons (inline SVG, no requests) ----------
const PATHS = {
  search: '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.5-3.5"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/>',
  moon: '<path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z"/>',
  menu: '<path d="M4 7h16M4 12h16M4 17h16"/>',
  x: '<path d="M6 6l12 12M18 6 6 18"/>',
  arrow: '<path d="M5 12h14M13 6l6 6-6 6"/>',
  chevron: '<path d="m9 6 6 6-6 6"/>',
  shield: '<path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"/><path d="m9 12 2 2 4-4"/>',
  lock: '<rect x="4" y="10" width="16" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3"/>',
  phone: '<rect x="7" y="2" width="10" height="20" rx="2"/><path d="M11 18h2"/>',
  bell: '<path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9"/><path d="M10 21a2 2 0 0 0 4 0"/>',
  eye: '<path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
  layers: '<path d="m12 3 9 5-9 5-9-5z"/><path d="m3 13 9 5 9-5"/>',
  download: '<path d="M12 3v12m0 0-4-4m4 4 4-4M4 21h16"/>',
  mail: '<rect x="3" y="5" width="18" height="14" rx="2"/><path d="m3 7 9 6 9-6"/>',
  trash: '<path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/>',
  file: '<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5"/>',
  mic: '<rect x="9" y="3" width="6" height="12" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
  capture: '<rect x="3" y="6" width="18" height="14" rx="2"/><circle cx="12" cy="13" r="3.5"/><path d="M8 6l1.5-2h5L16 6"/>',
  access: '<circle cx="12" cy="5" r="2"/><path d="M5 9h14M12 9v6m-3 6 3-6 3 6"/>',
  overlay: '<rect x="3" y="4" width="18" height="14" rx="2"/><rect x="11" y="10" width="8" height="6" rx="1"/>',
  stop: '<circle cx="12" cy="12" r="9"/><rect x="9" y="9" width="6" height="6" rx="1"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/>',
  link: '<path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"/>',
  print: '<path d="M7 9V3h10v6M7 17H5a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2h-2"/><rect x="7" y="14" width="10" height="7" rx="1"/>',
  key: '<circle cx="8" cy="15" r="4"/><path d="m11 12 9-9M16 7l3 3"/>',
  help: '<circle cx="12" cy="12" r="9"/><path d="M9.5 9.5a2.5 2.5 0 1 1 3.5 2.3c-.7.4-1 1-1 1.7M12 17h.01"/>',
};
const icon = (n, cls = '') => `<svg class="i ${cls}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${PATHS[n] || ''}</svg>`;
const LOGO = '<svg class="logo" viewBox="0 0 119.26 100" aria-hidden="true"><defs><linearGradient id="avlg" gradientUnits="userSpaceOnUse" x1="-8.25" y1="33.08" x2="127.51" y2="66.92"><stop offset="0.0" stop-color="#ffd400"/><stop offset="0.34" stop-color="#ffa000"/><stop offset="0.62" stop-color="#ff4a00"/><stop offset="1.0" stop-color="#ef2b16"/></linearGradient></defs><path fill="url(#avlg)" fill-rule="evenodd" d="M54.82,0 L27.47,40.07 L0,78.6 L16.17,78.6 L32.58,55.05 L65.99,100 L119.26,38.41 L101.31,38.53 L91.44,51.13 L74.08,27.71 Z M49.35,54.7 L76.1,54.58 L81.93,62.43 L67.9,79.31 Z M42.21,40.67 L54.7,22.47 L67.3,40.78 Z"/></svg>';

// ---------- tiny markdown ----------
function inline(text, links) {
  const stash = [];
  const keep = (h) => `\u0000${stash.push(h) - 1}\u0000`;
  let s = text;
  s = s.replace(/`([^`]+)`/g, (_, c) => keep(`<code>${esc(c)}</code>`));
  s = s.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, href) => {
    if (href.startsWith('/')) links.push(href.split('#')[0]);
    const ext = /^https?:/.test(href);
    return keep(`<a href="${esc(href)}"${ext ? ' rel="noopener noreferrer"' : ''}>${esc(label)}</a>`);
  });
  s = s.replace(/(https?:\/\/[^\s<)]+[^\s<).,;:])/g, (u) => keep(`<a href="${esc(u)}" rel="noopener noreferrer">${esc(u)}</a>`));
  s = s.replace(/(^|[\s(])([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,})/g, (m, pre, mail) => pre + keep(`<a href="mailto:${esc(mail)}">${esc(mail)}</a>`));
  s = esc(s);
  s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>').replace(/(^|[\s(])\*([^*\s][^*]*)\*(?=[\s).,;:!?]|$)/g, '$1<em>$2</em>');
  return s.replace(/\u0000(\d+)\u0000/g, (_, i) => stash[Number(i)]);
}

const CALLOUT = { NOTE: ['info', 'Note', ''], TIP: ['shield', 'Good to know', 'tip'], WARNING: ['info', 'Take care', 'warn'], IMPORTANT: ['info', 'Important', 'warn'] };

function markdown(src, links, layout) {
  const lines = src.split('\n'); const out = []; const toc = []; const heads = []; let i = 0; let openQ = false;
  const closeQ = () => { if (openQ) { out.push('</div></details>'); openQ = false; } };
  const cells = (l) => l.trim().replace(/^\||\|$/g, '').split('|').map((c) => c.trim());
  let firstPara = true;
  while (i < lines.length) {
    const l = lines[i];
    if (!l.trim()) { i++; continue; }
    if (l.startsWith('```')) { const buf = []; i++; while (i < lines.length && !lines[i].startsWith('```')) buf.push(lines[i++]); i++; out.push(`<pre><code>${esc(buf.join('\n'))}</code></pre>`); continue; }
    const h = l.match(/^(#{1,3})\s+(.*)$/);
    if (h) {
      const n = h[1].length, text = h[2], id = slugify(text);
      heads.push(text);
      if (n === 1) { i++; continue; }
      if (n === 2) { closeQ(); toc.push({ id, text }); }
      if (n === 3 && layout === 'faq') { closeQ(); out.push(`<details class="faq-q" id="${id}"><summary>${inline(text, links)}</summary><div class="faq-a">`); openQ = true; i++; continue; }
      out.push(`<h${n} id="${id}">${inline(text, links)}<a class="anchor" href="#${id}" aria-label="Link to this section">#</a></h${n}>`); i++; continue;
    }
    if (/^---+$/.test(l.trim())) { out.push('<hr>'); i++; continue; }
    const img = l.match(/^!\[([^\]]*)\]\((\S+)\)\s*$/);
    if (img) { out.push(`<figure><img src="${esc(img[2])}" alt="${esc(img[1])}" width="260" loading="lazy"></figure>`); i++; continue; }
    if (l.startsWith('>')) {
      const buf = []; while (i < lines.length && lines[i].startsWith('>')) buf.push(lines[i++].replace(/^>\s?/, ''));
      const tag = (buf[0] || '').match(/^\[!(NOTE|TIP|WARNING|IMPORTANT)\]\s*$/);
      if (tag) { const [ic, label, cls] = CALLOUT[tag[1]]; out.push(`<div class="callout ${cls}">${icon(ic)}<div><span class="k">${label}</span><p>${inline(buf.slice(1).join(' '), links)}</p></div></div>`); }
      else out.push(`<blockquote>${inline(buf.join(' '), links)}</blockquote>`);
      continue;
    }
    if (l.startsWith('|') && /^\|?\s*:?-+/.test(lines[i + 1] || '')) {
      const head = cells(l); i += 2; const rows = [];
      while (i < lines.length && lines[i].startsWith('|')) rows.push(cells(lines[i++]));
      out.push(`<div class="table"><table><thead><tr>${head.map((c) => `<th>${inline(c, links)}</th>`).join('')}</tr></thead><tbody>${rows.map((r) => `<tr>${r.map((c, ci) => `<td data-label="${esc(head[ci] || '')}">${inline(c, links)}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`); continue;
    }
    const ul = l.match(/^[-*]\s+/), ol = l.match(/^\d+\.\s+/);
    if (ul || ol) { const tag = ul ? 'ul' : 'ol', re = ul ? /^[-*]\s+/ : /^\d+\.\s+/, items = []; while (i < lines.length && re.test(lines[i])) items.push(`<li>${inline(lines[i++].replace(re, ''), links)}</li>`); out.push(`<${tag}>${items.join('')}</${tag}>`); continue; }
    const buf = []; while (i < lines.length && lines[i].trim() && !/^(#{1,3}\s|```|>|\||[-*]\s|\d+\.\s|---+$|!\[)/.test(lines[i])) buf.push(lines[i++]);
    if (!buf.length) { buf.push(lines[i++]); }
    const joined = buf.join('\n');
    if (firstPara && /^\*\*The short version:?\*\*/.test(joined)) {
      out.push(`<div class="callout">${icon('shield')}<div><span class="k">The short version</span><p>${inline(joined.replace(/^\*\*The short version:?\*\*:?\s*/, ''), links)}</p></div></div>`);
    } else out.push(`<p>${buf.map((b) => inline(b, links)).join('<br>')}</p>`);
    firstPara = false;
  }
  closeQ();
  return { html: out.join('\n'), toc, heads };
}

// ---------- documents ----------
function parseDoc(file, kind) {
  const raw = readFileSync(file, 'utf8').replace(/\r\n/g, '\n');
  const m = raw.match(/^---\n([\s\S]*?)\n---\n?/);
  if (!m) { warn(`${file}: missing front matter`); return null; }
  const meta = {};
  for (const line of m[1].split('\n')) { const i = line.indexOf(':'); if (i > 0) meta[line.slice(0, i).trim()] = line.slice(i + 1).trim(); }
  for (const k of ['title', 'summary', 'group', 'order', 'version', 'updated']) if (!meta[k]) warn(`${file}: front matter "${k}" is missing`);
  const slug = file.split('/').pop().replace(/\.md$/, '');
  return { slug, kind, inApp: kind === 'app', title: meta.title, summary: meta.summary, group: meta.group, order: Number(meta.order || 99), version: meta.version, updated: meta.updated, layout: meta.layout || '', body: fill(raw.slice(m[0].length)) };
}
const list = (dir) => (existsSync(dir) ? readdirSync(dir).filter((f) => f.endsWith('.md')).sort().map((f) => join(dir, f)) : []);
const docs = [...list(join(ROOT, 'app')).map((f) => parseDoc(f, 'app')), ...list(join(ROOT, 'web')).map((f) => parseDoc(f, 'web'))].filter(Boolean);
const bySlug = new Map(docs.map((d) => [d.slug, d]));
const seen = new Set();
for (const d of docs) { if (seen.has(d.slug)) warn(`duplicate slug "${d.slug}" (in both app/ and web/)`); seen.add(d.slug); }
const reserved = new Set(['index', '404', 'assets', 'style', 'app', 'theme', 'legal', 'sitemap', 'robots', 'search', 'admin', 'api']);
for (const d of docs) if (reserved.has(d.slug)) warn(`slug "${d.slug}" is reserved`);
for (const d of docs) if (!GROUP_ORDER.includes(d.group)) warn(`${d.slug}: group "${d.group}" is not in the group list in build.mjs`);
const sorted = [...docs].sort((a, b) => gRank(a.group) - gRank(b.group) || a.order - b.order);
const groups = GROUP_ORDER.filter((g) => docs.some((d) => d.group === g));
const need = (slug) => { if (!bySlug.has(slug)) { warn(`build.mjs refers to /${slug}, which does not exist`); return { slug, title: slug, summary: '' }; } return bySlug.get(slug); };

// ---------- page shell ----------
const year = new Date().getFullYear();
const NAV = [['/', 'Overview'], ['/privacy-at-a-glance', 'Privacy'], ['/terms', 'Terms'], ['/permissions', 'Permissions'], ['/faq', 'Help']];
const OG = `${config.site}/assets/og.png`;

function shell({ title, desc, path, body, current = '', type = 'article' }) {
  const url = config.site + (path === '/' ? '' : path);
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>${esc(title)}</title>
<meta name="description" content="${esc(desc)}">
<link rel="canonical" href="${esc(url)}">
<meta name="color-scheme" content="dark light">
<meta name="theme-color" content="#09090b" media="(prefers-color-scheme: dark)">
<meta name="theme-color" content="#fbf8f4" media="(prefers-color-scheme: light)">
<meta property="og:site_name" content="${esc(config.appName)}">
<meta property="og:type" content="${type === 'website' ? 'website' : 'article'}">
<meta property="og:title" content="${esc(title)}">
<meta property="og:description" content="${esc(desc)}">
<meta property="og:url" content="${esc(url)}">
<meta property="og:image" content="${esc(OG)}">
<meta name="twitter:card" content="summary_large_image">
<link rel="icon" href="/favicon.ico?v=${ICON_V}" sizes="any">
<link rel="icon" type="image/png" href="/assets/favicon.png?v=${ICON_V}">
<link rel="apple-touch-icon" href="/assets/apple-touch-icon.png?v=${ICON_V}">
<link rel="preload" href="/assets/fonts/inter-400.woff" as="font" type="font/woff" crossorigin>
<link rel="preload" href="/assets/fonts/inter-800.woff" as="font" type="font/woff" crossorigin>
<link rel="stylesheet" href="/style.css">
<script src="/theme.js"></script>
</head>
<body>
<a class="skip" href="#main">Skip to content</a>
<header class="top"><div class="wrap bar">
  <a class="brand" href="/" aria-label="${esc(config.appName)} home">${LOGO}<b>${esc(config.appName.toUpperCase())}</b><small>Trust centre</small></a>
  <nav class="nav" aria-label="Main">${NAV.map(([h, t]) => `<a href="${h}"${h === current ? ' aria-current="page"' : ''}>${t}</a>`).join('')}</nav>
  <div class="tools">
    <button class="tbtn js-only" type="button" data-search aria-label="Search documents">${icon('search')}<span class="lbl">Search</span><kbd>/</kbd></button>
    <button class="tbtn theme js-only" id="theme" type="button" aria-label="Switch between light and dark">${icon('sun', 'sun')}${icon('moon', 'moon')}</button>
    <a class="tbtn" href="/#all" data-browse aria-label="Browse all documents">${icon('menu')}<span class="lbl">All documents</span></a>
  </div>
</div></header>
<div id="sx" class="veil" hidden role="dialog" aria-modal="true" aria-label="Search">
  <div class="sheet">
    <div class="sx-head">${icon('search')}<input id="sx-input" type="search" placeholder="Search every document, for example “screenshot” or “delete”" autocomplete="off" spellcheck="false" aria-label="Search"><button class="tbtn" id="sx-close" type="button" aria-label="Close search">${icon('x')}</button></div>
    <ul id="sx-list" class="sx-list" role="listbox"></ul>
    <div class="sx-foot"><span>↑ ↓ to move</span><span>Enter to open</span><span>Esc to close</span></div>
  </div>
</div>
<div id="browse" class="veil" hidden role="dialog" aria-modal="true" aria-label="All documents">
  <div class="browse">
    <div class="browse-head"><h2>All documents</h2><button class="tbtn" id="browse-close" type="button" aria-label="Close">${icon('x')}</button></div>
    <div id="browse-grid" class="browse-grid"><p class="muted">Loading…</p></div>
  </div>
</div>
<main id="main">
${body}
</main>
<footer class="foot"><div class="wrap">
  <div class="foot-grid">
    <div class="foot-brand">
      <a class="brand" href="/">${LOGO}<b>${esc(config.appName.toUpperCase())}</b></a>
      <p>Automation and control for Android. Everything runs on your phone.</p>
      <p><a href="mailto:${esc(config.email)}">${esc(config.email)}</a></p>
    </div>
    ${footCol('Agreements', ['terms', 'acceptable-use', 'automation-disclaimer', 'your-content'])}
    ${footCol('Your data', ['privacy', 'data-we-handle', 'permissions', 'data-deletion', 'your-rights'])}
    ${footCol('Help', ['faq', 'contact', 'security', 'verify-download', 'glossary'])}
    ${footCol('This site', ['about', 'changelog', 'cookies', 'website-terms', 'copyright'])}
  </div>
  <div class="foot-base">
    <span>© ${year} ${esc(config.owner)} · ${esc(config.country)}</span>
    <span>Documents effective ${esc(config.effective)} · <a href="/legal.json">legal.json</a> · <a href="/sitemap.xml">Sitemap</a></span>
  </div>
</div></footer>
<script src="/app.js" defer></script>
</body>
</html>`;
}
function footCol(title, slugs) {
  return `<div><h2>${esc(title)}</h2><ul>${slugs.map((s) => { const d = need(s); return `<li><a href="/${d.slug}">${esc(d.title)}</a></li>`; }).join('')}</ul></div>`;
}

// ---------- build ----------
// Every image the pages and scripts point at gets ?v=<hash of that file>. Without it a browser keeps showing an old picture
// (for example an old mascot) from its cache for days, because the address never changed.
function bustImages(dir) {
  const hashOf = new Map();
  const v = (name) => { if (!hashOf.has(name)) hashOf.set(name, createHash('sha1').update(readFileSync(join(dir, 'assets', name))).digest('hex').slice(0, 8)); return hashOf.get(name); };
  const walk = (d) => readdirSync(d).flatMap((f) => { const p = join(d, f); return statSync(p).isDirectory() ? (f === 'fonts' ? [] : walk(p)) : [p]; });
  const re = /(\/assets\/)([\w.-]+\.(?:png|jpg|jpeg|webp|svg|gif|ico))(?![\w.?-])/g;
  for (const f of walk(dir).filter((p) => /\.(html|js|css|json)$/.test(p))) {
    const t = readFileSync(f, 'utf8');
    const out = t.replace(re, (m, pre, name) => (existsSync(join(dir, 'assets', name)) ? `${pre}${name}?v=${v(name)}` : m));
    if (out !== t) writeFileSync(f, out);
  }
}

rmSync(OUT, { recursive: true, force: true });
mkdirSync(join(OUT, 'assets', 'fonts'), { recursive: true });
mkdirSync(join(OUT, '.well-known'), { recursive: true });
for (const f of ['style.css', 'app.js', 'theme.js', 'admin.js', 'admin.css', 'favicon.ico']) copyFileSync(join(ROOT, 'site', f), join(OUT, f));
const copyDir = (from, to) => { for (const f of readdirSync(from)) { const p = join(from, f); if (statSync(p).isDirectory()) { mkdirSync(join(to, f), { recursive: true }); copyDir(p, join(to, f)); } else copyFileSync(p, join(to, f)); } };
copyDir(join(ROOT, 'site/assets'), join(OUT, 'assets'));
writeFileSync(join(OUT, 'admin.html'), readFileSync(join(ROOT, 'site', 'admin.html'), 'utf8').replaceAll('{{ICON_V}}', ICON_V).replaceAll('{{ADMIN_V}}', ADMIN_V));

// Everyday words people type that the documents phrase differently. Only affects search.
const KEYWORDS = {
  'screen-capture-and-audio': 'camera screenshot record recording video microphone mic audio sound',
  'permissions': 'permission access allow allowed android settings',
  'data-deletion': 'delete remove erase wipe uninstall gdpr forget',
  'data-retention': 'delete remove erase how long keep stored',
  'privacy': 'gdpr data tracking track private personal',
  'privacy-at-a-glance': 'summary short simple gdpr tracking ads',
  'google-signin': 'login log in sign account gmail',
  'account-data': 'login profile sign account',
  'security': 'vulnerability hack bug breach report safe encrypt',
  'contact': 'email support help write message reach',
  'children': 'kids child age minor parent teen',
  'accessibility-disclosure': 'automation tap click scroll read screen',
  'notification-access': 'alerts notify rules messages',
  'overlay-disclosure': 'floating bubble button draw display over',
  'automation-disclaimer': 'risk ban danger flow mistake',
  'backup-data': 'export import restore avx password encrypt',
  'verify-download': 'install apk checksum sha download genuine safe',
  'licenses': 'open source license libraries credits',
  'terms': 'rules agreement conditions legal',
  'cookies': 'tracking analytics browser website',
  'copyright': 'dmca takedown trademark infringement',
};
const readTime = (md) => Math.max(1, Math.round(plain(md).split(' ').length / 210));
const allLinks = []; const searchIndex = []; const linkMap = new Map();

for (const d of docs) {
  const links = []; const { html, toc, heads } = markdown(d.body, links, d.layout);
  allLinks.push(...links.map((l) => [d.slug, l]));
  linkMap.set(d.slug, [...new Set(links.map((l) => l.slice(1)))].filter((s) => s && s !== d.slug && bySlug.has(s)));
  d.min = readTime(d.body);
  searchIndex.push({ u: `/${d.slug}`, t: d.title, s: d.summary, g: d.group, app: d.inApp, h: heads.join(' · ') + ' ' + (KEYWORDS[d.slug] || ''), b: plain(d.body).slice(0, 6000) });
  d.html = html; d.toc = toc;
}
for (const [from, to] of allLinks) if (!seen.has(to.slice(1))) warn(`${from}.md links to ${to}, which does not exist`);

for (const d of docs) {
  const badge = d.inApp ? '<span class="chip on">In the app, offline</span><span class="chip">Also on the web</span>' : '<span class="chip web">Website only</span>';
  const sideNav = `<nav aria-label="All documents">${groups.map((g) => `<details${g === d.group ? ' open' : ''}><summary>${esc(g)}</summary><ul>${sorted.filter((x) => x.group === g).map((x) => `<li><a href="/${x.slug}"${x.slug === d.slug ? ' aria-current="page"' : ''}>${esc(x.title)}</a></li>`).join('')}</ul></details>`).join('')}</nav>`;
  const tocList = d.toc.length >= 3 ? d.toc.map((t) => `<li><a href="#${t.id}">${esc(t.text.replace(/^\d+\.\s*/, ''))}</a></li>`).join('') : '';
  const mobileToc = tocList ? `<details class="toc-m"><summary>On this page</summary><ol>${tocList}</ol></details>` : '';
  const rail = `<aside class="rail" aria-label="On this page">${tocList ? `<p>On this page</p><ol>${tocList}</ol>` : ''}<a class="back" href="/#all">← All documents</a></aside>`;
  const sib = sorted.filter((x) => x.group === d.group); const at = sib.findIndex((x) => x.slug === d.slug);
  const prev = at > 0 ? sib[at - 1] : null, next = at < sib.length - 1 ? sib[at + 1] : null;
  const pager = prev || next ? `<nav class="pager" aria-label="More in ${esc(d.group)}">${prev ? `<a class="prev" href="/${prev.slug}"><small>Previous</small>${esc(prev.title)}</a>` : '<span></span>'}${next ? `<a class="next" href="/${next.slug}"><small>Next</small>${esc(next.title)}</a>` : ''}</nav>` : '';
  const rel = (linkMap.get(d.slug) || []).slice(0, 8);
  const related = rel.length ? `<section class="related"><h2>Related</h2><ul>${rel.map((s) => `<li><a href="/${s}">${esc(bySlug.get(s).title)}</a></li>`).join('')}</ul></section>` : '';
  const subject = encodeURIComponent(`Feedback: ${d.title}`);
  const body = `<div class="wrap layout">
<aside class="side">${sideNav}</aside>
<article class="doc">
<p class="crumb"><a href="/">Home</a>${icon('chevron')}<a href="/#all">${esc(d.group)}</a>${icon('chevron')}<span>${esc(d.title)}</span></p>
<h1>${esc(d.title)}</h1>
<p class="lede">${esc(d.summary)}</p>
<div class="meta">${badge}<span class="ver">Version ${esc(d.version)} · updated ${esc(d.updated)} · ${d.min} min read</span><span class="sp"></span><button class="tool js-only" id="copy" type="button">${icon('link')}<span>Copy link</span></button><button class="tool js-only" id="print" type="button">${icon('print')}<span>Print</span></button></div>
${mobileToc}
<div class="prose">
${d.html}
</div>
<aside class="feedback"><p><strong>Is anything here unclear?</strong> Tell us and we will fix the wording. Please do not send passwords or private screenshots.</p><a class="btn" href="mailto:${esc(config.email)}?subject=${subject}">${icon('mail')}Send feedback</a></aside>
${pager}
${related}
</article>
${rail}
</div>`;
  writeFileSync(join(OUT, `${d.slug}.html`), shell({ title: `${d.title} · ${config.appName}`, desc: d.summary, path: `/${d.slug}`, body, current: ['faq', 'terms', 'permissions'].includes(d.slug) || d.slug === 'privacy-at-a-glance' ? `/${d.slug}` : '' }));
}

// ---------- home ----------
const T = (slug) => need(slug).title;
const task = (slug, ic, title, text) => { need(slug); return `<a class="card" href="/${slug}"><span class="ico">${icon(ic)}</span><h3>${esc(title)}</h3><p>${esc(text)}</p><span class="go">Open${icon('arrow')}</span></a>`; };
const promise = (slug, ic, title, text) => { need(slug); return `<a class="card big" href="/${slug}"><span class="ico">${icon(ic)}</span><h3>${esc(title)}</h3><p>${esc(text)}</p><span class="go">Read how${icon('arrow')}</span></a>`; };
const perm = (slug, ic, title, does, never) => { need(slug); return `<article class="perm"><header><span class="ico card-ico">${icon(ic)}</span><h3>${esc(title)}</h3></header><dl><div><dt class="does">What it does</dt><dd>${esc(does)}</dd></div><div><dt class="never">What it never does</dt><dd>${esc(never)}</dd></div></dl><a class="more" href="/${slug}">Read the full disclosure →</a></article>`; };

const permCount = (() => { try { const t = bySlug.get('permissions').body; return t.split('\n').filter((l) => /^\|/.test(l)).length - 2; } catch { return 12; } })();
const homeBody = `<section class="hero"><div class="wrap hero-grid">
  <div>
    <p class="eyebrow">Trust centre</p>
    <h1>Your phone. Your data. <em>Your call.</em></h1>
    <p class="lead">${esc(config.appName)} keeps your flows, files and screen on your device. Here is every promise we make, every permission we ask for and every rule we ask you to follow, in plain words.</p>
    <div class="cta"><a class="btn primary" href="/privacy-at-a-glance">Privacy in one page${icon('arrow')}</a><a class="btn" href="/data-deletion">${icon('trash')}Delete my data</a><button class="btn js-only" type="button" data-search>${icon('search')}Search</button></div>
  </div>
  <div class="hero-art" aria-hidden="true"><span class="bubble">Hi, I am Avo. Your flows and files stay on your phone.</span><img src="/assets/avo.png" alt="" width="360" height="470"></div>
</div></section>
<div class="wrap">
  <div class="facts" role="list">
    <div class="fact" role="listitem"><b>0</b><span>flows, files or screens sent to a server</span></div>
    <div class="fact" role="listitem"><b>0</b><span>ads, analytics or trackers</span></div>
    <div class="fact" role="listitem"><b>${permCount}</b><span>permissions, each explained before it is asked</span></div>
    <div class="fact" role="listitem"><b>1</b><span>optional internet use: Google sign-in and its small record</span></div>
  </div>

  <section class="sec"><h2>What do you need today?</h2><p class="sub">Pick the thing you came for. Every card goes straight to the answer.</p>
    <div class="cards">
      ${task('data-we-handle', 'layers', 'What data does Avoenix touch?', 'A plain table of every kind of data, where it lives and how long it stays.')}
      ${task('permissions', 'key', 'Why does it need these permissions?', 'Each Android permission, what it allows and what happens if you say no.')}
      ${task('data-deletion', 'trash', 'Delete my data', 'Step by step, inside the app and on your phone. Includes what Google asks for.')}
      ${task('security', 'shield', 'Is it safe? Report a problem', 'How Avoenix protects you and how to report a vulnerability.')}
      ${task('terms', 'file', 'Read the Terms of Use', 'The rules for using Avoenix and what we do not promise.')}
      ${task('contact', 'mail', 'Contact us', 'What to include so we can help you quickly.')}
    </div>
  </section>

  <section class="sec"><h2>Four promises, and where to check them</h2><p class="sub">Short claims are easy to make. Each of these links to the document that backs it up.</p>
    <div class="cards">
      ${promise('privacy', 'phone', 'Stays on your phone', 'Your flows, screenshots and screen content never reach a server. Signing in only adds a small sign-in record.')}
      ${promise('accessibility-disclosure', 'eye', 'Only apps you pick', 'It observes only the apps you select and never reads password fields.')}
      ${promise('automation-disclaimer', 'stop', 'Easy to stop', 'Emergency stop, timeouts, rate limits and a loop breaker are built in.')}
      ${promise('third-party-services', 'shield', 'No hidden extras', 'No advertising, analytics or crash-reporting services. Every outside party is listed.')}
    </div>
  </section>

  <section class="sec"><h2>The four sensitive permissions, in plain words</h2><p class="sub">These are powerful on any phone. Here is exactly how Avoenix limits itself.</p>
    <div class="split">
      ${perm('accessibility-disclosure', 'access', 'Accessibility service', 'Reads text and layout in apps you select, and taps or scrolls when a flow you built runs.', 'Read password fields, work in apps you did not select, or send what it sees anywhere.')}
      ${perm('notification-access', 'bell', 'Notification access', 'Reads the title and text of notifications from apps you approve, only to match your rules.', 'Keep the words. The text is matched and dropped. History stores no notification content.')}
      ${perm('screen-capture-and-audio', 'capture', 'Screen capture and microphone', 'Takes screenshots and records the screen when you ask. Microphone audio is optional.', 'Record in secret. Android and Avoenix both show a notice, and nothing is uploaded.')}
      ${perm('overlay-disclosure', 'overlay', 'Display over other apps', 'Draws a small floating control with tools like Screenshot, Record and Observe.', 'Draw fake screens, cover other apps’ buttons or read other apps by itself.')}
    </div>
  </section>

  <section class="sec" id="all"><h2>All documents</h2><p class="sub">${docs.length} documents in ${groups.length} groups. Ones marked <em>In the app</em> are also inside Avoenix and work offline.</p>
    <div class="finder">
      <label class="find">${icon('search')}<span class="sr">Filter documents</span><input id="find" type="search" placeholder="Filter, for example “camera” or “Google”" autocomplete="off"></label>
      <div class="seg js-only" role="group" aria-label="Show"><button type="button" data-k="all" aria-pressed="true">All</button><button type="button" data-k="app" aria-pressed="false">In the app</button><button type="button" data-k="web" aria-pressed="false">Website only</button></div>
    </div>
    <p class="count" id="count" aria-live="polite">${docs.length} documents</p>
    ${groups.map((g) => `<section class="grp"><h3>${esc(g)}</h3><ul class="docs">${sorted.filter((d) => d.group === g).map((d) => `<li data-k="${d.inApp ? 'app' : 'web'}" data-t="${esc((d.title + ' ' + d.summary).toLowerCase())}"><a href="/${d.slug}"><span class="t">${esc(d.title)}</span><span class="s">${esc(d.summary)}</span></a><span class="time">${d.min} min</span><span class="chip ${d.inApp ? 'on' : 'web'}">${d.inApp ? 'In the app' : 'Website'}</span><span class="chev">${icon('chevron')}</span></li>`).join('')}</ul></section>`).join('\n')}
    <p id="none" class="muted" hidden>No document matches that. <a href="/contact">Ask us</a> and we will point you to the right one.</p>
  </section>

  <section class="cta-band"><h2>Still not sure about something?</h2><p>Write to us. A real person, ${esc(config.owner)}, reads every message. Tell us your phone model and Avoenix version and we can usually help in one reply.</p><div class="cta"><a class="btn primary" href="mailto:${esc(config.email)}">${icon('mail')}${esc(config.email)}</a><a class="btn" href="/faq">${icon('help')}Read the FAQ first</a></div></section>
</div>`;
writeFileSync(join(OUT, 'index.html'), shell({ title: `${config.appName} · Terms, privacy and permissions`, desc: `Plain-language privacy, permissions and terms for ${config.appName}, the Android automation app that keeps everything on your phone.`, path: '/', body: homeBody, current: '/', type: 'website' }));
writeFileSync(join(OUT, '404.html'), shell({ title: `Not found · ${config.appName}`, desc: 'Page not found', path: '/404', body: `<section class="wrap"><div class="lost"><img src="/assets/avo.png" alt="" width="180" height="235"><h1>That page flew away</h1><p>The document you want is not here. It may have moved. Try the search, or browse the full list.</p><div class="cta"><a class="btn primary" href="/#all">Browse all documents</a><button class="btn js-only" type="button" data-search>${icon('search')}Search</button></div></div></section>` }));

// ---------- machine-readable files ----------
const publicDoc = (d) => ({ slug: d.slug, title: d.title, summary: d.summary, group: d.group, version: d.version, updated: d.updated, inApp: d.inApp, url: `${config.site}/${d.slug}` });
writeFileSync(join(OUT, 'legal.json'), JSON.stringify({ app: config.appName, site: config.site, effective: config.effective, groupOrder: GROUP_ORDER, documents: sorted.map(publicDoc) }, null, 2));
writeFileSync(join(OUT, 'search.json'), JSON.stringify(searchIndex));
const stamp = (d) => d.updated || config.effective;
writeFileSync(join(OUT, 'sitemap.xml'), `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n<url><loc>${config.site}/</loc><lastmod>${config.effective}</lastmod></url>\n${sorted.map((d) => `<url><loc>${config.site}/${d.slug}</loc><lastmod>${stamp(d)}</lastmod></url>`).join('\n')}\n</urlset>\n`);
writeFileSync(join(OUT, 'robots.txt'), `User-agent: *\nAllow: /\nDisallow: /api/\nSitemap: ${config.site}/sitemap.xml\n`);
const expires = new Date(Date.now() + 365 * 864e5).toISOString().replace(/\.\d+Z$/, 'Z');
writeFileSync(join(OUT, '.well-known', 'security.txt'), `Contact: mailto:${config.email}\nExpires: ${expires}\nPreferred-Languages: en\nCanonical: ${config.site}/.well-known/security.txt\nPolicy: ${config.site}/security\n`);

bustImages(OUT);
console.log(`Built ${docs.length} documents (${docs.filter((d) => d.inApp).length} in the app, ${docs.filter((d) => !d.inApp).length} website only) into dist/`);
if (problems.length) {
  console.log(`\n${problems.length} thing(s) to fix:`); for (const p of problems) console.log(' - ' + p);
  if (STRICT) process.exit(1);
}
