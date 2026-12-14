(() => {
  'use strict';

  // ---------- helpers ----------
  const $ = (s, r = document) => r.querySelector(s);
  function el(tag, attrs, ...kids) {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (v == null || v === false) continue;
      if (k === 'class') n.className = v;
      else if (k === 'text') n.textContent = v;
      else if (k.startsWith('on')) n.addEventListener(k.slice(2), v);
      else n.setAttribute(k, v === true ? '' : v);
    }
    for (const kid of kids.flat()) if (kid != null && kid !== false) n.append(kid);
    return n;
  }
  const IPV4 = /^(25[0-5]|2[0-4]\d|1?\d?\d)(\.(25[0-5]|2[0-4]\d|1?\d?\d)){3}$/;
  const hue = s => { let h = 0; for (const ch of String(s)) h = (h * 31 + ch.codePointAt(0)) % 360; return h; };

  // In the Android app, window.Native is the Java bridge. In a desktop browser a mock stands in.
  const Native = window.Native || makeMock();

  // ---------- config ----------
  // New installs start empty: the first run finds the PS5 and scans it for payload pages.
  const defaults = () => ({ ip: '', apps: [], opened: {}, last: null });
  function loadCfg() {
    try {
      const c = JSON.parse(Native.getConfig() || '');
      if (c && Array.isArray(c.apps) && typeof c.ip === 'string') { c.opened = c.opened || {}; return c; }
    } catch (e) { /* fall through */ }
    return defaults();
  }
  const saveCfg = () => Native.saveConfig(JSON.stringify(cfg));

  let cfg = loadCfg();
  const status = {};            // app id -> { ok, ms }
  let focus = -1;               // keyboard / d-pad focus, -1 = none

  const addr = app => `${cfg.ip}:${app.port}`;
  const urlOf = app => `http://${cfg.ip}:${app.port}${app.path || '/'}`;
  // Icon order: the payload's own GitHub icon, the copy bundled in the app (offline), the page's icon, its favicon.
  function iconSources(app) {
    const k = knownFor(app.port, app.name), list = [];
    if (k && k.icon) list.push(k.icon);
    if (k && k.local) list.push(k.local);
    if (app.icon) list.push(app.icon);
    if (cfg.ip) list.push(`http://${cfg.ip}:${app.port}/favicon.ico`);
    return [...new Set(list)];
  }
  const byId = id => cfg.apps.find(a => a.id === id);

  function iconNode(app, cls) {
    const letter = () => el('div', { class: `${cls} letter`, style: `--c:${hue(app.name)}`, text: (app.name || '?').trim().charAt(0).toUpperCase() });
    const srcs = iconSources(app);
    if (!srcs.length) return letter();
    let i = 0;
    const img = el('img', { class: cls, src: srcs[0], alt: '', draggable: 'false' });
    img.addEventListener('error', () => { if (++i < srcs.length) img.src = srcs[i]; else img.replaceWith(letter()); });
    return img;
  }

  // ---------- grid ----------
  const grid = $('#grid');

  function renderGrid() {
    grid.replaceChildren(...cfg.apps.map((app, i) => {
      const tile = el('button', { class: 'tile', 'data-id': app.id, 'aria-label': app.name, style: `animation-delay:${i * 40}ms` },
        el('div', { class: 'art' }, iconNode(app, 'art-img'), el('i', { class: 'tile-dot' })),
        el('div', { class: 'name', text: app.name }),
        el('div', { class: 'sub' }));
      bindPress(tile, () => openApp(app), () => openMenu(app, tile));
      return tile;
    }), el('button', { class: 'tile add', 'aria-label': 'Add apps', onclick: e => openAddMenu(e.currentTarget), style: `animation-delay:${cfg.apps.length * 40}ms` },
      el('div', { class: 'art' }, '+'),
      el('div', { class: 'name', text: 'Add apps' }),
      el('div', { class: 'sub', text: 'Scan or add' })));
    updateStatusUi();
    setBackground(byId(cfg.last) || cfg.apps[0]);
  }

  // tap = open, hold = options (custom timer: Android WebView long-press is unreliable on buttons)
  function bindPress(tile, onTap, onHold) {
    let timer = null, held = false, x = 0, y = 0;
    const cancel = () => { clearTimeout(timer); timer = null; tile.classList.remove('pressed'); };
    tile.addEventListener('pointerdown', e => {
      held = false; x = e.clientX; y = e.clientY;
      tile.classList.add('pressed');
      timer = setTimeout(() => { held = true; cancel(); onHold(); }, 480);
    });
    tile.addEventListener('pointermove', e => { if (timer && Math.hypot(e.clientX - x, e.clientY - y) > 10) cancel(); });
    tile.addEventListener('pointerup', cancel);
    tile.addEventListener('pointercancel', cancel);
    tile.addEventListener('pointerleave', cancel);
    tile.addEventListener('contextmenu', e => e.preventDefault());
    tile.addEventListener('click', e => { if (held) { e.preventDefault(); held = false; return; } onTap(); });
  }

  function stateOf(app) {
    const st = status[app.id];
    if (!st) return { cls: '', label: 'Checking…' };
    return st.ok ? { cls: 'on', label: 'Running' } : { cls: 'off', label: 'Not running' };
  }

  function updateStatusUi() {
    grid.querySelectorAll('.tile[data-id]').forEach(tile => {
      const app = byId(tile.dataset.id);
      if (!app) return;
      const s = stateOf(app);
      tile.querySelector('.tile-dot').className = 'tile-dot ' + s.cls;
      tile.querySelector('.sub').textContent = s.label;
    });
    const known = cfg.apps.filter(a => status[a.id]);
    const running = known.filter(a => status[a.id].ok).length;
    $('#summary').textContent = !cfg.apps.length ? 'No apps yet' : known.length < cfg.apps.length ? 'Checking…' : `${running} of ${cfg.apps.length} running`;
    $('#console-pill .dot').className = 'dot' + (known.length ? (running ? ' on' : ' off') : '');
    $('#console-text').textContent = !known.length ? 'Checking' : running ? 'PS5 online' : 'PS5 offline';
  }

  // ---------- background: last opened app's art, blurred ----------
  const bgLayers = document.querySelectorAll('.bg-layer');
  let bgIdx = 0, bgKey = '';
  function setBackground(app) {
    const srcs = app ? iconSources(app) : [];
    const key = app ? app.id + srcs.join() : '';
    if (key === bgKey) return;
    bgKey = key;
    bgIdx ^= 1;
    const layer = bgLayers[bgIdx];
    layer.style.backgroundColor = app ? `hsl(${hue(app.name)}, 55%, 30%)` : 'transparent';
    layer.style.backgroundImage = srcs.length ? srcs.map(u => `url("${u}")`).join(', ') : 'none';
    layer.classList.add('show');
    bgLayers[bgIdx ^ 1].classList.remove('show');
  }

  // ---------- open (always inside the app) ----------
  function openApp(app) {
    if (!app) return;
    Native.haptic();
    cfg.opened[app.id] = Date.now();
    cfg.last = app.id;
    saveCfg();
    setBackground(app);
    Native.open(app.id, app.name, urlOf(app));
  }

  // ---------- status polling (a TCP check of each port, every 5 s while visible) ----------
  let seq = 0, pollTimer = null, polling = false;
  const pending = {};
  window.__probe = (id, ok) => { const f = pending[id]; if (f) { delete pending[id]; f(ok); } };
  function probe(app) {
    return new Promise(resolve => {
      const id = 'p' + (++seq), t0 = performance.now();
      const timer = setTimeout(() => { delete pending[id]; resolve({ ok: false }); }, 4000);
      pending[id] = ok => { clearTimeout(timer); resolve({ ok: !!ok, ms: Math.max(1, Math.round(performance.now() - t0)) }); };
      Native.probe(id, cfg.ip, Number(app.port));
    });
  }
  async function pollAll() {
    if (polling || !cfg.ip) return;
    polling = true;
    try {
      const res = await Promise.all(cfg.apps.map(a => probe(a).then(r => [a.id, r])));
      for (const [id, r] of res) status[id] = r;
    } finally { polling = false; }
    updateStatusUi();
  }
  function startPolling() { stopPolling(); pollAll(); pollTimer = setInterval(pollAll, 5000); }
  function stopPolling() { clearInterval(pollTimer); pollTimer = null; }
  window.__visible = v => (v ? startPolling() : stopPolling());

  // ---------- hold menu ----------
  function openMenu(app, anchor) {
    const menu = $('#menu');
    const item = (text, fn) => el('button', { text, onclick: () => { closeMenu(); fn(); } });
    menu.replaceChildren(
      el('div', { class: 'menu-head' }, el('b', { text: app.name }), el('span', { text: addr(app) })),
      item('Open', () => openApp(app)),
      item('Copy address', () => { Native.copy(urlOf(app)); toast('Address copied'); }),
      item('Reload page fresh', () => { Native.reload(app.id); toast('It will load fresh next time'); }),
      item('Edit', () => openEditor(app)),
      (app.repo || knownFor(app.port, app.name)) && item('Project on GitHub', () => Native.openExternal('https://github.com/' + (app.repo || knownFor(app.port, app.name).repo))));
    menu.hidden = false; $('#scrim').hidden = false;
    const r = anchor.getBoundingClientRect(), mh = menu.offsetHeight, mw = menu.offsetWidth;
    menu.style.left = Math.max(12, Math.min(r.left, innerWidth - mw - 12)) + 'px';
    menu.style.top = (r.bottom + 8 + mh > innerHeight ? Math.max(12, r.top - mh - 8) : r.bottom + 8) + 'px';
    Native.haptic();
  }
  function closeMenu() { $('#menu').hidden = true; $('#scrim').hidden = true; }

  function openAddMenu(anchor) {
    const menu = $('#menu');
    const item = (text, fn) => el('button', { text, onclick: () => { closeMenu(); fn(); } });
    menu.replaceChildren(
      el('div', { class: 'menu-head' }, el('b', { text: 'Add apps' }), el('span', { text: cfg.ip })),
      item('Scan PS5 for payloads', () => openScanner(false)),
      item('Add manually', () => openEditor(null)));
    menu.hidden = false; $('#scrim').hidden = false;
    const r = anchor.getBoundingClientRect(), mh = menu.offsetHeight, mw = menu.offsetWidth;
    menu.style.left = Math.max(12, Math.min(r.left, innerWidth - mw - 12)) + 'px';
    menu.style.top = (r.bottom + 8 + mh > innerHeight ? Math.max(12, r.top - mh - 8) : r.bottom + 8) + 'px';
    Native.haptic();
  }

  // ---------- scan the PS5 for payload web pages ----------
  // Checked first and most carefully (plus every app already added): common payload web ports.
  // ---------- known payloads (assets/home/known.js, built from tools/known_payloads.json) ----------
  const BUNDLED = window.KNOWN_PAYLOADS || [];
  const KNOWN_URL = 'https://raw.githubusercontent.com/morsyfadl/PS5-elfs/main/dashboard/known.json';
  // the live list (newer payloads, icons from GitHub) wins; bundled copies stay as the offline icon fallback
  function mergeKnown(live) {
    if (!live || !Array.isArray(live.payloads)) return BUNDLED;
    const local = Object.fromEntries(BUNDLED.map(k => [k.id, k.local]));
    return live.payloads.filter(k => k && k.id && Array.isArray(k.ports)).map(k => Object.assign({}, k, { local: local[k.id] || '' }));
  }
  let KNOWN = mergeKnown(cfg.knownCache);
  let KNOWN_PORTS = [];
  const setKnownPorts = () => { KNOWN_PORTS = [...new Set(KNOWN.flatMap(k => k.ports).concat([8090, 8000, 80]))]; };
  setKnownPorts();
  let httpSeq = 0;
  window.__http = (id, ok, body) => { const f = pending[id]; if (f) { delete pending[id]; f(ok, body); } };
  function refreshKnown() {
    const id = 'h' + (++httpSeq);
    pending[id] = (ok, body) => {
      if (!ok) return;                                   // offline: keep the cached / bundled list
      try {
        const live = JSON.parse(body);
        if (!Array.isArray(live.payloads) || !live.payloads.length) return;
        cfg.knownCache = live; saveCfg();
        KNOWN = mergeKnown(live); setKnownPorts();
        bgKey = ''; renderGrid();
      } catch (e) { /* bad download: ignore */ }
    };
    Native.httpGet(id, KNOWN_URL);
  }
  // the known payload on this port; with several (8888 = file manager or zftpd) the page title decides
  function knownFor(port, title) {
    const onPort = KNOWN.filter(k => k.ports.includes(Number(port)));
    if (!onPort.length) return null;
    const t = (title || '').toLowerCase();
    return onPort.find(k => k.match && new RegExp(k.match, 'i').test(t)) || (!t || /^port \d+$/.test(t) ? onPort[0] : null);
  }
  // "Payload Manager v0.6.6 by PLK (f4f0…)" -> "Payload Manager", "PrefBar — Control Center" -> "PrefBar"
  const cleanName = t => (t.replace(/^PS5[\s_-]+/i, '')
    .replace(/\s+v?\d+(\.\d+)+.*$/i, '').replace(/\s+by\s+.*$/i, '').replace(/\s+[—–|·-]\s+.*$/, '').trim() || t);

  let discId = null, discSeq = 0, discOnFound = null, discOnDone = null;
  window.__discoverProgress = (id, pct, label) => {
    if (id !== discId) return;
    const bar = $('#scan-bar'), lab = $('#scan-label');
    if (bar) bar.style.width = pct + '%';
    if (lab && label) lab.textContent = label;
  };
  window.__discoverFound = (id, page) => { if (id === discId && discOnFound) discOnFound(page); };
  window.__discover = id => { if (id === discId && discOnDone) discOnDone(); };

  function stopScan() {
    if (discId) { Native.cancelDiscover(); discId = null; }
  }

  function openScanner(deep) {
    closeMenu();
    stopScan();
    const status = el('p', { class: 'scan-status', text: deep
      ? `Deep scan: checking all 65,535 ports on ${cfg.ip}. This takes a few minutes.`
      : `Looking for payload web pages on ${cfg.ip}. Pages appear as they're found.` });
    const bar = el('i', { id: 'scan-bar' });
    const label = el('p', { class: 'scan-label', id: 'scan-label', text: 'Starting…' });
    const group = el('div', { class: 'group', hidden: true });
    const addBtn = el('button', { class: 'btn primary', disabled: true, text: 'Add selected' });
    const stopBtn = el('button', { class: 'btn', text: 'Stop' });
    const deepBtn = el('button', { class: 'btn', text: 'Deep scan', hidden: true });
    $('#editor').replaceChildren(
      el('div', { class: 'sheet-head' },
        el('button', { class: 'icon-btn', 'aria-label': 'Back', onclick: () => { stopScan(); closeSheet('editor'); } }, '‹'),
        el('h2', { text: deep ? 'Deep scan' : 'Scan PS5' })),
      el('div', { class: 'sheet-body' }, status, el('div', { class: 'progress' }, bar), label, group,
        el('div', { class: 'btn-row' }, addBtn, stopBtn, deepBtn)));
    showSheet('editor');

    const chosen = new Set(), found = new Map();
    const refreshBtn = () => {
      addBtn.disabled = !chosen.size;
      addBtn.textContent = chosen.size ? `Add ${chosen.size} app${chosen.size > 1 ? 's' : ''}` : 'Add selected';
    };
    const id = discId = 'd' + (++discSeq);

    const rowsByPort = new Map();
    discOnFound = page => {
      if (page.update) {                     // a late icon for a page already listed
        const known = found.get(page.port), row = rowsByPort.get(page.port);
        if (!known || !page.icon || knownFor(page.port, known.title)) return;   // database icons win
        known.icon = page.icon;
        const old = row && row.querySelector('.app-ico');
        if (old) old.replaceWith(iconNode({ id: 'scan-' + page.port, name: known.name, port: page.port, icon: page.icon }, 'app-ico'));
        return;
      }
      if (found.has(page.port)) return;
      found.set(page.port, page);
      const existing = cfg.apps.find(a => Number(a.port) === page.port);
      const exists = !!existing;
      const known = knownFor(page.port, page.title);
      const named = !!known || !/^Port \d+$/.test(page.title);
      page.name = existing ? existing.name : known ? known.name : named ? cleanName(page.title) : page.title;
      if (known) { page.repo = known.repo; if (known.icon) page.icon = known.icon; }
      const app = { id: 'scan-' + page.port, name: page.name, port: page.port, icon: page.icon || '' };
      const nameInput = el('input', { class: 'name-input', value: page.name, spellcheck: 'false', autocomplete: 'off', 'aria-label': 'Name' });
      nameInput.addEventListener('click', e => e.stopPropagation());
      nameInput.addEventListener('input', () => { page.name = nameInput.value; });
      nameInput.addEventListener('keydown', e => { if (e.key === 'Enter') nameInput.blur(); });
      if (exists) nameInput.disabled = true;
      const row = el('div', { class: 'row-btn found' + (exists ? ' done' : ''), role: 'button' },
        iconNode(app, 'app-ico'),
        el('div', { class: 'grow' }, nameInput, el('small', { text: exists ? `Port ${page.port} · already added` : `Port ${page.port} · tap the name to rename` })),
        exists ? null : el('span', { class: 'check', text: '✓' }));
      rowsByPort.set(page.port, row);
      if (!exists) {
        const toggle = on => { row.classList.toggle('on', on); on ? chosen.add(page) : chosen.delete(page); refreshBtn(); };
        row.addEventListener('click', () => toggle(!row.classList.contains('on')));
        toggle(named);
      }
      // keep the list in port order
      const after = [...group.children].find(r => Number(r.dataset.port) > page.port);
      row.dataset.port = page.port;
      group.insertBefore(row, after || null);
      group.hidden = false;
      Native.haptic();
    };

    discOnDone = () => {
      if (discId === id) discId = null;
      stopBtn.hidden = true;
      deepBtn.hidden = !!deep;
      bar.style.width = '100%';
      const n = found.size, already = [...found.values()].filter(p => cfg.apps.some(a => Number(a.port) === p.port)).length;
      label.textContent = '';
      status.textContent = !n
        ? `No web pages found on ${cfg.ip}. Load your payloads on the PS5 first, then scan again.`
        : `Found ${n} web page${n > 1 ? 's' : ''}${already ? `, ${already} already added` : ''}.` + (deep ? '' : ' Missing one? Try a deep scan.');
    };

    stopBtn.onclick = () => { stopScan(); label.textContent = 'Stopped'; discOnDone(); };
    deepBtn.onclick = () => openScanner(true);
    addBtn.onclick = () => {
      stopScan();
      for (const page of chosen) {
        cfg.apps.push({ id: 'app-' + page.port + '-' + Date.now().toString(36), name: (page.name || '').trim() || page.title, port: page.port, path: '/', desc: '', icon: page.icon || '', repo: page.repo || '' });
      }
      const n = chosen.size;
      saveCfg(); refreshAll(); pollAll();
      closeSheet('editor');
      toast(`${n} app${n > 1 ? 's' : ''} added`);
    };

    const known = [...new Set([...cfg.apps.map(a => Number(a.port)), ...KNOWN_PORTS])].join(',');
    Native.discover(id, cfg.ip, known, !!deep);
  }

  // ---------- sheets ----------
  function showSheet(id) { const s = $('#' + id); s.classList.remove('closing'); s.hidden = false; }
  function closeSheet(id) {
    const s = $('#' + id);
    if (s.hidden) return;
    s.classList.add('closing');
    setTimeout(() => { s.hidden = true; s.classList.remove('closing'); }, 190);
  }

  // ---------- settings ----------
  function openSettings() {
    const ipField = el('label', { class: 'field' }, el('span', { text: 'PS5 IP address' }),
      el('input', { type: 'text', inputmode: 'decimal', value: cfg.ip, autocomplete: 'off', spellcheck: 'false', id: 'ip-input' }));
    const ipInput = ipField.querySelector('input');
    ipInput.addEventListener('change', () => {
      const v = ipInput.value.trim();
      ipField.classList.toggle('bad', !IPV4.test(v));
      if (IPV4.test(v) && v !== cfg.ip) setIp(v);
    });
    ipInput.addEventListener('keydown', e => { if (e.key === 'Enter') ipInput.blur(); });

    $('#settings').replaceChildren(
      el('div', { class: 'sheet-head' },
        el('button', { class: 'icon-btn', 'aria-label': 'Back', onclick: () => closeSheet('settings') }, '‹'),
        el('h2', { text: 'Settings' })),
      el('div', { class: 'sheet-body' },
        el('h3', { text: 'Console' }),
        el('div', { class: 'group' }, ipField,
          el('button', { class: 'row-btn', onclick: () => findPs5() },
            el('div', { class: 'grow' }, el('span', { text: 'Find my PS5' }),
              el('small', { id: 'scan-state', text: 'Looks for a PS5 running payloads on your Wi-Fi' })))),
        el('div', { id: 'scan-results' }),
        el('h3', { text: 'Apps' }),
        el('div', { class: 'group', id: 'app-list' }),
        el('div', { class: 'group', style: 'margin-top:12px' },
          el('button', { class: 'row-btn', onclick: () => openScanner(false) },
            el('div', { class: 'grow' }, el('span', { text: 'Scan PS5 for payloads' }), el('small', { text: 'Finds every payload web page that is running' }))),
          el('button', { class: 'row-btn', onclick: () => openEditor(null) },
            el('div', { class: 'grow' }, el('span', { text: 'Add manually' }), el('small', { text: 'Enter a port yourself' })))),
        el('h3', { text: 'More' }),
        el('div', { class: 'group' },
          el('button', { class: 'row-btn danger', onclick: resetAll }, el('span', { text: 'Remove all apps' }))),
        el('p', { class: 'foot', text: `PS5 elfs ${Native.version() || ''}`.trim() })));
    renderAppList();
    showSheet('settings');
  }

  function renderAppList() {
    const list = $('#app-list');
    if (!list) return;
    list.replaceChildren(...cfg.apps.map(app =>
      el('button', { class: 'row-btn', onclick: () => openEditor(app) },
        iconNode(app, 'app-ico'),
        el('div', { class: 'grow' }, el('span', { text: app.name }), el('small', { text: `Port ${app.port}${app.path && app.path !== '/' ? ' · ' + app.path : ''}` })),
        el('span', { class: 'chev', text: '›' }))));
    if (!cfg.apps.length) list.append(el('div', { class: 'row-btn' }, el('small', { text: 'No apps. Add one below or reset to defaults.' })));
  }

  function refreshAll() { renderGrid(); renderAppList(); }

  function setIp(ip) {
    cfg.ip = ip;
    saveCfg();
    for (const k of Object.keys(status)) delete status[k];
    bgKey = '';
    refreshAll();
    const input = $('#ip-input'); if (input) input.value = ip;
    startPolling();
    toast('PS5 address set to ' + ip);
  }

  let scanSeq = 0;
  window.__scan = (id, found) => { const f = pending[id]; if (f) { delete pending[id]; f(found || []); } };
  // ports that mean "a jailbroken PS5 with payloads running is here"
  const FIND_PORTS = '8084,8097,6767,8888,9999,10101,12800,8844';
  function findPs5(onPicked) {
    const state = $('#scan-state'), out = $('#scan-results');
    state.textContent = 'Searching your Wi-Fi…';
    out.replaceChildren();
    const id = 's' + (++scanSeq);
    const timer = setTimeout(() => window.__scan(id, []), 20000);
    pending[id] = found => {
      clearTimeout(timer);
      if (!found.length) { state.textContent = 'Not found. Load a payload with a web page (like Payload Manager) and try again.'; return; }
      state.textContent = found.length === 1 ? 'Found it' : `Found ${found.length} consoles`;
      out.replaceChildren(el('div', { class: 'group', style: 'margin-top:12px' }, ...found.map(ip =>
        el('button', { class: 'row-btn', onclick: () => { setIp(ip); out.replaceChildren(); state.textContent = 'Done'; if (typeof onPicked === 'function') onPicked(ip); } },
          el('div', { class: 'grow' }, el('span', { text: ip }), el('small', { text: ip === cfg.ip ? 'Current address' : 'Tap to use this address' })),
          el('span', { class: 'chev', text: '›' })))));
    };
    Native.scan(id, cfg.ip, FIND_PORTS);
  }

  function resetAll() {
    cfg.apps = []; cfg.opened = {}; cfg.last = null;
    saveCfg();
    refreshAll(); updateStatusUi();
    toast('All apps removed. Tap + to scan again.');
  }

  // ---------- app editor ----------
  function openEditor(app) {
    const isNew = !app;
    const f = (label, name, value, attrs) => el('label', { class: 'field' }, el('span', { text: label }),
      el('input', Object.assign({ name, value: value == null ? '' : String(value), autocomplete: 'off', spellcheck: 'false' }, attrs || {})));
    const desc = el('label', { class: 'field' }, el('span', { text: 'Description' }), el('textarea', { name: 'desc', rows: 2 }));
    desc.querySelector('textarea').value = app ? app.desc || '' : '';
    const form = el('div', { class: 'group' },
      f('Name', 'name', app ? app.name : ''),
      f('Port', 'port', app ? app.port : '', { inputmode: 'numeric' }),
      f('Path', 'path', app ? app.path || '/' : '/'),
      desc);
    const idx = app ? cfg.apps.indexOf(app) : -1;
    const move = d => {
      const j = idx + d;
      if (j < 0 || j >= cfg.apps.length) return;
      [cfg.apps[idx], cfg.apps[j]] = [cfg.apps[j], cfg.apps[idx]];
      saveCfg(); refreshAll(); closeSheet('editor');
    };
    const save = () => {
      const get = n => form.querySelector(`[name="${n}"]`).value.trim();
      const name = get('name'), port = Number(get('port'));
      let path = get('path') || '/';
      if (!path.startsWith('/')) path = '/' + path;
      if (!name) return toast('Give it a name');
      if (!Number.isInteger(port) || port < 1 || port > 65535) return toast('Port must be 1 to 65535');
      const data = { name, port, path, desc: get('desc') };
      if (isNew) cfg.apps.push(Object.assign({ id: 'app-' + Date.now().toString(36) }, data));
      else { if (Number(app.port) !== port) app.icon = ''; Object.assign(app, data); Native.reload(app.id); delete status[app.id]; }
      saveCfg();
      bgKey = '';
      refreshAll(); pollAll();
      closeSheet('editor');
      toast(isNew ? `${name} added` : 'Saved');
    };
    const del = () => {
      cfg.apps.splice(idx, 1);
      delete cfg.opened[app.id]; delete status[app.id];
      if (cfg.last === app.id) cfg.last = null;
      Native.reload(app.id);
      saveCfg(); refreshAll(); updateStatusUi();
      closeSheet('editor');
      toast(`${app.name} removed`);
    };
    $('#editor').replaceChildren(
      el('div', { class: 'sheet-head' },
        el('button', { class: 'icon-btn', 'aria-label': 'Back', onclick: () => closeSheet('editor') }, '‹'),
        el('h2', { text: isNew ? 'Add app' : 'Edit app' })),
      el('div', { class: 'sheet-body' },
        el('h3', { text: isNew ? 'Payload web page' : app.name }),
        form,
        el('div', { class: 'btn-row' },
          el('button', { class: 'btn primary', onclick: save, text: 'Save' }),
          !isNew && el('button', { class: 'btn', onclick: () => move(-1), disabled: idx === 0, text: '← Move' }),
          !isNew && el('button', { class: 'btn', onclick: () => move(1), disabled: idx === cfg.apps.length - 1, text: 'Move →' }),
          !isNew && el('button', { class: 'btn danger', onclick: del, text: 'Remove' })),
        el('p', { class: 'foot', text: `Opens http://${cfg.ip}:<port><path> inside the app` })));
    closeMenu();
    showSheet('editor');
    if (isNew) setTimeout(() => form.querySelector('input').focus(), 250);
  }

  // ---------- toast ----------
  let toastTimer;
  function toast(text) {
    document.querySelectorAll('.toast').forEach(t => t.remove());
    document.body.append(el('div', { class: 'toast', text }));
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => document.querySelectorAll('.toast').forEach(t => t.remove()), 2200);
  }

  // ---------- Android back button (Java asks this first) ----------
  window.__back = () => {
    if (!$('#menu').hidden) { closeMenu(); return true; }
    const open = id => !$('#' + id).hidden && !$('#' + id).classList.contains('closing');
    if (open('editor')) { stopScan(); closeSheet('editor'); return true; }
    if (open('settings')) { closeSheet('settings'); return true; }
    return false;
  };

  // ---------- wiring ----------
  $('#scrim').addEventListener('click', closeMenu);
  $('#btn-settings').addEventListener('click', openSettings);

  // d-pad / keyboard: arrows move around the grid, Enter opens
  document.addEventListener('keydown', e => {
    if (!$('#settings').hidden || !$('#editor').hidden || !$('#menu').hidden) return;
    const tiles = [...grid.querySelectorAll('.tile')];
    if (!tiles.length) return;
    const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').length || 1;
    const step = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: cols, ArrowUp: -cols }[e.key];
    if (step) {
      e.preventDefault();
      focus = focus < 0 ? 0 : Math.max(0, Math.min(tiles.length - 1, focus + step));
      tiles.forEach((t, i) => t.classList.toggle('focus', i === focus));
      tiles[focus].scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    } else if (e.key === 'Enter' && focus >= 0) {
      e.preventDefault();
      tiles[focus].click();
    }
  });

  // ---------- first run: find the PS5, then scan it ----------
  function openWelcome() {
    const ipField = el('label', { class: 'field' }, el('span', { text: 'Or type its IP address' }),
      el('input', { type: 'text', inputmode: 'decimal', placeholder: '192.168.1.x', autocomplete: 'off', spellcheck: 'false' }));
    const ipInput = ipField.querySelector('input');
    const useIp = () => {
      const v = ipInput.value.trim();
      if (!IPV4.test(v)) { ipField.classList.add('bad'); return; }
      setIp(v); closeSheet('settings'); setTimeout(() => openScanner(false), 220);
    };
    ipInput.addEventListener('keydown', e => { if (e.key === 'Enter') useIp(); });
    $('#settings').replaceChildren(
      el('div', { class: 'sheet-head' }, el('h2', { text: 'Welcome' })),
      el('div', { class: 'sheet-body' },
        el('p', { class: 'scan-status', text: 'PS5 elfs puts every payload web page (Payload Manager, Kraken Mount, HearBridge…) in one app. First, find your PS5. It needs to be jailbroken with at least one payload running, and on the same Wi-Fi as this phone.' }),
        el('div', { class: 'group' },
          el('button', { class: 'row-btn', onclick: () => findPs5(() => { closeSheet('settings'); setTimeout(() => openScanner(false), 220); }) },
            el('div', { class: 'grow' }, el('span', { text: 'Find my PS5' }), el('small', { id: 'scan-state', text: 'Searches this Wi-Fi' })))),
        el('div', { id: 'scan-results' }),
        el('div', { class: 'group', style: 'margin-top:12px' }, ipField),
        el('div', { class: 'btn-row' }, el('button', { class: 'btn primary', onclick: useIp, text: 'Continue' }))));
    showSheet('settings');
  }

  renderGrid();
  updateStatusUi();
  startPolling();
  refreshKnown();
  if (!cfg.ip) setTimeout(openWelcome, 300);

  // ---------- browser preview stand-in for the Java bridge ----------
  function makeMock() {
    let mockStop = () => {};
    const up = { 8084: true, 8097: true };
    const later = (fn, ms) => setTimeout(fn, ms);
    return {
      getConfig: () => { try { return localStorage.getItem('dash-cfg') || ''; } catch (e) { return ''; } },
      saveConfig: j => { try { localStorage.setItem('dash-cfg', j); } catch (e) { /* ignore */ } },
      open: (id, title, url) => toast('Opens in the app: ' + url),
      reload: () => {},
      probe: (id, host, port) => later(() => window.__probe(id, !!(window.__mockUp || up)[port]), 60 + Math.random() * 120),
      scan: id => later(() => window.__scan(id, ['192.168.1.26']), 900),
      discover: (id, host, known, deep) => {
        const pages = window.__mockPages || [
          { port: 6767, title: 'HearBridge', icon: '' },
          { port: 8084, title: 'Payload Manager v0.6.6 by PLK (f4f0a1)', icon: '' },
          { port: 8097, title: 'Kraken Mount', icon: '' },
          { port: 9999, title: 'CheatRunner', icon: '' },
          { port: 8888, title: 'PS5 Web File Manager', icon: '' },
          { port: 8770, title: 'PS4Mount', icon: '' },
          { port: 8998, title: 'PrefBar — Control Center', icon: '' }];
        let k = 0, pct = 0;
        const t = setInterval(() => {
          pct = Math.min(98, pct + 12);
          window.__discoverProgress(id, pct, pct < 6 ? 'Checking known payload ports' : 'Checking ports 1-' + (deep ? 65535 : 20000));
          if (k < pages.length) window.__discoverFound(id, pages[k++]);
          if (pct >= 98) {
            clearInterval(t);
            window.__discoverFound(id, { port: 8888, icon: '', update: true });
            window.__discover(id);
          }
        }, 140);
        mockStop = () => { clearInterval(t); };
      },
      cancelDiscover: () => mockStop(),
      copy: () => {},
      httpGet: (id, url) => later(() => window.__http(id, !!window.__mockKnown, window.__mockKnown || ''), 50),
      openExternal: url => toast('Opens ' + url),
      haptic: () => {},
      version: () => 'preview',
    };
  }
})();
