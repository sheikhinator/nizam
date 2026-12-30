/* The Nox player: gestures, subtitles (with AI translation), speed, audio tracks, fit, resume, next episode. */
(function () {
  const H = window.H;
  const N = H.native;
  const P = (H.player = { open: false });
  let el, v, hls, st = {};

  // ---------- subtitles
  function parseTime(t) {
    const m = t.trim().replace(',', '.').match(/(?:(\d+):)?(\d+):(\d+(?:\.\d+)?)/);
    if (!m) return 0;
    return (+(m[1] || 0)) * 3600 + (+m[2]) * 60 + parseFloat(m[3]);
  }
  P.parseSubs = (txt) => {
    const out = [];
    txt = txt.replace(/\r/g, '').replace(/^\uFEFF/, '');
    txt.split(/\n\s*\n/).forEach((block) => {
      const lines = block.split('\n').filter((l) => l.trim() !== '');
      const i = lines.findIndex((l) => l.includes('-->'));
      if (i < 0) return;
      const [a, b] = lines[i].split('-->');
      const text = lines.slice(i + 1).join('\n').replace(/<[^>]+>/g, '').replace(/\{[^}]+\}/g, '').trim();
      if (text) out.push({ s: parseTime(a), e: parseTime(b.split(' ').filter(Boolean)[0] || b), text });
    });
    return out.sort((x, y) => x.s - y.s);
  };
  const LANGS = { eng: 'English', en: 'English', urd: 'Urdu', ur: 'Urdu', hin: 'Hindi', hi: 'Hindi', ara: 'Arabic', ar: 'Arabic', spa: 'Spanish', es: 'Spanish', fre: 'French', fra: 'French', fr: 'French', ger: 'German', deu: 'German', de: 'German', ita: 'Italian', it: 'Italian', por: 'Portuguese', pt: 'Portuguese', pob: 'Portuguese (BR)', tur: 'Turkish', tr: 'Turkish', rus: 'Russian', ru: 'Russian', chi: 'Chinese', zho: 'Chinese', zh: 'Chinese', jpn: 'Japanese', ja: 'Japanese', kor: 'Korean', ko: 'Korean', per: 'Persian', fas: 'Persian', ben: 'Bengali', ind: 'Indonesian', may: 'Malay', dut: 'Dutch', nld: 'Dutch', pol: 'Polish', swe: 'Swedish', gre: 'Greek', heb: 'Hebrew', vie: 'Vietnamese', tha: 'Thai', rum: 'Romanian', ron: 'Romanian' };
  P.langName = (c) => LANGS[String(c || '').toLowerCase()] || (c ? String(c).toUpperCase() : 'Unknown');

  function showCue() {
    const box = el.querySelector('.p-sub');
    const cues = st.cues;
    if (!cues || !cues.length) { box.textContent = ''; return; }
    const t = v.currentTime + (st.subDelay || 0);
    let lo = 0, hi = cues.length - 1, hit = -1;
    while (lo <= hi) { const m = (lo + hi) >> 1; if (cues[m].s <= t) { hit = m; lo = m + 1; } else hi = m - 1; }
    const c = hit >= 0 && cues[hit].e >= t ? cues[hit] : null;
    const text = c ? (st.tr && st.tr[hit] != null ? st.tr[hit] : c.text) : '';
    if (box.textContent !== text) box.textContent = text;
    st.cueIndex = hit;
    if (st.trLang && !st.trBusy && st.tr) translateAround(Math.max(0, hit));
  }

  async function loadSub(s) {
    try {
      const r = await H.http(s.url, { timeout: 20000 });
      if (r.status >= 400) throw new Error('HTTP ' + r.status);
      st.cues = P.parseSubs(r.body);
      st.subUrl = s.url; st.subLang = s.lang; st.tr = null; st.trLang = '';
      H.ls.set('subLang', s.lang);
      if (!st.cues.length) H.toast('That subtitle file was empty');
      else H.toast(P.langName(s.lang) + ' subtitles on');
    } catch (e) { H.toast('Could not load those subtitles'); }
  }

  async function translateAround(from) {
    if (!st.cues || !st.trLang) return;
    const start = Math.max(0, from - 2);
    let i = start; while (i < st.cues.length && st.tr[i] != null) i++;
    if (i >= st.cues.length || i > from + 60) return;
    st.trBusy = true;
    const batch = st.cues.slice(i, i + 40);
    const lang = st.trLang;
    try {
      const r = await H.ai.json({
        system: 'You translate film subtitles. Keep meaning, tone and names. Keep each line short. Answer with JSON {"lines":[...]} with exactly the same number of lines, in order.',
        messages: [{ role: 'user', content: 'Translate into ' + lang + ':\n' + JSON.stringify(batch.map((c) => c.text)) }],
        max: 2500, temp: 0.2, timeout: 40000,
      });
      if (st.trLang !== lang) return;
      (r.lines || []).forEach((t, k) => { if (i + k < st.cues.length) st.tr[i + k] = String(t); });
      for (let k = (r.lines || []).length; k < batch.length; k++) st.tr[i + k] = batch[k].text;
      H.kv.set('tr:' + st.subUrl + ':' + lang, st.tr);
    } catch (e) {
      H.toast('Translation paused: ' + e.message);
      st.trLang = '';
    } finally { st.trBusy = false; }
  }
  async function startTranslate(lang) {
    if (!st.cues) { H.toast('Pick subtitles first, then translate them'); return; }
    if (!H.ai.ready()) { H.toast('Add an AI key in You › AI engine first'); return; }
    st.trLang = lang;
    st.tr = (await H.kv.get('tr:' + st.subUrl + ':' + lang)) || new Array(st.cues.length).fill(null);
    H.ls.set('trLang', lang);
    H.toast('Translating into ' + lang + ' as you watch');
    translateAround(Math.max(0, st.cueIndex || 0));
  }

  // ---------- menus
  function menu(title, items) {
    const s = H.sheet('<h3 class="sh-title">' + H.esc(title) + '</h3><div class="menu">' + items.map((it, i) => '<button class="menu-item' + (it.on ? ' on' : '') + '" data-i="' + i + '"><span>' + H.esc(it.label) + '</span>' + (it.note ? '<small>' + H.esc(it.note) + '</small>' : '') + (it.on ? H.ic('check', 18) : '') + '</button>').join('') + '</div>', { tall: items.length > 8 });
    s.el.classList.add('p-menu');
    s.el.querySelectorAll('[data-i]').forEach((b) => (b.onclick = () => { s.close(); items[+b.dataset.i].go(); }));
  }
  async function subsMenu() {
    if (!st.subs) {
      H.toast('Looking for subtitles');
      st.subs = st.subId ? await H.addons.subtitles(st.subType, st.subId).catch(() => []) : [];
    }
    const pref = H.ls.get('subLang', 'eng');
    const byLang = {};
    st.subs.forEach((s) => (byLang[s.lang] = byLang[s.lang] || []).push(s));
    const langs = Object.keys(byLang).sort((a, b) => (a === pref ? -1 : b === pref ? 1 : P.langName(a).localeCompare(P.langName(b))));
    const items = [{ label: 'Off', on: !st.cues, go: () => { st.cues = null; st.trLang = ''; showCue(); } }];
    langs.forEach((l) => byLang[l].slice(0, 3).forEach((s, k) => items.push({ label: P.langName(l) + (k ? ' ' + (k + 1) : ''), note: s.source, on: st.subUrl === s.url, go: () => loadSub(s) })));
    items.push({ label: 'Load a subtitle file', note: 'SRT or VTT from your phone', go: pickSubFile });
    if (st.cues) {
      const tl = H.ls.get('trLang', 'Urdu');
      ['Urdu', 'English', 'Hindi', 'Arabic', 'Spanish'].concat(tl && !['Urdu', 'English', 'Hindi', 'Arabic', 'Spanish'].includes(tl) ? [tl] : []).forEach((l) => items.push({ label: 'Translate to ' + l, note: 'AI, as you watch', on: st.trLang === l, go: () => startTranslate(l) }));
      items.push({ label: 'Translate to another language', go: async () => { const l = await H.prompt('Translate subtitles into', '', 'e.g. Punjabi'); if (l) startTranslate(l.trim()); } });
      items.push({ label: 'Subtitle timing', note: (st.subDelay || 0).toFixed(1) + ' s', go: timingMenu });
    }
    if (!st.subs.length && !st.cues) items.splice(1, 0, { label: 'No subtitles found online', note: 'Add a subtitles add-on', go: () => {} });
    menu('Subtitles', items);
  }
  function timingMenu() {
    menu('Subtitle timing', [-2, -1, -0.5, 0, 0.5, 1, 2].map((d) => ({ label: (d > 0 ? '+' : '') + d + ' s', on: (st.subDelay || 0) === d, go: () => { st.subDelay = d; } })));
  }
  function pickSubFile() {
    const i = document.createElement('input'); i.type = 'file'; i.accept = '.srt,.vtt,text/*';
    i.onchange = () => { const f = i.files[0]; if (!f) return; const r = new FileReader(); r.onload = () => { st.cues = P.parseSubs(r.result); st.subUrl = 'file:' + f.name; st.tr = null; H.toast(st.cues.length ? 'Subtitles on' : 'No lines found in that file'); }; r.readAsText(f); };
    i.click();
  }
  function speedMenu() { menu('Speed', [0.5, 0.75, 1, 1.25, 1.5, 1.75, 2].map((s) => ({ label: s + '×', on: v.playbackRate === s, go: () => { v.playbackRate = s; H.ls.set('speed', s); } }))); }
  function audioMenu() {
    const at = v.audioTracks;
    if (hls && hls.audioTracks && hls.audioTracks.length > 1) {
      menu('Audio', hls.audioTracks.map((t, i) => ({ label: t.name || P.langName(t.lang) || 'Track ' + (i + 1), note: t.lang || '', on: hls.audioTrack === i, go: () => (hls.audioTrack = i) })));
      return;
    }
    if (at && at.length > 1) {
      const items = []; for (let i = 0; i < at.length; i++) { const t = at[i]; items.push({ label: t.label || P.langName(t.language) || 'Track ' + (i + 1), note: t.language, on: t.enabled, go: () => { for (let k = 0; k < at.length; k++) at[k].enabled = k === i; } }); }
      menu('Audio', items);
      return;
    }
    menu('Audio', [{ label: 'One audio track', note: 'This video has a single track', on: true, go: () => {} }]);
  }
  function fitMenu() {
    menu('Picture', [['contain', 'Fit'], ['cover', 'Fill screen'], ['fill', 'Stretch']].map(([k, l]) => ({ label: l, on: st.fit === k, go: () => { st.fit = k; v.style.objectFit = k; H.ls.set('fit', k); } })));
  }

  // ---------- controls and gestures
  let hideT;
  function showControls(on) {
    el.classList.toggle('ui', on);
    clearTimeout(hideT);
    if (on && !v.paused) hideT = setTimeout(() => el.classList.remove('ui'), 3500);
  }
  function flash(text, frac) {
    const f = el.querySelector('.p-flash');
    f.innerHTML = '<b>' + H.esc(text) + '</b>' + (frac != null ? '<i><s style="width:' + Math.round(frac * 100) + '%"></s></i>' : '');
    f.classList.add('on');
    clearTimeout(f._t); f._t = setTimeout(() => f.classList.remove('on'), 700);
  }
  function seekBy(d) { v.currentTime = H.clamp(v.currentTime + d, 0, v.duration || 1e9); flash((d > 0 ? '+' : '') + d + ' s'); }
  function updateTime() {
    const d = v.duration || 0, t = v.currentTime || 0;
    el.querySelector('.p-cur').textContent = H.time(t);
    el.querySelector('.p-dur').textContent = d ? '-' + H.time(d - t) : '';
    const fr = d ? t / d : 0;
    el.querySelector('.p-fill').style.width = fr * 100 + '%';
    el.querySelector('.p-knob').style.left = fr * 100 + '%';
    let b = 0; try { if (v.buffered.length) b = v.buffered.end(v.buffered.length - 1) / d; } catch (e) {}
    el.querySelector('.p-buf').style.width = (b || 0) * 100 + '%';
    showCue();
    if (st.next && d && d - t < 25 && !st.nextShown) { st.nextShown = true; el.classList.add('has-next'); }
  }
  function bindGestures() {
    const surf = el.querySelector('.p-touch');
    let sx, sy, st0, mode, startVal, moved, lastTap = 0, w, hgt;
    surf.addEventListener('touchstart', (e) => {
      if (st.locked) { el.querySelector('.p-unlock').classList.add('on'); setTimeout(() => el.querySelector('.p-unlock').classList.remove('on'), 2000); return; }
      const t = e.touches[0]; sx = t.clientX; sy = t.clientY; st0 = Date.now(); mode = null; moved = false;
      w = surf.clientWidth; hgt = surf.clientHeight;
    }, { passive: true });
    surf.addEventListener('touchmove', (e) => {
      if (st.locked) return;
      const t = e.touches[0]; const dx = t.clientX - sx, dy = t.clientY - sy;
      if (!mode) {
        if (Math.abs(dx) > 18 && Math.abs(dx) > Math.abs(dy)) { mode = 'seek'; startVal = v.currentTime; }
        else if (Math.abs(dy) > 18) {
          if (sx < w / 2) { mode = 'bright'; startVal = N ? N.getBrightness() : 0.5; }
          else { mode = 'vol'; startVal = N ? N.getVolume() : v.volume; }
        }
      }
      if (!mode) return;
      moved = true;
      if (mode === 'seek') {
        const target = H.clamp(startVal + (dx / w) * Math.min(600, (v.duration || 600) * 0.4), 0, v.duration || 0);
        st.seekTarget = target;
        flash(H.time(target) + '  (' + (target >= startVal ? '+' : '-') + H.time(Math.abs(target - startVal)) + ')');
      } else {
        const val = H.clamp(startVal - dy / (hgt * 0.8), 0, 1);
        if (mode === 'bright') { N && N.setBrightness(val); flash('Brightness', val); }
        else { if (N) N.setVolume(val); else v.volume = val; flash('Volume', val); }
      }
    }, { passive: true });
    surf.addEventListener('touchend', (e) => {
      if (st.locked) return;
      if (mode === 'seek' && st.seekTarget != null) { v.currentTime = st.seekTarget; st.seekTarget = null; }
      if (moved) return;
      const now = Date.now();
      const x = e.changedTouches[0].clientX;
      if (now - lastTap < 280) {
        clearTimeout(st.tapT);
        if (x < w * 0.38) seekBy(-10); else if (x > w * 0.62) seekBy(10); else togglePlay();
        lastTap = 0;
        return;
      }
      lastTap = now;
      st.tapT = setTimeout(() => showControls(!el.classList.contains('ui')), 260);
    });
    // scrubber
    const bar = el.querySelector('.p-bar');
    const scrub = (cx) => { const r = bar.getBoundingClientRect(); const f = H.clamp((cx - r.left) / r.width, 0, 1); if (v.duration) v.currentTime = f * v.duration; updateTime(); };
    bar.addEventListener('touchstart', (e) => { scrub(e.touches[0].clientX); showControls(true); }, { passive: true });
    bar.addEventListener('touchmove', (e) => scrub(e.touches[0].clientX), { passive: true });
    bar.addEventListener('click', (e) => scrub(e.clientX));
  }
  function togglePlay() { if (v.paused) v.play().catch(() => {}); else v.pause(); }

  // ---------- open and close
  function build() {
    el = document.createElement('div');
    el.id = 'player';
    el.innerHTML =
      '<video playsinline preload="auto"></video><div class="p-sub" aria-live="off"></div><div class="p-touch"></div>' +
      '<div class="p-flash"></div><div class="p-load"><span></span></div>' +
      '<div class="p-top"><button class="p-ic" data-a="close" aria-label="Close player">' + H.ic('back', 22) + '</button><div class="p-title"><b></b><small></small></div>' +
      '<button class="p-ic" data-a="subs" aria-label="Subtitles">' + H.ic('sub', 22) + '</button><button class="p-ic" data-a="audio" aria-label="Audio track">' + H.ic('audio', 22) + '</button>' +
      '<button class="p-ic" data-a="speed" aria-label="Speed">' + H.ic('speed', 22) + '</button><button class="p-ic" data-a="fit" aria-label="Picture fit">' + H.ic('fit', 22) + '</button><button class="p-ic" data-a="lock" aria-label="Lock screen">' + H.ic('lock', 22) + '</button></div>' +
      '<div class="p-mid"><button class="p-ic lg" data-a="rew" aria-label="Back 10 seconds">' + H.ic('rew', 30) + '</button><button class="p-play" data-a="play" aria-label="Play or pause">' + H.ic('pause', 34) + '</button><button class="p-ic lg" data-a="fwd" aria-label="Forward 10 seconds">' + H.ic('fwd', 30) + '</button></div>' +
      '<div class="p-bot"><span class="p-cur">0:00</span><div class="p-bar" role="slider" aria-label="Seek"><i class="p-buf"></i><i class="p-fill"></i><i class="p-knob"></i></div><span class="p-dur"></span></div>' +
      '<button class="p-next" data-a="next">' + H.ic('next', 18) + '<span>Next episode</span></button>' +
      '<button class="p-unlock" data-a="unlock">' + H.ic('lock', 18) + ' Tap to unlock</button>' +
      '<div class="p-err"></div>';
    document.body.appendChild(el);
    v = el.querySelector('video');
    v.addEventListener('timeupdate', updateTime);
    v.addEventListener('durationchange', updateTime);
    v.addEventListener('play', () => { el.querySelector('[data-a=play]').innerHTML = H.ic('pause', 34); showControls(true); });
    v.addEventListener('pause', () => { el.querySelector('[data-a=play]').innerHTML = H.ic('play', 34); showControls(true); saveNow(); });
    v.addEventListener('waiting', () => el.classList.add('loading'));
    v.addEventListener('playing', () => el.classList.remove('loading', 'err'));
    v.addEventListener('canplay', () => el.classList.remove('loading'));
    v.addEventListener('ended', () => { saveNow(); if (st.next) playNext(); });
    v.addEventListener('error', () => {
      el.classList.remove('loading'); el.classList.add('err');
      const code = v.error ? v.error.code : 0;
      el.querySelector('.p-err').innerHTML = '<b>CAN\'T PLAY THIS ONE</b><p>' + (code === 4 ? "This file's format or codec isn't supported by this phone's player. Try another source, or download it and compress it to HEVC in the Gallery." : 'The source stopped answering. Try another source.') + '</p><button class="btn" data-a="close">Back to sources</button>';
    });
    el.addEventListener('click', (e) => {
      const b = e.target.closest('[data-a]'); if (!b) return;
      const a = b.dataset.a;
      showControls(true);
      if (a === 'close') P.close();
      else if (a === 'play') togglePlay();
      else if (a === 'rew') seekBy(-10);
      else if (a === 'fwd') seekBy(10);
      else if (a === 'subs') subsMenu();
      else if (a === 'speed') speedMenu();
      else if (a === 'audio') audioMenu();
      else if (a === 'fit') fitMenu();
      else if (a === 'lock') { st.locked = true; el.classList.add('locked'); el.classList.remove('ui'); H.toast('Screen locked'); }
      else if (a === 'unlock') { st.locked = false; el.classList.remove('locked'); showControls(true); }
      else if (a === 'next') playNext();
    });
    bindGestures();
  }

  function saveNow() {
    if (!P.open || !st.meta) return;
    const t = v.currentTime, d = v.duration;
    if (d && isFinite(d)) H.lib.setProgress(st.videoId, { meta: st.meta, ep: st.ep ? { id: st.ep.id, s: st.ep.season, e: st.ep.episode, title: st.ep.name || st.ep.title || '' } : null, t, d, local: st.local || '' });
    const now = Date.now();
    if (st.lastLog && !v.paused) H.lib.logWatch(st.meta, (now - st.lastLog) / 1000);
    st.lastLog = v.paused ? 0 : now;
  }
  P.saveNow = saveNow;

  function playNext() {
    const n = st.next; if (!n) return;
    P.close(true);
    H.toast('Finding a source for the next episode');
    H.screens.details.playEpisode(st.meta, n);
  }

  /** opts: {meta, ep, url, local, title, sub, subType, subId, next, headers} */
  P.play = (o) => {
    if (!el) build();
    st = { meta: o.meta, ep: o.ep || null, videoId: o.ep ? o.ep.id : o.meta.id, local: o.local || '', subType: o.subType || o.meta.type, subId: o.subId || (o.ep ? o.ep.id : o.meta.id), next: o.next || null, fit: H.ls.get('fit', 'contain'), lastLog: 0, subDelay: 0 };
    P.open = true;
    el.className = 'on ui loading';
    el.querySelector('.p-title b').textContent = o.meta.name || '';
    el.querySelector('.p-title small').textContent = o.ep ? 'S' + o.ep.season + ' · E' + o.ep.episode + (o.ep.name || o.ep.title ? ' · ' + (o.ep.name || o.ep.title) : '') : (o.label || '');
    el.querySelector('.p-sub').textContent = '';
    v.style.objectFit = st.fit;
    if (hls) { hls.destroy(); hls = null; }
    const src = o.local ? H.lib.localUrl(o.local) : o.url;
    const isHls = /\.m3u8(\?|$)/i.test(src);
    if (isHls && !v.canPlayType('application/vnd.apple.mpegurl') && window.Hls && Hls.isSupported()) {
      hls = new Hls({ maxBufferLength: 60 });
      hls.loadSource(src); hls.attachMedia(v);
    } else v.src = src;
    v.playbackRate = H.ls.get('speed', 1);
    const pr = H.lib.getProgress(st.videoId);
    const startAt = o.startAt != null ? o.startAt : pr && pr.t > 30 && pr.d && pr.t / pr.d < 0.93 ? pr.t - 3 : 0;
    const go = () => { if (startAt > 0) { v.currentTime = startAt; H.toast('Resumed at ' + H.time(startAt)); } v.play().catch(() => {}); v.removeEventListener('loadedmetadata', go); };
    v.addEventListener('loadedmetadata', go);
    if (N) { N.landscape(true); N.immersive(true); }
    st.timer = setInterval(saveNow, 5000);
    st.lastLog = Date.now();
    // subtitles in the preferred language, quietly
    const want = H.ls.get('autoSubs', false);
    if (want && st.subId) H.addons.subtitles(st.subType, st.subId).then((s) => { st.subs = s; const pref = H.ls.get('subLang', 'eng'); const hit = s.find((x) => x.lang === pref); if (hit && P.open) loadSub(hit).then(() => { const tl = H.ls.get('autoTranslate', ''); if (tl) startTranslate(tl); }); }).catch(() => {});
    showControls(true);
  };

  P.close = (keepLandscape) => {
    if (!P.open) return;
    saveNow();
    clearInterval(st.timer);
    v.pause();
    v.removeAttribute('src'); v.load();
    if (hls) { hls.destroy(); hls = null; }
    el.className = '';
    P.open = false;
    if (N && !keepLandscape) { N.landscape(false); N.immersive(false); N.setBrightness(-1); }
    if (H.top() && ['details', 'gallery', 'discover', 'library'].includes(H.top().name)) H.reload();
  };
})();
