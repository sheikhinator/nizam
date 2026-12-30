/* Built-in "Archive Films" add-on: public-domain feature films from the Internet Archive. */
(function () {
  const H = window.H;
  const AR = (H.archive = {});
  const SEARCH = 'https://archive.org/advancedsearch.php';

  function q(params) {
    return Object.entries(params).map(([k, v]) => (Array.isArray(v) ? v.map((x) => encodeURIComponent(k) + '=' + encodeURIComponent(x)).join('&') : encodeURIComponent(k) + '=' + encodeURIComponent(v))).join('&');
  }
  const clean = (s) => String(s || '').replace(/["\\():]/g, ' ').trim();
  const poster = (id) => 'https://archive.org/services/img/' + encodeURIComponent(id);

  function toMeta(d) {
    const year = d.year || (d.date ? String(d.date).slice(0, 4) : '');
    const subj = Array.isArray(d.subject) ? d.subject : d.subject ? String(d.subject).split(/[;,]/) : [];
    return {
      id: 'ia:' + d.identifier, type: 'movie', name: String(Array.isArray(d.title) ? d.title[0] : d.title || d.identifier),
      poster: poster(d.identifier), posterShape: 'poster', releaseInfo: String(year || ''),
      description: H.strip(Array.isArray(d.description) ? d.description[0] : d.description || '').slice(0, 600),
      genres: subj.map((x) => x.trim()).filter((x) => x && x.length < 24).slice(0, 4),
    };
  }

  async function catalog(extra) {
    const parts = ['collection:feature_films', 'mediatype:movies'];
    if (extra.search) parts.push('title:(' + clean(extra.search) + ')');
    if (extra.genre) parts.push('subject:(' + clean(extra.genre) + ')');
    const page = Math.floor((+extra.skip || 0) / 50) + 1;
    const url = SEARCH + '?' + q({ q: parts.join(' AND '), 'fl[]': ['identifier', 'title', 'year', 'date', 'description', 'subject'], 'sort[]': 'downloads desc', rows: 50, page, output: 'json' });
    const r = await H.json(url);
    return { metas: ((r.response && r.response.docs) || []).map(toMeta) };
  }

  async function metadata(id) {
    return H.cached('ia:md:' + id, 7 * 24 * 3600e3, () => H.json('https://archive.org/metadata/' + encodeURIComponent(id)));
  }

  function streamsFrom(id, md) {
    const files = (md && md.files) || [];
    const vids = files.filter((f) => /\.(mp4|m4v|webm)$/i.test(f.name || '') && !/\.ia\.mp4$/i.test(f.name || '') && (+f.size || 0) > 5e6);
    const pick = vids.length ? vids : files.filter((f) => /\.(mp4|m4v)$/i.test(f.name || ''));
    pick.sort((a, b) => (+b.size || 0) - (+a.size || 0));
    return pick.slice(0, 4).map((f) => {
      const h = +f.height || 0;
      const q = h >= 1000 ? '1080p' : h >= 700 ? '720p' : h >= 400 ? '480p' : (f.format || 'Video');
      return {
        name: 'Archive Films ' + q,
        title: (f.format || 'MP4') + (f.size ? ' · ' + H.bytes(+f.size) : '') + '\nPublic domain',
        url: 'https://archive.org/download/' + encodeURIComponent(id) + '/' + f.name.split('/').map(encodeURIComponent).join('/'),
        behaviorHints: { videoSize: +f.size || undefined, filename: f.name, notWebReady: false },
      };
    });
  }

  async function meta(id) {
    const ia = id.slice(3);
    const md = await metadata(ia);
    const m = md.metadata || {};
    const out = toMeta(Object.assign({ identifier: ia }, m));
    out.description = H.strip(Array.isArray(m.description) ? m.description.join('\n') : m.description || '');
    out.background = poster(ia);
    if (m.runtime) out.runtime = String(m.runtime);
    out.links = [];
    return { meta: out };
  }

  /** For a regular film id, look for the same film in the public-domain collection. */
  async function streamsForTitle(id) {
    const base = await H.addons.meta('movie', id).catch(() => null);
    if (!base || !base.name) return { streams: [] };
    const year = parseInt(base.releaseInfo || base.year, 10);
    if (year && year > 1980) return { streams: [] };
    const parts = ['collection:feature_films', 'mediatype:movies', 'title:("' + clean(base.name) + '")'];
    const url = SEARCH + '?' + q({ q: parts.join(' AND '), 'fl[]': ['identifier', 'title', 'year', 'date'], 'sort[]': 'downloads desc', rows: 5, output: 'json' });
    const r = await H.json(url);
    const docs = ((r.response && r.response.docs) || []).filter((d) => {
      const t = String(Array.isArray(d.title) ? d.title[0] : d.title || '').toLowerCase().replace(/[^a-z0-9]/g, '');
      const want = base.name.toLowerCase().replace(/[^a-z0-9]/g, '');
      const y = parseInt(d.year || String(d.date || '').slice(0, 4), 10);
      return t.startsWith(want) && (!year || !y || Math.abs(y - year) <= 1);
    });
    if (!docs.length) return { streams: [] };
    const md = await metadata(docs[0].identifier);
    return { streams: streamsFrom(docs[0].identifier, md) };
  }

  AR.handle = async (resource, type, id, extra) => {
    if (resource === 'catalog') return catalog(extra || {});
    if (resource === 'meta' && id.startsWith('ia:')) return meta(id);
    if (resource === 'stream') {
      if (id.startsWith('ia:')) return { streams: streamsFrom(id.slice(3), await metadata(id.slice(3))) };
      if (id.startsWith('tt') && type === 'movie') return streamsForTitle(id);
    }
    return {};
  };
})();
