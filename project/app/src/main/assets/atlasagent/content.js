// Atlas's hands and eyes on a page: it lists what can be tapped or typed into, and does what Atlas asks.
(function () {
  if (window.top !== window) return;
  let port = null;
  const SEL = "a[href], button, input:not([type=hidden]), select, textarea, [role=button], [role=link], [role=tab], [role=menuitem], [onclick], summary, label[for]";
  function visible(el) {
    const r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    const s = getComputedStyle(el);
    return s.visibility !== "hidden" && s.display !== "none" && s.opacity !== "0";
  }
  function label(el) {
    const t = (el.getAttribute("aria-label") || el.innerText || el.value || el.placeholder || el.title || el.alt || el.name || "").trim().replace(/\s+/g, " ");
    return t.slice(0, 80);
  }
  function snapshot() {
    const items = [];
    let n = 0;
    document.querySelectorAll(SEL).forEach((el) => {
      if (n >= 160 || !visible(el)) return;
      n++;
      el.setAttribute("data-atlas", String(n));
      const tag = el.tagName.toLowerCase();
      const type = (el.getAttribute("type") || "").toLowerCase();
      items.push({ id: n, tag: tag, type: type, text: label(el), href: el.href || "" });
    });
    const html = document.documentElement.innerHTML.toLowerCase();
    const text = (document.body ? document.body.innerText : "").replace(/\n{3,}/g, "\n\n").slice(0, 12000);
    return {
      url: location.href, title: document.title, text: text, items: items,
      password: !!document.querySelector("input[type=password]"),
      check: /recaptcha|hcaptcha|turnstile|challenges\.cloudflare|verify you are human|are you a robot/.test(html),
      payment: !!document.querySelector("input[autocomplete^=cc-], input[name*=cardnumber i], input[name*=card_number i], iframe[src*=stripe], iframe[src*=checkout]")
    };
  }
  function find(id) { return document.querySelector('[data-atlas="' + id + '"]'); }
  function act(m) {
    try {
      if (m.do === "snapshot") return snapshot();
      if (m.do === "scroll") { window.scrollBy(0, m.dy || 700); return { ok: true }; }
      const el = find(m.id);
      if (!el) return { ok: false, error: "That element isn't on the page any more." };
      el.scrollIntoView({ block: "center" });
      if (m.do === "click") { el.click(); return { ok: true }; }
      if (m.do === "type") {
        if (el.type === "password") return { ok: false, error: "Atlas never types passwords." };
        el.focus();
        const setter = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(el), "value");
        if (setter && setter.set) setter.set.call(el, m.text || ""); else el.value = m.text || "";
        el.dispatchEvent(new Event("input", { bubbles: true }));
        el.dispatchEvent(new Event("change", { bubbles: true }));
        if (m.submit) {
          const f = el.form;
          if (f) { if (f.requestSubmit) f.requestSubmit(); else f.submit(); }
          else el.dispatchEvent(new KeyboardEvent("keydown", { key: "Enter", bubbles: true }));
        }
        return { ok: true };
      }
      if (m.do === "select") {
        const opt = Array.from(el.options || []).find((o) => o.text.trim().toLowerCase() === String(m.text || "").toLowerCase() || o.value === m.text);
        if (!opt) return { ok: false, error: "No such option." };
        el.value = opt.value; el.dispatchEvent(new Event("change", { bubbles: true }));
        return { ok: true };
      }
      return { ok: false, error: "Unknown step." };
    } catch (e) { return { ok: false, error: String(e) }; }
  }
  function connect() {
    try {
      port = browser.runtime.connectNative("atlas");
      port.onMessage.addListener((m) => { const r = act(m); r.reqId = m.reqId; port.postMessage(r); });
      port.onDisconnect.addListener(() => { port = null; });
      port.postMessage({ type: "ready", url: location.href });
    } catch (e) {}
  }
  connect();
})();
