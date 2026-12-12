// The privacy route: Atlas tells this script which way pages should go (straight, or through Tor).
let route = { mode: "direct", host: "127.0.0.1", port: 9050, directHosts: [] };
try {
  const port = browser.runtime.connectNative("atlas");
  port.onMessage.addListener((m) => { if (m && m.route) route = Object.assign(route, m.route); });
  port.postMessage({ type: "hello" });
} catch (e) {}
browser.proxy.onRequest.addListener((details) => {
  try {
    if (route.mode !== "tor") return { type: "direct" };
    const host = new URL(details.url).hostname;
    if (route.directHosts.some((h) => host === h || host.endsWith("." + h))) return { type: "direct" };
    return { type: "socks", host: route.host, port: route.port, proxyDNS: true };
  } catch (e) { return { type: "direct" }; }
}, { urls: ["<all_urls>"] });
