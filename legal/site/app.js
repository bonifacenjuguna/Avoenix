// Avoenix legal site. No libraries, no tracking, no network calls except our own /search.json and /legal.json.
(function () {
  var d = document, root = d.documentElement;
  var $ = function (s, c) { return (c || d).querySelector(s); };
  var $$ = function (s, c) { return Array.prototype.slice.call((c || d).querySelectorAll(s)); };

  // ---------- theme (saved on this device only) ----------
  var themeBtn = $('#theme');
  if (themeBtn) themeBtn.addEventListener('click', function () {
    var cur = root.getAttribute('data-theme');
    if (!cur) cur = window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark';
    var next = cur === 'light' ? 'dark' : 'light';
    root.setAttribute('data-theme', next);
    try { localStorage.setItem('avx-theme', next); } catch (e) {}
  });

  // ---------- shared overlay helpers ----------
  var lastFocus = null;
  function openVeil(v, focusEl) { lastFocus = d.activeElement; v.hidden = false; d.body.style.overflow = 'hidden'; if (focusEl) focusEl.focus(); }
  function closeVeil(v) { v.hidden = true; d.body.style.overflow = ''; if (lastFocus && lastFocus.focus) lastFocus.focus(); }
  function bindVeil(v) { v.addEventListener('mousedown', function (e) { if (e.target === v) closeVeil(v); }); }

  // ---------- search ----------
  var sx = $('#sx'), sxInput = $('#sx-input'), sxList = $('#sx-list'), index = null, sel = -1, current = [];
  function loadIndex(cb) {
    if (index) return cb();
    fetch('/search.json').then(function (r) { return r.json(); }).then(function (j) { index = j; cb(); }).catch(function () { sxList.innerHTML = '<li class="sx-empty">Search could not load. <a href="/#all">Browse all documents</a>.</li>'; });
  }
  function esc(s) { return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
  function mark(text, words) {
    var out = esc(text);
    words.forEach(function (w) { if (w.length < 2) return; out = out.replace(new RegExp('(' + w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') + ')', 'ig'), '<mark>$1</mark>'); });
    return out;
  }
  function snippet(b, words) {
    var low = b.toLowerCase(), at = -1, i;
    for (i = 0; i < words.length && at < 0; i++) at = low.indexOf(words[i]);
    if (at < 0) return '';
    var s = Math.max(0, at - 50), e = Math.min(b.length, at + 110);
    return (s > 0 ? '\u2026' : '') + b.slice(s, e).trim() + (e < b.length ? '\u2026' : '');
  }
  function hint() {
    sxList.innerHTML = '<li class="sx-hint">Popular: <a href="/permissions">Permissions</a><a href="/data-deletion">Delete my data</a><a href="/google-signin">Google sign-in</a><a href="/security">Security</a><a href="/contact">Contact</a></li>';
    current = []; sel = -1;
  }
  function run() {
    var q = sxInput.value.trim().toLowerCase();
    if (!q) return hint();
    var words = q.split(/\s+/).filter(Boolean);
    var scored = [];
    index.forEach(function (it) {
      var score = 0, ok = true;
      words.forEach(function (w) {
        var s = 0;
        if (it.t.toLowerCase().indexOf(w) > -1) s += 10;
        if (it.s.toLowerCase().indexOf(w) > -1) s += 5;
        if (it.h.toLowerCase().indexOf(w) > -1) s += 3;
        if (it.b.toLowerCase().indexOf(w) > -1) s += 1;
        if (!s) ok = false; score += s;
      });
      if (ok) scored.push({ it: it, score: score });
    });
    scored.sort(function (a, b) { return b.score - a.score; });
    current = scored.slice(0, 8).map(function (x) { return x.it; });
    if (!current.length) { sxList.innerHTML = '<li class="sx-empty">Nothing matches \u201c' + esc(q) + '\u201d. Try a simpler word, or <a href="/contact">ask us</a>.</li>'; sel = -1; return; }
    sxList.innerHTML = current.map(function (it, n) {
      var sn = snippet(it.b, words) || it.s;
      return '<li><a href="' + it.u + '" role="option" data-n="' + n + '"><span class="t">' + mark(it.t, words) + ' <span class="chip ' + (it.app ? 'on' : 'web') + '">' + (it.app ? 'In the app' : 'Website') + '</span></span><span class="s">' + mark(sn, words) + '</span></a></li>';
    }).join('');
    sel = 0; paint();
  }
  function paint() { $$('a', sxList).forEach(function (a, n) { a.setAttribute('aria-selected', n === sel ? 'true' : 'false'); }); var a = $$('a', sxList)[sel]; if (a && a.scrollIntoView) a.scrollIntoView({ block: 'nearest' }); }
  function openSearch() { if (!sx) return; openVeil(sx, sxInput); loadIndex(function () { run(); }); }
  if (sx) {
    bindVeil(sx);
    $$('[data-search]').forEach(function (b) { b.addEventListener('click', openSearch); });
    sxInput.addEventListener('input', function () { if (index) run(); });
    sxInput.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowDown') { e.preventDefault(); if (current.length) { sel = (sel + 1) % current.length; paint(); } }
      else if (e.key === 'ArrowUp') { e.preventDefault(); if (current.length) { sel = (sel - 1 + current.length) % current.length; paint(); } }
      else if (e.key === 'Enter' && current[sel]) { location.href = current[sel].u; }
    });
    var xs = $('#sx-close'); if (xs) xs.addEventListener('click', function () { closeVeil(sx); });
  }

  // ---------- browse everything ----------
  var br = $('#browse'), brGrid = $('#browse-grid'), brLoaded = false;
  function openBrowse() {
    openVeil(br, $('#browse-close'));
    if (brLoaded) return; brLoaded = true;
    fetch('/legal.json').then(function (r) { return r.json(); }).then(function (j) {
      var order = j.groupOrder || [], groups = {};
      j.documents.forEach(function (x) { (groups[x.group] = groups[x.group] || []).push(x); });
      var names = Object.keys(groups).sort(function (a, b) { return order.indexOf(a) - order.indexOf(b); });
      brGrid.innerHTML = names.map(function (g) {
        return '<div><h3>' + esc(g) + '</h3><ul>' + groups[g].map(function (x) { return '<li><a href="/' + x.slug + '">' + esc(x.title) + '</a></li>'; }).join('') + '</ul></div>';
      }).join('');
    }).catch(function () { brGrid.innerHTML = '<p><a href="/#all">Open the full list</a></p>'; });
  }
  if (br) {
    bindVeil(br);
    $$('[data-browse]').forEach(function (b) { b.addEventListener('click', function (e) { e.preventDefault(); openBrowse(); }); });
    var bc = $('#browse-close'); if (bc) bc.addEventListener('click', function () { closeVeil(br); });
  }

  // ---------- keys ----------
  d.addEventListener('keydown', function (e) {
    var typing = /^(input|textarea|select)$/i.test((e.target.tagName || '')) || e.target.isContentEditable;
    if (e.key === 'Escape') { if (sx && !sx.hidden) closeVeil(sx); else if (br && !br.hidden) closeVeil(br); return; }
    if (((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') || (e.key === '/' && !typing && !e.metaKey && !e.ctrlKey)) { e.preventDefault(); openSearch(); }
  });

  // ---------- document finder on the home page ----------
  var box = $('#find'), items = $$('.docs li'), groups = $$('.grp'), count = $('#count'), none = $('#none'), kind = 'all';
  function filter() {
    if (!box) return;
    var q = box.value.trim().toLowerCase(), shown = 0;
    items.forEach(function (li) {
      var hit = (!q || li.getAttribute('data-t').indexOf(q) !== -1) && (kind === 'all' || li.getAttribute('data-k') === kind);
      li.hidden = !hit; if (hit) shown++;
    });
    groups.forEach(function (g) { g.hidden = !g.querySelector('li:not([hidden])'); });
    if (none) none.hidden = shown !== 0;
    if (count) count.textContent = (q || kind !== 'all') ? 'Showing ' + shown + ' of ' + items.length + ' documents' : items.length + ' documents';
  }
  if (box) {
    box.addEventListener('input', filter);
    $$('.seg button').forEach(function (b) {
      b.addEventListener('click', function () {
        kind = b.getAttribute('data-k');
        $$('.seg button').forEach(function (x) { x.setAttribute('aria-pressed', x === b ? 'true' : 'false'); });
        filter();
      });
    });
    filter();
  }

  // ---------- table of contents highlights where you are ----------
  var links = $$('.rail a[href^="#"]');
  if (links.length && 'IntersectionObserver' in window) {
    var map = {}, heads = [];
    links.forEach(function (a) { var h = d.getElementById(a.getAttribute('href').slice(1)); if (h) { map[h.id] = a; heads.push(h); } });
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (en) {
        if (en.isIntersecting) { links.forEach(function (l) { l.classList.remove('on'); }); map[en.target.id].classList.add('on'); }
      });
    }, { rootMargin: '-84px 0px -70% 0px', threshold: 0 });
    heads.forEach(function (h) { io.observe(h); });
  }

  // ---------- keep the current page visible in the side list ----------
  var cur = $('.side [aria-current="page"]');
  if (cur && cur.scrollIntoView) { var side = $('.side'); if (side) side.scrollTop = Math.max(0, cur.offsetTop - 120); }

  // ---------- print / copy link ----------
  var pr = $('#print'); if (pr) pr.addEventListener('click', function () { window.print(); });
  var cp = $('#copy'); if (cp) cp.addEventListener('click', function () {
    var lbl = cp.querySelector('span'), old = lbl.textContent;
    function done() { lbl.textContent = 'Link copied'; setTimeout(function () { lbl.textContent = old; }, 1800); }
    if (navigator.clipboard) navigator.clipboard.writeText(location.href.split('#')[0]).then(done, function () {}); else done();
  });
})();
