/* Chat, library, gallery, add-ons, you (stats and settings), poster picker. */
(function () {
  const H = window.H, U = H.ui, A = H.addons, L = H.lib, e = H.esc;

  // =====================================================================  CHAT with a film or series
  H.screens.chat = {
    noNav: true,
    async render(el, p, alive) {
      el.innerHTML = U.head('', { back: true }) + U.spinner();
      const meta = await A.meta(p.type, p.id).catch(() => null) || (L.saved()[p.id]) || { id: p.id, type: p.type, name: 'This title' };
      if (!alive()) return;
      const key = 'chat:' + meta.id;
      let msgs = (await H.kv.get(key)) || [];
      let spoilers = H.ls.get('spoilers', false);
      let mode = 'guide', character = '';
      const up = L.watchedUpTo(meta);
      const where = up.done ? 'You have finished it.' : up.ep ? 'You are up to S' + up.ep.season + ' E' + up.ep.episode + '.' : up.frac > 0 ? 'You are ' + Math.round(up.frac * 100) + '% in.' : "You haven't started it.";
      el.innerHTML = '<header class="chat-h"><button class="icbtn" data-back aria-label="Back">' + H.ic('back') + '</button><div><b>' + e(meta.name) + '</b><small id="ctx">' + e(where) + '</small></div><button class="icbtn" id="cmenu" aria-label="Chat options">' + H.ic('more') + '</button></header>' +
        '<div class="chat-l" id="cl"></div>' +
        '<div class="chat-s" id="cs"></div>' +
        '<form class="chat-f" id="cf"><label class="vh" for="ci">Message</label><textarea id="ci" rows="1" class="field" placeholder="Ask about ' + e(meta.name) + '"></textarea><button class="btn primary" aria-label="Send">' + H.ic('fwd', 18) + '</button></form>';
      const list = el.querySelector('#cl');
      const sugg = el.querySelector('#cs');
      const ci = el.querySelector('#ci');
      const SUG = meta.type === 'series' ? ['What is it about, no spoilers?', "Who's who so far?", 'Is it worth watching?', 'Explain what just happened', 'Behind the scenes', 'Similar series'] : ['What is it about, no spoilers?', 'Explain the ending', 'Themes and meaning', 'Behind the scenes', "Who's in it?", 'Similar films'];
      const draw = () => {
        list.innerHTML = (msgs.length ? '' : '<div class="chat-intro"><div class="display sm">TALK TO ' + e(meta.name) + '</div><p class="muted">Ask anything. ' + (spoilers ? 'Spoilers are on.' : 'Spoilers are off, so answers stop where you are.') + '</p></div>') +
          msgs.map((m) => '<div class="msg ' + m.role + '">' + (m.role === 'assistant' ? U.md(m.content) : e(m.content)) + '</div>').join('');
        sugg.innerHTML = msgs.length > 2 ? '' : SUG.map((s) => '<button class="chip" data-s="' + e(s) + '">' + e(s) + '</button>').join('');
        list.scrollTop = list.scrollHeight;
      };
      draw();
      let wiki = null;
      H.wiki.title(meta).then((w) => (wiki = w)).catch(() => {});
      const system = () => {
        const parts = ['You are Nox, a warm, sharp film companion inside a streaming app. You are chatting with a viewer about "' + meta.name + '" (' + U.year(meta) + ', ' + (meta.type === 'series' ? 'TV series' : 'film') + ').'];
        if (mode === 'character' && character) parts.push('Stay in character as ' + character + ' from this story, speaking in their voice, but never invent facts that contradict the story.');
        parts.push('Facts: genres ' + (meta.genres || []).join(', ') + '; director ' + (meta.director || []).join(', ') + '; cast ' + (meta.cast || []).slice(0, 10).join(', ') + '.');
        if (meta.description) parts.push('Synopsis: ' + meta.description);
        if (wiki && wiki.summary) parts.push('Wikipedia summary: ' + wiki.summary.slice(0, 1500));
        if (spoilers || up.done) { if (wiki && wiki.plot) parts.push('Full plot (you may discuss it): ' + wiki.plot.slice(0, 6000)); }
        else {
          parts.push('SPOILER RULE: The viewer\'s position: ' + where + ' Never reveal events, twists, deaths or endings beyond that point, even if asked directly. If a question needs a spoiler, say so kindly and offer to answer once they turn spoilers on.');
          if (meta.type === 'series' && up.ep) parts.push('Episodes they have seen: ' + (meta.videos || []).filter((v) => v.season > 0 && (v.season < up.ep.season || (v.season === up.ep.season && v.episode <= up.ep.episode))).slice(-12).map((v) => 'S' + v.season + 'E' + v.episode + ' ' + (v.name || '') + ': ' + (v.overview || '')).join(' | ').slice(0, 5000));
        }
        parts.push('Answer in short paragraphs or a few bullets. Be specific and honest; if unsure, say so.');
        return parts.join('\n');
      };
      let ctl = null;
      const send = async (text) => {
        text = text.trim(); if (!text) return;
        if (!H.ai.ready()) { H.toast('Add an AI key in You › AI engine first'); H.go('ai'); return; }
        msgs.push({ role: 'user', content: text });
        msgs.push({ role: 'assistant', content: '' });
        draw();
        const bubble = list.lastElementChild;
        bubble.classList.add('typing');
        ctl = new AbortController();
        try {
          await H.ai.stream({ system: system(), messages: msgs.slice(-13, -1), max: 900, temp: 0.7 }, (d, full) => { msgs[msgs.length - 1].content = full; bubble.innerHTML = U.md(full); list.scrollTop = list.scrollHeight; }, ctl.signal);
        } catch (err) {
          if (!msgs[msgs.length - 1].content) msgs[msgs.length - 1].content = '_' + err.message + '_';
        }
        bubble.classList.remove('typing');
        bubble.innerHTML = U.md(msgs[msgs.length - 1].content);
        H.kv.set(key, msgs.slice(-60));
      };
      el.querySelector('#cf').onsubmit = (ev) => { ev.preventDefault(); const t = ci.value; ci.value = ''; ci.style.height = ''; send(t); };
      ci.oninput = () => { ci.style.height = ''; ci.style.height = Math.min(120, ci.scrollHeight) + 'px'; };
      sugg.onclick = (ev) => { const b = ev.target.closest('[data-s]'); if (b) send(b.dataset.s); };
      el.querySelector('#cmenu').onclick = () => {
        const s = H.sheet('<h3 class="sh-title">Chat options</h3>' + U.toggle('sp', spoilers, 'Spoilers', spoilers ? 'The AI may discuss the whole story' : 'The AI stops where you are') +
          '<div class="menu"><button class="menu-item" data-m="guide">' + (mode === 'guide' ? H.ic('check', 18) : H.ic('chat', 18)) + '<span>Talk to the film itself</span></button><button class="menu-item" data-m="char">' + (mode === 'character' ? H.ic('check', 18) : H.ic('chat', 18)) + '<span>Talk to a character' + (character ? ': ' + e(character) : '') + '</span></button><button class="menu-item" data-m="clear">' + H.ic('trash', 18) + '<span>Clear this chat</span></button></div>');
        s.el.querySelector('#sp').onchange = (ev) => { spoilers = ev.target.checked; H.ls.set('spoilers', spoilers); s.close(); draw(); };
        s.el.onclick = async (ev) => {
          const b = ev.target.closest('[data-m]'); if (!b) return; s.close();
          if (b.dataset.m === 'guide') { mode = 'guide'; H.toast('Talking to the film'); }
          if (b.dataset.m === 'char') { const c = await H.prompt('Which character?', character, 'e.g. the detective'); if (c) { mode = 'character'; character = c.trim(); H.toast('Talking to ' + character); } }
          if (b.dataset.m === 'clear') { msgs = []; H.kv.del(key); draw(); }
        };
      };
      return () => { if (ctl) ctl.abort(); };
    },
  };

  // =====================================================================  LIBRARY grid
  H.screens.library = {
    render(el, p) {
      const f = Object.assign({ show: 'all', sort: 'added' }, H.ls.get('libF', {}), p);
      const saved = Object.values(L.saved());
      const dls = Object.values(L.downloads()).filter((x) => x.state === 'done');
      const dlIds = new Set(dls.map((x) => x.metaId));
      const cont = L.continueList();
      const lastW = {}; L.history().forEach((h) => (lastW[h.id] = Math.max(lastW[h.id] || 0, h.at)));
      let items = saved.slice();
      dls.forEach((x) => { if (!items.find((s) => s.id === x.metaId)) items.push({ id: x.metaId, type: x.type, name: x.name, poster: x.poster, releaseInfo: x.year, genres: x.genres, added: x.added }); });
      const counts = { all: items.length, movie: items.filter((x) => x.type === 'movie').length, series: items.filter((x) => x.type === 'series').length, dl: items.filter((x) => dlIds.has(x.id)).length, watched: items.filter((x) => x.watched).length, list: items.filter((x) => !x.watched).length };
      if (f.show === 'movie' || f.show === 'series') items = items.filter((x) => x.type === f.show);
      if (f.show === 'dl') items = items.filter((x) => dlIds.has(x.id));
      if (f.show === 'watched') items = items.filter((x) => x.watched);
      if (f.show === 'list') items = items.filter((x) => !x.watched);
      const sorters = { added: (a, b) => (b.added || 0) - (a.added || 0), title: (a, b) => a.name.localeCompare(b.name), year: (a, b) => (parseInt(b.releaseInfo, 10) || 0) - (parseInt(a.releaseInfo, 10) || 0), watched: (a, b) => (lastW[b.id] || 0) - (lastW[a.id] || 0) };
      items.sort(sorters[f.sort] || sorters.added);
      const sortName = { added: 'Recently added', title: 'Title A to Z', year: 'Newest first', watched: 'Last watched' };
      el.innerHTML = '<div class="pad top"><div class="bar"><h1 class="big">LIBRARY</h1><button class="icbtn line" id="lsort" aria-label="Sort">' + H.ic('sort', 18) + '</button></div>' +
        '<div class="lib-count"><span class="display">' + H.num(counts.all) + '</span><small>TITLES · ' + counts.movie + ' FILMS · ' + counts.series + ' SERIES</small></div>' +
        U.chips([['all', 'All'], ['list', 'To watch'], ['movie', 'Films'], ['series', 'Series'], ['dl', 'Downloaded'], ['watched', 'Watched']], f.show, 'show') +
        '</div>' +
        (cont.length && f.show === 'all' ? '<section class="sec"><div class="sec-h"><h2 class="lbl acc">CONTINUE</h2></div><div class="strip">' + cont.slice(0, 12).map((c) => U.poster({ id: c.metaId, type: c.type, name: c.name, poster: c.poster }, { progress: c.t / c.d, sub: c.ep ? 'S' + c.ep.s + ' E' + c.ep.e : H.mins(c.d - c.t) + ' left' })).join('') + '</div></section>' : '') +
        '<div class="pad"><div class="lbl">' + e(sortName[f.sort].toUpperCase()) + ' · ' + items.length + '</div>' + (items.length ? U.grid(items, { badgeFor: (m) => (dlIds.has(m.id) ? '↓' : m.watched ? '✓' : ''), subFor: (m) => U.year(m) + (m.type === 'series' ? ' · Series' : '') }) : U.empty('NOTHING YET', 'Tap Save on any title and it lands here.', '<button class="btn primary" data-go="discover">Discover</button>')) + '</div>';
      el.querySelector('[data-show]') && el.addEventListener('click', (ev) => { const b = ev.target.closest('[data-show]'); if (b) { H.ls.set('libF', { show: b.dataset.show, sort: f.sort }); H.replace('library', {}); } });
      el.querySelector('#lsort').onclick = () => {
        const s = H.sheet('<h3 class="sh-title">Sort by</h3><div class="menu">' + Object.entries(sortName).map(([k, l]) => '<button class="menu-item' + (f.sort === k ? ' on' : '') + '" data-sort="' + k + '"><span>' + l + '</span>' + (f.sort === k ? H.ic('check', 18) : '') + '</button>').join('') + '</div>');
        s.el.onclick = (ev) => { const b = ev.target.closest('[data-sort]'); if (b) { s.close(); H.ls.set('libF', { show: f.show, sort: b.dataset.sort }); H.replace('library', {}); } };
      };
    },
  };

  // long-press a poster anywhere: change poster, save, open
  let lpT, lpX, lpY;
  document.addEventListener('touchstart', (ev) => {
    const c = ev.target.closest('[data-long]'); if (!c) return;
    lpX = ev.touches[0].clientX; lpY = ev.touches[0].clientY;
    lpT = setTimeout(() => {
      c.dataset.held = '1';
      const [type, id] = c.dataset.open.split('|');
      const m = L.saved()[id] || { id, type, name: c.getAttribute('aria-label') || '', poster: (c.querySelector('img') || {}).src };
      const s = H.sheet('<h3 class="sh-title">' + e(m.name) + '</h3><div class="menu"><button class="menu-item" data-m="poster">' + H.ic('image', 18) + '<span>Change poster</span></button><button class="menu-item" data-m="open">' + H.ic('film', 18) + '<span>Open</span></button>' + (L.isSaved(id) ? '<button class="menu-item" data-m="rm">' + H.ic('trash', 18) + '<span>Remove from Library</span></button>' : '') + '</div>');
      s.el.onclick = (e2) => { const b = e2.target.closest('[data-m]'); if (!b) return; s.close(); if (b.dataset.m === 'poster') H.posterPicker(m, null); if (b.dataset.m === 'open') H.go('details', { type, id }); if (b.dataset.m === 'rm') { L.unsave(id); H.reload(); } };
    }, 520);
  }, { passive: true });
  document.addEventListener('touchmove', (ev) => { if (lpT && (Math.abs(ev.touches[0].clientX - lpX) > 10 || Math.abs(ev.touches[0].clientY - lpY) > 10)) clearTimeout(lpT); }, { passive: true });
  document.addEventListener('touchend', () => clearTimeout(lpT));

  // =====================================================================  GALLERY (downloads, offline, compression)
  H.screens.gallery = {
    render(el) {
      const draw = () => {
        const d = Object.values(L.downloads()).sort((a, b) => (b.added || 0) - (a.added || 0));
        let stor = {}; try { stor = JSON.parse(H.native ? H.native.storage() : '{}'); } catch (err) {}
        const done = d.filter((x) => x.state === 'done');
        const busy = d.filter((x) => x.state !== 'done');
        const saved = d.reduce((a, x) => a + (x.saved || 0), 0);
        el.innerHTML = '<div class="pad top"><div class="bar"><h1 class="big">GALLERY</h1></div>' +
          '<div class="stat-row"><div><span class="display">' + H.num(done.length) + '</span><small>FILES</small></div><div><span class="display">' + e(H.bytes(stor.used || done.reduce((a, x) => a + (x.size || 0), 0))) + '</span><small>USED</small></div><div><span class="display">' + e(H.bytes(stor.free || 0)) + '</span><small>FREE</small></div></div>' +
          (saved > 0 ? '<p class="why">Compression has saved ' + e(H.bytes(saved)) + ' so far.</p>' : '') +
          '<p class="muted small">Kept inside Nox only. They never show in your phone\'s photo gallery, and they play without internet.</p></div>' +
          (busy.length ? '<div class="pad"><h2 class="lbl acc">DOWNLOADING</h2>' + busy.map(row).join('') + '</div>' : '') +
          '<div class="pad">' + (done.length ? '<h2 class="lbl">READY OFFLINE</h2>' + done.map(row).join('') : U.empty('EMPTY', 'Tap the download arrow next to a source to save it here. Direct links only.')) + '</div>';
      };
      const row = (x) => {
        const pct = x.total > 0 ? x.got / x.total : 0;
        const status = x.state === 'done' ? [x.quality, H.bytes(x.size), x.codec].filter(Boolean).join(' · ') : x.state === 'failed' ? 'Stopped: ' + (x.error || 'error') : x.state === 'paused' ? 'Paused · ' + H.bytes(x.got) + (x.total ? ' of ' + H.bytes(x.total) : '') : x.state === 'missing' ? 'File missing' : H.bytes(x.got) + (x.total ? ' of ' + H.bytes(x.total) : '') + (x.speed ? ' · ' + H.bytes(x.speed) + '/s' : '');
        return '<div class="gal" data-id="' + e(x.id) + '"><button class="gal-main" data-g="open"><img src="' + e(L.poster({ id: x.metaId, poster: x.poster, name: x.name }, x.ep ? x.ep.s : null)) + '" alt=""><span><b>' + e(x.name) + '</b>' + (x.ep ? '<small>S' + x.ep.s + ' · E' + x.ep.e + (x.ep.title ? ' · ' + e(x.ep.title) : '') + '</small>' : '') + '<small>' + e(status) + '</small>' +
          (x.state !== 'done' && x.state !== 'missing' ? '<i class="prog"><s style="width:' + Math.round(pct * 100) + '%"></s></i>' : '') + (x.compress ? '<small class="acc">Compressing to HEVC · ' + Math.round((x.compress.progress || 0) * 100) + '%</small><i class="prog"><s style="width:' + Math.round((x.compress.progress || 0) * 100) + '%"></s></i>' : '') + '</span></button>' +
          '<button class="icbtn" data-g="more" aria-label="Options">' + H.ic('more') + '</button></div>';
      };
      draw();
      const onDl = () => { if (H.top() && H.top().name === 'gallery' && !H.overlays.length) draw(); };
      document.addEventListener('nox-dl', onDl);
      el.onclick = (ev) => {
        const b = ev.target.closest('[data-g]'); if (!b) return;
        const x = L.downloads()[b.closest('[data-id]').dataset.id]; if (!x) return;
        if (b.dataset.g === 'open') {
          if (x.state === 'done') return H.player.play({ meta: { id: x.metaId, type: x.type, name: x.name, poster: x.poster, genres: x.genres }, ep: x.ep ? { id: x.ep.id, season: x.ep.s, episode: x.ep.e, name: x.ep.title } : null, local: x.file });
          if (x.state === 'paused' || x.state === 'failed') { L.resume(x.id); return; }
          if (x.state === 'running' || x.state === 'queued') { L.pause(x.id); return; }
        }
        galleryMenu(x);
      };
      return () => document.removeEventListener('nox-dl', onDl);
    },
  };
  function galleryMenu(x) {
    const caps = (() => { try { return JSON.parse(H.native.codecs()); } catch (err) { return {}; } })();
    const s = H.sheet('<h3 class="sh-title">' + e(x.name) + '</h3><p class="sh-text">' + e([x.quality, H.bytes(x.size || x.got), x.codec, x.source].filter(Boolean).join(' · ')) + '</p><div class="menu">' +
      (x.state === 'done' ? '<button class="menu-item" data-m="play">' + H.ic('play', 18) + '<span>Play offline</span></button>' : '') +
      (x.state === 'done' && !x.compress ? '<button class="menu-item" data-m="compress">' + H.ic('compress', 18) + '<span>Compress to ' + (caps.hevcEncode ? 'HEVC (H.265)' : 'a smaller file') + '</span><small>Replaces this copy when done</small></button>' : '') +
      (x.compress ? '<button class="menu-item" data-m="cstop">' + H.ic('x', 18) + '<span>Stop compressing</span><small>Your original stays</small></button>' : '') +
      (x.state === 'paused' || x.state === 'failed' ? '<button class="menu-item" data-m="resume">' + H.ic('down', 18) + '<span>Resume download</span></button>' : '') +
      (x.state === 'running' || x.state === 'queued' ? '<button class="menu-item" data-m="pause">' + H.ic('pause', 18) + '<span>Pause</span></button>' : '') +
      '<button class="menu-item" data-m="poster">' + H.ic('image', 18) + '<span>Change poster</span></button>' +
      '<button class="menu-item" data-m="details">' + H.ic('film', 18) + '<span>Open details</span></button>' +
      '<button class="menu-item danger" data-m="del">' + H.ic('trash', 18) + '<span>Delete from Gallery</span></button></div>');
    s.el.onclick = async (ev) => {
      const b = ev.target.closest('[data-m]'); if (!b) return; s.close();
      const m = b.dataset.m;
      if (m === 'play') H.player.play({ meta: { id: x.metaId, type: x.type, name: x.name, poster: x.poster, genres: x.genres }, ep: x.ep ? { id: x.ep.id, season: x.ep.s, episode: x.ep.e, name: x.ep.title } : null, local: x.file });
      if (m === 'resume') L.resume(x.id);
      if (m === 'pause') L.pause(x.id);
      if (m === 'cstop') H.native.cancelCompress();
      if (m === 'details') H.go('details', { type: x.type, id: x.metaId });
      if (m === 'poster') H.posterPicker({ id: x.metaId, type: x.type, name: x.name, poster: x.poster }, x.ep ? x.ep.s : null);
      if (m === 'del') { if (await H.confirm('Delete ' + x.name + '?', 'The file is removed from your phone.', 'Delete', true)) { L.removeDownload(x.id); H.reload(); } }
      if (m === 'compress') compressSheet(x, caps);
    };
  }
  function compressSheet(x, caps) {
    const size = x.size || 0;
    const opts = [['small', 'Smallest', 0.3], ['balanced', 'Balanced', 0.45], ['high', 'Best picture', 0.65]];
    const s = H.sheet('<h3 class="sh-title">Compress ' + e(x.name) + '</h3><p class="sh-text">' + (caps.hevcEncode ? 'Re-encodes to HEVC (H.265) on your phone\'s own chip.' : 'Your phone has no HEVC encoder, so this uses H.264.') + ' It can take as long as the film runs, and works best on charge. Your original is deleted only after the new copy is checked.</p><div class="menu">' +
      opts.map(([k, l, f]) => '<button class="menu-item" data-q="' + k + '"><span>' + l + '</span><small>about ' + H.bytes(size * f) + ', saves ' + H.bytes(size * (1 - f)) + '</small></button>').join('') + '</div><p class="muted small">Sizes are estimates. If the result isn\'t smaller, your original is kept.</p>');
    s.el.onclick = (ev) => {
      const b = ev.target.closest('[data-q]'); if (!b) return; s.close();
      const d = L.downloads(); d[x.id].compress = { progress: 0 }; L.saveDownloads(d);
      H.native.compress(x.id, x.file, b.dataset.q);
      H.toast('Compressing. You can keep using Nox.');
      H.reload();
    };
  }

  // =====================================================================  ADD-ONS
  H.screens.addons = {
    render(el) {
      const list = A.list();
      el.innerHTML = '<div class="pad top"><h1 class="big">ADD-ONS</h1><p class="muted">Works with any add-on built on the open Stremio add-on protocol. Paste its manifest.json link or a stremio:// link.</p>' +
        '<form id="af" class="ad-form"><label class="lbl acc" for="aurl">INSTALL BY LINK</label><div class="row gap"><input id="aurl" class="field" inputmode="url" autocomplete="off" placeholder="https://…/manifest.json"><button class="btn primary" id="ab">Install</button></div><p class="err" id="aerr" role="alert"></p></form>' +
        '<h2 class="lbl">INSTALLED · ' + list.length + '</h2>' +
        list.map((a, i) => '<div class="ad" data-url="' + e(a.transportUrl) + '"><button class="ad-main" data-a="info"><b>' + e(a.manifest.name) + (a.builtin ? ' <em>Built in</em>' : '') + '</b><small>' + e(A.provides(a.manifest).join(' · ') + (a.manifest.version ? ' · v' + a.manifest.version : '')) + '</small></button>' +
          '<label class="sw"><span class="vh">' + e(a.manifest.name) + ' on</span><input type="checkbox" data-a="toggle"' + (a.enabled ? ' checked' : '') + '><i aria-hidden="true"></i></label></div>').join('') +
        '<p class="muted small">The order here is the order sources and details are asked for. Open an add-on to move or remove it.</p></div>';
      const form = el.querySelector('#af');
      form.onsubmit = async (ev) => {
        ev.preventDefault();
        const err = el.querySelector('#aerr'), btn = el.querySelector('#ab');
        err.textContent = ''; btn.disabled = true; btn.textContent = 'Checking';
        try { const a = await A.install(el.querySelector('#aurl').value); H.toast(a.manifest.name + ' installed'); H.reload(); }
        catch (x) { err.textContent = x.message; btn.disabled = false; btn.textContent = 'Install'; }
      };
      el.querySelectorAll('[data-a=toggle]').forEach((c) => (c.onchange = () => { A.toggle(c.closest('[data-url]').dataset.url, c.checked); H.toast(c.checked ? 'On' : 'Off'); }));
      el.onclick = (ev) => {
        const b = ev.target.closest('[data-a=info]'); if (!b) return;
        const url = b.closest('[data-url]').dataset.url;
        const a = A.list().find((x) => x.transportUrl === url);
        const m = a.manifest;
        const s = H.sheet('<h3 class="sh-title big">' + e(m.name) + '</h3><p class="sh-text">' + e(m.description || '') + '</p>' +
          '<div class="facts"><div class="fact"><span>Provides</span><b>' + e(A.provides(m).join(', ') || '—') + '</b></div><div class="fact"><span>Types</span><b>' + e((m.types || []).join(', ')) + '</b></div><div class="fact"><span>Version</span><b>' + e(m.version || '') + '</b></div>' + (a.builtin ? '' : '<div class="fact"><span>Link</span><b class="brk">' + e(url) + '</b></div>') + '</div>' +
          ((m.catalogs || []).length ? '<div class="lbl">CATALOGS</div><p class="muted">' + m.catalogs.map((c) => e((c.name || c.id) + ' (' + c.type + ')')).join(' · ') + '</p>' : '') +
          '<div class="row gap wrap"><button class="btn line" data-x="up">Move up</button><button class="btn line" data-x="down">Move down</button>' + (m.behaviorHints && m.behaviorHints.configurable && !a.builtin ? '<button class="btn line" data-x="conf">Configure</button>' : '') + (a.builtin ? '' : '<button class="btn danger" data-x="rm">Remove</button>') + '</div>', { tall: true });
        s.el.onclick = async (e2) => {
          const x = e2.target.closest('[data-x]'); if (!x) return;
          if (x.dataset.x === 'up' || x.dataset.x === 'down') { A.move(url, x.dataset.x === 'up' ? -1 : 1); s.close(); H.reload(); }
          if (x.dataset.x === 'conf') H.native && H.native.openUrl(url.replace(/manifest\.json$/, 'configure'));
          if (x.dataset.x === 'rm' && (await H.confirm('Remove ' + m.name + '?', '', 'Remove', true))) { A.remove(url); s.close(); H.reload(); }
        };
      };
    },
  };

  // =====================================================================  YOU: stats overview and settings
  H.screens.you = {
    render(el) {
      const s = L.stats();
      const hours = s.sec / 3600;
      el.innerHTML = '<div class="pad top"><h1 class="big">YOU</h1>' +
        '<button class="you-stats" data-go="stats"><span class="display xl">' + (hours >= 10 ? Math.round(hours) : hours.toFixed(1)) + '</span><span class="lbl acc">HOURS WATCHED</span><span class="you-sub">' + s.titles + ' titles · ' + s.streak + ' day streak · top genre ' + e((s.genres[0] || ['none yet'])[0]) + '</span>' + H.ic('fwd', 18) + '</button>' +
        '<div class="menu">' +
        '<button class="menu-item" data-go="stats">' + H.ic('speed', 18) + '<span>Watch stats</span><small>Hours, genres, actors, your taste</small></button>' +
        '<button class="menu-item" data-go="ai">' + H.ic('spark', 18) + '<span>AI engine</span><small>' + (H.ai.ready() ? 'On · ' + e(H.ai.order().map((id) => H.ai.PROVIDERS[id].name).join(' › ')) : 'Add a Groq, Gemini or OpenRouter key') + '</small></button>' +
        '<button class="menu-item" data-go="datakeys">' + H.ic('globe', 18) + '<span>Data sources</span><small>IMDb ratings, certifications, tags, Google Images</small></button>' +
        '<button class="menu-item" data-go="playback">' + H.ic('sub', 18) + '<span>Playback and subtitles</span><small>Quality, subtitle language, translation</small></button>' +
        '<button class="menu-item" data-go="icons">' + H.ic('image', 18) + '<span>App icon</span><small>' + e((H.icons.current() || {}).name || 'Eclipse ring') + '</small></button>' +
        '<button class="menu-item" data-go="gallery">' + H.ic('down', 18) + '<span>Gallery and storage</span></button>' +
        '<button class="menu-item" data-go="addons">' + H.ic('globe', 18) + '<span>Add-ons</span></button>' +
        '<button class="menu-item" id="clr">' + H.ic('trash', 18) + '<span>Clear cached details</span><small>Downloads, library and chats stay</small></button>' +
        '</div><p class="muted small">Nox ' + e(H.native ? H.native.version() : 'web') + '. Ships only with legal add-ons: details, subtitles and public-domain films. What you add is up to you.</p></div>';
      el.querySelector('#clr').onclick = async () => { await H.kv.clearPrefix('c:'); H.toast('Cache cleared'); };
    },
  };

  H.screens.stats = {
    render(el) {
      const s = L.stats();
      const bars = (rows, max) => rows.map(([k, v]) => '<div class="hb"><span>' + e(k) + '</span><i><s style="width:' + Math.max(3, Math.round((v / max) * 100)) + '%"></s></i><b>' + e(H.mins(v)) + '</b></div>').join('');
      const days = ['M', 'T', 'W', 'T', 'F', 'S', 'S'];
      const wmax = Math.max(1, ...s.week);
      const hmax = Math.max(1, ...s.hours);
      const peak = s.hours.indexOf(Math.max(...s.hours));
      const today = new Date().getDay();
      el.innerHTML = U.head('STATS', { back: true }) + '<div class="pad">' +
        '<div class="stat-big"><span class="display xxl">' + Math.round(s.sec / 3600) + '</span><span class="lbl acc">HOURS</span></div>' +
        '<div class="stat-row"><div><span class="display">' + H.num(s.movies) + '</span><small>FILMS</small></div><div><span class="display">' + H.num(s.series) + '</span><small>SERIES</small></div><div><span class="display">' + H.num(s.streak) + '</span><small>DAY STREAK</small></div></div>' +
        '<h2 class="lbl">LAST 7 DAYS</h2><div class="vbars">' + s.week.map((v, i) => '<div><i style="height:' + Math.max(2, Math.round((v / wmax) * 100)) + '%"' + (i === 6 ? ' class="on"' : '') + '></i><small>' + 'SMTWTFS'[new Date(Date.now() - (6 - i) * 864e5).getDay()] + '</small></div>').join('') + '</div>' +
        (s.genres.length ? '<h2 class="lbl">TOP GENRES</h2>' + bars(s.genres.slice(0, 6), s.genres[0][1]) : '') +
        (s.cast.length ? '<h2 class="lbl">ACTORS YOU WATCH MOST</h2>' + s.cast.slice(0, 6).map(([k, v], i) => '<button class="idx" data-pname="' + e(k) + '"><span class="idx-n">' + H.num(i + 1) + '</span><span class="idx-t">' + e(k) + '</span><span class="idx-g">' + e(H.mins(v)) + '</span></button>').join('') : '') +
        (s.directors.length ? '<h2 class="lbl">DIRECTORS</h2>' + s.directors.slice(0, 4).map(([k, v], i) => '<button class="idx" data-pname="' + e(k) + '"><span class="idx-n">' + H.num(i + 1) + '</span><span class="idx-t">' + e(k) + '</span><span class="idx-g">' + e(H.mins(v)) + '</span></button>').join('') : '') +
        (s.top.length ? '<h2 class="lbl">MOST WATCHED</h2>' + s.top.map(([k, v], i) => '<div class="idx"><span class="idx-n">' + H.num(i + 1) + '</span><span class="idx-t">' + e(k) + '</span><span class="idx-g">' + e(H.mins(v)) + '</span></div>').join('') : '') +
        '<h2 class="lbl">WHEN YOU WATCH</h2><div class="vbars hours">' + s.hours.map((v, i) => '<div><i style="height:' + Math.max(2, Math.round((v / hmax) * 100)) + '%"' + (i === peak && v ? ' class="on"' : '') + '></i>' + (i % 6 === 0 ? '<small>' + i + '</small>' : '') + '</div>').join('') + '</div>' +
        '<h2 class="lbl acc">YOUR TASTE</h2><div id="taste">' + (s.sec ? '<button class="btn line" id="tb">' + H.ic('spark', 14) + 'Describe my taste</button>' : '<p class="muted">Watch a few titles and your taste profile appears here.</p>') + '</div></div>';
      const tb = el.querySelector('#tb');
      if (tb) tb.onclick = async () => {
        const box = el.querySelector('#taste'); box.innerHTML = U.spinner('Thinking');
        try {
          const t = await H.ai.complete({ system: 'Write a viewer taste profile for a streaming app: one bold short title line, then 3 short sentences about what they love and why, then a line "Try next:" with 3 real titles they probably have not seen. Warm, specific, no flattery.', messages: [{ role: 'user', content: 'Top genres: ' + s.genres.slice(0, 5).map((x) => x[0]).join(', ') + '. Actors: ' + s.cast.slice(0, 5).map((x) => x[0]).join(', ') + '. Directors: ' + s.directors.slice(0, 3).map((x) => x[0]).join(', ') + '. Most watched: ' + s.top.map((x) => x[0]).join(', ') + '. Peak hour: ' + peak + ':00.' }], max: 400 });
          box.innerHTML = '<div class="ai-note">' + U.md(t) + '</div>';
        } catch (err) { box.innerHTML = '<div class="banner">' + e(err.message) + '</div>'; }
      };
    },
  };

  // =====================================================================  AI ENGINE settings
  H.screens.ai = {
    render(el) {
      const c = H.ai.cfg();
      const st = (id) => { const s = H.ai.stat(id); if (!c.keys[id]) return 'No key'; if (s.until > Date.now()) return 'Resting after errors'; return s.lat ? s.lat + ' ms average' : 'Not tested yet'; };
      el.innerHTML = U.head('AI ENGINE', { back: true }) + '<div class="pad"><p class="muted">Add your own free keys. Nox times every answer and always asks the fastest healthy one first, falling back to the others if one fails. Keys stay on this phone.</p>' +
        H.ai.ids.map((id) => '<div class="aik"><div class="row between"><b class="aik-n">' + e(H.ai.PROVIDERS[id].name) + '</b><small class="aik-s">' + e(st(id)) + '</small></div>' +
          '<label class="vh" for="k-' + id + '">' + e(H.ai.PROVIDERS[id].name) + ' key</label><input id="k-' + id + '" class="field" type="password" autocomplete="off" spellcheck="false" placeholder="' + (c.keys[id] ? 'Key saved, paste to replace' : 'Paste API key') + '">' +
          '<div class="row between"><button class="link" data-model="' + id + '">Model: ' + e(H.ai.model(id)) + '</button>' + (c.keys[id] ? '<button class="link" data-rm="' + id + '">Remove key</button>' : '') + '</div></div>').join('') +
        '<h2 class="lbl">ORDER</h2>' + U.chips([['auto', 'Fastest first']].concat(H.ai.ids.map((id) => [id, H.ai.PROVIDERS[id].name + ' first'])), c.pref, 'pref') +
        '<div class="row gap wrap" style="margin-top:16px"><button class="btn primary" id="aisave">Save keys</button><button class="btn line" id="aitest">Test speed</button></div><div id="tres"></div>' +
        '<p class="muted small">Free keys: console.groq.com, aistudio.google.com and openrouter.ai.</p></div>';
      el.querySelector('#aisave').onclick = () => { H.ai.ids.forEach((id) => { const v = el.querySelector('#k-' + id).value.trim(); if (v) H.ai.setKey(id, v); }); H.toast('Saved'); H.reload(); };
      el.querySelector('#aitest').onclick = async () => {
        H.ai.ids.forEach((id) => { const v = el.querySelector('#k-' + id).value.trim(); if (v) H.ai.setKey(id, v); });
        const box = el.querySelector('#tres'); box.innerHTML = U.spinner('Timing each provider');
        const r = await H.ai.test();
        box.innerHTML = '<div class="facts">' + Object.entries(r).map(([k, v]) => '<div class="fact"><span>' + e(H.ai.PROVIDERS[k].name) + '</span><b>' + e(v) + '</b></div>').join('') + '</div>';
      };
      el.onclick = async (ev) => {
        const p = ev.target.closest('[data-pref]'); if (p) { H.ai.setPref(p.dataset.pref); H.reload(); return; }
        const rm = ev.target.closest('[data-rm]'); if (rm) { H.ai.setKey(rm.dataset.rm, ''); H.reload(); return; }
        const m = ev.target.closest('[data-model]');
        if (m) {
          const id = m.dataset.model;
          if (!H.ai.key(id)) { H.toast('Save a key first'); return; }
          H.toast('Loading models');
          let list = []; try { list = await H.ai.models(id); } catch (err) { H.toast('Could not list models: ' + err.message); }
          const s = H.sheet('<h3 class="sh-title">' + e(H.ai.PROVIDERS[id].name) + ' model</h3><div class="menu">' + ['(default) ' + H.ai.PROVIDERS[id].def].concat(list.slice(0, 120)).map((x) => { const v = x.replace('(default) ', ''); return '<button class="menu-item' + (v === H.ai.model(id) ? ' on' : '') + '" data-v="' + e(v) + '"><span>' + e(x) + '</span></button>'; }).join('') + '</div>', { tall: true });
          s.el.onclick = (e2) => { const b = e2.target.closest('[data-v]'); if (b) { H.ai.setModel(id, b.dataset.v); s.close(); H.reload(); } };
        }
      };
    },
  };

  // =====================================================================  PLAYBACK settings
  H.screens.playback = {
    render(el) {
      const SUBL = [['eng', 'English'], ['urd', 'Urdu'], ['hin', 'Hindi'], ['ara', 'Arabic'], ['spa', 'Spanish'], ['fre', 'French'], ['ger', 'German'], ['tur', 'Turkish'], ['per', 'Persian']];
      const TR = [['', 'No translation'], ['Urdu', 'Urdu'], ['English', 'English'], ['Hindi', 'Hindi'], ['Arabic', 'Arabic'], ['Punjabi', 'Punjabi']];
      el.innerHTML = U.head('PLAYBACK', { back: true }) + '<div class="pad">' +
        '<h2 class="lbl">PREFERRED QUALITY</h2>' + U.chips([['4K', '4K'], ['1080', '1080p'], ['720', '720p'], ['480', '480p']], H.ls.get('prefQ', '1080'), 'pq') +
        '<h2 class="lbl">SUBTITLES</h2>' + U.toggle('as', H.ls.get('autoSubs', false), 'Turn subtitles on by themselves', 'In your language when a subtitles add-on has them') +
        U.chips(SUBL, H.ls.get('subLang', 'eng'), 'sl') +
        '<h2 class="lbl">TRANSLATE SUBTITLES WITH AI</h2>' + U.chips(TR, H.ls.get('autoTranslate', ''), 'tr') +
        '<p class="muted small">When on, subtitles are translated a few lines ahead as you watch, using your AI engine.</p>' +
        '<h2 class="lbl">STORY</h2>' + U.toggle('sp', H.ls.get('showPlots', false), 'Show full plots without asking', 'Wikipedia plots contain spoilers') +
        U.toggle('cs', H.ls.get('spoilers', false), 'Spoilers in chat', 'Off keeps the AI to what you have watched') + '</div>';
      el.onclick = (ev) => {
        const b = ev.target.closest('button'); if (!b) return;
        if (b.dataset.pq) { H.ls.set('prefQ', b.dataset.pq); H.reload(); }
        if (b.dataset.sl) { H.ls.set('subLang', b.dataset.sl); H.reload(); }
        if (b.dataset.tr !== undefined) { H.ls.set('autoTranslate', b.dataset.tr); if (b.dataset.tr) H.ls.set('autoSubs', true); H.reload(); }
      };
      el.querySelector('#as').onchange = (ev) => H.ls.set('autoSubs', ev.target.checked);
      el.querySelector('#sp').onchange = (ev) => H.ls.set('showPlots', ev.target.checked);
      el.querySelector('#cs').onchange = (ev) => H.ls.set('spoilers', ev.target.checked);
    },
  };

  // =====================================================================  POSTER PICKER (same grid idea as Sumi's covers)
  H.posterPicker = (meta, season) => {
    const key = L.posterKey(meta.id, season);
    const label = meta.name + (season != null ? ' season ' + season : '');
    const s = H.sheet('<h3 class="sh-title">Poster for ' + e(label) + '</h3>' +
      '<div class="row gap wrap"><button class="btn line" data-p="file">' + H.ic('image', 16) + 'From phone</button><button class="btn line" data-p="link">' + H.ic('link', 16) + 'From a link</button>' + (L.posters()[key] ? '<button class="btn line" data-p="reset">Reset</button>' : '') + '</div>' +
      '<form class="searchbox" id="pps"><label class="vh" for="ppq">Search posters</label><input id="ppq" class="field" value="' + e(label + ' poster') + '"><button class="btn primary" aria-label="Search">' + H.ic('search', 16) + '</button></form>' +
      '<div class="pgrid" id="pg">' + U.spinner('Finding posters') + '</div>', { tall: true });
    const grid = s.el.querySelector('#pg');
    let seen = new Set(), cells = [];
    const add = (arr) => {
      arr.forEach((x) => {
        if (!x || !x.thumb || seen.has(x.full)) return; seen.add(x.full);
        cells.push(x);
        const b = document.createElement('button');
        b.className = 'pg'; b.dataset.i = cells.length - 1;
        b.innerHTML = '<img loading="lazy" src="' + e(x.thumb) + '" alt=""><small>' + e(x.src) + '</small>';
        b.querySelector('img').onerror = () => b.remove();
        if (grid.querySelector('.loadrow')) grid.innerHTML = '';
        grid.appendChild(b);
      });
    };
    const search = (q) => {
      seen = new Set(); cells = []; grid.innerHTML = U.spinner('Finding posters');
      const jobs = [];
      if (/^tt\d+/.test(meta.id) && season == null) {
        const tt = meta.id.split(':')[0];
        add([{ full: 'https://images.metahub.space/poster/medium/' + tt + '/img', thumb: 'https://images.metahub.space/poster/small/' + tt + '/img', src: 'Original' }]);
      }
      if (meta.poster && season == null) add([{ full: meta.poster, thumb: meta.poster, src: 'Add-on' }]);
      if (H.ls.get('gimg', true)) jobs.push(H.googleImages(q).then((u) => add(u.map((x) => ({ full: x, thumb: x, src: 'Google' })))));
      jobs.push(H.wiki.posterSearch(q).then(add));
      jobs.push(H.json('https://api.openverse.org/v1/images/?page_size=30&mature=false&q=' + encodeURIComponent(q)).then((r) => add((r.results || []).filter((x) => !x.height || x.height >= x.width).map((x) => ({ full: x.url, thumb: x.thumbnail || x.url, src: 'Openverse' })))).catch(() => {}));
      jobs.push(H.wiki.title(meta).then((w) => { if (w.image) add([{ full: w.image, thumb: w.image, src: 'Wikipedia' }]); }).catch(() => {}));
      Promise.all(jobs.map((j) => j.catch(() => {}))).then(() => setTimeout(() => { if (!grid.querySelector('.pg')) grid.innerHTML = '<p class="muted">No posters found. Try other words, or pick one from your phone.</p>'; }, 2500));
    };
    search(label + ' poster');
    s.el.querySelector('#pps').onsubmit = (ev) => { ev.preventDefault(); search(s.el.querySelector('#ppq').value); };
    s.el.onclick = async (ev) => {
      const p = ev.target.closest('[data-p]');
      if (p && p.dataset.p === 'reset') { L.resetPoster(key); s.close(); H.toast('Original poster back'); H.reload(); return; }
      if (p && p.dataset.p === 'link') { const u = await H.prompt('Image link', '', 'https://…'); if (u) crop(u.trim(), true); return; }
      if (p && p.dataset.p === 'file') {
        const i = document.createElement('input'); i.type = 'file'; i.accept = 'image/*';
        i.onchange = () => { const f = i.files[0]; if (!f) return; const r = new FileReader(); r.onload = () => crop(r.result, false); r.readAsDataURL(f); };
        i.click(); return;
      }
      const c = ev.target.closest('.pg'); if (c) crop(cells[+c.dataset.i].full, true);
    };
    async function crop(src, remote) {
      let data = src;
      if (remote) { H.toast('Getting the image'); try { data = await H.dataUrl(src); } catch (err) { H.toast("Couldn't load that image"); return; } }
      cropper(data, (out) => { if (L.setPoster(key, out)) { s.close(); H.toast('New poster set'); H.reload(); } else H.toast('Posters save in the Nox app'); });
    }
  };

  /** Drag and pinch to frame the image in the 2:3 poster shape. */
  function cropper(data, done) {
    const s = H.sheet('<h3 class="sh-title">Frame the poster</h3><div class="crop" id="cr"><img id="ci2" src="' + e(data) + '" alt="" draggable="false"><span class="crop-f"></span></div><p class="muted small">Drag to move. Pinch to zoom.</p><div class="row gap"><button class="btn primary" id="cok">Use this</button><button class="btn ghost" id="cno">Cancel</button></div>', { tall: true });
    const box = s.el.querySelector('#cr'), img = s.el.querySelector('#ci2');
    let x = 0, y = 0, k = 1, base = 1;
    img.onload = () => {
      const W = box.clientWidth, Hh = box.clientHeight;
      base = Math.max(W / img.naturalWidth, Hh / img.naturalHeight);
      x = (W - img.naturalWidth * base) / 2; y = (Hh - img.naturalHeight * base) / 2; k = 1; apply();
    };
    const apply = () => { img.style.transform = 'translate(' + x + 'px,' + y + 'px) scale(' + base * k + ')'; };
    let pts = {}, last = null;
    box.addEventListener('touchstart', (ev) => { for (const t of ev.changedTouches) pts[t.identifier] = { x: t.clientX, y: t.clientY }; last = null; }, { passive: true });
    box.addEventListener('touchmove', (ev) => {
      const ts = Array.from(ev.touches);
      if (ts.length === 1) { const t = ts[0], p = pts[t.identifier]; if (p) { x += t.clientX - p.x; y += t.clientY - p.y; } }
      else if (ts.length >= 2) {
        const d = Math.hypot(ts[0].clientX - ts[1].clientX, ts[0].clientY - ts[1].clientY);
        if (last) { const nk = H.clamp(k * (d / last), 1, 5); const cx = (ts[0].clientX + ts[1].clientX) / 2 - box.getBoundingClientRect().left, cy = (ts[0].clientY + ts[1].clientY) / 2 - box.getBoundingClientRect().top; x = cx - ((cx - x) * nk) / k; y = cy - ((cy - y) * nk) / k; k = nk; }
        last = d;
      }
      for (const t of ts) pts[t.identifier] = { x: t.clientX, y: t.clientY };
      apply();
    }, { passive: true });
    box.addEventListener('touchend', (ev) => { for (const t of ev.changedTouches) delete pts[t.identifier]; last = null; });
    s.el.querySelector('#cno').onclick = () => s.close();
    s.el.querySelector('#cok').onclick = () => {
      const W = box.clientWidth, Hh = box.clientHeight;
      const c = document.createElement('canvas'); c.width = 600; c.height = 900;
      const g = c.getContext('2d');
      g.fillStyle = '#000'; g.fillRect(0, 0, 600, 900);
      const sc = 600 / W;
      g.drawImage(img, x * sc, y * sc, img.naturalWidth * base * k * sc, img.naturalHeight * base * k * sc);
      void Hh;
      let out;
      try { out = c.toDataURL('image/jpeg', 0.9); } catch (err) { H.toast("That image can't be cropped"); return; }
      s.close(); done(out);
    };
  }
})();
