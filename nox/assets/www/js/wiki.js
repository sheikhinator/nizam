/* Wikipedia and Wikidata: plot, full credits, people's biographies and filmographies. */
(function () {
  const H = window.H;
  const W = (H.wiki = {});
  const WD = 'https://www.wikidata.org/w/api.php';
  const WP = 'https://en.wikipedia.org/w/api.php';
  const MONTH = 30 * 24 * 3600e3;
  const enc = encodeURIComponent;
  const UA = { 'Api-User-Agent': 'Nox/1.0 (Android video app)' };

  const get = (url) => H.json(url, { headers: UA, timeout: 20000 });
  const img = (file, w = 400) => (file ? 'https://commons.wikimedia.org/wiki/Special:FilePath/' + enc(file) + '?width=' + w : '');
  W.img = img;

  async function entities(ids, props) {
    const out = {};
    for (let i = 0; i < ids.length; i += 50) {
      const chunk = ids.slice(i, i + 50);
      const r = await get(WD + '?action=wbgetentities&format=json&origin=*&languages=en&sitefilter=enwiki&props=' + (props || 'labels|descriptions') + '&ids=' + chunk.join('|'));
      Object.assign(out, r.entities || {});
    }
    return out;
  }
  const label = (e) => (e && e.labels && e.labels.en && e.labels.en.value) || '';
  const claimIds = (e, p) => ((e.claims && e.claims[p]) || []).map((c) => c.mainsnak && c.mainsnak.datavalue && c.mainsnak.datavalue.value && c.mainsnak.datavalue.value.id).filter(Boolean);
  const claimVal = (e, p) => { const c = e.claims && e.claims[p] && e.claims[p][0]; return c && c.mainsnak && c.mainsnak.datavalue && c.mainsnak.datavalue.value; };
  const year = (t) => (t && t.time ? t.time.slice(1, 5) : '');
  const date = (t) => {
    if (!t || !t.time) return '';
    const [y, m, d] = t.time.slice(1, 11).split('-');
    if (t.precision < 11 || m === '00') return y;
    return new Date(Date.UTC(+y, +m - 1, +d)).toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric', timeZone: 'UTC' });
  };

  /** Finds the Wikidata item: by IMDb id first, then by name and year. */
  async function findItem(meta) {
    if (meta.imdb_id || /^tt\d+/.test(meta.id)) {
      const tt = meta.imdb_id || meta.id.split(':')[0];
      const r = await get(WD + '?action=query&list=search&format=json&origin=*&srlimit=1&srsearch=' + enc('haswbstatement:P345=' + tt));
      const hit = r.query && r.query.search && r.query.search[0];
      if (hit) return hit.title;
    }
    const y = parseInt(meta.releaseInfo || meta.year, 10);
    const s = await get(WP + '?action=query&list=search&format=json&origin=*&srlimit=5&srsearch=' + enc(meta.name + ' ' + (y || '') + (meta.type === 'series' ? ' television series' : ' film')));
    const want = meta.name.toLowerCase().replace(/[^a-z0-9]/g, '');
    const hit = ((s.query && s.query.search) || []).find((x) => x.title.toLowerCase().replace(/\(.*\)/, '').replace(/[^a-z0-9]/g, '') === want) || ((s.query && s.query.search) || [])[0];
    if (!hit) return null;
    const p = await get(WP + '?action=query&prop=pageprops&format=json&origin=*&redirects=1&titles=' + enc(hit.title));
    const pg = Object.values((p.query && p.query.pages) || {})[0];
    return pg && pg.pageprops && pg.pageprops.wikibase_item;
  }

  async function plot(title) {
    const s = await get(WP + '?action=parse&prop=sections&format=json&origin=*&redirects=1&page=' + enc(title));
    const secs = (s.parse && s.parse.sections) || [];
    const sec = secs.find((x) => /^(plot|synopsis|premise|plot summary|summary|story)$/i.test(x.line)) || secs.find((x) => /plot|synopsis|premise/i.test(x.line));
    if (!sec) return '';
    const t = await get(WP + '?action=parse&prop=text&format=json&origin=*&redirects=1&disablelimitreport=1&section=' + sec.index + '&page=' + enc(title));
    const html = (t.parse && t.parse.text && t.parse.text['*']) || '';
    const d = document.createElement('div');
    d.innerHTML = html.replace(/<sup[\s\S]*?<\/sup>/g, '');
    d.querySelectorAll('.mw-editsection, h2, h3, style, table, .hatnote, .reference').forEach((n) => n.remove());
    return Array.from(d.querySelectorAll('p')).map((p) => p.textContent.trim()).filter(Boolean).join('\n\n');
  }

  async function summary(title) {
    try {
      const r = await get('https://en.wikipedia.org/api/rest_v1/page/summary/' + enc(title.replace(/ /g, '_')));
      return { extract: r.extract || '', thumb: (r.originalimage && r.originalimage.source) || (r.thumbnail && r.thumbnail.source) || '', url: r.content_urls && r.content_urls.mobile && r.content_urls.mobile.page };
    } catch (e) { return { extract: '' }; }
  }

  /** Everything Wikipedia knows about a title. */
  W.title = (meta) => H.cached('wiki:t:' + meta.id.split(':')[0], MONTH, async () => {
    const q = await findItem(meta);
    if (!q) return { found: false };
    const ent = (await entities([q], 'labels|descriptions|claims|sitelinks'))[q];
    if (!ent) return { found: false };
    const roles = { director: 'P57', writer: 'P58', producer: 'P162', cast: 'P161', composer: 'P86', cinematography: 'P344', editor: 'P1040', studio: 'P272', distributor: 'P750', country: 'P495', language: 'P364', genre: 'P136', creator: 'P170', network: 'P449', awards: 'P166' };
    const need = new Set();
    Object.values(roles).forEach((p) => claimIds(ent, p).forEach((id) => need.add(id)));
    const ents = await entities(Array.from(need).slice(0, 150), 'labels|descriptions');
    const people = (p, n) => claimIds(ent, p).slice(0, n).map((id) => ({ id, name: label(ents[id]), desc: (ents[id] && ents[id].descriptions && ents[id].descriptions.en && ents[id].descriptions.en.value) || '' })).filter((x) => x.name);
    const wpTitle = ent.sitelinks && ent.sitelinks.enwiki && ent.sitelinks.enwiki.title;
    const [sum, pl] = await Promise.all([wpTitle ? summary(wpTitle) : { extract: '' }, wpTitle ? plot(wpTitle).catch(() => '') : '']);
    const money = (p) => { const v = claimVal(ent, p); return v && v.amount ? String(Math.round(Math.abs(Number(v.amount)))).replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (/Q4917/.test(v.unit) ? ' USD' : '') : ''; };
    const dur = claimVal(ent, 'P2047');
    return {
      found: true, qid: q, wikiTitle: wpTitle || '', url: sum.url || '',
      summary: sum.extract, plot: pl, image: sum.thumb,
      released: date(claimVal(ent, 'P577')), duration: dur && dur.amount ? Math.round(Math.abs(+dur.amount)) + ' min' : '',
      budget: money('P2130'), boxOffice: money('P2142'),
      director: people('P57', 6), writer: people('P58', 8), producer: people('P162', 10), cast: people('P161', 40),
      composer: people('P86', 4), cinematography: people('P344', 3), editor: people('P1040', 3), creator: people('P170', 4),
      studio: people('P272', 6), distributor: people('P750', 4), network: people('P449', 3), country: people('P495', 4), language: people('P364', 4),
      genre: people('P136', 6), awards: people('P166', 12),
    };
  });

  /** A person's biography and filmography. */
  W.person = (qid) => H.cached('wiki:p:' + qid, MONTH, async () => {
    const e = (await entities([qid], 'labels|descriptions|claims|sitelinks'))[qid];
    if (!e) throw new Error('Not found on Wikipedia');
    const placeIds = claimIds(e, 'P19').concat(claimIds(e, 'P20'), claimIds(e, 'P106').slice(0, 6), claimIds(e, 'P27').slice(0, 2), claimIds(e, 'P166').slice(0, 10));
    const ents = placeIds.length ? await entities(placeIds) : {};
    const names = (p, n) => claimIds(e, p).slice(0, n).map((id) => label(ents[id])).filter(Boolean);
    const wpTitle = e.sitelinks && e.sitelinks.enwiki && e.sitelinks.enwiki.title;
    let bio = '', sum = { extract: '' };
    if (wpTitle) {
      sum = await summary(wpTitle);
      try {
        const r = await get(WP + '?action=query&prop=extracts&explaintext=1&exsectionformat=plain&format=json&origin=*&redirects=1&titles=' + enc(wpTitle));
        const pg = Object.values((r.query && r.query.pages) || {})[0];
        bio = ((pg && pg.extract) || '').split(/\n\n(?:Filmography|Works cited|References|External links|See also)\n/)[0].slice(0, 9000);
      } catch (err) {}
    }
    const im = claimVal(e, 'P18');
    let films = [];
    try {
      const sparql = 'SELECT DISTINCT ?f ?fLabel ?d ?imdb ?role WHERE { { ?f wdt:P161 wd:' + qid + ' . BIND("Actor" AS ?role) } UNION { ?f wdt:P57 wd:' + qid + ' . BIND("Director" AS ?role) } UNION { ?f wdt:P162 wd:' + qid + ' . BIND("Producer" AS ?role) } UNION { ?f wdt:P58 wd:' + qid + ' . BIND("Writer" AS ?role) } OPTIONAL { ?f wdt:P577 ?d } OPTIONAL { ?f wdt:P345 ?imdb } SERVICE wikibase:label { bd:serviceParam wikibase:language "en". } } ORDER BY DESC(?d) LIMIT 120';
      const r = await get('https://query.wikidata.org/sparql?format=json&query=' + enc(sparql));
      const seen = {};
      (r.results.bindings || []).forEach((b) => {
        const id = b.f.value.split('/').pop();
        const y = b.d ? b.d.value.slice(0, 4) : '';
        if (seen[id]) { if (!seen[id].roles.includes(b.role.value)) seen[id].roles.push(b.role.value); return; }
        seen[id] = { q: id, name: b.fLabel.value, year: y, imdb: b.imdb ? b.imdb.value : '', roles: [b.role.value] };
        films.push(seen[id]);
      });
      films = films.filter((f) => !/^Q\d+$/.test(f.name));
    } catch (err) {}
    return {
      qid, name: label(e) || wpTitle, desc: (e.descriptions && e.descriptions.en && e.descriptions.en.value) || '',
      image: im ? img(im, 500) : sum.thumb || '', born: date(claimVal(e, 'P569')), died: date(claimVal(e, 'P570')),
      birthplace: names('P19', 1)[0] || '', deathplace: names('P20', 1)[0] || '', occupations: names('P106', 6), citizenship: names('P27', 2),
      awards: names('P166', 10), summary: sum.extract, bio, url: sum.url || '', films,
    };
  });

  /** Find a person's Wikidata id from a name (used for add-on cast lists). */
  W.personByName = (name) => H.cached('wiki:pn:' + name, MONTH, async () => {
    const r = await get(WD + '?action=wbsearchentities&format=json&origin=*&language=en&type=item&limit=5&search=' + enc(name));
    const hit = (r.search || []).find((s) => /actor|actress|director|producer|writer|filmmaker|screenwriter|composer|comedian|singer|model|presenter/i.test(s.description || '')) || (r.search || [])[0];
    return hit ? hit.id : null;
  });

  /** Poster candidates from Wikipedia and Wikimedia Commons. */
  W.posterSearch = async (q) => {
    const out = [];
    try {
      const r = await get('https://commons.wikimedia.org/w/api.php?action=query&format=json&origin=*&generator=search&gsrnamespace=6&gsrlimit=30&prop=imageinfo&iiprop=url|size&iiurlwidth=500&gsrsearch=' + enc(q));
      Object.values((r.query && r.query.pages) || {}).forEach((p) => {
        const ii = p.imageinfo && p.imageinfo[0];
        if (ii && ii.thumburl && ii.height >= ii.width * 1.05) out.push({ full: ii.url, thumb: ii.thumburl, src: 'Wikimedia' });
      });
    } catch (e) {}
    return out;
  };
})();
