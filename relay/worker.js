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
    const parts = new URL(req.url).pathname.split("/").filter(Boolean);
    if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: CORS });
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
}
