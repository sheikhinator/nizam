/* IMDb rating and link, certifications, tags, parents guide. OMDb and TMDB use the user's own free keys. */
(function () {
  const H = window.H, U = H.ui, e = H.esc;
  const X = (H.extra = {});
  const keys = () => H.ls.get('dataKeys', {});
  const tt = (m) => (/^tt\d+/.test(m.id) ? m.id.split(':')[0] : m.imdb_id || '');

  X.omdb = (m) => {
    const k = keys().omdb, id = tt(m);
    if (!k || !id) return Promise.resolve(null);
    return H.cached('omdb:' + id, 7 * 864e5, async () => {
      const r = await H.json('https://www.omdbapi.com/?plot=full&apikey=' + encodeURIComponent(k) + '&i=' + id);
      if (r.Response === 'False') throw new Error(r.Error || 'OMDb had nothing');
      return r;
    });
  };
  X.tmdb = (m) => {
    const k = keys().tmdb, id = tt(m);
    if (!k || !id) return Promise.resolve(null);
    return H.cached('tmdb:' + id, 7 * 864e5, async () => {
      const f = await H.json('https://api.themoviedb.org/3/find/' + id + '?external_source=imdb_id&api_key=' + encodeURIComponent(k));
      const tv = m.type === 'series';
      const hit = (tv ? f.tv_results : f.movie_results)[0] || (tv ? f.movie_results : f.tv_results)[0];
      if (!hit) return null;
      const kind = f.tv_results.includes(hit) ? 'tv' : 'movie';
      const d = await H.json('https://api.themoviedb.org/3/' + kind + '/' + hit.id + '?append_to_response=' + (kind === 'tv' ? 'keywords,content_ratings' : 'keywords,release_dates') + '&api_key=' + encodeURIComponent(k));
      const kw = ((d.keywords && (d.keywords.keywords || d.keywords.results)) || []).map((x) => x.name);
      const certs = kind === 'tv'
        ? ((d.content_ratings && d.content_ratings.results) || []).map((x) => ({ c: x.iso_3166_1, r: x.rating })).filter((x) => x.r)
        : ((d.release_dates && d.release_dates.results) || []).map((x) => ({ c: x.iso_3166_1, r: ((x.release_dates || []).find((y) => y.certification) || {}).certification })).filter((x) => x.r);
      return { kind, tmdbId: hit.id, keywords: kw, certs, tagline: d.tagline || '', seasons: (d.seasons || []).map((s) => ({ n: s.season_number, overview: s.overview, name: s.name })), status: d.status || '', homepage: d.homepage || '' };
    });
  };

  X.tab = async (meta, box, alive) => {
    const id = tt(meta);
    box.innerHTML = U.spinner('Gathering details');
    const [om, tm, w] = await Promise.all([X.omdb(meta).catch(() => null), X.tmdb(meta).catch(() => null), H.wiki.title(meta).catch(() => ({}))]);
    if (!alive()) return;
    const fact = (k, v) => (v && v !== 'N/A' ? '<div class="fact"><span>' + e(k) + '</span><b>' + e(v) + '</b></div>' : '');
    const rating = (om && om.imdbRating !== 'N/A' && om.imdbRating) || meta.imdbRating;
    const pref = ['PK', 'US', 'GB', 'IN', 'AE', 'CA', 'AU', 'DE', 'FR'];
    const certs = ((tm && tm.certs) || []).sort((a, b) => (pref.indexOf(a.c) + 1 || 99) - (pref.indexOf(b.c) + 1 || 99));
    const tags = ((tm && tm.keywords) || []).slice(0, 24);
    const k = keys();
    box.innerHTML =
      '<div class="imdb"><div><span class="display">' + e(rating || '—') + '</span><small>IMDB RATING' + (om && om.imdbVotes && om.imdbVotes !== 'N/A' ? ' · ' + e(om.imdbVotes) + ' VOTES' : '') + '</small></div>' +
      (id ? '<button class="btn line" data-url="https://www.imdb.com/title/' + id + '/">IMDb page</button>' : '') + '</div>' +
      (om && om.Ratings ? '<div class="facts">' + om.Ratings.map((r) => fact(r.Source.replace('Internet Movie Database', 'IMDb'), r.Value)).join('') + fact('Metascore', om.Metascore) + '</div>' : '') +
      (tm && tm.tagline ? '<p class="tagline">' + e(tm.tagline) + '</p>' : '') +
      '<h2 class="lbl">CERTIFICATION</h2>' +
      (certs.length || (om && om.Rated && om.Rated !== 'N/A') ? '<div class="certs">' + (om && om.Rated && om.Rated !== 'N/A' ? '<span><b>' + e(om.Rated) + '</b><small>US</small></span>' : '') + certs.filter((c) => !(om && c.c === 'US')).slice(0, 12).map((c) => '<span><b>' + e(c.r) + '</b><small>' + e(c.c) + '</small></span>').join('') + '</div>' : '<p class="muted small">' + (k.tmdb || k.omdb ? 'No certifications listed.' : 'Add a free TMDB or OMDb key in You › Data sources to see age ratings by country.') + '</p>') +
      (tags.length ? '<h2 class="lbl">TAGS</h2><div class="tags">' + tags.map((t) => '<span>' + e(t) + '</span>').join('') + '</div>' : '') +
      '<div class="facts">' + (om ? fact('Awards', om.Awards) + fact('Box office', om.BoxOffice) + fact('Runtime', om.Runtime) + fact('Released', om.Released) + fact('Writers', om.Writer) + fact('Languages', om.Language) + fact('Country', om.Country) : '') + (tm ? fact('Status', tm.status) : '') + '</div>' +
      '<h2 class="lbl acc">PARENTS GUIDE</h2>' +
      '<p class="muted small">IMDb keeps the community parents guide. Nox can open it, or ask the AI for a quick estimate.</p>' +
      '<div class="row gap wrap">' + (id ? '<button class="btn line" data-url="https://www.imdb.com/title/' + id + '/parentalguide">Open IMDb parents guide</button>' : '') + '<button class="btn line" id="pgai">' + H.ic('spark', 14) + 'AI content notes</button></div><div id="pgbox"></div>' +
      (om && om.Plot && om.Plot !== 'N/A' ? '<h2 class="lbl">IMDB PLOT</h2>' + U.para(om.Plot) : '');
    box.onclick = (ev) => {
      const u = ev.target.closest('[data-url]'); if (u) { H.native ? H.native.openUrl(u.dataset.url) : open(u.dataset.url); return; }
      if (ev.target.closest('#pgai')) notes();
    };
    async function notes() {
      const b = box.querySelector('#pgbox');
      b.innerHTML = U.spinner('Estimating');
      try {
        const r = await H.ai.json({ system: 'You estimate parental content for films and series from general knowledge. JSON {"items":[{"area":"Violence|Language|Sex and nudity|Frightening scenes|Alcohol, drugs and smoking","level":"None|Mild|Moderate|Severe","note":"one short spoiler-free line"}],"age":"suggested minimum age as a number"}. If unsure, say so in the note.', messages: [{ role: 'user', content: meta.name + ' (' + U.year(meta) + ', ' + meta.type + '). ' + (om && om.Rated ? 'Rated ' + om.Rated + '. ' : '') + (meta.description || '').slice(0, 600) }], max: 500 });
        const lv = { None: 0, Mild: 1, Moderate: 2, Severe: 3 };
        b.innerHTML = '<div class="pg-ai"><div class="lbl">AI ESTIMATE · NOT AN OFFICIAL RATING' + (r.age ? ' · SUGGESTED ' + e(r.age) + '+' : '') + '</div>' + (r.items || []).map((x) => '<div class="pg-row"><span>' + e(x.area) + '</span><i>' + [1, 2, 3].map((n) => '<s class="' + (n <= (lv[x.level] || 0) ? 'on' : '') + '"></s>').join('') + '</i><b>' + e(x.level) + '</b><small>' + e(x.note || '') + '</small></div>').join('') + '</div>';
      } catch (err) { b.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
    }
  };

  /** Season overview from TMDB, shown under the season picker. */
  X.seasonOverview = async (meta, n) => {
    const t = await X.tmdb(meta).catch(() => null);
    const s = t && (t.seasons || []).find((x) => x.n === n);
    return s && s.overview ? s.overview : '';
  };

  H.screens.datakeys = {
    render(el) {
      const k = keys();
      el.innerHTML = U.head('DATA SOURCES', { back: true }) + '<div class="pad"><p class="muted">Optional free keys that add IMDb ratings and votes, age certifications, tags and season summaries. Keys stay on this phone.</p>' +
        '<div class="aik"><b class="aik-n">OMDb</b><small class="aik-s">IMDb rating, votes, awards, rated</small><label class="vh" for="om">OMDb key</label><input id="om" class="field" type="password" autocomplete="off" placeholder="' + (k.omdb ? 'Key saved, paste to replace' : 'Paste OMDb key') + '"></div>' +
        '<div class="aik"><b class="aik-n">TMDB</b><small class="aik-s">Certifications by country, tags, season summaries</small><label class="vh" for="tm">TMDB key</label><input id="tm" class="field" type="password" autocomplete="off" placeholder="' + (k.tmdb ? 'Key saved, paste to replace' : 'Paste TMDB API key (v3)') + '"></div>' +
        '<div class="row gap wrap"><button class="btn primary" id="dks">Save</button>' + (k.omdb || k.tmdb ? '<button class="btn line" id="dkc">Remove keys</button>' : '') + '</div>' +
        '<h2 class="lbl">POSTER SEARCH</h2>' + U.toggle('gi', H.ls.get('gimg', true), 'Include Google Images', 'Read quietly from Google\'s image page, like Sumi does for book covers') +
        '<p class="muted small">Free keys: omdbapi.com and themoviedb.org. Wikipedia, Wikidata and Cinemeta need no key.</p></div>';
      el.querySelector('#dks').onclick = () => { const n = keys(); const o = el.querySelector('#om').value.trim(), t = el.querySelector('#tm').value.trim(); if (o) n.omdb = o; if (t) n.tmdb = t; H.ls.set('dataKeys', n); H.kv.clearPrefix('c:omdb'); H.kv.clearPrefix('c:tmdb'); H.toast('Saved'); H.reload(); };
      const c = el.querySelector('#dkc'); if (c) c.onclick = () => { H.ls.set('dataKeys', {}); H.reload(); };
      el.querySelector('#gi').onchange = (ev) => H.ls.set('gimg', ev.target.checked);
    },
  };
})();
