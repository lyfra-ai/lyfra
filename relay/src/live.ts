import { DurableObject } from "cloudflare:workers";

/**
 * Holds the phone's WebSocket and forwards read-only queries to it. Stores nothing: the phone answers
 * each query from its own database. Uses WebSocket hibernation, so an idle connection costs nothing.
 */
export class PhoneLink extends DurableObject {
  private pending = new Map<string, { resolve: (rows: Record<string, unknown>[]) => void; reject: (e: Error) => void }>();
  /** Round-trip times of recent queries and commands (memory only), for get_data_status. */
  private times: { t: number; ms: number }[] = [];
  private timed(ms: number) { this.times.push({ t: Date.now(), ms }); if (this.times.length > 300) this.times.splice(0, this.times.length - 300); }

  async fetch(req: Request): Promise<Response> {
    if (req.headers.get("upgrade")?.toLowerCase() === "websocket") {
      // One install owns the link. Two installs sharing a token (a second phone, or a restore on another device)
      // used to take turns, so Claude's writes landed on whichever was connected. Another install is refused
      // unless it claims the link (the person saved the token or restored a backup there, or tapped "Use this phone").
      const u = new URL(req.url);
      const install = u.searchParams.get("install")?.slice(0, 64) || null;
      const claim = u.searchParams.get("claim") === "1";
      const owner = (await this.ctx.storage.get<string>("owner")) ?? null;
      if (owner && install !== owner && !(install && claim)) {
        await this.ctx.storage.put("refused", { t: Date.now(), install: install ? install.slice(0, 8) : "older app" });
        return new Response("Another install owns this connection", { status: 409 });
      }
      if (install) await this.ctx.storage.put("owner", install);
      for (const old of this.ctx.getWebSockets()) {
        const same = this.ctx.getTags(old)[0] === (install ?? "legacy");
        old.close(same ? 1000 : 4409, same ? "replaced" : "taken");
      }
      const [client, server] = Object.values(new WebSocketPair());
      this.ctx.acceptWebSocket(server, [install ?? "legacy"]);
      // Keep-alive pings are answered without waking this object.
      this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
      await this.ctx.storage.put("connected_at", Date.now());
      await this.ctx.storage.delete("queue"); // from older versions that queued commands
      return new Response(null, { status: 101, webSocket: client });
    }
    const path = new URL(req.url).pathname;
    if (path === "/status") {
      const ws = this.ctx.getWebSockets()[0];
      const drops = (await this.drops()).filter((d) => d.t > Date.now() - 86_400_000);
      // Why the link closed: 1006 = network lost without a goodbye (sleep, signal), 1001 = app/phone going away
      // (update install, process killed), 1012/1011 = relay restart or deploy.
      const why: Record<string, number> = {};
      for (const d of drops) { const k = d.code === 1006 ? "network" : d.code === 1001 ? "app_restart" : d.code === 1012 || d.code === 1011 ? "relay_restart" : d.code ? `code_${d.code}` : "unknown"; why[k] = (why[k] ?? 0) + 1; }
      return Response.json({
        connected: !!ws,
        connected_at: (await this.ctx.storage.get<number>("connected_at")) ?? null,
        last_ping: ws ? this.ctx.getWebSocketAutoResponseTimestamp(ws)?.getTime() ?? null : null,
        drops_24h: drops.length,
        drop_reasons_24h: why,
        last_drop: drops.at(-1)?.t ?? null,
        install: ((await this.ctx.storage.get<string>("owner")) ?? "").slice(0, 8) || null,
        refused: (await this.ctx.storage.get<{ t: number; install: string }>("refused")) ?? null,
        ...(() => {
          const ms = this.times.filter((x) => x.t > Date.now() - 86_400_000).map((x) => x.ms).sort((a, b) => a - b);
          return ms.length ? { calls_24h: ms.length, avg_ms: Math.round(ms.reduce((a, b) => a + b, 0) / ms.length), p95_ms: ms[Math.min(ms.length - 1, Math.floor(ms.length * 0.95))], max_ms: ms.at(-1) } : {};
        })(),
      });
    }
    // A command for the phone (notification, reminder): deliver now, or keep until it reconnects.
    if (path === "/command") {
      const cmd = (await req.json()) as Record<string, unknown>;
      const ws = await this.socket(12_000);
      const id = crypto.randomUUID();
      if (ws) {
        // Taking a location fix can take a while; everything else answers in a moment.
        // Writes can wait behind a rebuild of the phone's copy: give them as long as reads.
        const wait = cmd.kind === "place_set" || cmd.kind === "place_relabel" ? 40_000 : cmd.kind === "sql" ? 20_000 : 10_000;
        const t0 = Date.now();
        try {
          const rows = await new Promise<Record<string, unknown>[]>((resolve, reject) => {
            this.pending.set(id, { resolve, reject });
            setTimeout(() => reject(new Error("timeout")), wait);
            ws.send(JSON.stringify({ type: "cmd", id, cmd }));
          });
          this.timed(Date.now() - t0);
          return Response.json({ status: "delivered", rows });
        } catch (e) {
          // The phone answered with an error: it's connected, the command failed.
          if ((e as Error).message !== "timeout") return Response.json({ status: "failed", error: (e as Error).message });
          // Sent over a live socket but no answer in time: it may well have been done, so don't call it offline.
          return Response.json({ status: "timeout" });
        } finally { this.pending.delete(id); }
      }
      // Nothing is kept here: if the phone isn't connected, the caller is told so.
      return Response.json({ status: "offline" });
    }
    // Claude just wrote something (food, goal, note): tell the phone to fetch it now.
    if (path === "/notify") {
      for (const ws of this.ctx.getWebSockets()) ws.send(JSON.stringify({ type: "pull" }));
      return Response.json({ ok: true });
    }
    const { sql, params } = (await req.json()) as { sql: string; params: unknown[] };
    // The phone reconnects within seconds after a network switch or relay restart: give it a moment.
    const ws = await this.socket(12_000);
    if (!ws) return Response.json({ error: "phone offline" }, { status: 503 });
    const id = crypto.randomUUID();
    const t0 = Date.now();
    try {
      const rows = await new Promise<Record<string, unknown>[]>((resolve, reject) => {
        this.pending.set(id, { resolve, reject });
        setTimeout(() => reject(new Error("phone timeout")), 20_000); // a stale phone copy is rebuilt first
        ws.send(JSON.stringify({ id, sql, params }));
      });
      this.timed(Date.now() - t0);
      return Response.json({ rows });
    } catch (e) {
      return Response.json({ error: (e as Error).message }, { status: 504 });
    } finally {
      this.pending.delete(id);
    }
  }

  /** Recent drops (older entries were bare timestamps). */
  private async drops(): Promise<{ t: number; code: number | null }[]> {
    const raw = (await this.ctx.storage.get<(number | { t: number; code: number })[]>("drops")) ?? [];
    return raw.map((d) => (typeof d === "number" ? { t: d, code: null } : d));
  }

  /** The phone's socket, waiting up to [waitMs] for it to (re)connect. */
  protected async socket(waitMs: number): Promise<WebSocket | undefined> {
    const until = Date.now() + waitMs;
    for (;;) {
      const ws = this.ctx.getWebSockets()[0];
      if (ws || Date.now() >= until) return ws;
      await new Promise((r) => setTimeout(r, 500));
    }
  }

  async webSocketMessage(_ws: WebSocket, msg: string | ArrayBuffer) {
    if (typeof msg !== "string") return;
    const m = JSON.parse(msg) as { id?: string; rows?: Record<string, unknown>[]; error?: string };
    const p = m.id ? this.pending.get(m.id) : undefined;
    if (!p) return;
    if (m.error) p.reject(new Error(m.error)); else p.resolve(m.rows ?? []);
  }

  async webSocketClose(ws: WebSocket, code: number) {
    if (code !== 1000) {
      const drops = (await this.drops()).filter((d) => d.t > Date.now() - 7 * 86_400_000);
      await this.ctx.storage.put("drops", [...drops, { t: Date.now(), code }].slice(-300));
    }
    try { ws.close(code, "closing"); } catch { /* already closed */ }
  }
}

/** Query function for RoutedDb, backed by the PhoneLink object. */
export function phoneQuery(stub: DurableObjectStub) {
  return async (sql: string, params: unknown[]) => {
    const r = await stub.fetch("https://phone/query", { method: "POST", body: JSON.stringify({ sql, params }) });
    const body = (await r.json()) as { rows?: Record<string, unknown>[]; error?: string };
    if (!r.ok || !body.rows) throw new Error(body.error ?? `phone ${r.status}`);
    return body.rows;
  };
}

export type PhoneStatus = { connected: boolean; connected_at: number | null; last_ping: number | null; drops_24h: number; drop_reasons_24h?: Record<string, number>; last_drop: number | null;
  calls_24h?: number; avg_ms?: number; p95_ms?: number; max_ms?: number; install?: string | null; refused?: { t: number; install: string } | null };

export async function phoneStatus(stub: DurableObjectStub): Promise<PhoneStatus | null> {
  try { return (await (await stub.fetch("https://phone/status")).json()) as PhoneStatus; } catch { return null; }
}

export type CallResult = { status: "delivered" | "offline" | "failed" | "timeout"; rows?: Record<string, unknown>[]; error?: string };

/** Send a command to the phone and get its answer. */
export async function phoneCall(stub: DurableObjectStub, cmd: Record<string, unknown>): Promise<CallResult> {
  const r = await stub.fetch("https://phone/command", { method: "POST", body: JSON.stringify(cmd) });
  return (await r.json()) as CallResult;
}

export async function phoneCommand(stub: DurableObjectStub, cmd: Record<string, unknown>): Promise<"delivered" | "offline" | "failed" | "timeout"> {
  return (await phoneCall(stub, cmd)).status;
}

export const phoneExec = (stub: DurableObjectStub) => (statements: { sql: string; params: unknown[] }[]) => phoneCommand(stub, { kind: "sql", statements });
