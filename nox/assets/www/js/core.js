/* Nox core: bridge to the phone, storage, caching, routing and small helpers. */
(function () {
  const H = (window.H = {});
  const N = window.Native || null;
  H.isApp = !!N;

  // ---------- helpers
  H.$ = (s, r) => (r || document).querySelector(s);
  H.$$ = (s, r) => Array.from((r || document).querySelectorAll(s));
  H.esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  H.sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  H.uid = () => Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
  H.clamp = (v, a, b) => Math.max(a, Math.min(b, v));
  H.bytes = (n) => {
    if (!(n > 0)) return '0 MB';
    if (n > 1e9) return (n / 1e9).toFixed(n > 1e10 ? 0 : 1) + ' GB';
    return Math.max(1, Math.round(n / 1e6)) + ' MB';
  };
  H.time = (s) => {
    s = Math.max(0, Math.floor(s || 0));
    const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = s % 60;
    return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(x).padStart(2, '0');
  };
  H.mins = (s) => {
    const m = Math.round((s || 0) / 60);
    return m >= 60 ? Math.floor(m / 60) + 'h ' + String(m % 60).padStart(2, '0') + 'm' : m + ' min';
  };
  H.num = (n) => String(n).padStart(2, '0');
  H.debounce = (fn, ms) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
  H.strip = (html) => { const d = document.createElement('div'); d.innerHTML = html || ''; return (d.textContent || '').replace(/\s+\n/g, '\n').trim(); };

  // ---------- small persistent settings and lists (localStorage)
  H.ls = {
    get(k, d) { try { const v = localStorage.getItem('nox.' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } },
    set(k, v) { try { localStorage.setItem('nox.' + k, JSON.stringify(v)); } catch (e) { console.warn('save failed', k, e); } },
    del(k) { try { localStorage.removeItem('nox.' + k); } catch (e) {} },
  };

  // ---------- larger cache (IndexedDB), used for offline mode
  let dbp = null;
  function db() {
    if (dbp) return dbp;
    dbp = new Promise((res) => {
      try {
        const r = indexedDB.open('nox', 1);
        r.onupgradeneeded = () => r.result.createObjectStore('kv');
        r.onsuccess = () => res(r.result);
        r.onerror = () => res(null);
      } catch (e) { res(null); }
    });
    return dbp;
  }
  H.kv = {
    async get(k) {
      const d = await db(); if (!d) return undefined;
      return new Promise((res) => { try { const q = d.transaction('kv').objectStore('kv').get(k); q.onsuccess = () => res(q.result); q.onerror = () => res(undefined); } catch (e) { res(undefined); } });
    },
    async set(k, v) {
      const d = await db(); if (!d) return;
      return new Promise((res) => { try { const t = d.transaction('kv', 'readwrite'); t.objectStore('kv').put(v, k); t.oncomplete = res; t.onerror = res; } catch (e) { res(); } });
    },
    async del(k) {
      const d = await db(); if (!d) return;
      return new Promise((res) => { try { const t = d.transaction('kv', 'readwrite'); t.objectStore('kv').delete(k); t.oncomplete = res; t.onerror = res; } catch (e) { res(); } });
    },
    async clearPrefix(p) {
      const d = await db(); if (!d) return;
      return new Promise((res) => {
        try {
          const t = d.transaction('kv', 'readwrite'); const s = t.objectStore('kv');
          const q = s.openCursor();
          q.onsuccess = () => { const c = q.result; if (c) { if (String(c.key).startsWith(p)) c.delete(); c.continue(); } };
          t.oncomplete = res; t.onerror = res;
        } catch (e) { res(); }
      });
    },
  };
  /** Cached fetch-like helper: fresh copy when online, stored copy when not. */
  H.cached = async (key, ttlMs, fn) => {
    const hit = await H.kv.get('c:' + key);
    if (hit && (Date.now() - hit.t < ttlMs || !H.online())) return hit.v;
    try {
      const v = await fn();
      if (v !== undefined && v !== null) H.kv.set('c:' + key, { t: Date.now(), v });
      return v;
    } catch (e) {
      if (hit) return hit.v;
      throw e;
    }
  };

  // ---------- bridge to the phone
  const pending = {};
  const chunkers = {};
  H.nat = {
    res(id, status, body, err) {
      const p = pending[id]; if (!p) return;
      delete pending[id]; delete chunkers[id];
      p({ status, body, err });
    },
    chunk(id, text) { const c = chunkers[id]; if (c) c(text); },
    handlers: {},
    on(ev, data) { (H.nat.handlers[ev] || []).forEach((f) => { try { f(data); } catch (e) { console.error(e); } }); },
    listen(ev, f) { (H.nat.handlers[ev] = H.nat.handlers[ev] || []).push(f); },
  };
  H.online = () => { try { return N ? N.online() : navigator.onLine; } catch (e) { return true; } };

  /** HTTP without browser cross-site limits. Resolves {status, body}. */
  H.http = (url, opt = {}) => {
    const id = H.uid();
    const headers = JSON.stringify(opt.headers || {});
    const body = opt.body == null ? '' : typeof opt.body === 'string' ? opt.body : JSON.stringify(opt.body);
    if (!N) {
      return fetch(url, { method: opt.method || 'GET', headers: opt.headers, body: body || undefined })
        .then(async (r) => ({ status: r.status, body: await r.text() }))
        .catch((e) => { throw new Error(e.message || 'Network error'); });
    }
    return new Promise((resolve, reject) => {
      pending[id] = (r) => (r.err && !r.status ? reject(new Error(r.err)) : resolve(r));
      if (opt.signal) opt.signal.onabort = () => { N.cancel(id); delete pending[id]; reject(new Error('cancelled')); };
      N.http(id, opt.method || 'GET', url, headers, body, opt.timeout || 30000);
    });
  };
  H.json = async (url, opt) => {
    const r = await H.http(url, opt);
    if (r.status < 200 || r.status >= 300) { const e = new Error('HTTP ' + r.status); e.status = r.status; e.body = r.body; throw e; }
    try { return JSON.parse(r.body); } catch (e) { throw new Error('Not valid JSON'); }
  };
  /** Image or file bytes as a data: URL (for cropping posters). */
  H.dataUrl = (url) => {
    if (!N) return fetch(url).then((r) => r.blob()).then((b) => new Promise((res) => { const f = new FileReader(); f.onload = () => res(f.result); f.readAsDataURL(b); }));
    const id = H.uid();
    return new Promise((resolve, reject) => {
      pending[id] = (r) => (r.status >= 200 && r.status < 300 ? resolve(r.body) : reject(new Error(r.err || 'HTTP ' + r.status)));
      N.httpData(id, url, '{}');
    });
  };
  /** Server-sent events (AI streaming). onText gets raw lines. */
  H.sse = (url, headers, body, onText, signal) => {
    const id = H.uid();
    if (!N) {
      return fetch(url, { method: 'POST', headers, body: JSON.stringify(body), signal }).then(async (r) => {
        if (!r.ok) { const e = new Error('HTTP ' + r.status); e.status = r.status; e.body = await r.text(); throw e; }
        const rd = r.body.getReader(); const dec = new TextDecoder();
        for (;;) { const { done, value } = await rd.read(); if (done) break; onText(dec.decode(value, { stream: true })); }
      });
    }
    return new Promise((resolve, reject) => {
      chunkers[id] = onText;
      pending[id] = (r) => {
        if (r.err && !r.status) return reject(new Error(r.err));
        if (r.status >= 400) { const e = new Error('HTTP ' + r.status); e.status = r.status; e.body = r.body; return reject(e); }
        resolve();
      };
      if (signal) signal.addEventListener('abort', () => { N.cancel(id); delete pending[id]; delete chunkers[id]; reject(new Error('cancelled')); });
      N.stream(id, url, JSON.stringify(headers || {}), JSON.stringify(body));
    });
  };
  H.googleImages = (q) => {
    if (!N) return Promise.resolve([]);
    const id = H.uid();
    return new Promise((resolve) => {
      pending[id] = (r) => { try { resolve(JSON.parse(r.body || '[]')); } catch (e) { resolve([]); } };
      N.googleImages(id, q);
    });
  };
  H.native = N;

  // ---------- toast
  H.toast = (msg) => {
    let t = H.$('#toast');
    if (!t) { t = document.createElement('div'); t.id = 'toast'; t.setAttribute('role', 'status'); document.body.appendChild(t); }
    t.textContent = msg;
    t.classList.add('on');
    clearTimeout(t._h);
    t._h = setTimeout(() => t.classList.remove('on'), 2600);
  };

  // ---------- bottom sheet
  H.sheet = (html, opt = {}) => {
    const wrap = document.createElement('div');
    wrap.className = 'sheet-wrap';
    wrap.innerHTML = '<div class="sheet' + (opt.tall ? ' tall' : '') + '" role="dialog" aria-modal="true"><div class="grab"></div>' + html + '</div>';
    document.body.appendChild(wrap);
    requestAnimationFrame(() => wrap.classList.add('on'));
    const close = () => {
      if (!wrap.parentNode) return;
      wrap.classList.remove('on');
      setTimeout(() => wrap.remove(), 220);
      H.overlays = H.overlays.filter((o) => o !== close);
      opt.onClose && opt.onClose();
    };
    wrap.addEventListener('click', (e) => { if (e.target === wrap) close(); });
    H.overlays.push(close);
    return { el: wrap.querySelector('.sheet'), close };
  };
  H.overlays = [];

  H.confirm = (title, text, yes = 'Yes', danger) => new Promise((res) => {
    const s = H.sheet('<h3 class="sh-title">' + H.esc(title) + '</h3>' + (text ? '<p class="sh-text">' + H.esc(text) + '</p>' : '') +
      '<div class="row gap"><button class="btn ' + (danger ? 'danger' : 'primary') + '" data-y>' + H.esc(yes) + '</button><button class="btn ghost" data-n>Cancel</button></div>', { onClose: () => res(false) });
    s.el.querySelector('[data-y]').onclick = () => { res(true); s.close(); };
    s.el.querySelector('[data-n]').onclick = () => s.close();
  });
  H.prompt = (title, value = '', placeholder = '') => new Promise((res) => {
    const s = H.sheet('<h3 class="sh-title">' + H.esc(title) + '</h3><label class="vh" for="pq">' + H.esc(title) + '</label><input id="pq" class="field" value="' + H.esc(value) + '" placeholder="' + H.esc(placeholder) + '"><div class="row gap" style="margin-top:14px"><button class="btn primary" data-y>Save</button><button class="btn ghost" data-n>Cancel</button></div>', { onClose: () => res(null) });
    const i = s.el.querySelector('#pq');
    setTimeout(() => i.focus(), 250);
    s.el.querySelector('[data-y]').onclick = () => { res(i.value); s.close(); };
    s.el.querySelector('[data-n]').onclick = () => s.close();
  });

  // ---------- routing: a stack of screens with real back behaviour
  H.screens = {};
  H.stack = [];
  const root = () => H.$('#view');
  H.tabs = ['discover', 'library', 'gallery', 'addons', 'you'];

  async function render(entry, restoreScroll) {
    const el = root();
    if (H._cleanup) { try { H._cleanup(); } catch (e) {} H._cleanup = null; }
    el.innerHTML = '';
    el.className = 'view s-' + entry.name;
    el.scrollTop = 0;
    const tab = H.tabs.includes(entry.name) ? entry.name : entry.tab || H.stack.find((s) => H.tabs.includes(s.name))?.name;
    H.$$('#nav a').forEach((a) => a.classList.toggle('on', a.dataset.tab === tab));
    document.body.classList.toggle('no-nav', !!(H.screens[entry.name] && H.screens[entry.name].noNav));
    const scr = H.screens[entry.name];
    if (!scr) { el.innerHTML = '<p class="pad muted">Missing screen</p>'; return; }
    entry.token = H.uid();
    const token = entry.token;
    try {
      const c = await scr.render(el, entry.params || {}, () => entry.token === token && H.top() === entry);
      if (typeof c === 'function') H._cleanup = c;
    } catch (e) {
      console.error(e);
      el.innerHTML = '<div class="pad"><h2 class="big">SOMETHING BROKE</h2><p class="muted">' + H.esc(e.message || e) + '</p><button class="btn" onclick="H.reload()">Try again</button></div>';
    }
    if (restoreScroll && entry.scroll) requestAnimationFrame(() => { el.scrollTop = entry.scroll; });
    requestAnimationFrame(() => H.$$('.chips .chip.on', el).forEach((c) => { if (c.offsetLeft > c.parentElement.clientWidth - 60) c.parentElement.scrollLeft = c.offsetLeft - 22; }));
  }
  H.top = () => H.stack[H.stack.length - 1];
  H.go = (name, params) => {
    const cur = H.top();
    if (cur) cur.scroll = root().scrollTop;
    if (H.tabs.includes(name)) H.stack = [];
    const e = { name, params: params || {} };
    H.stack.push(e);
    render(e);
  };
  H.replace = (name, params) => { H.stack.pop(); H.go(name, params); };
  H.reload = () => { const t = H.top(); if (t) { t.scroll = root().scrollTop; render(t, true); } };
  H.back = () => {
    if (H.overlays.length) { H.overlays[H.overlays.length - 1](); return true; }
    if (H.player && H.player.open) { H.player.close(); return true; }
    if (H.stack.length > 1) { H.stack.pop(); render(H.top(), true); return true; }
    if (H.top() && H.top().name !== 'discover') { H.go('discover'); return true; }
    return false;
  };
  H.onPause = () => { if (H.player && H.player.open) H.player.saveNow(); };

  // ---------- icons (stroke, 24 box)
  const P = {
    search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/>',
    back: '<path d="M15 5l-7 7 7 7"/>',
    play: '<path d="M7 4.5l13 7.5-13 7.5z" fill="currentColor" stroke="none"/>',
    pause: '<path d="M7 5h3.5v14H7zM13.5 5H17v14h-3.5z" fill="currentColor" stroke="none"/>',
    plus: '<path d="M12 5v14M5 12h14"/>',
    check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
    down: '<path d="M12 4v11M7 10.5l5 5 5-5M5 20h14"/>',
    x: '<path d="M6 6l12 12M18 6L6 18"/>',
    chat: '<path d="M4 5h16v11H9l-5 4z"/>',
    spark: '<path d="M12 3l1.8 5.6L19.5 10l-5.7 1.6L12 17l-1.8-5.4L4.5 10l5.7-1.4z"/>',
    more: '<circle cx="5" cy="12" r="1.3"/><circle cx="12" cy="12" r="1.3"/><circle cx="19" cy="12" r="1.3"/>',
    trash: '<path d="M5 7h14M10 7V5h4v2M7 7l1 13h8l1-13"/>',
    image: '<rect x="4" y="4" width="16" height="16" rx="1"/><circle cx="9.5" cy="9.5" r="1.5"/><path d="M20 15l-5-5-11 10"/>',
    link: '<path d="M10 14a4 4 0 006 0l3-3a4 4 0 00-6-6l-1 1M14 10a4 4 0 00-6 0l-3 3a4 4 0 006 6l1-1"/>',
    sub: '<rect x="3" y="5" width="18" height="14" rx="1"/><path d="M7 14h4M13 14h4M7 10h10"/>',
    gear: '<circle cx="12" cy="12" r="3"/><path d="M12 2v3M12 19v3M4.2 4.2l2.1 2.1M17.7 17.7l2.1 2.1M2 12h3M19 12h3M4.2 19.8l2.1-2.1M17.7 6.3l2.1-2.1"/>',
    lock: '<rect x="5" y="11" width="14" height="9" rx="1"/><path d="M8 11V8a4 4 0 018 0v3"/>',
    rew: '<path d="M11 6L5 12l6 6M19 6l-6 6 6 6"/>',
    fwd: '<path d="M13 6l6 6-6 6M5 6l6 6-6 6"/>',
    speed: '<path d="M4 15a8 8 0 1116 0M12 15l4-5"/>',
    audio: '<path d="M4 10v4h4l5 4V6L8 10zM16 9a4 4 0 010 6"/>',
    fit: '<path d="M4 9V4h5M15 4h5v5M20 15v5h-5M9 20H4v-5"/>',
    next: '<path d="M6 5l10 7-10 7zM18 5v14"/>',
    globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c3 3.5 3 14.5 0 18M12 3c-3 3.5-3 14.5 0 18"/>',
    film: '<rect x="3" y="4" width="18" height="16" rx="1"/><path d="M7 4v16M17 4v16M3 9h4M3 15h4M17 9h4M17 15h4"/>',
    sort: '<path d="M7 4v16M4 7l3-3 3 3M17 20V4M14 17l3 3 3-3"/>',
    compress: '<path d="M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5"/>',
    pip: '<rect x="3" y="5" width="18" height="14" rx="1"/><rect x="12" y="11" width="7" height="6"/>',
    off: '<path d="M2 12h3M19 12h3M5 5l14 14"/><circle cx="12" cy="12" r="4"/>',
  };
  H.ic = (n, size = 20, cls = '') => '<svg class="ic ' + cls + '" width="' + size + '" height="' + size + '" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + (P[n] || '') + '</svg>';

  // ---------- generated artwork when a title has no poster
  H.artFor = (seed) => {
    let h = 0; for (const ch of String(seed)) h = (h * 31 + ch.charCodeAt(0)) >>> 0;
    const kind = h % 4, x = 20 + (h >> 3) % 50, y = 15 + (h >> 7) % 40;
    const shapes = [
      '<circle cx="' + (x + 30) + '" cy="' + y + '" r="34" fill="#FF5A1F"/><g fill="#F2F2F2" opacity=".85"><rect y="96" width="100" height="1.6"/><rect y="104" width="100" height="1.6"/><rect y="112" width="100" height="1.6"/><rect y="120" width="100" height="1.6"/><rect y="128" width="100" height="1.6"/></g>',
      '<circle cx="50" cy="' + (y + 30) + '" r="26" fill="none" stroke="#FF5A1F" stroke-width="10"/><g stroke="#222"><path d="M10 0v150M30 0v150M50 0v150M70 0v150M90 0v150"/></g>',
      '<rect x="' + (x - 10) + '" y="40" width="44" height="64" fill="#FF5A1F"/><rect x="12" y="' + (y + 50) + '" width="40" height="40" fill="none" stroke="#F2F2F2" stroke-width="2"/>',
      '<circle cx="' + x + '" cy="' + (y + 40) + '" r="40" fill="#FF5A1F"/><circle cx="' + (x + 12) + '" cy="' + (y + 36) + '" r="36" fill="#0A0A0A"/>',
    ];
    return 'data:image/svg+xml;utf8,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 150" preserveAspectRatio="xMidYMid slice"><rect width="100" height="150" fill="#0E0E0E"/>' + shapes[kind] + '</svg>');
  };
})();
