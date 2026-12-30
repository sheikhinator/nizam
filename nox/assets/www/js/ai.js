/* AI engine: the user's own Groq, OpenRouter and Gemini keys. Picks the fastest healthy model, falls back to the rest. */
(function () {
  const H = window.H;
  const AI = (H.ai = {});
  const PROVIDERS = {
    groq: { name: 'Groq', url: 'https://api.groq.com/openai/v1/chat/completions', models: 'https://api.groq.com/openai/v1/models', def: 'llama-3.3-70b-versatile', fast: 'llama-3.1-8b-instant' },
    openrouter: { name: 'OpenRouter', url: 'https://openrouter.ai/api/v1/chat/completions', models: 'https://openrouter.ai/api/v1/models', def: 'openrouter/auto' },
    gemini: { name: 'Gemini', url: 'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions', models: 'https://generativelanguage.googleapis.com/v1beta/openai/models', def: 'gemini-2.5-flash' },
  };
  AI.PROVIDERS = PROVIDERS;
  AI.ids = Object.keys(PROVIDERS);

  const cfg = () => Object.assign({ keys: {}, models: {}, pref: 'auto', stats: {} }, H.ls.get('ai', {}));
  const save = (c) => H.ls.set('ai', c);
  AI.cfg = cfg;
  AI.setKey = (id, k) => { const c = cfg(); c.keys[id] = (k || '').trim(); delete c.stats[id]; save(c); };
  AI.setModel = (id, m) => { const c = cfg(); c.models[id] = (m || '').trim(); delete c.stats[id]; save(c); };
  AI.setPref = (p) => { const c = cfg(); c.pref = p; save(c); };
  AI.key = (id) => cfg().keys[id] || '';
  AI.model = (id) => cfg().models[id] || PROVIDERS[id].def;
  AI.ready = () => AI.ids.some((id) => AI.key(id));
  AI.last = () => H.ls.get('ai.last', '');

  // Rolling speed and health per provider: lower score goes first.
  function stat(id) { return cfg().stats[id] || { lat: 0, fails: 0, until: 0, ok: 0 }; }
  function record(id, ms, ok) {
    const c = cfg(); const s = c.stats[id] || { lat: 0, fails: 0, until: 0, ok: 0 };
    if (ok) { s.lat = s.lat ? Math.round(s.lat * 0.65 + ms * 0.35) : ms; s.fails = 0; s.until = 0; s.ok = (s.ok || 0) + 1; }
    else { s.fails = (s.fails || 0) + 1; s.until = Date.now() + Math.min(10 * 60e3, 15e3 * 2 ** (s.fails - 1)); }
    c.stats[id] = s; save(c);
  }
  AI.stat = stat;
  AI.order = () => {
    const c = cfg();
    const now = Date.now();
    const list = AI.ids.filter((id) => c.keys[id]);
    const score = (id) => { const s = stat(id); return (s.until > now ? 1e7 : 0) + (s.lat || 1500) + (s.fails || 0) * 800; };
    list.sort((a, b) => score(a) - score(b));
    if (c.pref !== 'auto' && list.includes(c.pref)) { list.splice(list.indexOf(c.pref), 1); list.unshift(c.pref); }
    return list;
  };

  function headers(id) {
    const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + AI.key(id) };
    if (id === 'openrouter') { h['HTTP-Referer'] = 'https://app.nox.local'; h['X-Title'] = 'Nox'; }
    return h;
  }
  function body(id, model, o, stream) {
    const msgs = [{ role: 'system', content: o.system || 'You are a helpful film expert.' }].concat(o.messages || []);
    const b = { model, messages: msgs, temperature: o.temp == null ? 0.6 : o.temp, max_tokens: o.max || 700 };
    if (stream) b.stream = true;
    if (o.json && id !== 'openrouter') b.response_format = { type: 'json_object' };
    return b;
  }
  function errText(e) {
    if (e.status === 401 || e.status === 403) return 'key was refused';
    if (e.status === 429) return 'rate limited';
    if (e.status === 402) return 'needs credits';
    if (e.status) return 'error ' + e.status;
    return e.message || 'failed';
  }

  async function pickModel(id) {
    try {
      const list = await AI.models(id);
      if (!list.length) return null;
      const pref = id === 'gemini' ? list.filter((m) => /flash/.test(m) && !/lite|image|tts|exp|audio|live/.test(m)).sort().reverse()
        : id === 'groq' ? list.filter((m) => /70b|versatile|maverick|scout|gpt-oss/.test(m))
        : list.filter((m) => /:free$/.test(m));
      return pref[0] || list[0];
    } catch (e) { return null; }
  }

  async function once(id, o) {
    const model = AI.model(id);
    const t0 = performance.now();
    const r = await H.http(PROVIDERS[id].url, { method: 'POST', headers: headers(id), body: body(id, model, o), timeout: o.timeout || 45000 });
    if (r.status >= 400) { const e = new Error('HTTP ' + r.status); e.status = r.status; e.body = r.body; throw e; }
    const j = JSON.parse(r.body);
    const text = ((j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content) || '').trim();
    if (!text) throw new Error('empty answer');
    return { text, ms: performance.now() - t0 };
  }

  async function withModelFix(id, fn) {
    try { return await fn(); }
    catch (e) {
      if (e.status === 404 || (e.status === 400 && /model/i.test(e.body || ''))) {
        const alt = await pickModel(id);
        if (alt && alt !== AI.model(id)) { AI.setModel(id, alt); return fn(); }
      }
      throw e;
    }
  }

  /** One answer, from the fastest provider that works. */
  AI.complete = async (o) => {
    const ord = AI.order();
    if (!ord.length) throw new Error('Add an AI key in You › AI engine to use this.');
    let last;
    for (const id of ord) {
      try {
        const r = await withModelFix(id, () => once(id, o));
        record(id, r.ms, true);
        H.ls.set('ai.last', id);
        return r.text;
      } catch (e) {
        if (o.json && e.status === 400) { try { const r = await once(id, Object.assign({}, o, { json: false })); record(id, r.ms, true); return r.text; } catch (e2) {} }
        record(id, 0, false);
        last = new Error(PROVIDERS[id].name + ' ' + errText(e));
      }
    }
    throw last;
  };

  /** Answer as it is written. Switches provider if one fails before any text arrives. */
  AI.stream = async (o, onDelta, signal) => {
    const ord = AI.order();
    if (!ord.length) throw new Error('Add an AI key in You › AI engine to use this.');
    let last;
    for (const id of ord) {
      let full = '', buf = '', first = 0;
      const t0 = performance.now();
      try {
        await withModelFix(id, () => H.sse(PROVIDERS[id].url, headers(id), body(id, AI.model(id), o, true), (txt) => {
          buf += txt;
          const lines = buf.split('\n'); buf = lines.pop();
          for (const l of lines) {
            const s = l.trim();
            if (!s.startsWith('data:')) continue;
            const d = s.slice(5).trim();
            if (d === '[DONE]') continue;
            try {
              const j = JSON.parse(d);
              const delta = j.choices && j.choices[0] && (j.choices[0].delta || {}).content;
              if (delta) { if (!first) first = performance.now() - t0; full += delta; onDelta(delta, full); }
            } catch (e) {}
          }
        }, signal));
        if (!full) throw new Error('empty answer');
        record(id, first || performance.now() - t0, true);
        H.ls.set('ai.last', id);
        return full;
      } catch (e) {
        if (e.message === 'cancelled') throw e;
        record(id, 0, false);
        last = new Error(PROVIDERS[id].name + ' ' + errText(e));
        if (full) return full; // keep what already arrived
      }
    }
    throw last;
  };

  AI.json = async (o) => {
    const t = await AI.complete(Object.assign({ json: true, temp: 0.3 }, o));
    const m = t.match(/[\[{][\s\S]*[\]}]/);
    try { return JSON.parse(m ? m[0] : t); } catch (e) { throw new Error('The AI answer could not be read'); }
  };

  /** Times a tiny request on every provider. */
  AI.test = async () => {
    const out = {};
    await Promise.all(AI.ids.map(async (id) => {
      if (!AI.key(id)) { out[id] = 'No key'; return; }
      try {
        const r = await withModelFix(id, () => once(id, { messages: [{ role: 'user', content: 'Reply with the single word OK.' }], max: 5, temp: 0 }));
        record(id, r.ms, true);
        out[id] = Math.round(r.ms) + ' ms';
      } catch (e) { record(id, 0, false); out[id] = 'Failed: ' + errText(e); }
    }));
    return out;
  };

  AI.models = async (id) => {
    const r = await H.json(PROVIDERS[id].models, { headers: { Authorization: 'Bearer ' + AI.key(id) } });
    const list = (r.data || []).map((m) => String(m.id || '').replace(/^models\//, ''))
      .filter((n) => n && !/whisper|tts|guard|playai|embed|vision-preview|imagen|veo|aqa|orpheus/i.test(n));
    return list.sort();
  };

  /** Cached AI text, so each description is written once and still shows offline. */
  AI.cachedText = async (key, o, force) => {
    const k = 'ai:' + key;
    if (!force) { const hit = await H.kv.get(k); if (hit) return hit; }
    const t = await AI.complete(o);
    await H.kv.set(k, t);
    return t;
  };
})();
