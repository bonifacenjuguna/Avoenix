// Avoenix admin. Everything is built with DOM calls (never innerHTML) so nothing a user typed can run as code,
// and nothing sets an inline style (the site's content-security policy forbids it).
(function () {
  'use strict';
  var app = document.getElementById('app');
  var SVG = 'http://www.w3.org/2000/svg';
  var state = { google: true, username: '', data: null, q: '', filter: 'all', sort: 'createdAt', dir: -1, page: 0, timer: null, sel: new Set(), range: 30, mode: 'daily', country: '' };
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

  // ---------- v3: command-centre shell, views, palette ----------
  var DAY = 86400000, sum = function (a) { return a.reduce(function (x, y) { return x + y; }, 0); };
  I.search = 'M11 18a7 7 0 1 1 0-14 7 7 0 0 1 0 14zM20 20l-4-4';
  var NAV = [
    ['overview', 'Overview', 'M4 13h6V4H4zM14 20h6V4h-6zM4 20h6v-3H4z'],
    ['users', 'Users', 'M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0M4 21a8 8 0 0 1 16 0'],
    ['growth', 'Growth', 'M4 19V5M4 19h16M8 15l4-4 3 3 5-6'],
    ['devices', 'Devices', 'M8 3h8a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H8a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM11 18h2']
  ];
  var TITLES = { overview: 'Overview', users: 'Users', growth: 'Growth', devices: 'Devices' };
  function view() { var v = (location.hash || '').slice(1); return TITLES[v] ? v : 'overview'; }
  function go(v, filter) { if (filter) { state.filter = filter; state.page = 0; } if (view() === v) render(); else location.hash = v; }
  window.addEventListener('hashchange', function () { if (state.data) { window.scrollTo(0, 0); render(); } });

  function status(u) { var a = Date.now() - u.lastSeen; return a < DAY ? ['Today', 'on'] : a < 7 * DAY ? ['This week', 'wk'] : a < 30 * DAY ? ['This month', 'mo'] : ['Dormant', 'off']; }
  function maxCode() { var m = 0; state.data.users.forEach(function (u) { (u.devices || []).forEach(function (x) { if ((x.appCode || 0) > m) m = x.appCode; }); }); return m; }
  function outdated() { var m = maxCode(); return state.data.users.filter(function (u) { var l = latest(u); return l.appCode && l.appCode < m; }); }

  function match(u, f, q) {
    var now = Date.now();
    if (f === 'new7' && u.createdAt < now - 7 * DAY) return false;
    if (f === 'active7' && u.lastSeen < now - 7 * DAY) return false;
    if (f === 'unverified' && u.emailVerified) return false;
    if (f === 'dormant' && u.lastSeen >= now - 30 * DAY) return false;
    if (f === 'old' && outdated().indexOf(u) < 0) return false;
    if (!q) return true;
    return [u.name, u.email, u.sub, u.country].concat((u.devices || []).map(function (d) { return d.id + ' ' + d.model + ' ' + d.appVersion; })).join(' ').toLowerCase().indexOf(q) >= 0;
  }
  function filtered() {
    var q = state.q.trim().toLowerCase(), key = state.sort, dir = state.dir;
    var list = state.data.users.filter(function (u) { return (!state.country || u.country === state.country) && match(u, state.filter, q); });
    var val = function (u) { return key === 'name' ? (u.name || u.email).toLowerCase() : key === 'version' ? (latest(u).appCode || 0) : key === 'country' ? u.country : u[key]; };
    return list.sort(function (a, b) { var x = val(a), y = val(b); return (x > y ? 1 : x < y ? -1 : 0) * dir; });
  }

  // ---------- small parts ----------
  function card(title, cap, body, cls) { return h('section', { class: 'ad-panel ' + (cls || '') }, [h('h2', { text: title }), cap ? h('p', { class: 'ad-cap', text: cap }) : null, body]); }
  function kpi(label, value, sub) { return h('div', { class: 'ad-kpi' }, [h('span', { text: label }), h('b', { text: value }), h('small', { text: sub })]); }
  function barList(items, empty) {
    if (!items.length) return h('div', { class: 'ad-empty', text: empty });
    var max = Math.max.apply(null, items.map(function (i) { return i.count; })), tot = Math.max(1, sum(items.map(function (i) { return i.count; })));
    return h('div', { class: 'ad-bars' }, items.map(function (i) {
      var fill = h('i'); fill.style.width = Math.max(3, Math.round(i.count / max * 100)) + '%';
      return h('div', { class: 'ad-bar' }, [h('span', { class: 'nm', title: i.label, text: i.label.length === 2 ? flagOf(i.label) : i.label }), h('div', { class: 'tr' }, fill), h('span', { class: 'n', text: nf.format(i.count) + ' (' + Math.round(i.count / tot * 100) + '%)' })]);
    }));
  }
  function countUp(el, to) {
    var first = !state.counted; state.counted = true;
    if (!first || to < 2 || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    var t0 = performance.now();
    (function f(t) { var p = Math.min(1, (t - t0) / 900); el.textContent = nf.format(Math.round(to * (1 - Math.pow(1 - p, 3)))); if (p < 1) requestAnimationFrame(f); })(t0);
  }
  function toggle(opts, key) {
    return h('div', { class: 'ad-toggle', role: 'group' }, opts.map(function (o) {
      return h('button', { type: 'button', text: o[1], 'aria-pressed': String(state[key] === o[0]), onclick: function () { state[key] = o[0]; render(); } });
    }));
  }
  function trend(d) {
    var days = d.byDay.slice(-state.range), vals = days.map(function (x) { return x.count; }), total = state.mode === 'total';
    if (total) { var c = d.totals.users - sum(vals); vals = vals.map(function (v) { return (c += v); }); }
    var W = 720, H = 230, pt = 16, pb = 8, n = vals.length, mx = Math.max.apply(null, vals), mn = total ? Math.min.apply(null, vals) : 0;
    if (mx === mn) mx = mn + 1;
    var X = function (i) { return 8 + i * (W - 16) / (n - 1); }, Y = function (v) { return pt + (H - pt - pb) * (1 - (v - mn) / (mx - mn)); };
    var pts = vals.map(function (v, i) { return X(i).toFixed(1) + ' ' + Y(v).toFixed(1); });
    var svg = s('svg', { class: 'ad-trend', viewBox: '0 0 ' + W + ' ' + H, role: 'img', 'aria-label': (total ? 'Total users' : 'New users per day') + ', last ' + state.range + ' days', preserveAspectRatio: 'none' }, [
      s('defs', null, s('linearGradient', { id: 'adGrad', x1: '0', y1: '0', x2: '0', y2: '1' }, [s('stop', { offset: '0', class: 'stop-a' }), s('stop', { offset: '1', class: 'stop-b' })])),
      s('path', { class: 'area', d: 'M' + pts[0] + ' L' + pts.join(' L') + ' L' + X(n - 1) + ' ' + (H - pb) + ' L' + X(0) + ' ' + (H - pb) + 'Z' }),
      s('path', { class: 'ln', d: 'M' + pts.join(' L') })
    ]);
    var tip = h('div', { class: 'ad-tip', hidden: true }), dot = h('i', { class: 'ad-dot', hidden: true }), box = h('div', { class: 'ad-chartbox' }, [svg, dot, tip]);
    var fmt = function (t) { return new Date(t).toLocaleDateString([], { month: 'short', day: 'numeric', timeZone: 'UTC' }); };
    box.addEventListener('pointermove', function (e) {
      var r = box.getBoundingClientRect(), i = Math.max(0, Math.min(n - 1, Math.round((e.clientX - r.left) / r.width * (n - 1)))), lx = X(i) / W * 100;
      dot.hidden = tip.hidden = false; dot.style.left = tip.style.left = lx + '%'; dot.style.top = tip.style.top = (Y(vals[i]) / H * 100) + '%';
      tip.className = 'ad-tip' + (i < 2 ? ' l' : i > n - 3 ? ' r' : ''); tip.textContent = fmt(days[i].day) + ': ' + nf.format(vals[i]) + (total ? ' users' : ' new');
    });
    box.addEventListener('pointerleave', function () { dot.hidden = tip.hidden = true; });
    return h('div', null, [box, h('div', { class: 'ad-axis' }, [h('span', { text: fmt(days[0].day) }), h('span', { text: fmt(days[n - 1].day) })])]);
  }
  function hero(d) {
    var t = d.totals, big = h('b', { class: 'ad-big', text: nf.format(t.users) }); countUp(big, t.users);
    var fact = function (v, l) { return h('div', { class: 'ad-fact' }, [h('b', { text: v }), h('span', { text: l })]); };
    return h('section', { class: 'ad-hero' }, [
      h('div', null, [h('p', { class: 'ad-hero-k', text: 'People using Avoenix' }), big, h('div', { class: 'ad-facts' }, [
        fact('+' + nf.format(t.new24h), 'joined today'), fact(nf.format(t.active24h), 'seen today'), fact(nf.format(t.installs), 'installs'), fact((t.users ? Math.round(t.verified / t.users * 100) : 0) + '%', 'verified email')])]),
      h('div', null, [h('div', { class: 'ad-chart-top' }, [toggle([['daily', 'New per day'], ['total', 'Total']], 'mode'), toggle([[7, '7 days'], [14, '14 days'], [30, '30 days']], 'range')]), trend(d)])
    ]);
  }
  function insights(d) {
    var t = d.totals, now = Date.now(), items = [], old = outdated().length, unver = t.users - t.verified, dorm = d.users.filter(function (u) { return u.lastSeen < now - 30 * DAY; }).length;
    if (t.new24h) items.push(['good', nf.format(t.new24h) + ' new ' + (t.new24h === 1 ? 'user' : 'users') + ' in the last 24 hours', 'users', 'new7']);
    if (old) items.push(['warn', nf.format(old) + ' ' + (old === 1 ? 'user is' : 'users are') + ' on an older app version', 'users', 'old']);
    if (unver) items.push(['warn', nf.format(unver) + ' with an unverified email', 'users', 'unverified']);
    if (dorm) items.push(['mute', nf.format(dorm) + ' not seen in 30+ days', 'users', 'dormant']);
    if (!items.length) items.push(['good', 'Nothing needs attention right now.']);
    return h('ul', { class: 'ad-ins' }, items.map(function (i) {
      return h('li', { class: i[0] }, i[2] ? h('button', { type: 'button', onclick: function () { go(i[2], i[3]); } }, [h('i', { class: 'dot' }), h('span', { text: i[1] })]) : h('span', null, [h('i', { class: 'dot' }), i[1]]));
    }));
  }
  function feed(d) {
    var ev = [];
    d.users.forEach(function (u) { var nm = u.name || u.email || 'Someone'; ev.push({ t: u.createdAt, k: 'join', txt: nm + ' joined', u: u }); if (u.lastSeen - u.createdAt > 3600000) ev.push({ t: u.lastSeen, k: 'seen', txt: nm + ' was last seen', u: u }); });
    ev.sort(function (a, b) { return b.t - a.t; });
    var rows = ev.slice(0, 8).map(function (e) { return h('li', null, h('button', { type: 'button', onclick: function () { openUser(e.u); } }, [h('i', { class: 'ad-k ' + e.k }), h('span', { text: e.txt }), h('em', { text: ago(e.t) })])); });
    return rows.length ? h('ul', { class: 'ad-feed' }, rows) : h('div', { class: 'ad-empty', text: 'Activity shows up here after the first sign-in.' });
  }
  function cohorts(d) {
    var now = Date.now(), ks = [1, 7, 14], rows = [];
    for (var w = 7; w >= 0; w--) {
      var a = now - (w + 1) * 7 * DAY, b = now - w * 7 * DAY, c = d.users.filter(function (u) { return u.createdAt >= a && u.createdAt < b; });
      rows.push(h('tr', null, [h('th', { scope: 'row', text: 'Week of ' + new Date(a).toLocaleDateString([], { month: 'short', day: 'numeric' }) }), h('td', { class: 'ad-c none', text: String(c.length) })].concat(ks.map(function (k) {
        var el = c.filter(function (u) { return u.createdAt + k * DAY <= now; }), back = el.filter(function (u) { return u.lastSeen - u.createdAt >= k * DAY; }).length;
        if (!el.length) return h('td', { class: 'ad-c none', text: '-' });
        var p = Math.round(back / el.length * 100);
        return h('td', { class: 'ad-c l' + Math.min(4, Math.floor(p / 20)), text: p + '%', title: back + ' of ' + el.length + ' came back' });
      }))));
    }
    var head = h('tr', null, [h('th', { scope: 'col', text: 'Joined' }), h('th', { scope: 'col', text: 'People' })].concat(ks.map(function (k) { return h('th', { scope: 'col', text: 'Back after ' + k + (k === 1 ? ' day' : ' days') }); })));
    return h('div', { class: 'ad-tablewrap' }, h('table', { class: 'ad-coh' }, [h('thead', null, head), h('tbody', null, rows)]));
  }

  // ---------- views ----------
  function overviewView(d) {
    return [hero(d), h('div', { class: 'ad-grid' }, [
      card('Needs attention', 'Pick one to see who.', insights(d)), card('Latest activity', 'Joins and last-seen times.', feed(d)),
      card('Countries', 'From the connection, not the phone’s location.', barList(d.countries, 'No data yet.')),
      card('App versions', 'Share of installs.', barList(d.versions, 'No data yet.')), card('Android versions', 'Installs by release.', barList(d.android, 'No data yet.'))])];
  }
  function growthView(d) {
    var n = d.totals.users, names = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'], wd = [0, 0, 0, 0, 0, 0, 0];
    d.users.forEach(function (u) { wd[new Date(u.createdAt).getDay()]++; });
    return [h('div', { class: 'ad-kpis' }, [kpi('Joined this week', nf.format(d.totals.new7d), nf.format(d.totals.new30d) + ' in 30 days'), kpi('Daily vs monthly', (d.totals.active30d ? Math.round(d.totals.active24h / d.totals.active30d * 100) : 0) + '%', nf.format(d.totals.active24h) + ' today, ' + nf.format(d.totals.active30d) + ' this month'), kpi('Sign-ins', nf.format(d.totals.signIns), 'all time')]),
      h('div', { class: 'ad-grid' }, [
        card('Do people come back?', 'Share of each week’s sign-ups seen again after 1, 7 and 14 days. Dashes mean it is too early to tell.', cohorts(d), 'wide'),
        card('Where people drop off', 'From sign-in to still using the app.', barList([{ label: 'Signed in', count: n }, { label: 'Back after a day', count: d.users.filter(function (u) { return u.lastSeen - u.createdAt >= DAY; }).length }, { label: 'Active this week', count: d.totals.active7d }, { label: 'Active this month', count: d.totals.active30d }], 'No data yet.')),
        card('Best day to launch', 'Sign-ups by weekday, all time.', barList(names.map(function (x, i) { return { label: x, count: wd[i] }; }), 'No data yet.'))])];
  }
  function devicesView(d) {
    var old = outdated(), per = d.totals.users ? (d.totals.installs / d.totals.users).toFixed(1) : '0';
    var list = old.length ? h('ul', { class: 'ad-feed' }, old.slice(0, 8).map(function (u) { return h('li', null, h('button', { type: 'button', onclick: function () { openUser(u); } }, [h('i', { class: 'ad-k seen' }), h('span', { text: (u.name || u.email) + ' (' + (latest(u).appVersion || '?') + ')' }), h('em', { text: ago(u.lastSeen) })])); })) : h('div', { class: 'ad-empty', text: 'Everyone is on the latest version.' });
    return [h('div', { class: 'ad-kpis' }, [kpi('Installs', nf.format(d.totals.installs), 'phones signed in'), kpi('Per user', per, 'installs on average'), kpi('App versions', String(d.versions.length), 'in use'), kpi('Behind on updates', nf.format(old.length), 'users on an older version')]),
      h('div', { class: 'ad-grid' }, [card('App versions', 'Installs by version.', barList(d.versions, 'No data yet.')), card('Android versions', 'Installs by release.', barList(d.android, 'No data yet.')), card('Top phones', 'Most common models.', barList(d.models, 'No data yet.')), card('Needs the update', 'Newest build seen: ' + maxCode() + '.', list)])];
  }

  // ---------- users ----------
  function selected() { return state.data.users.filter(function (u) { return state.sel.has(u.sub); }); }
  function usersPanel() {
    var list = filtered(), pages = Math.max(1, Math.ceil(list.length / PAGE)), now = Date.now();
    if (state.page >= pages) state.page = pages - 1;
    var shown = list.slice(state.page * PAGE, state.page * PAGE + PAGE), all = state.data.users;
    var search = h('input', { class: 'ad-input', type: 'search', placeholder: 'Search name, email, ID or device', 'aria-label': 'Search users', value: state.q, oninput: function (e) { state.q = e.target.value; state.page = 0; renderTable(); } });
    var cs = h('select', { class: 'ad-input ad-select', 'aria-label': 'Filter by country', onchange: function (e) { state.country = e.target.value; state.page = 0; renderTable(); } }, [h('option', { value: '', text: 'All countries' })].concat(state.data.countries.map(function (c) { return h('option', { value: c.label, text: flagOf(c.label), selected: state.country === c.label }); })));
    var chips = h('div', { class: 'ad-chips' }, [['all', 'Everyone'], ['new7', 'New this week'], ['active7', 'Active this week'], ['unverified', 'Unverified'], ['old', 'Old version'], ['dormant', 'Dormant']].map(function (c) {
      return h('button', { class: 'ad-chip', type: 'button', 'aria-pressed': String(state.filter === c[0]), onclick: function () { state.filter = c[0]; state.page = 0; renderTable(); } }, [c[1], h('i', { text: String(all.filter(function (u) { return match(u, c[0]); }).length) })]);
    }));
    var th = function (label, key) {
      return h('th', { scope: 'col', 'aria-sort': state.sort === key ? (state.dir > 0 ? 'ascending' : 'descending') : false, onclick: function () { if (state.sort === key) state.dir *= -1; else { state.sort = key; state.dir = key === 'name' || key === 'country' ? 1 : -1; } renderTable(); } }, label + (state.sort === key ? (state.dir > 0 ? ' ↑' : ' ↓') : ''));
    };
    var allOn = shown.length && shown.every(function (u) { return state.sel.has(u.sub); });
    var master = h('input', { type: 'checkbox', 'aria-label': 'Select everyone on this page', checked: allOn, onchange: function (e) { shown.forEach(function (u) { if (e.target.checked) state.sel.add(u.sub); else state.sel.delete(u.sub); }); renderTable(); } });
    var rows = shown.map(function (u) {
      var d = latest(u), st = status(u), on = state.sel.has(u.sub);
      return h('tr', { class: 'row' + (on ? ' sel' : ''), tabindex: '0', onclick: function () { openUser(u); }, onkeydown: function (e) { if (e.key === 'Enter') openUser(u); } }, [
        h('td', { class: 'ck', 'data-label': 'Select', onclick: function (e) { e.stopPropagation(); } }, h('input', { type: 'checkbox', 'aria-label': 'Select ' + (u.name || u.email), checked: on, onchange: function (e) { if (e.target.checked) state.sel.add(u.sub); else state.sel.delete(u.sub); renderTable(); } })),
        h('td', { class: 'u' }, h('div', { class: 'ad-user' }, [h('span', { class: 'ad-av ' + st[1], text: initial(u) }), h('div', null, [h('b', { text: u.name || '(no name)' }), h('small', { text: u.email || 'no email' })])])),
        h('td', { 'data-label': 'Status' }, h('span', { class: 'ad-status ' + st[1], text: st[0] })),
        h('td', { 'data-label': 'Joined' }, [date(u.createdAt).split(',')[0], now - u.createdAt < DAY ? h('span', { class: 'ad-tag', text: 'new' }) : null]),
        h('td', { 'data-label': 'Last seen', text: ago(u.lastSeen) }), h('td', { 'data-label': 'App', text: d.appVersion || '-' }), h('td', { 'data-label': 'Device', text: d.model || '-' }), h('td', { 'data-label': 'Country', text: flagOf(u.country) })
      ]);
    });
    var table = h('table', { class: 'ad-table' }, [
      h('thead', null, h('tr', null, [h('th', { class: 'ck', scope: 'col' }, master), th('User', 'name'), th('Status', 'lastSeen'), th('Joined', 'createdAt'), th('Last seen', 'lastSeen'), th('App', 'version'), h('th', { scope: 'col', text: 'Device' }), th('Country', 'country')])),
      h('tbody', null, rows.length ? rows : h('tr', null, h('td', { colspan: '8', class: 'ad-empty', text: all.length ? 'No one matches those filters.' : 'No one has signed in yet. The first sign-in will show up here.' })))
    ]);
    var bulk = state.sel.size ? h('div', { class: 'ad-bulk', role: 'region', 'aria-label': 'Selected users' }, [h('b', { text: nf.format(state.sel.size) + ' selected' }), h('span', { class: 'ad-spacer' }),
      h('button', { class: 'ad-pill', type: 'button', onclick: function () { exportCsv(selected()); } }, [icon(I.down), 'Export']), h('button', { class: 'ad-pill', type: 'button', text: 'Delete', onclick: bulkDelete }), h('button', { class: 'ad-pill', type: 'button', text: 'Clear', onclick: function () { state.sel.clear(); renderTable(); } })]) : null;
    var pager = h('div', { class: 'ad-pager' }, [h('span', { text: nf.format(list.length) + ' of ' + nf.format(all.length) + ' users' }), h('span', { class: 'ad-pages' }, [
      h('button', { class: 'ad-pill', type: 'button', text: 'Previous', disabled: state.page === 0, onclick: function () { state.page--; renderTable(); } }), h('span', { text: 'Page ' + (state.page + 1) + ' of ' + pages }),
      h('button', { class: 'ad-pill', type: 'button', text: 'Next', disabled: state.page >= pages - 1, onclick: function () { state.page++; renderTable(); } })])]);
    return h('section', { class: 'ad-panel', id: 'users' }, [h('div', { class: 'ad-tools' }, [search, cs, h('button', { class: 'ad-pill', type: 'button', onclick: function () { exportCsv(); } }, [icon(I.down), 'Export all'])]), chips, h('div', { class: 'ad-tablewrap' }, table), pager, bulk]);
  }
  function renderTable() {
    var ae = document.activeElement, keep = ae && ae.type === 'search', pos = keep ? ae.selectionStart : 0, old = document.getElementById('users'); if (!old) return;
    old.replaceWith(usersPanel());
    if (keep) { var i = document.querySelector('#users input[type=search]'); i.focus(); i.setSelectionRange(pos, pos); }
  }
  function bulkDelete() {
    var us = selected(), input = h('input', { class: 'ad-input', placeholder: 'Type DELETE', 'aria-label': 'Type DELETE to confirm', autocomplete: 'off' }), n = 0;
    var go = h('button', { class: 'ad-pill', type: 'button', text: 'Delete ' + us.length + ' forever', disabled: true, onclick: function () {
      go.disabled = true;
      us.reduce(function (p, u) { return p.then(function () { return api('/api/admin/users?sub=' + encodeURIComponent(u.sub), { method: 'DELETE' }).then(function (r) { if (r.ok) n++; }); }); }, Promise.resolve()).then(function () { closeVeil(); state.sel.clear(); toast(n + ' deleted'); refresh(true); });
    } });
    input.addEventListener('input', function () { go.disabled = input.value !== 'DELETE'; });
    veil(h('div', { class: 'ad-dialog', role: 'alertdialog', 'aria-label': 'Confirm delete' }, [h('h2', { text: 'Delete ' + us.length + ' users?' }), h('p', { text: 'This removes their records and install links from the server. It cannot be undone. They appear again if they sign in again.' }), input, h('div', { class: 'ad-row' }, [h('button', { class: 'ad-pill', type: 'button', text: 'Cancel', onclick: closeVeil }), go])]), true);
    input.focus();
  }

  // ---------- command palette ----------
  function palette() {
    var input = h('input', { class: 'ad-cmd-in', placeholder: 'Search people, or jump to a view or action', 'aria-label': 'Search people or run a command', autocomplete: 'off', spellcheck: 'false' }), list = h('ul', { class: 'ad-cmd-list', role: 'listbox' }), at = 0, items = [];
    var cmds = NAV.map(function (n) { return ['Go to ' + n[1], function () { go(n[0]); }, 'view']; }).concat([
      ['Show users who joined this week', function () { go('users', 'new7'); }, 'filter'], ['Show dormant users', function () { go('users', 'dormant'); }, 'filter'],
      ['Export all users to CSV', function () { exportCsv(); }, 'action'], ['Refresh data', function () { refresh(false); }, 'action'], ['Switch light or dark', theme, 'action'], ['Sign out', logout, 'action']]);
    function run(i) { var c = items[i]; if (!c) return; closeVeil(); c[1](); }
    function draw() {
      var q = input.value.trim().toLowerCase();
      items = cmds.filter(function (c) { return !q || c[0].toLowerCase().indexOf(q) >= 0; });
      if (q) state.data.users.filter(function (u) { return match(u, 'all', q); }).slice(0, 6).forEach(function (u) { items.push([(u.name || u.email) + (u.name && u.email ? ' (' + u.email + ')' : ''), function () { openUser(u); }, 'person']); });
      at = Math.min(at, Math.max(0, items.length - 1));
      list.replaceChildren.apply(list, items.length ? items.map(function (c, i) { return h('li', { role: 'option', 'aria-selected': String(i === at), class: i === at ? 'on' : '', onclick: function () { run(i); } }, [h('span', { text: c[0] }), h('em', { text: c[2] })]); }) : [h('li', { class: 'ad-empty', text: 'Nothing matches that.' })]);
    }
    input.addEventListener('input', function () { at = 0; draw(); });
    input.addEventListener('keydown', function (e) { if (e.key === 'ArrowDown') { at = Math.min(items.length - 1, at + 1); e.preventDefault(); draw(); } else if (e.key === 'ArrowUp') { at = Math.max(0, at - 1); e.preventDefault(); draw(); } else if (e.key === 'Enter') run(at); });
    veil(h('div', { class: 'ad-cmd', role: 'dialog', 'aria-label': 'Command palette' }, [input, list]), true);
    draw(); input.focus();
  }
  document.addEventListener('keydown', function (e) {
    if (!state.data || document.querySelector('.ad-veil')) return;
    var typing = /^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName || '');
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); palette(); }
    else if (e.key === '/' && !typing) { e.preventDefault(); palette(); }
  });

  // ---------- shell ----------
  function render() {
    var d = state.data, v = view();
    var body = v === 'users' ? usersPanel() : v === 'growth' ? growthView(d) : v === 'devices' ? devicesView(d) : overviewView(d);
    var nav = h('nav', { class: 'ad-nav', 'aria-label': 'Sections' }, NAV.map(function (n) { return h('a', { href: '#' + n[0], 'aria-current': n[0] === v ? 'page' : false }, [icon(n[2]), h('span', { text: n[1] })]); }));
    var side = h('aside', { class: 'ad-side' }, [
      h('div', { class: 'ad-brand' }, [h('img', { src: '/assets/avo.png', alt: '' }), h('span', null, ['Avoenix', h('small', { text: 'Admin' })])]), nav,
      h('div', { class: 'ad-me' }, [h('span', { class: 'ad-av', text: (state.username || 'A')[0].toUpperCase() }), h('span', { class: 'who' }, [h('b', { text: state.username || 'Admin' }), h('small', { text: 'Signed in' })]),
        h('button', { class: 'ad-icon', type: 'button', 'aria-label': 'Sign out', title: 'Sign out', onclick: logout }, icon(I.out))])
    ]);
    var head = h('header', { class: 'ad-head' }, [
      h('div', { class: 'ad-title' }, [h('h1', { text: v === 'overview' ? greeting() + ', ' + (state.username || 'boss') : TITLES[v] }), h('p', { class: 'ad-live' }, [h('i', { class: 'ad-pulse' }), 'Live, updated ' + ago(d.generatedAt)])]),
      h('span', { class: 'ad-spacer' }),
      h('button', { class: 'ad-cmdbtn', type: 'button', 'aria-label': 'Search or run a command', onclick: palette }, [icon(I.search), h('span', { text: 'Search or jump to' }), h('kbd', { text: '/' })]),
      h('button', { class: 'ad-pill ad-rf', id: 'rf', type: 'button', 'aria-label': 'Refresh', onclick: function () { refresh(false); } }, [icon(I.refresh), h('span', { class: 'lb', text: 'Refresh' })]),
      h('button', { class: 'ad-icon', type: 'button', 'aria-label': 'Switch light or dark', onclick: theme }, icon(I.sun)),
      h('button', { class: 'ad-icon ad-out', type: 'button', 'aria-label': 'Sign out', onclick: logout }, icon(I.out))
    ]);
    var main = h('main', { class: 'ad-main' }, [
      state.google ? null : h('div', { class: 'ad-banner', role: 'alert' }, ['Sign-ins cannot be saved yet: add ', h('code', { text: 'GOOGLE_WEB_CLIENT_ID' }), ' in Vercel and redeploy.']),
      head, h('div', { class: 'ad-body' }, body)
    ]);
    var scroll = window.scrollY;
    mount(h('div', { class: 'ad-shell' }, [side, main]));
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
  function exportCsv(only) {
    var cell = function (v) { v = String(v == null ? '' : v); if (/^[=+\-@\t\r]/.test(v)) v = "'" + v; return '"' + v.replace(/"/g, '""') + '"'; };
    var head = ['google_id', 'name', 'email', 'email_verified', 'joined', 'last_seen', 'sign_ins', 'country', 'avoenix_ids', 'devices', 'app_versions'];
    var rows = (only || filtered()).map(function (u) {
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
