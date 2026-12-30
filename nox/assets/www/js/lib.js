/* Library, progress, watch history, downloads and custom posters. All kept on the phone. */
(function () {
  const H = window.H;
  const L = (H.lib = {});
  const ORIGIN = location.origin;

  // ---------- posters (custom first, then the add-on's, then generated art)
  L.posters = () => H.ls.get('posters', {});
  L.posterKey = (metaId, season) => metaId + (season != null ? ':s' + season : '');
  L.poster = (m, season) => {
    if (!m) return H.artFor('x');
    const p = L.posters();
    const k = season != null ? p[L.posterKey(m.id, season)] : null;
    const own = k || p[m.id];
    if (own) return ORIGIN + '/poster/' + encodeURIComponent(own);
    return m.poster || H.artFor(m.id || m.name);
  };
  L.setPoster = (key, dataUrl) => {
    const name = H.native ? H.native.savePoster(key, dataUrl) : '';
    const p = L.posters();
    if (p[key] && H.native) H.native.deletePoster(p[key]);
    if (name) p[key] = name; else return false;
    H.ls.set('posters', p);
    return true;
  };
  L.resetPoster = (key) => {
    const p = L.posters();
    if (p[key] && H.native) H.native.deletePoster(p[key]);
    delete p[key];
    H.ls.set('posters', p);
  };

  // ---------- saved titles
  const snap = (m) => ({ id: m.id, type: m.type, name: m.name, poster: m.poster || '', releaseInfo: m.releaseInfo || m.year || '', genres: (m.genres || []).slice(0, 5), imdbRating: m.imdbRating || '', country: m.country || '' });
  L.saved = () => H.ls.get('lib', {});
  L.isSaved = (id) => !!L.saved()[id];
  L.save = (m) => { const l = L.saved(); l[m.id] = Object.assign(snap(m), { added: Date.now(), watched: l[m.id] ? l[m.id].watched : false }); H.ls.set('lib', l); };
  L.unsave = (id) => { const l = L.saved(); delete l[id]; H.ls.set('lib', l); };
  L.toggleSave = (m) => { if (L.isSaved(m.id)) { L.unsave(m.id); return false; } L.save(m); return true; };
  L.setWatched = (m, on) => {
    const l = L.saved();
    if (!l[m.id]) l[m.id] = Object.assign(snap(m), { added: Date.now() });
    l[m.id].watched = on; l[m.id].watchedAt = on ? Date.now() : 0;
    H.ls.set('lib', l);
  };

  // ---------- playback progress (continue watching)
  L.progress = () => H.ls.get('progress', {});
  L.getProgress = (videoId) => L.progress()[videoId];
  L.setProgress = (videoId, info) => {
    const p = L.progress();
    if (info.d > 0 && info.t / info.d > 0.93) {
      delete p[videoId];
      if (info.meta && info.meta.type === 'movie') L.setWatched(info.meta, true);
      const w = H.ls.get('watchedEps', {}); w[videoId] = Date.now(); H.ls.set('watchedEps', w);
    } else if (info.t > 20) {
      p[videoId] = { metaId: info.meta.id, type: info.meta.type, name: info.meta.name, poster: info.meta.poster || '', ep: info.ep || null, t: info.t, d: info.d, at: Date.now(), local: info.local || '' };
    }
    const keys = Object.keys(p).sort((a, b) => p[b].at - p[a].at);
    keys.slice(60).forEach((k) => delete p[k]);
    H.ls.set('progress', p);
  };
  L.dropProgress = (videoId) => { const p = L.progress(); delete p[videoId]; H.ls.set('progress', p); };
  L.continueList = () => {
    const p = L.progress();
    const seen = {};
    return Object.entries(p).sort((a, b) => b[1].at - a[1].at).filter(([, v]) => (seen[v.metaId] ? false : (seen[v.metaId] = true))).map(([vid, v]) => Object.assign({ videoId: vid }, v));
  };
  L.epWatched = (videoId) => !!H.ls.get('watchedEps', {})[videoId];
  /** How far into a title the viewer is, for spoiler-safe chat. */
  L.watchedUpTo = (meta) => {
    if (meta.type === 'movie') {
      const s = L.saved()[meta.id];
      if (s && s.watched) return { done: true };
      const pr = L.getProgress(meta.id);
      return pr ? { frac: pr.t / pr.d, t: pr.t } : { frac: 0 };
    }
    const w = H.ls.get('watchedEps', {});
    const p = L.progress();
    let best = null;
    (meta.videos || []).forEach((v) => {
      if (w[v.id] || p[v.id]) { if (!best || v.season > best.season || (v.season === best.season && v.episode > best.episode)) best = { season: v.season, episode: v.episode, partial: !w[v.id] }; }
    });
    return best ? { ep: best } : { frac: 0 };
  };

  // ---------- watch history, for stats and taste picks
  L.history = () => H.ls.get('history', []);
  L.logWatch = (meta, seconds, extra) => {
    if (!(seconds > 5)) return;
    const h = L.history();
    const day = new Date(); const dk = day.getFullYear() + '-' + (day.getMonth() + 1) + '-' + day.getDate();
    const last = h[h.length - 1];
    if (last && last.id === meta.id && last.day === dk) last.sec += seconds;
    else h.push({ id: meta.id, type: meta.type, name: meta.name, poster: meta.poster || '', genres: (meta.genres || []).slice(0, 4), cast: (meta.cast || []).slice(0, 4), director: (meta.director || []).slice(0, 2), year: meta.releaseInfo || '', day: dk, at: Date.now(), sec: seconds, hour: day.getHours() });
    while (h.length > 4000) h.shift();
    H.ls.set('history', h);
  };
  L.stats = () => {
    const h = L.history();
    const sec = h.reduce((a, x) => a + x.sec, 0);
    const count = (f) => { const m = {}; h.forEach((x) => (f(x) || []).forEach((k) => { if (k) m[k] = (m[k] || 0) + x.sec; })); return Object.entries(m).sort((a, b) => b[1] - a[1]); };
    const titles = new Set(h.map((x) => x.id));
    const days = new Set(h.map((x) => x.day));
    let streak = 0;
    for (let i = 0; i < 400; i++) { const d = new Date(Date.now() - i * 864e5); const k = d.getFullYear() + '-' + (d.getMonth() + 1) + '-' + d.getDate(); if (days.has(k)) streak++; else if (i > 0) break; }
    const hours = new Array(24).fill(0); h.forEach((x) => (hours[x.hour || 0] += x.sec));
    const week = new Array(7).fill(0); h.forEach((x) => { const d = new Date(x.at); const age = Math.floor((Date.now() - x.at) / 864e5); if (age < 7) week[6 - age] += x.sec; });
    const movies = new Set(h.filter((x) => x.type === 'movie').map((x) => x.id)).size;
    const series = new Set(h.filter((x) => x.type === 'series').map((x) => x.id)).size;
    return { sec, titles: titles.size, movies, series, days: days.size, streak, genres: count((x) => x.genres), cast: count((x) => x.cast), directors: count((x) => x.director), hours, week, top: count((x) => [x.name]).slice(0, 5) };
  };

  // ---------- downloads (files live in the app's private folder, never in the gallery)
  L.downloads = () => H.ls.get('downloads', {});
  L.saveDownloads = (d) => H.ls.set('downloads', d);
  L.localUrl = (file) => ORIGIN + '/local/' + encodeURIComponent(file);
  L.download = (meta, stream, ep) => {
    if (!H.native) { H.toast('Downloads work in the Nox app'); return; }
    const d = L.downloads();
    const vid = ep ? ep.id : meta.id;
    const exist = Object.values(d).find((x) => x.videoId === vid && x.url === stream.url);
    if (exist && exist.state === 'done') { H.toast('Already in your Gallery'); return; }
    const id = exist ? exist.id : 'dl' + H.uid();
    const ext = ((stream.behaviorHints && stream.behaviorHints.filename) || stream.url.split('?')[0]).split('.').pop().toLowerCase();
    d[id] = Object.assign(exist || {}, {
      id, videoId: vid, metaId: meta.id, type: meta.type, name: meta.name, poster: meta.poster || '', background: meta.background || '',
      ep: ep ? { id: ep.id, s: ep.season, e: ep.episode, title: ep.name || ep.title || '' } : null,
      quality: H.addons.quality(stream), source: stream.addonName || '', url: stream.url,
      headers: (stream.behaviorHints && stream.behaviorHints.proxyHeaders && stream.behaviorHints.proxyHeaders.request) || {},
      ext: /^(mp4|mkv|webm|m4v|mov|avi|ts)$/.test(ext) ? ext : 'mp4', state: 'queued', got: 0, total: 0, added: Date.now(),
      genres: (meta.genres || []).slice(0, 4), year: meta.releaseInfo || '',
    });
    L.saveDownloads(d);
    H.native.download(id, stream.url, JSON.stringify(d[id].headers), d[id].ext);
    H.toast('Downloading to your Gallery');
  };
  L.resume = (id) => { const x = L.downloads()[id]; if (x && H.native) { H.native.download(id, x.url, JSON.stringify(x.headers || {}), x.ext); x.state = 'queued'; const d = L.downloads(); d[id] = x; L.saveDownloads(d); } };
  L.pause = (id) => H.native && H.native.pauseDownload(id);
  L.removeDownload = (id) => {
    const d = L.downloads(); const x = d[id];
    if (!x) return;
    if (H.native) { H.native.pauseDownload(id); if (x.file) H.native.deleteFile(x.file); else H.native.deleteFile(id + '.' + x.ext); }
    delete d[id]; L.saveDownloads(d);
  };
  L.downloadFor = (videoId) => Object.values(L.downloads()).find((x) => x.videoId === videoId && x.state === 'done');

  // live updates from the phone
  H.nat.listen('dl', (e) => {
    const d = L.downloads(); const x = d[e.id];
    if (!x) return;
    x.state = e.state; x.got = e.got; if (e.total > 0) x.total = e.total; x.speed = e.speed || 0;
    if (e.file) { x.file = e.file; x.size = e.got; x.doneAt = Date.now(); }
    if (e.error) x.error = e.error;
    L.saveDownloads(d);
    if (e.state === 'done') H.toast(x.name + ' is in your Gallery');
    if (e.state === 'failed') H.toast('Download stopped: ' + (e.error || 'unknown error'));
    document.dispatchEvent(new CustomEvent('nox-dl', { detail: x }));
  });
  H.nat.listen('compress', (e) => {
    const d = L.downloads(); const x = d[e.id];
    if (!x) return;
    if (e.state === 'running') x.compress = { progress: e.progress };
    else if (e.state === 'done') { x.file = e.file; x.size = e.after; x.codec = e.codec; x.saved = (x.saved || 0) + (e.before - e.after); x.compress = null; H.toast('Saved ' + H.bytes(e.before - e.after) + ' on ' + x.name); }
    else { x.compress = null; if (e.state === 'failed') H.toast(e.error || 'Compression failed, your original is kept'); }
    L.saveDownloads(d);
    document.dispatchEvent(new CustomEvent('nox-dl', { detail: x }));
  });
  /** On start, mark downloads whose files were removed, and restart unfinished ones. */
  L.syncFiles = () => {
    if (!H.native) return;
    let files = [];
    try { files = JSON.parse(H.native.listFiles()); } catch (e) {}
    const names = new Set(files.map((f) => f.name));
    const d = L.downloads();
    Object.values(d).forEach((x) => {
      if (x.state === 'done' && x.file && !names.has(x.file)) x.state = 'missing';
      if (x.state === 'running' || x.state === 'queued') x.state = 'paused';
      x.compress = null;
    });
    L.saveDownloads(d);
  };
})();
