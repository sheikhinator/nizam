/* Shared pieces of the Monolith look. */
(function () {
  const H = window.H;
  const U = (H.ui = {});
  const e = H.esc;

  U.year = (m) => String(m.releaseInfo || m.year || '').slice(0, 4);
  U.metaLine = (m, extra) => [U.year(m), (m.genres || [])[0], m.runtime, m.imdbRating ? '★ ' + m.imdbRating : '', extra].filter(Boolean).map(e).join(' · ');
  U.open = (m) => 'data-open="' + e(m.type || 'movie') + '|' + e(m.id) + '"';

  U.poster = (m, opt = {}) => {
    const src = H.lib.poster(m, opt.season);
    return '<button class="pc' + (opt.cls ? ' ' + opt.cls : '') + '" ' + U.open(m) + (opt.long ? ' data-long="1"' : '') + ' aria-label="' + e(m.name) + '">' +
      '<span class="pc-img"><img loading="lazy" src="' + e(src) + '" data-seed="' + e(m.id) + '" alt="">' + (opt.badge ? '<em>' + e(opt.badge) + '</em>' : '') + (opt.progress ? '<i style="width:' + Math.round(opt.progress * 100) + '%"></i>' : '') + '</span>' +
      (opt.noTitle ? '' : '<span class="pc-t">' + e(m.name) + '</span>' + (opt.sub !== false ? '<span class="pc-s">' + e(opt.sub || U.year(m)) + '</span>' : '')) + '</button>';
  };
  U.strip = (title, metas, opt = {}) => {
    if (!metas || !metas.length) return '';
    return '<section class="sec"><div class="sec-h"><h2 class="lbl">' + e(title) + '</h2>' + (opt.more ? '<button class="link" data-more="' + e(opt.more) + '">See all</button>' : '') + '</div>' +
      '<div class="strip">' + metas.map((m) => U.poster(m, opt)).join('') + '</div></section>';
  };
  U.indexRows = (metas, start = 1) => metas.map((m, i) => '<button class="idx" ' + U.open(m) + '><span class="idx-n">' + H.num(i + start) + '</span><span class="idx-t">' + e(m.name) + '</span><span class="idx-g">' + e((m.genres || [])[0] || U.year(m)) + '</span></button>').join('');
  U.grid = (metas, opt = {}) => '<div class="grid">' + metas.map((m) => U.poster(m, Object.assign({ long: true }, opt, typeof opt.badgeFor === 'function' ? { badge: opt.badgeFor(m) } : {}, typeof opt.subFor === 'function' ? { sub: opt.subFor(m) } : {}))).join('') + '</div>';
  U.skel = (n = 6) => '<div class="strip">' + Array.from({ length: n }, () => '<span class="pc sk"><span class="pc-img"></span><span class="pc-t">&nbsp;</span></span>').join('') + '</div>';
  U.spinner = (t) => '<div class="loadrow"><span class="spin"></span>' + e(t || 'Loading') + '</div>';
  U.empty = (title, text, btn) => '<div class="empty"><h2 class="big">' + e(title) + '</h2><p>' + e(text) + '</p>' + (btn || '') + '</div>';
  U.chips = (items, on, attr) => '<div class="chips">' + items.map(([k, l]) => '<button class="chip' + (String(on) === String(k) ? ' on' : '') + '" data-' + attr + '="' + e(k) + '" aria-pressed="' + (String(on) === String(k)) + '">' + e(l) + '</button>').join('') + '</div>';
  U.head = (title, opt = {}) => '<header class="head' + (opt.small ? ' small' : '') + '">' + (opt.back ? '<button class="icbtn" data-back aria-label="Back">' + H.ic('back') + '</button>' : '') + '<h1 class="big">' + e(title) + '</h1>' + (opt.right || '') + '</header>';
  U.toggle = (id, on, label, note) => '<label class="tg" for="' + e(id) + '"><span><b>' + e(label) + '</b>' + (note ? '<small>' + e(note) + '</small>' : '') + '</span><input type="checkbox" id="' + e(id) + '"' + (on ? ' checked' : '') + '><i aria-hidden="true"></i></label>';

  /** Text written by AI, with paragraphs. */
  U.para = (t) => String(t || '').split(/\n{2,}/).map((p) => '<p>' + e(p.trim()).replace(/\n/g, '<br>').replace(/\*\*(.+?)\*\*/g, '<b>$1</b>') + '</p>').join('');
  U.md = (t) => {
    const lines = String(t || '').split('\n');
    let html = '', list = false;
    lines.forEach((l) => {
      const li = l.match(/^\s*[-*•]\s+(.*)/);
      if (li) { if (!list) { html += '<ul>'; list = true; } html += '<li>' + inline(li[1]) + '</li>'; return; }
      if (list) { html += '</ul>'; list = false; }
      if (/^#{1,4}\s/.test(l)) html += '<p><b>' + inline(l.replace(/^#+\s/, '')) + '</b></p>';
      else if (l.trim()) html += '<p>' + inline(l) + '</p>';
    });
    if (list) html += '</ul>';
    return html;
    function inline(s) { return e(s).replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/\*(.+?)\*/g, '<i>$1</i>'); }
  };
})();
