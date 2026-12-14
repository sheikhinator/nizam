// Atlas relay: lets Claude's Atlas Repair connector reach Atlas on the owner's phone.
// Atlas connects OUT to /<key>/atlas over a WebSocket while Repair mode is on.
// Claude posts MCP requests to /<key>/mcp; the relay passes each one to Atlas and returns Atlas's answer.
// The key is a long random secret that only Atlas and the owner's connector know. Nothing is stored.

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "*",
  "Access-Control-Allow-Methods": "POST, GET, OPTIONS, DELETE",
  "Access-Control-Expose-Headers": "Mcp-Session-Id",
};

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const parts = url.pathname.split("/").filter(Boolean);
    if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
    // Atlas's doorway: private pages and chat served from the phone (only while the owner has it switched on)
    if (parts.length >= 2 && /^[a-f0-9]{48}$/.test(parts[0]) && parts[1] === "door") {
      if (parts.length === 2 && !url.pathname.endsWith("/")) return Response.redirect(url.origin + "/" + parts[0] + "/door/", 302);
      const room = env.ROOM.get(env.ROOM.idFromName(parts[0]));
      return room.fetch(req);
    }
    if (parts.length !== 2 || !/^[a-f0-9]{48}$/.test(parts[0]) || !["mcp", "atlas"].includes(parts[1])) {
      return new Response(JSON.stringify({ error: "not_found" }), { status: 404, headers: { "Content-Type": "application/json", ...CORS } });
    }
    const room = env.ROOM.get(env.ROOM.idFromName(parts[0]));
    return room.fetch(req);
  },
};

export class Room {
  constructor(state) {
    this.state = state;
    this.atlas = null;
    this.waiting = new Map();
  }

  async fetch(req) {
    const kind = new URL(req.url).pathname.split("/").filter(Boolean)[1];
    if (kind === "atlas") {
      if (req.headers.get("Upgrade") !== "websocket") return new Response("WebSocket only", { status: 426 });
      const [client, server] = Object.values(new WebSocketPair());
      server.accept();
      if (this.atlas) try { this.atlas.close(1000, "replaced"); } catch (e) {}
      this.atlas = server;
      server.addEventListener("message", (ev) => {
        let m; try { m = JSON.parse(ev.data); } catch (e) { return; }
        if (m.type === "ping") { try { server.send(JSON.stringify({ type: "pong" })); } catch (e) {} return; }
        const w = this.waiting.get(m.id);
        if (w) { this.waiting.delete(m.id); w(m); }
      });
      const gone = () => {
        if (this.atlas === server) this.atlas = null;
        for (const [id, w] of this.waiting) w({ id, status: 503, type: "application/json", body: JSON.stringify({ error: "Atlas disconnected" }) });
        this.waiting.clear();
      };
      server.addEventListener("close", gone);
      server.addEventListener("error", gone);
      return new Response(null, { status: 101, webSocket: client });
    }

    if (kind === "door") return this.door(req);

    // kind === "mcp": a request from Claude's connector
    if (req.method === "GET" || req.method === "DELETE") return new Response("Use POST", { status: 405, headers: CORS });
    if (req.method !== "POST") return new Response("Use POST", { status: 405, headers: CORS });
    const body = await req.text();
    if (!this.atlas) {
      let id = null; try { id = JSON.parse(body).id ?? null; } catch (e) {}
      if (id === null) return new Response(null, { status: 202, headers: CORS });
      return new Response(JSON.stringify({ jsonrpc: "2.0", id, error: { code: -32000, message: "Repair mode is off on the phone. Ask the owner to turn it on in Atlas." } }),
        { status: 200, headers: { "Content-Type": "application/json", ...CORS } });
    }
    const id = crypto.randomUUID();
    const answer = await new Promise((resolve) => {
      this.waiting.set(id, resolve);
      setTimeout(() => { if (this.waiting.delete(id)) resolve({ id, status: 504, type: "application/json", body: JSON.stringify({ error: "Atlas didn't answer in time" }) }); }, 60000);
      try { this.atlas.send(JSON.stringify({ id, method: "POST", body })); }
      catch (e) { this.waiting.delete(id); resolve({ id, status: 503, type: "application/json", body: JSON.stringify({ error: "Atlas isn't connected" }) }); }
    });
    const status = answer.status || 200;
    return new Response(status === 202 || status === 204 ? null : (answer.body ?? ""),
      { status, headers: { "Content-Type": answer.type || "application/json", "Mcp-Session-Id": "atlas-repair", ...CORS } });
  }

  async door(req) {
    const page = (status, text) => new Response("<!doctype html><meta name=viewport content='width=device-width'><body style='font-family:sans-serif;background:#faf7f0;color:#333;padding:40px'><h2>Atlas</h2><p>" + text + "</p>",
      { status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" } });
    if (!this.atlas) return page(503, "This doorway is closed. It only opens while its owner switches it on in Atlas.");
    const url = new URL(req.url);
    const sub = "/" + url.pathname.split("/").filter(Boolean).slice(2).join("/");
    if (req.method !== "GET" && req.method !== "POST") return page(405, "Not allowed.");
    const body = req.method === "POST" ? (await req.text()).slice(0, 200000) : "";
    const id = crypto.randomUUID();
    const answer = await new Promise((resolve) => {
      this.waiting.set(id, resolve);
      setTimeout(() => { if (this.waiting.delete(id)) resolve({ id, status: 504, type: "text/plain", body: "Atlas didn't answer in time" }); }, 60000);
      try { this.atlas.send(JSON.stringify({ id, kind: "door", method: req.method, path: sub, query: url.search, body, cookie: req.headers.get("Cookie") || "", ctype: req.headers.get("Content-Type") || "" })); }
      catch (e) { this.waiting.delete(id); resolve({ id, status: 503, type: "text/plain", body: "Atlas isn't connected" }); }
    });
    const status = answer.status || 200;
    let payload = answer.body ?? "";
    if (answer.b64) payload = Uint8Array.from(atob(payload), (ch) => ch.charCodeAt(0));
    const h = { "Content-Type": answer.type || "text/html; charset=utf-8", "Cache-Control": "no-store", "X-Frame-Options": "DENY", "Referrer-Policy": "no-referrer", "X-Robots-Tag": "noindex, nofollow" };
    if (answer.cookie) h["Set-Cookie"] = answer.cookie;
    if (answer.location) h["Location"] = answer.location;
    return new Response(status === 204 || status === 302 ? null : payload, { status, headers: h });
  }
}
