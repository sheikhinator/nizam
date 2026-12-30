/* Boot, app icons, global taps, screen transitions. */
(function () {
  const H = window.H, U = H.ui, e = H.esc;

  // ---------- app icons (switchable in You › App icon)
  H.icons = {
    list: () => window.NOX_ICONS || [],
    current: () => { const n = H.native ? H.native.getIcon() : H.ls.get('icon', 1); return H.icons.list().find((x) => x.n === n) || H.icons.list()[0]; },
  };
  H.screens.icons = {
    render(el) {
      const cur = H.icons.current();
      el.innerHTML = U.head('APP ICON', { back: true }) + '<div class="pad"><p class="muted">Pick the icon your home screen shows. Your launcher may take a few seconds to update.</p><div class="icgrid">' +
        H.icons.list().map((i) => '<button class="icpick' + (cur && cur.n === i.n ? ' on' : '') + '" data-icon="' + i.n + '"><span>' + i.svg + '</span><small>' + e(i.name) + '</small></button>').join('') + '</div></div>';
      el.onclick = (ev) => {
        const b = ev.target.closest('[data-icon]'); if (!b) return;
        const n = +b.dataset.icon;
        if (H.native) H.native.setIcon(n); else H.ls.set('icon', n);
        H.toast('Icon changed to ' + H.icons.list()[n - 1].name);
        H.reload();
      };
    },
  };

  // ---------- one listener for every tap that opens something
  document.addEventListener('click', (ev) => {
    const t = ev.target;
    const held = t.closest('[data-held]'); if (held) { delete held.dataset.held; ev.preventDefault(); return; }
    const back = t.closest('[data-back]'); if (back) { H.back(); return; }
    const go = t.closest('[data-go]'); if (go) { ev.preventDefault(); H.go(go.dataset.go); return; }
    const op = t.closest('[data-open]'); if (op) { const [type, id] = op.dataset.open.split('|'); H.go('details', { type, id }); return; }
    const pl = t.closest('[data-play]'); if (pl) { const [type, id] = pl.dataset.play.split('|'); H.go('details', { type, id }); setTimeout(() => { const b = document.getElementById('dplay'); if (b) b.click(); }, 700); return; }
    const pe = t.closest('[data-person]'); if (pe) { H.go('person', { qid: pe.dataset.person }); return; }
    const pn = t.closest('[data-pname]'); if (pn) { H.go('person', { name: pn.dataset.pname }); return; }
    const rs = t.closest('[data-resume]'); if (rs) {
      const c = H.lib.continueList().find((x) => x.videoId === rs.dataset.resume);
      if (!c) return;
      if (c.ep) H.addons.meta(c.type, c.metaId).then((m) => { m = m || { id: c.metaId, type: c.type, name: c.name, poster: c.poster }; const v = (m.videos || []).find((x) => x.id === c.videoId) || { id: c.videoId, season: c.ep.s, episode: c.ep.e, name: c.ep.title }; H.screens.details.playEpisode(m, v); }).catch(() => H.toast('Could not load this title'));
      else if (c.local) H.player.play({ meta: { id: c.metaId, type: c.type, name: c.name, poster: c.poster }, local: c.local });
      else { H.go('details', { type: c.type, id: c.metaId }); setTimeout(() => { const b = document.getElementById('dplay'); if (b) b.click(); }, 700); }
    }
  });
  // broken poster images fall back to generated art
  document.addEventListener('error', (ev) => {
    const im = ev.target;
    if (im.tagName === 'IMG' && !im.dataset.fb) { im.dataset.fb = '1'; im.src = H.artFor(im.dataset.seed || im.src); }
  }, true);

  // ---------- screen transitions: opacity and transform only, short, and off for reduced motion
  const reduce = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)');
  const view = () => H.$('#view');
  const origGo = H.go, origBack = H.back;
  function animate(dir) {
    if (reduce && reduce.matches) return;
    const v = view();
    v.classList.remove('enter-f', 'enter-b');
    void v.offsetWidth;
    v.classList.add(dir === 'b' ? 'enter-b' : 'enter-f');
  }
  H.go = (n, p) => { origGo(n, p); animate(H.tabs.includes(n) ? 't' : 'f'); };
  H.back = () => { const before = H.stack.length; const ov = H.overlays.length || (H.player && H.player.open); const r = origBack(); if (r && !ov && H.stack.length <= before) animate('b'); return r; };

  // ---------- boot
  function insets() {
    let i = { top: 24, bottom: 0 };
    try { if (H.native) i = JSON.parse(H.native.insets()); } catch (err) {}
    document.documentElement.style.setProperty('--sat', (i.top || 0) + 'px');
    document.documentElement.style.setProperty('--sab', Math.min(48, i.bottom || 0) + 'px');
  }
  function boot() {
    insets();
    H.$('#nav').addEventListener('click', (ev) => { const a = ev.target.closest('[data-tab]'); if (a) { ev.preventDefault(); if (H.top() && H.top().name === a.dataset.tab) H.$('#view').scrollTo({ top: 0, behavior: 'smooth' }); else H.go(a.dataset.tab); } });
    H.lib.syncFiles();
    H.go('discover');
    setTimeout(() => H.addons.refresh().then(() => { if (H.top() && H.top().name === 'discover' && H.$('#view').scrollTop < 40) H.reload(); }), 1500);
    const sp = H.$('#splash');
    setTimeout(() => { sp.classList.add('out'); setTimeout(() => sp.remove(), 700); }, reduce && reduce.matches ? 50 : 900);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
})();
