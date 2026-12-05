// Avoenix admin. Everything is built with DOM calls (never innerHTML) so nothing a user typed can run as code,
// and nothing sets an inline style (the site's content-security policy forbids it).
(function () {
  'use strict';
  var app = document.getElementById('app');
  var SVG = 'http://www.w3.org/2000/svg';
  var state = { google: true, username: '', data: null, q: '', filter: 'all', sort: 'createdAt', dir: -1, page: 0, timer: null };
  var PAGE = 25;

  // ---------- helpers ----------
  function h(tag, attrs, kids) {
    var e = document.createElement(tag);
    for (var k in (attrs || {})) {
      var v = attrs[k];
      if (v === false || v == null) continue;
      if (k === 'class') e.className = v;
      else if (k === 'text') e.textContent = v;
      else if (k.slice(0, 2) === 'on') e.addEventListener(k.slice(2), v);
      else e.setAttribute(k, v === true ? '' : v);
    }
    [].concat(kids || []).forEach(function (c) { if (c != null && c !== false) e.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return e;
  }
  function s(tag, attrs, kids) {
    var e = document.createElementNS(SVG, tag);
    for (var k in (attrs || {})) e.setAttribute(k, attrs[k]);
    [].concat(kids || []).forEach(function (c) { if (c) e.appendChild(c); });
    return e;
  }
  function mount(node) { app.replaceChildren(node); }
  function api(path, opts) {
    opts = opts || {};
    return fetch(path, {
      method: opts.method || 'GET', credentials: 'same-origin', cache: 'no-store',
      headers: { 'Content-Type': 'application/json', 'X-Avx-Admin': '1' },
      body: opts.body ? JSON.stringify(opts.body) : undefined
    }).then(function (r) { return r.json().catch(function () { return {}; }).then(function (j) { return { ok: r.ok, status: r.status, json: j }; }); });
  }
  function toast(msg) {
    var t = h('div', { class: 'ad-toast', role: 'status', text: msg });
    document.body.appendChild(t);
    setTimeout(function () { t.remove(); }, 2200);
  }
  var nf = new Intl.NumberFormat();
  function ago(ts) {
    if (!ts) return 'never';
    var d = Date.now() - ts, m = Math.round(d / 60000);
    if (m < 1) return 'just now';
    if (m < 60) return m + ' min ago';
    var hr = Math.round(m / 60); if (hr < 24) return hr + ' h ago';
    var dd = Math.round(hr / 24); if (dd < 30) return dd + ' d ago';
    return new Date(ts).toLocaleDateString();
  }
  function date(ts) { return ts ? new Date(ts).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : '-'; }
  var flagOf = function (cc) { return cc && cc.length === 2 ? String.fromCodePoint.apply(null, cc.toUpperCase().split('').map(function (c) { return 127397 + c.charCodeAt(0); })) + ' ' + cc : '-'; };
  var initial = function (u) { return ((u.name || u.email || '?').trim()[0] || '?').toUpperCase(); };
  var latest = function (u) { return (u.devices || []).slice().sort(function (a, b) { return b.lastSeen - a.lastSeen; })[0] || {}; };
  var icon = function (d) { return s('svg', { viewBox: '0 0 24 24', 'aria-hidden': 'true' }, [s('path', { d: d })]); };
  var I = { refresh: 'M20 12a8 8 0 1 1-2.3-5.7M20 4v5h-5', out: 'M15 4h4v16h-4M10 8l-4 4 4 4M6 12h10', down: 'M12 3v12m0 0-4-4m4 4 4-4M4 21h16', sun: 'M12 4V2M12 22v-2M4 12H2M22 12h-2M5.6 5.6 4.2 4.2M19.8 19.8l-1.4-1.4M5.6 18.4l-1.4 1.4M19.8 4.2l-1.4 1.4M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z' };

  function theme() {
    var el = document.documentElement, cur = el.getAttribute('data-theme') || (matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark');
    var next = cur === 'light' ? 'dark' : 'light';
    el.setAttribute('data-theme', next);
    try { localStorage.setItem('avx-theme', next); } catch (e) { /* private mode */ }
  }

  // ---------- gate: setup notice and login ----------
  function gate(inner) {
    return h('div', { class: 'ad-gate' }, h('div', { class: 'ad-gate-card', id: 'card' }, inner));
  }
  function avo(say) {
    return [
      h('div', { class: 'ad-avo-wrap' }, h('img', { class: 'ad-avo', src: '/assets/avo.png', alt: '', width: '150', height: '168' })),
      h('div', { class: 'ad-bubble', id: 'say', text: say })
    ];
  }

  function showLogin(note) {
    var user = h('input', { class: 'ad-input', name: 'username', type: 'text', autocomplete: 'username', autocapitalize: 'none', spellcheck: 'false', required: true, 'aria-label': 'Username' });
    var pass = h('input', { class: 'ad-input', name: 'password', type: 'password', autocomplete: 'current-password', required: true, 'aria-label': 'Password' });
    var eye = h('button', { type: 'button', text: 'Show', 'aria-label': 'Show or hide the password', onclick: function () { var on = pass.type === 'password'; pass.type = on ? 'text' : 'password'; eye.textContent = on ? 'Hide' : 'Show'; } });
    var err = h('div', { class: 'ad-err', role: 'alert' });
    var go = h('button', { class: 'ad-go', type: 'submit', text: 'Unlock' });
    var form = h('form', { class: 'ad-form', novalidate: true, onsubmit: function (ev) {
      ev.preventDefault();
      if (!user.value || !pass.value) { err.textContent = 'Both fields, please.'; return; }
      go.disabled = true; go.textContent = 'Checking…'; err.textContent = '';
      api('/api/admin/login', { method: 'POST', body: { username: user.value, password: pass.value } }).then(function (r) {
        var card = document.getElementById('card');
        if (r.ok) {
          card.classList.add('win'); document.getElementById('say').textContent = 'Welcome back, boss!';
          state.username = r.json.username || user.value; pass.value = '';
          setTimeout(loadDash, 650);
          return;
        }
        card.classList.remove('shake'); void card.offsetWidth; card.classList.add('shake');
        go.disabled = false; go.textContent = 'Unlock'; pass.value = ''; pass.focus();
        if (r.status === 429) { var m = Math.ceil((r.json.retryAfter || 60) / 60); document.getElementById('say').textContent = 'Too many tries. I am guarding the door.'; err.textContent = 'Locked for about ' + m + ' min. Try again then.'; }
        else if (r.status === 401) { document.getElementById('say').textContent = 'Hmm, that is not the secret handshake.'; err.textContent = 'Wrong username or password.'; }
        else if (r.status === 503) { document.getElementById('say').textContent = 'I am not ready yet.'; err.textContent = 'Sign-in is unavailable right now. Try again later.'; }
        else { err.textContent = 'Could not sign in right now (' + r.status + ').'; }
      }).catch(function () { go.disabled = false; go.textContent = 'Unlock'; err.textContent = 'No connection. Check your internet.'; });
    } }, [
      h('label', { class: 'ad-field' }, [h('span', { text: 'Username' }), user]),
      h('label', { class: 'ad-field' }, [h('span', { text: 'Password' }), h('div', { class: 'ad-pw' }, [pass, eye])]),
      err, go
    ]);
    mount(gate([].concat(avo(note || 'Admins only. What is the secret handshake?'), [
      h('h1', { text: 'Avoenix Admin' }),
      h('p', { class: 'ad-sub', text: 'Sign in to see your users and how the app is doing.' }),
      form,
      h('p', { class: 'ad-foot', text: 'This page is private and is not listed anywhere.' })
    ])));
    user.focus();
  }

  // ---------- dashboard ----------
  function loadDash() {
    return api('/api/admin/data').then(function (r) {
      if (r.status === 401) { stopRefresh(); return boot(); }
            if (!r.ok) { toast('Could not load data (' + r.status + ')'); return; }
      state.data = r.json; state.google = r.json.google !== false; render();
      if (!state.timer) state.timer = setInterval(function () { if (!document.hidden && !document.querySelector('.ad-veil')) refresh(true); }, 60000);
    }).catch(function () { toast('No connection'); });
  }
  function stopRefresh() { clearInterval(state.timer); state.timer = null; }
  function refresh(quiet) {
    var b = document.getElementById('rf'); if (b) b.classList.add('spin');
    return api('/api/admin/data').then(function (r) {
      if (r.status === 401) { stopRefresh(); return boot(); }
      if (r.ok) { state.data = r.json; state.google = r.json.google !== false; render(); if (!quiet) toast('Up to date'); }
      else if (!quiet) toast('Refresh failed (' + r.status + ')');
    }).catch(function () { if (!quiet) toast('No connection'); }).then(function () { var x = document.getElementById('rf'); if (x) x.classList.remove('spin'); });
  }
  function logout() { stopRefresh(); api('/api/admin/logout', { method: 'POST' }).then(function () { state.data = null; boot('See you soon!'); }); }

  function greeting() { var hr = new Date().getHours(); return hr < 5 ? 'Burning the midnight oil' : hr < 12 ? 'Good morning' : hr < 18 ? 'Good afternoon' : 'Good evening'; }

  function stat(label, value, sub, hero) {
    return h('div', { class: 'ad-stat' + (hero ? ' hero' : '') }, [h('label', { text: label }), h('b', { text: value }), h('small', { text: sub })]);
  }
  function barList(items, empty) {
    if (!items.length) return h('div', { class: 'ad-empty', text: empty });
    var max = Math.max.apply(null, items.map(function (i) { return i.count; }));
    return h('div', { class: 'ad-bars' }, items.map(function (i) {
      var fill = h('div', { class: 'ad-bar-fill' });
      fill.style.width = Math.max(4, Math.round(i.count / max * 100)) + '%';
      return h('div', { class: 'ad-bar-row' }, [h('span', { class: 'name', text: i.label.length === 2 ? flagOf(i.label) : i.label, title: i.label }), h('div', { class: 'ad-bar-track' }, fill), h('span', { class: 'n', text: String(i.count) })]);
    }));
  }
  function chart(days) {
    var W = 720, H = 190, pl = 28, pb = 22, pt = 8, max = Math.max(3, Math.max.apply(null, days.map(function (d) { return d.count; })));
    var bw = (W - pl) / days.length, ch = H - pb - pt;
    var svg = s('svg', { class: 'ad-chart', viewBox: '0 0 ' + W + ' ' + H, role: 'img', 'aria-label': 'New users per day, last 30 days', preserveAspectRatio: 'none' }, [
      s('defs', null, [s('linearGradient', { id: 'adGrad', x1: '0', y1: '0', x2: '0', y2: '1' }, [s('stop', { offset: '0', class: 'stop-a' }), s('stop', { offset: '1', class: 'stop-b' })])])
    ]);
    [0, 0.5, 1].forEach(function (f) {
      var y = pt + ch - ch * f;
      svg.appendChild(s('line', { class: 'grid', x1: pl, x2: W, y1: y, y2: y }));
      var t = s('text', { class: 'axis', x: 0, y: y + 3 }); t.textContent = String(Math.round(max * f)); svg.appendChild(t);
    });
    days.forEach(function (d, i) {
      var bh = d.count ? Math.max(4, d.count / max * ch) : 2;
      var r = s('rect', { class: 'bar' + (d.count ? '' : ' zero'), x: pl + i * bw + 3, y: pt + ch - bh, width: Math.max(2, bw - 6), height: bh, rx: 3 });
      var tt = s('title'); tt.textContent = new Date(d.day).toLocaleDateString([], { month: 'short', day: 'numeric', timeZone: 'UTC' }) + ': ' + d.count + ' new'; r.appendChild(tt);
      svg.appendChild(r);
      if (i % 5 === 0 || i === days.length - 1) { var l = s('text', { class: 'axis', x: pl + i * bw + bw / 2 - 12, y: H - 5 }); l.textContent = new Date(d.day).toLocaleDateString([], { month: 'short', day: 'numeric', timeZone: 'UTC' }); svg.appendChild(l); }
    });
    return svg;
  }

  function filtered() {
    var q = state.q.trim().toLowerCase(), now = Date.now(), D = 86400000;
    var list = state.data.users.filter(function (u) {
      if (state.filter === 'new7' && u.createdAt < now - 7 * D) return false;
      if (state.filter === 'active7' && u.lastSeen < now - 7 * D) return false;
      if (state.filter === 'unverified' && u.emailVerified) return false;
      if (!q) return true;
      var hay = [u.name, u.email, u.sub, u.country].concat((u.devices || []).map(function (d) { return d.id + ' ' + d.model + ' ' + d.appVersion; })).join(' ').toLowerCase();
      return hay.indexOf(q) >= 0;
    });
    var key = state.sort, dir = state.dir;
    list.sort(function (a, b) {
      var x = key === 'name' ? (a.name || a.email).toLowerCase() : key === 'version' ? (latest(a).appCode || 0) : key === 'country' ? a.country : a[key];
      var y = key === 'name' ? (b.name || b.email).toLowerCase() : key === 'version' ? (latest(b).appCode || 0) : key === 'country' ? b.country : b[key];
      return (x > y ? 1 : x < y ? -1 : 0) * dir;
    });
    return list;
  }

  function usersPanel() {
    var list = filtered(), pages = Math.max(1, Math.ceil(list.length / PAGE));
    if (state.page >= pages) state.page = pages - 1;
    var shown = list.slice(state.page * PAGE, state.page * PAGE + PAGE);
    var search = h('input', { class: 'ad-input', type: 'search', placeholder: 'Search name, email, ID, device…', 'aria-label': 'Search users', value: state.q, oninput: function (e) { state.q = e.target.value; state.page = 0; renderTable(); } });
    var chips = h('div', { class: 'ad-chips' }, [['all', 'Everyone'], ['new7', 'New (7 days)'], ['active7', 'Active (7 days)'], ['unverified', 'Unverified email']].map(function (c) {
      return h('button', { class: 'ad-chip', type: 'button', text: c[1], 'aria-pressed': state.filter === c[0] ? 'true' : 'false', onclick: function () { state.filter = c[0]; state.page = 0; renderTable(); } });
    }));
    var th = function (label, key) {
      return h('th', { scope: 'col', 'aria-sort': state.sort === key ? (state.dir > 0 ? 'ascending' : 'descending') : false, onclick: function () { if (state.sort === key) state.dir *= -1; else { state.sort = key; state.dir = key === 'name' || key === 'country' ? 1 : -1; } renderTable(); } }, label + (state.sort === key ? (state.dir > 0 ? ' ↑' : ' ↓') : ''));
    };
    var rows = shown.map(function (u) {
      var d = latest(u), isNew = Date.now() - u.createdAt < 86400000;
      return h('tr', { class: 'row', tabindex: '0', onclick: function () { openUser(u); }, onkeydown: function (e) { if (e.key === 'Enter') openUser(u); } }, [
        h('td', null, h('div', { class: 'ad-user' }, [h('span', { class: 'ad-av', text: initial(u) }), h('div', null, [h('b', { text: u.name || '(no name)' }), h('small', { text: u.email || 'no email' })])])),
        h('td', { class: 'ad-mono', text: u.sub }),
        h('td', { class: 'ad-mono', text: (d.id || '-').slice(0, 8) }),
        h('td', null, [date(u.createdAt).split(',')[0], ' ', isNew ? h('span', { class: 'ad-tag new', text: 'new' }) : null]),
        h('td', { text: ago(u.lastSeen) }),
        h('td', { text: d.appVersion || '-' }),
        h('td', { text: d.model || '-' }),
        h('td', { text: flagOf(u.country) })
      ]);
    });
    var table = h('table', { class: 'ad-table' }, [
      h('thead', null, h('tr', null, [th('User', 'name'), h('th', { scope: 'col', text: 'Google ID' }), h('th', { scope: 'col', text: 'Avoenix ID' }), th('Joined', 'createdAt'), th('Last seen', 'lastSeen'), th('Version', 'version'), h('th', { scope: 'col', text: 'Device' }), th('Country', 'country')])),
      h('tbody', null, rows.length ? rows : h('tr', null, h('td', { colspan: '8', class: 'ad-empty', text: state.data.users.length ? 'No one matches that.' : 'No one has signed in yet. The first sign-in will show up here.' })))
    ]);
    var pager = h('div', { class: 'ad-pager' }, [
      h('span', { text: nf.format(list.length) + ' of ' + nf.format(state.data.users.length) + ' users' }),
      h('span', null, [
        h('button', { class: 'ad-pill', type: 'button', text: 'Previous', disabled: state.page === 0, onclick: function () { state.page--; renderTable(); } }), ' ',
        ' Page ' + (state.page + 1) + ' / ' + pages + ' ',
        h('button', { class: 'ad-pill', type: 'button', text: 'Next', disabled: state.page >= pages - 1, onclick: function () { state.page++; renderTable(); } })
      ])
    ]);
    return h('section', { class: 'ad-panel ad-span-12', id: 'users' }, [
      h('div', { class: 'ad-tools' }, [h('h2', { text: 'Users' }), h('span', { class: 'ad-spacer' }), search, h('button', { class: 'ad-pill', type: 'button', onclick: exportCsv }, [icon(I.down), 'Export CSV'])]),
      h('div', { class: 'ad-tools' }, chips),
      h('div', { class: 'ad-tablewrap' }, table), pager
    ]);
  }
  function renderTable() {
    var keep = document.activeElement && document.activeElement.type === 'search', pos = keep ? document.activeElement.selectionStart : 0;
    var old = document.getElementById('users'); if (!old) return;
    old.replaceWith(usersPanel());
    if (keep) { var i = document.querySelector('#users input[type=search]'); i.focus(); i.setSelectionRange(pos, pos); }
  }

  function render() {
    var t = state.data.totals, d = state.data;
    var pct = t.users ? Math.round(t.verified / t.users * 100) : 0;
    var main = h('main', { class: 'ad-main' }, [
      state.google ? null : h('div', { class: 'ad-banner', role: 'alert' }, ['Sign-ins cannot be saved yet: add ', h('code', { text: 'GOOGLE_WEB_CLIENT_ID' }), ' in Vercel and redeploy.']),
      h('div', { class: 'ad-hello' }, [
        h('div', null, [h('h1', null, [greeting() + ', ', h('em', { text: state.username || 'boss' })]), h('p', { text: 'Here is how Avoenix is doing. Updated ' + ago(d.generatedAt) + '.' })])
      ]),
      h('div', { class: 'ad-stats' }, [
        stat('Total users', nf.format(t.users), nf.format(t.installs) + ' installs signed in', true),
        stat('New users', nf.format(t.new24h), 'last 24 h · ' + nf.format(t.new7d) + ' in 7 d · ' + nf.format(t.new30d) + ' in 30 d'),
        stat('Active users', nf.format(t.active24h), 'last 24 h · ' + nf.format(t.active7d) + ' in 7 d · ' + nf.format(t.active30d) + ' in 30 d'),
        stat('Verified email', pct + '%', nf.format(t.verified) + ' of ' + nf.format(t.users)),
        stat('Sign-ins', nf.format(t.signIns), 'all time')
      ]),
      h('div', { class: 'ad-grid' }, [
        h('section', { class: 'ad-panel ad-span-8' }, [h('h2', { text: 'New users, last 30 days' }), h('p', { class: 'ad-cap', text: 'Each bar is one day (UTC).' }), chart(d.byDay)]),
        h('section', { class: 'ad-panel ad-span-4' }, [h('h2', { text: 'Countries' }), h('p', { class: 'ad-cap', text: 'From the connection, not the phone’s location.' }), barList(d.countries, 'No data yet.')]),
        h('section', { class: 'ad-panel ad-span-4' }, [h('h2', { text: 'App versions' }), h('p', { class: 'ad-cap', text: 'Installs by version.' }), barList(d.versions, 'No data yet.')]),
        h('section', { class: 'ad-panel ad-span-4' }, [h('h2', { text: 'Android versions' }), h('p', { class: 'ad-cap', text: 'Installs by Android release.' }), barList(d.android, 'No data yet.')]),
        h('section', { class: 'ad-panel ad-span-4' }, [h('h2', { text: 'Top devices' }), h('p', { class: 'ad-cap', text: 'Most common phones.' }), barList(d.models, 'No data yet.')])
      ]),
      usersPanel()
    ]);
    var top = h('header', { class: 'ad-top' }, [
      h('div', { class: 'ad-brand' }, [h('img', { src: '/assets/avo.png', alt: '' }), h('span', null, ['Avoenix ', h('small', { text: 'Admin' })])]),
      h('span', { class: 'ad-spacer' }),
      h('button', { class: 'ad-pill', id: 'rf', type: 'button', 'aria-label': 'Refresh', onclick: function () { refresh(false); } }, [icon(I.refresh), h('span', { text: 'Refresh' })]),
      h('button', { class: 'ad-pill', type: 'button', 'aria-label': 'Switch light or dark', onclick: theme }, icon(I.sun)),
      h('button', { class: 'ad-pill', type: 'button', onclick: logout }, [icon(I.out), h('span', { text: 'Sign out' })])
    ]);
    var scroll = window.scrollY;
    mount(h('div', null, [top, main]));
    window.scrollTo(0, scroll);
  }

  // ---------- user detail, delete, export ----------
  function copyBtn(text) {
    return h('button', { class: 'ad-copy', type: 'button', text: 'Copy', onclick: function () { (navigator.clipboard ? navigator.clipboard.writeText(text) : Promise.reject()).then(function () { toast('Copied'); }, function () { toast('Copy not allowed here'); }); } });
  }
  function closeVeil() { var v = document.querySelector('.ad-veil'); if (v) v.remove(); document.removeEventListener('keydown', onEsc); }
  function onEsc(e) { if (e.key === 'Escape') closeVeil(); }
  function veil(inner, center) {
    closeVeil();
    var v = h('div', { class: 'ad-veil' + (center ? ' center' : ''), onclick: function (e) { if (e.target === v) closeVeil(); } }, inner);
    document.body.appendChild(v); document.addEventListener('keydown', onEsc);
    return v;
  }
  function openUser(u) {
    var dl = function (k, v, copy) { return h('div', null, [h('dt', { text: k }), h('dd', null, [h('span', { class: copy ? 'ad-mono' : '', text: v || '-' }), copy && v ? copyBtn(v) : null])]); };
    var devices = (u.devices || []).map(function (d) {
      return h('div', { class: 'ad-device' }, [h('b', { text: d.model || 'Unknown phone' }), h('div', { class: 'ad-muted', text: 'Android ' + (d.android || '?') + ' · app ' + (d.appVersion || '?') + ' · opened ' + (d.opens || 0) + '×' }), h('div', { class: 'ad-muted ad-mono', text: 'Avoenix ID ' + d.id }), h('div', { class: 'ad-muted', text: 'First ' + date(d.firstSeen) + ' · last ' + ago(d.lastSeen) })]);
    });
    veil(h('aside', { class: 'ad-drawer', role: 'dialog', 'aria-label': 'User details' }, [
      h('div', { class: 'ad-drawer-head' }, [h('span', { class: 'ad-av', text: initial(u) }), h('div', { class: 'ad-spacer' }, [h('h2', { text: u.name || '(no name)' }), h('div', { class: 'ad-muted', text: u.email || 'no email' })]), h('button', { class: 'ad-pill', type: 'button', text: 'Close', onclick: closeVeil })]),
      h('dl', { class: 'ad-dl' }, [
        dl('Google ID', u.sub, true),
        dl('Email', u.email + (u.email ? (u.emailVerified ? '  ✓ verified' : '  not verified') : ''), !!u.email),
        dl('Name on Google', u.googleName), dl('Joined', date(u.createdAt)), dl('Last seen', date(u.lastSeen) + ' (' + ago(u.lastSeen) + ')'),
        dl('Sign-ins', String(u.signIns)), dl('Country', flagOf(u.country)),
        h('div', null, [h('dt', { text: 'Installs (' + devices.length + ')' }), h('dd', null, h('div', null, devices))])
      ]),
      h('button', { class: 'ad-danger', type: 'button', text: 'Delete this user', onclick: function () { confirmDelete(u); } })
    ]));
  }
  function confirmDelete(u) {
    var input = h('input', { class: 'ad-input', placeholder: 'Type DELETE', 'aria-label': 'Type DELETE to confirm', autocomplete: 'off' });
    var go = h('button', { class: 'ad-pill', type: 'button', text: 'Delete forever', disabled: true, onclick: function () {
      go.disabled = true;
      api('/api/admin/users?sub=' + encodeURIComponent(u.sub), { method: 'DELETE' }).then(function (r) { closeVeil(); if (r.ok) { toast('User deleted'); refresh(true); } else toast('Could not delete (' + r.status + ')'); });
    } });
    input.addEventListener('input', function () { go.disabled = input.value !== 'DELETE'; });
    veil(h('div', { class: 'ad-dialog', role: 'alertdialog', 'aria-label': 'Confirm delete' }, [
      h('h2', { text: 'Delete ' + (u.name || u.email || 'this user') + '?' }),
      h('p', { text: 'This removes their record and install links from the server. It cannot be undone. Nothing on their phone changes, and they appear again if they sign in again.' }),
      input, h('div', { class: 'ad-row' }, [h('button', { class: 'ad-pill', type: 'button', text: 'Cancel', onclick: closeVeil }), go])
    ]), true);
    input.focus();
  }
  function exportCsv() {
    var cell = function (v) { v = String(v == null ? '' : v); if (/^[=+\-@\t\r]/.test(v)) v = "'" + v; return '"' + v.replace(/"/g, '""') + '"'; };
    var head = ['google_id', 'name', 'email', 'email_verified', 'joined', 'last_seen', 'sign_ins', 'country', 'avoenix_ids', 'devices', 'app_versions'];
    var rows = filtered().map(function (u) {
      return [u.sub, u.name, u.email, u.emailVerified, new Date(u.createdAt).toISOString(), new Date(u.lastSeen).toISOString(), u.signIns, u.country,
        (u.devices || []).map(function (d) { return d.id; }).join(' '), (u.devices || []).map(function (d) { return d.model; }).join(' | '), (u.devices || []).map(function (d) { return d.appVersion; }).join(' ')].map(cell).join(',');
    });
    var a = h('a', { href: URL.createObjectURL(new Blob(['\ufeff' + [head.join(',')].concat(rows).join('\r\n')], { type: 'text/csv;charset=utf-8' })), download: 'avoenix-users-' + new Date().toISOString().slice(0, 10) + '.csv' });
    document.body.appendChild(a); a.click(); a.remove(); setTimeout(function () { URL.revokeObjectURL(a.href); }, 4000);
  }

  // ---------- start ----------
  function boot(note) {
    return api('/api/admin/session').then(function (r) {
      if (!r.ok || typeof r.json.signedIn !== 'boolean') { mount(gate([].concat(avo('The server did not answer.'), [h('h1', { text: 'Admin is offline' }), h('p', { class: 'ad-sub', text: 'The admin service did not respond. If this is a fresh deploy, wait a minute and reload.' })]))); return; }
      if (r.json.signedIn) { state.username = r.json.username; return loadDash(); }
      showLogin(note);
    }).catch(function () { mount(gate([].concat(avo('No connection.'), [h('h1', { text: 'Admin is offline' }), h('p', { class: 'ad-sub', text: 'Check your internet and reload.' })]))); });
  }
  boot();
})();
