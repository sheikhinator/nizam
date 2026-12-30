/* Add-ons: speaks the open Stremio add-on protocol (manifest, catalog, meta, stream, subtitles). */
(function () {
  const H = window.H;
  const CINEMETA = 'https://v3-cinemeta.strem.io/manifest.json';
  const OPENSUBS = 'https://opensubtitles-v3.strem.io/manifest.json';
  const GENRES = ['Action', 'Adventure', 'Animation', 'Biography', 'Comedy', 'Crime', 'Documentary', 'Drama', 'Family', 'Fantasy', 'History', 'Horror', 'Mystery', 'Romance', 'Sci-Fi', 'Sport', 'Thriller', 'War', 'Western'];

  // Used until the real manifests load, so a first run without internet still knows what they do.
  const FALLBACK = {
    [CINEMETA]: {
      id: 'com.linvo.cinemeta', name: 'Cinemeta', version: '3.0.0', description: 'Film and series details, top lists and search.',
      resources: ['catalog', 'meta', 'addon_catalog'], types: ['movie', 'series'], idPrefixes: ['tt'],
      catalogs: [
        { type: 'movie', id: 'top', name: 'Popular', extra: [{ name: 'genre', options: GENRES }, { name: 'search' }, { name: 'skip' }] },
        { type: 'series', id: 'top', name: 'Popular', extra: [{ name: 'genre', options: GENRES }, { name: 'search' }, { name: 'skip' }] },
        { type: 'movie', id: 'imdbRating', name: 'Featured', extra: [{ name: 'genre', options: GENRES }, { name: 'skip' }] },
        { type: 'series', id: 'imdbRating', name: 'Featured', extra: [{ name: 'genre', options: GENRES }, { name: 'skip' }] },
      ],
    },
    [OPENSUBS]: { id: 'org.stremio.opensubtitlesv3', name: 'OpenSubtitles v3', version: '1.0.0', description: 'Subtitles in many languages.', resources: ['subtitles'], types: ['movie', 'series'], idPrefixes: ['tt'], catalogs: [] },
  };

  const ARCHIVE = {
    id: 'nox.archive', name: 'Archive Films', version: '1.0.0',
    description: 'Free public-domain feature films from the Internet Archive. Plays and downloads.',
    resources: ['catalog', { name: 'meta', types: ['movie'], idPrefixes: ['ia:'] }, { name: 'stream', types: ['movie'], idPrefixes: ['ia:', 'tt'] }],
    types: ['movie'], idPrefixes: ['ia:', 'tt'],
    catalogs: [{ type: 'movie', id: 'ia-classics', name: 'Public domain classics', extra: [{ name: 'search' }, { name: 'genre', options: ['Comedy', 'Drama', 'Horror', 'Sci-Fi', 'Film Noir', 'Western', 'Silent', 'Animation', 'Mystery', 'Romance'] }, { name: 'skip' }] }],
  };

  const A = (H.addons = {});
  const KEY = 'addons';

  function defaults() {
    return [
      { transportUrl: CINEMETA, manifest: FALLBACK[CINEMETA], enabled: true, stub: true },
      { transportUrl: 'builtin:archive', manifest: ARCHIVE, enabled: true, builtin: true },
      { transportUrl: OPENSUBS, manifest: FALLBACK[OPENSUBS], enabled: true, stub: true },
    ];
  }
  A.list = () => {
    let l = H.ls.get(KEY, null);
    if (!l) { l = defaults(); H.ls.set(KEY, l); }
    return l;
  };
  A.enabled = () => A.list().filter((a) => a.enabled);
  A.save = (l) => H.ls.set(KEY, l);

  /** Refreshes manifests of installed add-ons (quietly) so their catalogs stay current. */
  A.refresh = async () => {
    const l = A.list();
    let changed = false;
    await Promise.all(l.map(async (a) => {
      if (a.builtin) { a.manifest = ARCHIVE; return; }
      try { const m = await fetchManifest(a.transportUrl); a.manifest = m; a.stub = false; changed = true; } catch (e) {}
    }));
    if (changed) A.save(l);
  };

  /** Accepts https://…/manifest.json, stremio://…, a /configure page, or a bare add-on address. */
  A.normalize = (input) => {
    let u = String(input || '').trim();
    if (!u) throw new Error('Paste an add-on link first');
    u = u.replace(/^stremio:\/\//i, 'https://');
    if (!/^https?:\/\//i.test(u)) u = 'https://' + u;
    let url;
    try { url = new URL(u); } catch (e) { throw new Error("That doesn't look like a link"); }
    url.hash = '';
    let p = url.pathname.replace(/\/+$/, '');
    if (/\/configure$/i.test(p)) p = p.replace(/\/configure$/i, '');
    if (!/manifest\.json$/i.test(p)) p = p + '/manifest.json';
    url.pathname = p;
    return url.toString();
  };

  async function fetchManifest(url) {
    let r;
    try { r = await H.http(url, { timeout: 20000, headers: { Accept: 'application/json' } }); }
    catch (e) { throw new Error("That link didn't answer. Check you're online and the link is right."); }
    if (r.status === 404) throw new Error('Nothing at that link (404). Check the address.');
    if (r.status >= 400) throw new Error('The add-on server answered ' + r.status + '. Try again later.');
    let m;
    try { m = JSON.parse(r.body); } catch (e) { throw new Error("That page isn't an add-on manifest (it isn't JSON)."); }
    if (!m || typeof m !== 'object' || !m.id || !m.name) throw new Error('That file is missing an add-on id or name.');
    if (!Array.isArray(m.resources) || !m.resources.length) throw new Error("That add-on doesn't list what it provides.");
    if (!Array.isArray(m.types)) m.types = [];
    if (!Array.isArray(m.catalogs)) m.catalogs = [];
    return m;
  }

  A.install = async (input) => {
    const url = A.normalize(input);
    const m = await fetchManifest(url);
    const l = A.list();
    const i = l.findIndex((a) => a.transportUrl === url || (a.manifest && a.manifest.id === m.id && !a.builtin));
    const entry = { transportUrl: url, manifest: m, enabled: true };
    if (i >= 0) l[i] = entry; else l.push(entry);
    A.save(l);
    return entry;
  };
  A.remove = (url) => A.save(A.list().filter((a) => a.transportUrl !== url));
  A.toggle = (url, on) => { const l = A.list(); const a = l.find((x) => x.transportUrl === url); if (a) a.enabled = on; A.save(l); };
  A.move = (url, dir) => {
    const l = A.list(); const i = l.findIndex((x) => x.transportUrl === url); const j = i + dir;
    if (i < 0 || j < 0 || j >= l.length) return; [l[i], l[j]] = [l[j], l[i]]; A.save(l);
  };

  A.provides = (m) => {
    const names = (m.resources || []).map((r) => (typeof r === 'string' ? r : r.name));
    const out = [];
    if (names.includes('catalog') && (m.catalogs || []).length) out.push('Catalogs');
    if (names.includes('meta')) out.push('Details');
    if (names.includes('stream')) out.push('Streams');
    if (names.includes('subtitles')) out.push('Subtitles');
    return out;
  };

  function supports(m, resource, type, id) {
    const res = (m.resources || []).map((r) => (typeof r === 'string' ? { name: r } : r));
    const r = res.find((x) => x.name === resource);
    if (!r) return false;
    const types = r.types || m.types;
    if (type && types && types.length && !types.includes(type)) return false;
    const pre = r.idPrefixes || m.idPrefixes;
    if (id && pre && pre.length && !pre.some((p) => String(id).startsWith(p))) return false;
    return true;
  }
  A.supports = supports;

  function extraStr(extra) {
    return Object.entries(extra || {}).filter(([, v]) => v !== undefined && v !== null && v !== '').map(([k, v]) => k + '=' + encodeURIComponent(v)).join('&');
  }

  async function call(addon, resource, type, id, extra) {
    if (addon.builtin) return H.archive.handle(resource, type, id, extra);
    const base = addon.transportUrl.replace(/\/manifest\.json$/i, '');
    const ex = extraStr(extra);
    const url = base + '/' + resource + '/' + encodeURIComponent(type) + '/' + encodeURIComponent(id) + (ex ? '/' + ex : '') + '.json';
    return H.json(url, { timeout: resource === 'stream' ? 25000 : 18000 });
  }
  A.call = call;

  const TTL = { catalog: 6 * 3600e3, meta: 24 * 3600e3, stream: 20 * 60e3, subtitles: 6 * 3600e3 };
  function cachedCall(addon, resource, type, id, extra) {
    const key = [addon.transportUrl, resource, type, id, extraStr(extra)].join('|');
    return H.cached(key, TTL[resource] || 3600e3, () => call(addon, resource, type, id, extra));
  }

  /** Home rows: every catalog that needs no extra input. */
  A.homeCatalogs = () => {
    const out = [];
    A.enabled().forEach((a) => {
      (a.manifest.catalogs || []).forEach((c) => {
        const req = (c.extra || []).some((e) => e.isRequired) || (c.extraRequired || []).length;
        if (!req) out.push({ addon: a, cat: c });
      });
    });
    return out;
  };
  A.catalog = async (addon, cat, extra) => {
    const r = await cachedCall(addon, 'catalog', cat.type, cat.id, extra);
    return (r && r.metas) || [];
  };
  A.searchable = () => {
    const out = [];
    A.enabled().forEach((a) => (a.manifest.catalogs || []).forEach((c) => {
      const ex = (c.extra || []).map((e) => e.name).concat(c.extraSupported || []);
      if (ex.includes('search')) out.push({ addon: a, cat: c });
    }));
    return out;
  };
  A.search = async (q) => {
    const cats = A.searchable();
    const res = await Promise.all(cats.map(async ({ addon, cat }) => {
      try { return { addon, cat, metas: (await A.catalog(addon, cat, { search: q })).slice(0, 30) }; } catch (e) { return { addon, cat, metas: [] }; }
    }));
    return res.filter((r) => r.metas.length);
  };
  A.genreCatalog = (type) => {
    for (const a of A.enabled()) for (const c of a.manifest.catalogs || []) {
      if (c.type === type && (c.extra || []).some((e) => e.name === 'genre')) return { addon: a, cat: c };
    }
    return null;
  };

  /** Full details for a title, from the first add-on that can give them. */
  A.meta = async (type, id) => {
    let err;
    for (const a of A.enabled()) {
      if (!supports(a.manifest, 'meta', type, id)) continue;
      try { const r = await cachedCall(a, 'meta', type, id); if (r && r.meta) return r.meta; } catch (e) { err = e; }
    }
    if (err) throw err;
    return null;
  };

  /** Streams from every add-on that has some, grouped by add-on. */
  A.streams = async (type, id, onGroup) => {
    const jobs = A.enabled().filter((a) => supports(a.manifest, 'stream', type, id)).map(async (a) => {
      try {
        const r = await cachedCall(a, 'stream', type, id);
        const list = ((r && r.streams) || []).map((s) => Object.assign({ addonName: a.manifest.name }, s));
        const g = { addon: a, streams: list };
        onGroup && onGroup(g);
        return g;
      } catch (e) { const g = { addon: a, streams: [], error: e.message }; onGroup && onGroup(g); return g; }
    });
    return Promise.all(jobs);
  };

  A.subtitles = async (type, id) => {
    const out = [];
    await Promise.all(A.enabled().filter((a) => supports(a.manifest, 'subtitles', type, id)).map(async (a) => {
      try {
        const r = await cachedCall(a, 'subtitles', type, id);
        ((r && r.subtitles) || []).forEach((s) => out.push(Object.assign({ source: a.manifest.name }, s)));
      } catch (e) {}
    }));
    return out;
  };

  /** What a stream can do in this app. */
  A.kind = (s) => {
    if (s.url) {
      const u = s.url.split('?')[0].toLowerCase();
      if (u.endsWith('.m3u8')) return 'hls';
      return 'direct';
    }
    if (s.ytId) return 'youtube';
    if (s.externalUrl) return 'external';
    if (s.infoHash) return 'torrent';
    return 'unknown';
  };
  A.quality = (s) => {
    const t = ((s.name || '') + ' ' + (s.title || '') + ' ' + (s.description || '')).toUpperCase();
    if (/2160|4K|UHD/.test(t)) return '4K';
    if (/1080/.test(t)) return '1080';
    if (/720/.test(t)) return '720';
    if (/480|SD/.test(t)) return '480';
    if (s.ytId) return 'TRL';
    return 'SRC';
  };
  A.sizeOf = (s) => {
    if (s.behaviorHints && s.behaviorHints.videoSize) return H.bytes(s.behaviorHints.videoSize);
    const m = ((s.title || '') + ' ' + (s.description || '')).match(/(\d+(?:\.\d+)?)\s?(GB|MB)/i);
    return m ? m[1] + ' ' + m[2].toUpperCase() : '';
  };
  A.CINEMETA = CINEMETA;
  A.GENRES = GENRES;
})();
