/* Discover, search, title details and people. */
(function () {
  const H = window.H, U = H.ui, A = H.addons, L = H.lib, e = H.esc;
  const metahub = (tt) => 'https://images.metahub.space/poster/medium/' + tt + '/img';

  // =====================================================================  DISCOVER
  H.screens.discover = {
    async render(el, p, alive) {
      const online = H.online();
      el.innerHTML = '<div class="pad top">' +
        '<div class="bar"><div class="wordmark">NOX</div><button class="icbtn line" data-go="search" aria-label="Search">' + H.ic('search', 18) + '</button></div>' +
        (online ? '' : '<div class="banner">You\'re offline. Your Gallery and saved details still work.</div>') +
        '<div id="hero">' + U.spinner('Loading tonight') + '</div></div><div id="cont"></div><div id="taste"></div><div id="rows"></div>';
      // continue watching
      const cw = L.continueList().slice(0, 12);
      if (cw.length) el.querySelector('#cont').innerHTML = '<section class="sec"><div class="sec-h"><h2 class="lbl">CONTINUE</h2></div><div class="strip wide">' + cw.map((c) =>
        '<button class="cw" data-resume="' + e(c.videoId) + '"><span class="cw-img"><img loading="lazy" src="' + e(L.poster({ id: c.metaId, poster: c.poster, name: c.name })) + '" alt=""><i style="width:' + Math.round((c.t / c.d) * 100) + '%"></i></span><b>' + e(c.name) + '</b><small>' + (c.ep ? 'S' + c.ep.s + ' E' + c.ep.e + ' · ' : '') + H.mins(c.d - c.t) + ' left</small></button>').join('') + '</div></section>';

      if (!online) {
        const dl = Object.values(L.downloads()).filter((x) => x.state === 'done');
        el.querySelector('#hero').innerHTML = dl.length ? '<div class="lbl acc">IN YOUR GALLERY</div>' + U.indexRows(dl.map((x) => ({ id: x.metaId, type: x.type, name: x.name, genres: x.genres }))) : U.empty('NO SIGNAL', 'Download films while online to watch them here offline.');
        return;
      }
      const cats = A.homeCatalogs();
      if (!cats.length) { el.querySelector('#hero').innerHTML = U.empty('NO CATALOGS', 'Install an add-on with catalogs to fill this screen.', '<button class="btn primary" data-go="addons">Add-ons</button>'); return; }
      // hero from the first catalog
      const first = cats[0];
      A.catalog(first.addon, first.cat).then((metas) => {
        if (!alive()) return;
        metas = metas.filter((m) => m && m.id && m.name);
        if (!metas.length) { el.querySelector('#hero').innerHTML = ''; return; }
        const day = Math.floor(Date.now() / 864e5);
        const pick = metas[day % Math.min(10, metas.length)];
        const rest = metas.filter((m) => m !== pick).slice(0, 4);
        el.querySelector('#hero').innerHTML =
          '<div class="lbl acc">TONIGHT · 01 / ' + H.num(Math.min(metas.length, 99)) + '</div>' +
          '<button class="hero-art" ' + U.open(pick) + ' aria-label="' + e(pick.name) + '"><img src="' + e(pick.background || L.poster(pick)) + '" alt=""><span class="hero-dot"></span><span class="hero-lines"></span></button>' +
          '<h2 class="display">' + e(pick.name) + '</h2><div class="meta">' + U.metaLine(pick) + '</div>' +
          '<div class="row gap"><button class="btn primary" data-play="' + e(pick.type + '|' + pick.id) + '">' + H.ic('play', 14) + 'Play</button><button class="btn line" ' + U.open(pick) + '>Details</button></div>' +
          '<div class="idx-list">' + U.indexRows(rest, 2) + '</div>';
      }).catch((err) => { if (alive()) el.querySelector('#hero').innerHTML = '<div class="banner">Couldn\'t reach ' + e(first.addon.manifest.name) + ': ' + e(err.message) + '</div>'; });

      // taste picks
      tastePicks(el.querySelector('#taste'), alive);

      // the other catalogs as poster rows
      const rows = el.querySelector('#rows');
      cats.forEach(({ addon, cat }, i) => {
        const box = document.createElement('div');
        box.innerHTML = '<section class="sec"><div class="sec-h"><h2 class="lbl">' + e((cat.name || cat.id) + ' · ' + (cat.type === 'series' ? 'SERIES' : cat.type === 'movie' ? 'FILMS' : cat.type).toUpperCase()) + '</h2></div>' + U.skel() + '</section>';
        rows.appendChild(box);
        A.catalog(addon, cat).then((metas) => {
          if (!alive()) return;
          metas = metas.filter((m) => m && m.id && m.name).slice(0, 24);
          box.innerHTML = metas.length ? U.strip((cat.name || cat.id) + ' · ' + (cat.type === 'series' ? 'Series' : cat.type === 'movie' ? 'Films' : cat.type), metas, { more: i }) : '';
        }).catch(() => { if (alive()) box.innerHTML = ''; });
      });
      el.onclick = (ev) => {
        const m = ev.target.closest('[data-more]');
        if (m) { const c = cats[+m.dataset.more]; H.go('catalog', { url: c.addon.transportUrl, type: c.cat.type, id: c.cat.id }); }
      };
    },
  };

  async function tastePicks(box, alive) {
    const s = L.stats();
    if (!s.genres.length) return;
    const genre = s.genres[0][0];
    const type = s.series > s.movies ? 'series' : 'movie';
    const gc = A.genreCatalog(type);
    if (!gc) return;
    const valid = ((gc.cat.extra || []).find((x) => x.name === 'genre') || {}).options || [];
    const g = valid.find((x) => x.toLowerCase() === String(genre).toLowerCase());
    if (!g) return;
    try {
      const seen = new Set(L.history().map((x) => x.id));
      const metas = (await A.catalog(gc.addon, gc.cat, { genre: g })).filter((m) => !seen.has(m.id)).slice(0, 16);
      if (!alive() || !metas.length) return;
      const second = s.genres[1] ? ' and ' + s.genres[1][0] : '';
      box.innerHTML = '<section class="sec"><div class="sec-h"><h2 class="lbl acc">PICKED FOR YOU</h2></div><p class="why">Because you mostly watch ' + e(genre + second) + '.</p><div class="strip">' + metas.map((m) => U.poster(m)).join('') + '</div></section>';
    } catch (err) {}
  }

  // =====================================================================  CATALOG (see all)
  H.screens.catalog = {
    async render(el, p, alive) {
      const addon = A.list().find((a) => a.transportUrl === p.url);
      const cat = addon && (addon.manifest.catalogs || []).find((c) => c.type === p.type && c.id === p.id);
      if (!cat) { el.innerHTML = U.head('GONE', { back: true }); return; }
      const gEx = (cat.extra || []).find((x) => x.name === 'genre');
      const genre = p.genre || '';
      el.innerHTML = U.head(cat.name || cat.id, { back: true }) + '<div class="pad">' + (gEx && gEx.options ? U.chips([['', 'All']].concat(gEx.options.map((g) => [g, g])), genre, 'genre') : '') + '</div><div class="pad" id="g">' + U.spinner() + '</div><div class="pad"><button class="btn line wide" id="moreb" hidden>Load more</button></div>';
      let skip = 0, all = [];
      const load = async () => {
        const metas = await A.catalog(addon, cat, Object.assign(genre ? { genre } : {}, skip ? { skip } : {}));
        if (!alive()) return;
        all = all.concat(metas.filter((m) => m && m.id));
        el.querySelector('#g').innerHTML = all.length ? U.grid(all) : U.empty('NOTHING HERE', 'This list is empty right now.');
        skip += metas.length;
        el.querySelector('#moreb').hidden = metas.length < 20;
      };
      el.querySelector('#moreb').onclick = load;
      el.onclick = (ev) => { const c = ev.target.closest('[data-genre]'); if (c) H.replace('catalog', Object.assign({}, p, { genre: c.dataset.genre })); };
      load().catch((err) => { el.querySelector('#g').innerHTML = '<div class="banner">' + e(err.message) + '</div>'; });
    },
  };

  // =====================================================================  SEARCH with filters and AI
  const DECADES = [['', 'Any year'], ['2020', '2020s'], ['2010', '2010s'], ['2000', '2000s'], ['1990', '1990s'], ['1980', '1980s'], ['1970', '1970s'], ['1960', '1960s'], ['1950', '1950s'], ['1900', 'Before 1950']];
  const COUNTRIES = [['', 'Anywhere'], ['Q30', 'USA'], ['Q145', 'UK'], ['Q668', 'India'], ['Q843', 'Pakistan'], ['Q17', 'Japan'], ['Q884', 'South Korea'], ['Q142', 'France'], ['Q183', 'Germany'], ['Q38', 'Italy'], ['Q29', 'Spain'], ['Q43', 'Turkey'], ['Q794', 'Iran'], ['Q148', 'China'], ['Q8646', 'Hong Kong'], ['Q96', 'Mexico'], ['Q155', 'Brazil'], ['Q414', 'Argentina'], ['Q408', 'Australia'], ['Q16', 'Canada'], ['Q34', 'Sweden'], ['Q35', 'Denmark'], ['Q20', 'Norway'], ['Q33', 'Finland'], ['Q159', 'Russia'], ['Q79', 'Egypt'], ['Q1033', 'Nigeria'], ['Q869', 'Thailand'], ['Q928', 'Philippines'], ['Q252', 'Indonesia']];
  const LANGS = [['', 'Any language'], ['Q1860', 'English'], ['Q1617', 'Urdu'], ['Q1568', 'Hindi'], ['Q58635', 'Punjabi'], ['Q5287', 'Japanese'], ['Q9176', 'Korean'], ['Q150', 'French'], ['Q1321', 'Spanish'], ['Q188', 'German'], ['Q652', 'Italian'], ['Q256', 'Turkish'], ['Q9168', 'Persian'], ['Q13955', 'Arabic'], ['Q7850', 'Chinese'], ['Q5146', 'Portuguese'], ['Q7411', 'Russian'], ['Q9217', 'Tamil'], ['Q8097', 'Telugu']];
  const RATINGS = [['', 'Any rating'], ['6', '6+'], ['7', '7+'], ['8', '8+']];

  async function wikidataBrowse(f) {
    const cls = f.type === 'series' ? 'wd:Q5398426' : 'wd:Q11424';
    const y0 = f.decade ? +f.decade : 1900, y1 = f.decade ? (f.decade === '1900' ? 1949 : +f.decade + 9) : 2030;
    const lines = ['?f wdt:P31 ' + cls + ' .', '?f wdt:P345 ?imdb .', '?f wdt:P577 ?d . FILTER(YEAR(?d) >= ' + y0 + ' && YEAR(?d) <= ' + y1 + ')'];
    if (f.country) lines.push('?f wdt:P495 wd:' + f.country + ' .');
    if (f.lang) lines.push('?f wdt:P364 wd:' + f.lang + ' .');
    if (f.genre) lines.push('?f wdt:P136 ?g . ?g rdfs:label ?gl . FILTER(LANG(?gl)="en" && CONTAINS(LCASE(?gl), "' + f.genre.toLowerCase().replace(/[^a-z -]/g, '') + '"))');
    const q = 'SELECT ?f ?fLabel ?imdb (MIN(YEAR(?d)) AS ?y) (MAX(?sl) AS ?pop) WHERE { ' + lines.join(' ') + ' ?f wikibase:sitelinks ?sl . SERVICE wikibase:label { bd:serviceParam wikibase:language "en". } } GROUP BY ?f ?fLabel ?imdb ORDER BY DESC(?pop) LIMIT 90';
    const r = await H.json('https://query.wikidata.org/sparql?format=json&query=' + encodeURIComponent(q), { headers: { 'Api-User-Agent': 'Nox/1.0' }, timeout: 40000 });
    return (r.results.bindings || []).filter((b) => /^tt\d+$/.test(b.imdb.value)).map((b) => ({ id: b.imdb.value, type: f.type === 'series' ? 'series' : 'movie', name: b.fLabel.value, releaseInfo: b.y ? b.y.value : '', poster: metahub(b.imdb.value) }));
  }
  function applyFilters(metas, f) {
    return metas.filter((m) => {
      if (f.type && m.type !== f.type) return false;
      const y = parseInt(U.year(m), 10);
      if (f.decade) { const lo = +f.decade, hi = f.decade === '1900' ? 1949 : lo + 9; if (!y || y < lo || y > hi) return false; }
      if (f.genre && m.genres && m.genres.length && !m.genres.some((g) => g.toLowerCase() === f.genre.toLowerCase())) return false;
      if (f.rating && m.imdbRating && +m.imdbRating < +f.rating) return false;
      return true;
    });
  }
  H.screens.search = {
    async render(el, p, alive) {
      const f = Object.assign({ q: '', mode: 'title', type: '', genre: '', decade: '', country: '', lang: '', rating: '' }, H.ls.get('searchF', {}), p);
      const active = ['type', 'genre', 'decade', 'country', 'lang', 'rating'].filter((k) => f[k]).length;
      el.innerHTML = '<div class="pad top"><div class="bar"><button class="icbtn" data-back aria-label="Back">' + H.ic('back') + '</button><div class="seg" role="tablist"><button class="' + (f.mode === 'title' ? 'on' : '') + '" data-mode="title">Titles</button><button class="' + (f.mode === 'ai' ? 'on' : '') + '" data-mode="ai">' + H.ic('spark', 14) + ' Describe it</button></div></div>' +
        '<form id="sf" class="searchbox"><label class="vh" for="q">Search</label><input id="q" class="field lg" autocomplete="off" enterkeyhint="search" value="' + e(f.q) + '" placeholder="' + (f.mode === 'ai' ? 'A mood, a half-remembered plot…' : 'Films, series, people') + '"><button class="btn primary" aria-label="Search">' + H.ic('search', 18) + '</button></form>' +
        '<button class="link filters-t" id="ft">' + H.ic('sort', 16) + ' Filters' + (active ? ' · ' + active : '') + '</button><div id="flt" ' + (p.showFilters || active ? '' : 'hidden') + '>' +
        U.chips([['', 'All'], ['movie', 'Films'], ['series', 'Series']], f.type, 'f-type') +
        U.chips([['', 'Any genre']].concat(A.GENRES.map((g) => [g, g])), f.genre, 'f-genre') +
        U.chips(DECADES, f.decade, 'f-decade') + U.chips(COUNTRIES, f.country, 'f-country') + U.chips(LANGS, f.lang, 'f-lang') + U.chips(RATINGS, f.rating, 'f-rating') +
        (active ? '<button class="link" id="fclear">Clear filters</button>' : '') + '</div></div><div class="pad" id="res"></div>';
      const res = el.querySelector('#res');
      const set = (k, v) => { f[k] = v; H.ls.set('searchF', { type: f.type, genre: f.genre, decade: f.decade, country: f.country, lang: f.lang, rating: f.rating }); H.replace('search', Object.assign({}, f, { showFilters: true, q: el.querySelector('#q').value })); };
      el.querySelector('#ft').onclick = () => { const x = el.querySelector('#flt'); x.hidden = !x.hidden; };
      el.addEventListener('click', (ev) => {
        const b = ev.target.closest('button'); if (!b) return;
        for (const k of ['type', 'genre', 'decade', 'country', 'lang', 'rating']) if (b.dataset['f' + k[0].toUpperCase() + k.slice(1)] !== undefined) return set(k, b.dataset['f' + k[0].toUpperCase() + k.slice(1)]);
        if (b.dataset.mode) { f.mode = b.dataset.mode; H.replace('search', Object.assign({}, f, { q: el.querySelector('#q').value })); }
        if (b.id === 'fclear') { H.ls.set('searchF', {}); H.replace('search', { q: f.q, mode: f.mode }); }
      });
      el.querySelector('#sf').onsubmit = (ev) => { ev.preventDefault(); f.q = el.querySelector('#q').value.trim(); H.top().params = Object.assign({}, f); run(); };
      if (!f.q && !p.noFocus) setTimeout(() => el.querySelector('#q').focus(), 200);

      async function run() {
        const q = f.q;
        if (f.mode === 'ai' && q) return aiSearch(q);
        if (!q && !active) { res.innerHTML = recent(); return; }
        res.innerHTML = U.spinner(q ? 'Searching' : 'Browsing');
        try {
          if (q) {
            const r = H.ls.get('recentQ', []).filter((x) => x !== q); r.unshift(q); H.ls.set('recentQ', r.slice(0, 8));
            const groups = await A.search(q);
            if (!alive()) return;
            let html = '';
            groups.forEach((g) => { const ms = applyFilters(g.metas, f); if (ms.length) html += '<h2 class="lbl">' + e((g.cat.type === 'series' ? 'SERIES' : 'FILMS') + ' · ' + g.addon.manifest.name) + '</h2>' + U.grid(ms); });
            // people
            const pid = await H.wiki.personByName(q).catch(() => null);
            if (pid && alive()) html = '<button class="person-hit" data-person="' + e(pid) + '">' + H.ic('search', 16) + ' See ' + e(q) + ' on Wikipedia</button>' + html;
            res.innerHTML = html || U.empty('NOTHING FOUND', 'Try other words, or switch to Describe it and tell the AI what you remember.');
          } else {
            let metas = [];
            if (f.country || f.lang || (f.genre && f.decade && !A.genreCatalog(f.type || 'movie'))) metas = await wikidataBrowse(f);
            else {
              const gc = A.genreCatalog(f.type || 'movie');
              const valid = gc ? (((gc.cat.extra || []).find((x) => x.name === 'genre') || {}).options || []) : [];
              if (gc && (!f.genre || valid.includes(f.genre))) {
                for (let skip = 0, i = 0; i < 4 && metas.length < 40; i++, skip += 100) {
                  const page = await A.catalog(gc.addon, gc.cat, Object.assign(f.genre ? { genre: f.genre } : {}, skip ? { skip } : {}));
                  metas = metas.concat(applyFilters(page, f));
                  if (page.length < 50) break;
                }
              } else metas = await wikidataBrowse(f);
            }
            if (!alive()) return;
            res.innerHTML = metas.length ? '<h2 class="lbl">' + metas.length + ' TITLES</h2>' + U.grid(metas) : U.empty('NOTHING FITS', 'Loosen a filter or two.');
          }
        } catch (err) { if (alive()) res.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
      }
      async function aiSearch(q) {
        if (!H.ai.ready()) { res.innerHTML = U.empty('NEEDS AN AI KEY', 'Add a free Groq, Gemini or OpenRouter key, then describe any film you half remember.', '<button class="btn primary" data-go="ai">Add a key</button>'); return; }
        res.innerHTML = U.spinner('Thinking');
        try {
          const want = [f.type ? 'Only ' + (f.type === 'series' ? 'TV series' : 'films') + '.' : '', f.decade ? 'From the ' + f.decade + 's.' : '', f.genre ? 'Genre: ' + f.genre + '.' : ''].join(' ');
          const r = await H.ai.json({ system: 'You are a film and TV librarian. Find real titles that match a description, a mood or a half-remembered plot. Answer JSON {"results":[{"title":"","year":1999,"type":"movie|series","why":"one short line"}]} with up to 10 real titles, best match first.', messages: [{ role: 'user', content: q + '\n' + want }], max: 900 });
          if (!alive()) return;
          const list = (r.results || []).slice(0, 10);
          res.innerHTML = '<h2 class="lbl acc">THE AI SUGGESTS</h2><div id="ai-l">' + list.map((x, i) => '<div class="ai-hit" id="ah' + i + '"><span class="idx-n">' + H.num(i + 1) + '</span><span><b>' + e(x.title) + '</b> <small>' + e(x.year || '') + '</small><small class="why">' + e(x.why || '') + '</small></span></div>').join('') + '</div>';
          list.forEach(async (x, i) => {
            const cat = A.searchable().find((c) => c.cat.type === (x.type === 'series' ? 'series' : 'movie'));
            if (!cat) return;
            const ms = await A.catalog(cat.addon, cat.cat, { search: x.title }).catch(() => []);
            const hit = ms.find((m) => !x.year || Math.abs(parseInt(U.year(m), 10) - x.year) <= 1) || ms[0];
            const row = el.querySelector('#ah' + i);
            if (hit && row) { row.outerHTML = '<button class="ai-hit" ' + U.open(hit) + '><img src="' + e(L.poster(hit)) + '" alt=""><span><b>' + e(hit.name) + '</b> <small>' + e(U.year(hit)) + '</small><small class="why">' + e(x.why || '') + '</small></span></button>'; }
          });
        } catch (err) { if (alive()) res.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
      }
      function recent() {
        const r = H.ls.get('recentQ', []);
        return (r.length ? '<h2 class="lbl">RECENT</h2>' + r.map((x) => '<button class="idx" data-q="' + e(x) + '"><span class="idx-t">' + e(x) + '</span></button>').join('') : '') +
          '<h2 class="lbl">BROWSE BY GENRE</h2><div class="genres">' + A.GENRES.map((g) => '<button class="gtile" data-f-genre="' + e(g) + '">' + e(g) + '</button>').join('') + '</div>';
      }
      res.addEventListener('click', (ev) => { const b = ev.target.closest('[data-q]'); if (b) { el.querySelector('#q').value = b.dataset.q; f.q = b.dataset.q; run(); } });
      run();
    },
  };

  // =====================================================================  DETAILS
  function bestStream(groups) {
    const all = [];
    groups.forEach((g) => g.streams.forEach((s) => { const k = A.kind(s); if (k === 'direct' || k === 'hls') all.push(s); }));
    const rank = { '4K': 4, 1080: 3, 720: 2, 480: 1 };
    const pref = H.ls.get('prefQ', '1080');
    all.sort((a, b) => {
      const qa = A.quality(a), qb = A.quality(b);
      const da = Math.abs((rank[qa] || 0) - (rank[pref] || 3)), db = Math.abs((rank[qb] || 0) - (rank[pref] || 3));
      return da - db;
    });
    return all[0];
  }
  function streamRows(groups, filter, meta, ep) {
    let html = '';
    groups.forEach((g, gi) => {
      g.streams.forEach((s, si) => {
        const q = A.quality(s);
        if (filter && filter !== 'All' && q !== filter) return;
        const k = A.kind(s);
        const can = k === 'direct' || k === 'hls';
        const lines = String(s.title || s.description || '').split('\n').filter(Boolean);
        const dl = can && k === 'direct';
        html += '<div class="src' + (can || k === 'youtube' || k === 'external' ? '' : ' off') + '"><button class="src-main" data-src="' + gi + ':' + si + '"><span class="src-q">' + e(q) + '</span><span class="src-t"><b>' + e(String(s.name || g.addon.manifest.name).replace(/\n/g, ' ')) + '</b><small>' + e(lines.slice(0, 2).join(' · ') || A.sizeOf(s)) + '</small>' +
          (k === 'torrent' ? '<small class="warn">Torrent source. Nox only plays direct links.</small>' : '') + (k === 'external' ? '<small>Opens outside the app</small>' : '') + '</span>' +
          (can || k === 'youtube' ? '<span class="src-play">' + H.ic('play', 16) + '</span>' : '') + '</button>' +
          (dl ? '<button class="icbtn" data-dl="' + gi + ':' + si + '" aria-label="Download to Gallery">' + H.ic('down', 18) + '</button>' : '') + '</div>';
      });
    });
    return html;
  }
  async function playStream(meta, s, ep, next) {
    const k = A.kind(s);
    if (k === 'youtube') { H.native ? H.native.openUrl('https://www.youtube.com/watch?v=' + encodeURIComponent(s.ytId)) : open('https://www.youtube.com/watch?v=' + s.ytId); return; }
    if (k === 'external') { H.native ? H.native.openUrl(s.externalUrl) : open(s.externalUrl); return; }
    if (k === 'torrent') { H.toast("Torrent sources can't play in Nox"); return; }
    const local = L.downloadFor(ep ? ep.id : meta.id);
    H.player.play({ meta, ep, url: s.url, local: local && local.url === s.url ? local.file : '', label: A.quality(s) + ' · ' + (s.addonName || ''), next });
  }

  function nextEpisode(meta, ep) {
    const vids = (meta.videos || []).filter((v) => v.season > 0).sort((a, b) => a.season - b.season || a.episode - b.episode);
    const i = vids.findIndex((v) => v.id === ep.id);
    return i >= 0 ? vids[i + 1] || null : null;
  }

  H.screens.details = {
    /** Plays an episode, local copy first, else the best source. */
    async playEpisode(meta, ep) {
      const local = L.downloadFor(ep.id);
      if (local) return H.player.play({ meta, ep, local: local.file, next: nextEpisode(meta, ep) });
      const groups = await A.streams(meta.type, ep.id);
      const s = bestStream(groups);
      if (!s) { H.go('details', { type: meta.type, id: meta.id, ep: ep.id }); H.toast('Pick a source for this episode'); return; }
      playStream(meta, s, ep, nextEpisode(meta, ep));
    },
    async render(el, p, alive) {
      el.innerHTML = '<div class="d-band"><button class="icbtn solid" data-back aria-label="Back">' + H.ic('back') + '</button></div><div class="pad">' + U.spinner('Loading details') + '</div>';
      let meta;
      try { meta = await A.meta(p.type, p.id); } catch (err) { meta = null; }
      if (!meta) {
        const saved = L.saved()[p.id] || Object.values(L.downloads()).find((x) => x.metaId === p.id);
        if (saved) meta = { id: p.id, type: p.type, name: saved.name, poster: saved.poster, releaseInfo: saved.releaseInfo || saved.year, genres: saved.genres || [] };
      }
      if (!alive()) return;
      if (!meta) { el.innerHTML = U.head('NOT FOUND', { back: true }) + '<p class="pad muted">No installed add-on has details for this title.</p>'; return; }
      meta.type = meta.type || p.type;
      H.top().meta = meta;
      const isSeries = meta.type === 'series' && (meta.videos || []).length;
      const tabs = (isSeries ? [['eps', 'Episodes']] : [['src', 'Sources']]).concat([['story', 'Story'], ['cast', 'Cast & crew'], ['info', 'Info & guide'], ['like', 'More like this']]);
      const tab = p.tab || tabs[0][0];
      const saved = L.isSaved(meta.id);
      const watched = (L.saved()[meta.id] || {}).watched;
      const bg = meta.background || L.poster(meta);
      el.innerHTML =
        '<div class="d-band"><img class="d-bg" src="' + e(bg) + '" alt=""><span class="d-ring"></span><button class="icbtn solid" data-back aria-label="Back">' + H.ic('back') + '</button><button class="icbtn solid d-more" id="dmore" aria-label="More">' + H.ic('more') + '</button>' +
        '<button class="d-poster" id="dposter" aria-label="Change poster"><img src="' + e(L.poster(meta)) + '" alt=""></button></div>' +
        '<div class="pad d-head"><h1 class="display">' + e(meta.name) + '</h1><div class="meta">' + U.metaLine(meta, meta.type === 'series' ? 'Series' : '') + '</div>' +
        (meta.genres && meta.genres.length ? '<div class="tags">' + meta.genres.slice(0, 4).map((g) => '<span>' + e(g) + '</span>').join('') + '</div>' : '') +
        '<div class="row gap"><button class="btn primary" id="dplay">' + H.ic('play', 14) + (isSeries ? 'Play' : 'Play') + '</button><button class="btn line" id="dsave">' + H.ic(saved ? 'check' : 'plus', 16) + (saved ? 'Saved' : 'Save') + '</button><button class="btn line sq" id="dchat" aria-label="Chat about it">' + H.ic('chat', 18) + '</button></div>' +
        (meta.description ? '<p class="desc clamp" id="ddesc">' + e(meta.description) + '</p>' : '') +
        '<div class="ai-note" id="dai"><button class="link" id="dai-b">' + H.ic('spark', 14) + ' AI take on this ' + (meta.type === 'series' ? 'series' : 'film') + '</button></div>' +
        '<div class="tabs" role="tablist">' + tabs.map(([k, l]) => '<button role="tab" class="' + (k === tab ? 'on' : '') + '" data-tab="' + k + '" aria-selected="' + (k === tab) + '">' + e(l) + '</button>').join('') + '</div></div>' +
        '<div class="pad" id="dtab"></div>';
      const tabEl = el.querySelector('#dtab');
      let groups = null;
      const ddesc = el.querySelector('#ddesc'); if (ddesc) ddesc.onclick = () => ddesc.classList.toggle('clamp');

      // AI take (cached), written once per title
      el.querySelector('#dai-b').onclick = async () => {
        const box = el.querySelector('#dai');
        box.innerHTML = U.spinner('Writing');
        try {
          const w = await H.wiki.title(meta).catch(() => ({}));
          const t = await H.ai.cachedText('desc:' + meta.id, { system: 'You write short, vivid, spoiler-free descriptions of films and TV series for a premium streaming app. 3 short paragraphs: what it is and why it matters, the feel and craft, who will love it. No spoilers. No headings.', messages: [{ role: 'user', content: 'Title: ' + meta.name + ' (' + U.year(meta) + ', ' + meta.type + ')\nGenres: ' + (meta.genres || []).join(', ') + '\nCast: ' + (meta.cast || []).slice(0, 6).join(', ') + '\nDirector: ' + (meta.director || []).join(', ') + '\nKnown description: ' + (meta.description || '') + '\nWikipedia: ' + String(w.summary || '').slice(0, 1200) }], max: 600 });
          if (!alive()) return;
          box.innerHTML = '<div class="lbl acc">AI TAKE</div>' + U.para(t) + '<button class="link" id="dai-r">Write it again</button>';
          box.querySelector('#dai-r').onclick = async () => { box.innerHTML = U.spinner('Writing'); await H.kv.del('ai:desc:' + meta.id); el.querySelector('#dai-b') ; H.reload(); };
        } catch (err) { box.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
      };

      el.querySelector('#dsave').onclick = () => { const on = L.toggleSave(meta); H.toast(on ? 'Saved to your Library' : 'Removed from your Library'); H.reload(); };
      el.querySelector('#dchat').onclick = () => H.go('chat', { type: meta.type, id: meta.id });
      el.querySelector('#dposter').onclick = () => H.posterPicker(meta, null);
      el.querySelector('#dmore').onclick = () => {
        const s = H.sheet('<h3 class="sh-title">' + e(meta.name) + '</h3><div class="menu">' +
          '<button class="menu-item" data-m="poster">' + H.ic('image', 18) + '<span>Change poster</span></button>' +
          '<button class="menu-item" data-m="watched">' + H.ic('check', 18) + '<span>' + (watched ? 'Mark as not watched' : 'Mark as watched') + '</span></button>' +
          '<button class="menu-item" data-m="chat">' + H.ic('chat', 18) + '<span>Chat about it</span></button>' +
          (meta.trailers && meta.trailers.length ? '<button class="menu-item" data-m="trailer">' + H.ic('play', 18) + '<span>Watch the trailer</span></button>' : '') + '</div>');
        s.el.onclick = (ev) => {
          const b = ev.target.closest('[data-m]'); if (!b) return; s.close();
          if (b.dataset.m === 'poster') H.posterPicker(meta, null);
          if (b.dataset.m === 'watched') { L.setWatched(meta, !watched); H.reload(); }
          if (b.dataset.m === 'chat') H.go('chat', { type: meta.type, id: meta.id });
          if (b.dataset.m === 'trailer') { const t = meta.trailers[0]; H.native ? H.native.openUrl('https://www.youtube.com/watch?v=' + encodeURIComponent(t.source)) : 0; }
        };
      };
      el.querySelector('#dplay').onclick = async () => {
        if (isSeries) {
          const prs = L.continueList().find((c) => c.metaId === meta.id);
          const vids = (meta.videos || []).filter((v) => v.season > 0).sort((a, b) => a.season - b.season || a.episode - b.episode);
          const ep = (prs && vids.find((v) => v.id === prs.videoId)) || vids.find((v) => !L.epWatched(v.id)) || vids[0];
          if (ep) H.screens.details.playEpisode(meta, ep);
          return;
        }
        const local = L.downloadFor(meta.id);
        if (local) return H.player.play({ meta, local: local.file });
        H.toast('Finding the best source');
        groups = groups || (await A.streams(meta.type, meta.id));
        const s = bestStream(groups);
        if (s) playStream(meta, s); else { H.toast('No playable source yet. Install a streams add-on.'); show('src'); }
      };
      el.querySelector('.tabs').onclick = (ev) => { const b = ev.target.closest('[data-tab]'); if (b) { H.top().params.tab = b.dataset.tab; el.querySelectorAll('.tabs button').forEach((x) => { x.classList.toggle('on', x === b); x.setAttribute('aria-selected', x === b); }); show(b.dataset.tab); } };

      async function show(t) {
        tabEl.innerHTML = U.spinner();
        if (t === 'src') {
          const filters = ['All', '4K', '1080', '720', '480'];
          let filter = 'All';
          const draw = () => {
            const rows = streamRows(groups, filter, meta);
            const pending = groups.some((g) => g.pending);
            tabEl.innerHTML = '<div class="row between"><div class="lbl acc">SOURCES · ' + groups.reduce((a, g) => a + g.streams.length, 0) + '</div>' + U.chips(filters.map((x) => [x, x]), filter, 'qf') + '</div>' +
              (L.downloadFor(meta.id) ? '<div class="src"><button class="src-main" id="plocal"><span class="src-q">' + H.ic('film', 22) + '</span><span class="src-t"><b>Your downloaded copy</b><small>Plays offline · in your Gallery</small></span><span class="src-play">' + H.ic('play', 16) + '</span></button></div>' : '') +
              (rows || (pending ? '' : L.downloadFor(meta.id) ? '<p class="muted small">No online sources right now. Your downloaded copy still plays.</p>' : U.empty('NO SOURCES', 'None of your add-ons has a source for this title. Add-ons decide what can be played.', '<button class="btn line" data-go="addons">Manage add-ons</button>'))) + (pending ? U.spinner('Asking your add-ons') : '');
          };
          groups = groups || A.enabled().filter((a) => A.supports(a.manifest, 'stream', meta.type, meta.id)).map((a) => ({ addon: a, streams: [], pending: true }));
          draw();
          if (groups.some((g) => g.pending)) A.streams(meta.type, meta.id, (g) => { const i = groups.findIndex((x) => x.addon.transportUrl === g.addon.transportUrl); if (i >= 0) groups[i] = g; if (alive() && H.top().params.tab !== 'cast') draw(); });
          tabEl.onclick = (ev) => {
            const q = ev.target.closest('[data-qf]'); if (q) { filter = q.dataset.qf; draw(); return; }
            if (ev.target.closest('#plocal')) { const x = L.downloadFor(meta.id); H.player.play({ meta, local: x.file }); return; }
            const s = ev.target.closest('[data-src]'); if (s) { const [gi, si] = s.dataset.src.split(':').map(Number); playStream(meta, groups[gi].streams[si]); return; }
            const d = ev.target.closest('[data-dl]'); if (d) { const [gi, si] = d.dataset.dl.split(':').map(Number); L.download(meta, groups[gi].streams[si]); }
          };
        } else if (t === 'eps') episodes(meta, tabEl, alive, p);
        else if (t === 'cast') castTab(meta, tabEl, alive);
        else if (t === 'story') storyTab(meta, tabEl, alive);
        else if (t === 'like') likeTab(meta, tabEl, alive);
        else if (t === 'info') H.extra.tab(meta, tabEl, alive);
      }
      show(tab);
    },
  };

  // ---------- episodes
  function episodes(meta, box, alive, p) {
    const vids = (meta.videos || []).slice().sort((a, b) => a.season - b.season || a.episode - b.episode);
    const seasons = Array.from(new Set(vids.map((v) => v.season))).sort((a, b) => (a === 0 ? 1 : b === 0 ? -1 : a - b));
    const last = L.continueList().find((c) => c.metaId === meta.id);
    let season = H.top().params.season != null ? H.top().params.season : last && last.ep ? last.ep.s : seasons.find((s) => s > 0) || seasons[0];
    const draw = () => {
      const eps = vids.filter((v) => v.season === season);
      box.innerHTML = '<div class="seasons">' + seasons.map((s) => '<button class="season' + (s === season ? ' on' : '') + '" data-season="' + s + '"><img src="' + e(L.poster(meta, s)) + '" alt=""><span>' + (s === 0 ? 'Extras' : 'Season ' + s) + '</span></button>').join('') + '</div>' +
        '<div id="sov"></div><div class="row gap wrap"><button class="link" id="sai">' + H.ic('spark', 14) + ' Season ' + season + ' in brief</button><button class="link" id="spost">' + H.ic('image', 14) + ' Season poster</button></div><div id="sai-box"></div>' +
        eps.map((v) => {
          const pr = L.getProgress(v.id), w = L.epWatched(v.id), dl = L.downloadFor(v.id);
          return '<button class="ep" data-ep="' + e(v.id) + '"><span class="ep-n">' + H.num(v.episode) + '</span><span class="ep-t"><b>' + e(v.name || v.title || 'Episode ' + v.episode) + '</b><small>' + e([v.released ? new Date(v.released).toLocaleDateString() : '', w ? 'Watched' : pr ? H.mins(pr.d - pr.t) + ' left' : '', dl ? 'Downloaded' : ''].filter(Boolean).join(' · ')) + '</small>' + (v.overview ? '<small class="ov">' + e(v.overview) + '</small>' : '') + (pr ? '<i><s style="width:' + Math.round((pr.t / pr.d) * 100) + '%"></s></i>' : '') + '</span>' + (w ? H.ic('check', 18, 'acc') : '') + '</button>';
        }).join('');
    };
    const ov = () => H.extra.seasonOverview(meta, season).then((t) => { const o = box.querySelector('#sov'); if (o && t) o.innerHTML = '<p class="desc">' + e(t) + '</p>'; }).catch(() => {});
    draw(); ov();
    box.onclick = async (ev) => {
      const s = ev.target.closest('[data-season]'); if (s) { season = +s.dataset.season; H.top().params.season = season; draw(); ov(); return; }
      if (ev.target.closest('#spost')) return H.posterPicker(meta, season);
      if (ev.target.closest('#sai')) {
        const b = box.querySelector('#sai-box'); b.innerHTML = U.spinner('Writing');
        try {
          const eps = vids.filter((v) => v.season === season);
          const t = await H.ai.cachedText('season:' + meta.id + ':' + season, { system: 'You describe a TV season for a streaming app in 2 short paragraphs: the setup and what this season is about, its tone and highlights. Avoid spoiling twists and endings.', messages: [{ role: 'user', content: meta.name + ' season ' + season + '. Episodes: ' + eps.map((v) => (v.name || '') + ': ' + (v.overview || '')).join(' | ').slice(0, 4000) }], max: 450 });
          b.innerHTML = '<div class="ai-note">' + U.para(t) + '</div>';
        } catch (err) { b.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
        return;
      }
      const ep = ev.target.closest('[data-ep]');
      if (ep) episodeSheet(meta, vids.find((v) => v.id === ep.dataset.ep), vids);
    };
    if (p.ep) { const v = vids.find((x) => x.id === p.ep); if (v) setTimeout(() => episodeSheet(meta, v, vids), 300); }
  }

  function episodeSheet(meta, v, vids) {
    const s = H.sheet('<div class="lbl acc">S' + v.season + ' · E' + v.episode + '</div><h3 class="sh-title big">' + e(v.name || v.title || 'Episode ' + v.episode) + '</h3>' + (v.overview ? '<p class="sh-text">' + e(v.overview) + '</p>' : '') +
      '<button class="btn primary" data-x="play">' + H.ic('play', 14) + 'Play episode</button><div class="chips"><button class="chip" data-x="recap">Previously on</button><button class="chip" data-x="about">About this episode</button><button class="chip" data-x="seen">' + (L.epWatched(v.id) ? 'Mark unwatched' : 'Mark watched') + '</button></div><div class="ai-box"></div><div class="lbl" style="margin-top:18px">SOURCES</div><div class="ep-src">' + U.spinner('Asking your add-ons') + '</div>', { tall: true });
    const ai = s.el.querySelector('.ai-box');
    let groups = [];
    A.streams(meta.type, v.id).then((g) => {
      groups = g;
      const local = L.downloadFor(v.id);
      s.el.querySelector('.ep-src').innerHTML = (local ? '<div class="src"><button class="src-main" data-local><span class="src-q">' + H.ic('film', 22) + '</span><span class="src-t"><b>Your downloaded copy</b><small>Plays offline</small></span></button></div>' : '') + (streamRows(g, 'All', meta, v) || '<p class="muted">No sources for this episode.</p>');
    });
    s.el.onclick = async (ev) => {
      const x = ev.target.closest('[data-x]');
      if (x && x.dataset.x === 'play') { s.close(); H.screens.details.playEpisode(meta, v); return; }
      if (x && x.dataset.x === 'seen') { const w = H.ls.get('watchedEps', {}); if (w[v.id]) delete w[v.id]; else w[v.id] = Date.now(); H.ls.set('watchedEps', w); s.close(); H.reload(); return; }
      if (x && (x.dataset.x === 'recap' || x.dataset.x === 'about')) {
        ai.innerHTML = U.spinner('Writing');
        const before = vids.filter((y) => y.season > 0 && (y.season < v.season || (y.season === v.season && y.episode < v.episode)));
        try {
          const t = x.dataset.x === 'recap'
            ? await H.ai.cachedText('recap:' + v.id, { system: 'Write a "Previously on" recap for a TV episode: 5 to 7 short lines covering only what happened BEFORE this episode, most recent events last. Never reveal anything from this episode or later.', messages: [{ role: 'user', content: meta.name + ', before S' + v.season + 'E' + v.episode + '. Earlier episodes: ' + before.slice(-14).map((y) => 'S' + y.season + 'E' + y.episode + ' ' + (y.name || '') + ': ' + (y.overview || '')).join(' | ').slice(0, 6000) }], max: 450 })
            : await H.ai.cachedText('ep:' + v.id, { system: 'Describe one TV episode for a streaming app in one short spoiler-light paragraph: the situation it opens with and what is at stake. Do not reveal how it ends.', messages: [{ role: 'user', content: meta.name + ' S' + v.season + 'E' + v.episode + ' "' + (v.name || '') + '". Synopsis: ' + (v.overview || 'unknown') + '. Series: ' + (meta.description || '') }], max: 300 });
          ai.innerHTML = '<div class="ai-note">' + U.md(t) + '</div>';
        } catch (err) { ai.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
        return;
      }
      if (ev.target.closest('[data-local]')) { s.close(); H.player.play({ meta, ep: v, local: L.downloadFor(v.id).file, next: nextEpisode(meta, v) }); return; }
      const sr = ev.target.closest('[data-src]'); if (sr) { const [gi, si] = sr.dataset.src.split(':').map(Number); s.close(); playStream(meta, groups[gi].streams[si], v, nextEpisode(meta, v)); return; }
      const d = ev.target.closest('[data-dl]'); if (d) { const [gi, si] = d.dataset.dl.split(':').map(Number); L.download(meta, groups[gi].streams[si], v); }
    };
  }

  // ---------- cast and crew from Wikipedia
  async function castTab(meta, box, alive) {
    box.innerHTML = U.spinner('Reading Wikipedia');
    let w;
    try { w = await H.wiki.title(meta); } catch (err) { w = { found: false, err: err.message }; }
    if (!alive()) return;
    const people = (title, list) => (list && list.length ? '<h2 class="lbl">' + e(title) + '</h2>' + list.map((x) => '<button class="person" data-person="' + e(x.id) + '"><b>' + e(x.name) + '</b><small>' + e(x.desc || '') + '</small>' + H.ic('fwd', 14) + '</button>').join('') : '');
    const fact = (k, v) => (v && (!Array.isArray(v) || v.length) ? '<div class="fact"><span>' + e(k) + '</span><b>' + e(Array.isArray(v) ? v.map((x) => x.name || x).join(', ') : v) + '</b></div>' : '');
    if (!w.found) {
      box.innerHTML = '<div class="banner">Wikipedia has no page for this title' + (w.err ? ' (' + e(w.err) + ')' : '') + '. Showing what the add-on knows.</div>' +
        ((meta.director || []).length ? '<h2 class="lbl">DIRECTOR</h2>' + meta.director.map((n) => '<button class="person" data-pname="' + e(n) + '"><b>' + e(n) + '</b>' + H.ic('fwd', 14) + '</button>').join('') : '') +
        ((meta.cast || []).length ? '<h2 class="lbl">CAST</h2>' + meta.cast.map((n) => '<button class="person" data-pname="' + e(n) + '"><b>' + e(n) + '</b>' + H.ic('fwd', 14) + '</button>').join('') : '');
      return;
    }
    box.innerHTML = '<div class="facts">' + fact('Released', w.released) + fact('Runtime', w.duration || meta.runtime) + fact('Country', w.country) + fact('Language', w.language) + fact('Studio', w.studio) + fact('Distributor', w.distributor) + fact('Network', w.network) + fact('Budget', w.budget) + fact('Box office', w.boxOffice) + '</div>' +
      people('CREATED BY', w.creator) + people('DIRECTED BY', w.director) + people('WRITTEN BY', w.writer) + people('PRODUCED BY', w.producer) + people('CAST', w.cast) + people('MUSIC', w.composer) + people('CINEMATOGRAPHY', w.cinematography) + people('EDITING', w.editor) +
      (w.awards && w.awards.length ? '<h2 class="lbl">AWARDS</h2><p class="muted">' + w.awards.map((a) => e(a.name)).join(' · ') + '</p>' : '') +
      (w.url ? '<p class="src-note">From Wikipedia and Wikidata.</p>' : '');
  }

  async function storyTab(meta, box, alive) {
    box.innerHTML = U.spinner('Reading Wikipedia');
    let w; try { w = await H.wiki.title(meta); } catch (err) { w = {}; }
    if (!alive()) return;
    const spoil = H.ls.get('showPlots', false);
    box.innerHTML = (w.summary ? '<h2 class="lbl">ABOUT</h2>' + U.para(w.summary) : '') +
      (w.plot ? '<h2 class="lbl">FULL PLOT</h2>' + (spoil ? '<div class="plot">' + U.para(w.plot) + '</div>' : '<button class="btn line wide" id="spl">Show the full plot (has spoilers)</button><div class="plot" hidden>' + U.para(w.plot) + '</div>') : '') +
      (!w.summary && !w.plot ? (meta.description ? U.para(meta.description) : U.empty('NO STORY YET', 'Wikipedia has nothing on this one.')) : '') +
      (w.found ? '<p class="src-note">From Wikipedia.</p>' : '');
    const b = box.querySelector('#spl'); if (b) b.onclick = () => { b.remove(); box.querySelector('.plot').hidden = false; };
  }

  // ---------- more like this: AI picks, same genre and era, same country
  async function likeTab(meta, box, alive) {
    box.innerHTML = '<div id="l-ai"></div><div id="l-genre">' + U.spinner('Finding similar titles') + '</div><div id="l-country"></div><div id="l-dir"></div>';
    const y = parseInt(U.year(meta), 10);
    // same genre, close in years
    const gc = A.genreCatalog(meta.type);
    const g = (meta.genres || [])[0];
    if (gc && g) {
      const valid = ((gc.cat.extra || []).find((x) => x.name === 'genre') || {}).options || [];
      const gg = valid.find((x) => x.toLowerCase() === g.toLowerCase());
      if (gg) {
        Promise.all([A.catalog(gc.addon, gc.cat, { genre: gg }), A.catalog(gc.addon, gc.cat, { genre: gg, skip: 100 }).catch(() => [])]).then(([a, b]) => {
          if (!alive()) return;
          const seenIds = new Set(); let ms = a.concat(b).filter((m) => m.id !== meta.id && !seenIds.has(m.id) && seenIds.add(m.id));
          const shared = (m) => (m.genres || []).filter((x) => (meta.genres || []).includes(x)).length;
          ms.sort((p, q) => (shared(q) - shared(p)) || (Math.abs(parseInt(U.year(p), 10) - y) - Math.abs(parseInt(U.year(q), 10) - y)));
          box.querySelector('#l-genre').innerHTML = U.strip('Same feel · ' + (meta.genres || []).slice(0, 2).join(', '), ms.slice(0, 18)) + U.strip('Same years · ' + (y ? Math.floor(y / 10) * 10 + 's' : ''), ms.filter((m) => Math.abs(parseInt(U.year(m), 10) - y) <= 5).slice(0, 18));
        }).catch(() => { if (alive()) box.querySelector('#l-genre').innerHTML = ''; });
      } else box.querySelector('#l-genre').innerHTML = '';
    } else box.querySelector('#l-genre').innerHTML = '';
    // same country, via Wikidata
    H.wiki.title(meta).then(async (w) => {
      if (!alive() || !w.found) return;
      const c = (w.country || [])[0];
      const dir = (w.director || [])[0];
      const jobs = [];
      if (c) {
        const lines = ['?f wdt:P31/wdt:P279* wd:' + (meta.type === 'series' ? 'Q5398426' : 'Q11424') + ' .', '?f wdt:P495 wd:' + c.id + ' .', '?f wdt:P345 ?imdb .', '?f wdt:P577 ?d . FILTER(YEAR(?d) >= ' + ((y || 2000) - 10) + ' && YEAR(?d) <= ' + ((y || 2000) + 10) + ')'];
        jobs.push(sparqlTitles(lines, meta).then((ms) => { if (alive()) box.querySelector('#l-country').innerHTML = U.strip('Also from ' + c.name, ms.filter((m) => m.id !== meta.id.split(':')[0]).slice(0, 18)); }));
      }
      if (dir) {
        jobs.push(sparqlTitles(['?f wdt:P57 wd:' + dir.id + ' .', '?f wdt:P345 ?imdb .'], meta).then((ms) => { if (alive()) box.querySelector('#l-dir').innerHTML = U.strip('More from ' + dir.name, ms.filter((m) => m.id !== meta.id.split(':')[0]).slice(0, 18)); }));
      }
      await Promise.all(jobs).catch(() => {});
    }).catch(() => {});
    // AI picks
    if (H.ai.ready()) {
      const aiBox = box.querySelector('#l-ai');
      aiBox.innerHTML = U.spinner('The AI is picking');
      try {
        const key = 'like:' + meta.id;
        let list = await H.kv.get(key);
        if (!list) {
          const r = await H.ai.json({ system: 'Recommend real films and TV series similar to the given title in feel, themes and craft. JSON {"results":[{"title":"","year":2001,"type":"movie|series"}]} with 12 items, most similar first.', messages: [{ role: 'user', content: meta.name + ' (' + U.year(meta) + ', ' + meta.type + '). ' + (meta.genres || []).join(', ') }], max: 700 });
          list = r.results || [];
          H.kv.set(key, list);
        }
        const found = await Promise.all(list.slice(0, 12).map(async (x) => {
          const cat = A.searchable().find((c) => c.cat.type === (x.type === 'series' ? 'series' : 'movie'));
          if (!cat) return null;
          const ms = await A.catalog(cat.addon, cat.cat, { search: x.title }).catch(() => []);
          return ms.find((m) => !x.year || Math.abs(parseInt(U.year(m), 10) - x.year) <= 1) || null;
        }));
        if (alive()) aiBox.innerHTML = U.strip('Similar, picked by AI', found.filter(Boolean));
      } catch (err) { if (alive()) aiBox.innerHTML = ''; }
    }
  }
  async function sparqlTitles(lines, meta) {
    const q = 'SELECT ?f ?fLabel ?imdb (MIN(YEAR(?d2)) AS ?y) (MAX(?sl) AS ?pop) WHERE { ' + lines.join(' ') + ' OPTIONAL { ?f wdt:P577 ?d2 } ?f wikibase:sitelinks ?sl . SERVICE wikibase:label { bd:serviceParam wikibase:language "en". } } GROUP BY ?f ?fLabel ?imdb ORDER BY DESC(?pop) LIMIT 30';
    return H.cached('sparql:' + q, 7 * 864e5, async () => {
      const r = await H.json('https://query.wikidata.org/sparql?format=json&query=' + encodeURIComponent(q), { headers: { 'Api-User-Agent': 'Nox/1.0' }, timeout: 40000 });
      return (r.results.bindings || []).filter((b) => /^tt\d+$/.test(b.imdb.value)).map((b) => ({ id: b.imdb.value, type: meta.type, name: b.fLabel.value, releaseInfo: b.y ? b.y.value : '', poster: metahub(b.imdb.value) }));
    });
  }

  // =====================================================================  PERSON
  H.screens.person = {
    async render(el, p, alive) {
      el.innerHTML = U.head('', { back: true }) + '<div class="pad">' + U.spinner('Reading Wikipedia') + '</div>';
      let qid = p.qid;
      try {
        if (!qid && p.name) qid = await H.wiki.personByName(p.name);
        if (!qid) throw new Error('Wikipedia has no page for ' + (p.name || 'this person'));
        const x = await H.wiki.person(qid);
        if (!alive()) return;
        const fact = (k, v) => (v ? '<div class="fact"><span>' + e(k) + '</span><b>' + e(v) + '</b></div>' : '');
        el.innerHTML = '<div class="pr-band">' + (x.image ? '<img src="' + e(x.image) + '" alt="">' : '<span class="pr-ph"></span>') + '<button class="icbtn solid" data-back aria-label="Back">' + H.ic('back') + '</button></div>' +
          '<div class="pad"><h1 class="display">' + e(x.name) + '</h1><div class="meta">' + e(x.desc) + '</div>' +
          '<div class="facts">' + fact('Born', [x.born, x.birthplace].filter(Boolean).join(', ')) + fact('Died', [x.died, x.deathplace].filter(Boolean).join(', ')) + fact('Work', x.occupations.join(', ')) + fact('Citizen of', x.citizenship.join(', ')) + '</div>' +
          (x.bio || x.summary ? '<h2 class="lbl">BIOGRAPHY</h2><div class="bio clamp" id="bio">' + U.para(x.bio || x.summary) + '</div><button class="link" id="bmore">Read all</button>' : '') +
          (x.awards.length ? '<h2 class="lbl">AWARDS</h2><p class="muted">' + x.awards.map(e).join(' · ') + '</p>' : '') +
          (x.films.length ? '<h2 class="lbl acc">FILMOGRAPHY · ' + x.films.length + '</h2>' + x.films.map((f) => '<button class="idx' + (f.imdb ? '' : ' off') + '" ' + (f.imdb ? 'data-film="' + e(f.imdb) + '"' : '') + '><span class="idx-n">' + e(f.year || '—') + '</span><span class="idx-t">' + e(f.name) + '</span><span class="idx-g">' + e(f.roles.join(', ')) + '</span></button>').join('') : '') +
          '<p class="src-note">From Wikipedia and Wikidata.</p></div>';
        const bm = el.querySelector('#bmore'); if (bm) bm.onclick = () => { el.querySelector('#bio').classList.remove('clamp'); bm.remove(); };
        el.onclick = async (ev) => {
          const f = ev.target.closest('[data-film]'); if (!f) return;
          const tt = f.dataset.film;
          const m = await A.meta('movie', tt).catch(() => null);
          if (m && m.name) H.go('details', { type: 'movie', id: tt }); else H.go('details', { type: 'series', id: tt });
        };
      } catch (err) { if (alive()) el.innerHTML = U.head('NOT FOUND', { back: true }) + '<p class="pad muted">' + e(err.message) + '</p>'; }
    },
  };
})();
