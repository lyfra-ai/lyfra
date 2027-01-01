import { WebStandardStreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js";
import { iconResponse } from "../icon.ts";
import { RoutedDb } from "../db.ts";
import { PhoneLink as BasePhoneLink, phoneCall, phoneCommand, phoneExec, phoneQuery, phoneStatus } from "../live.ts";
import { createServer } from "../mcp/server.ts";
import { bearerKey, handleOAuth, unauthorized, type KeySpec } from "../oauth.ts";
import * as appFeedback from "../appfeedback.ts";
import { phoneConnectorKey } from "../connector.ts";
import { jsonCapped } from "../body.ts";
import { DurableObject } from "cloudflare:workers";
import { ACCOUNT_ID, accountIdOf, accountIdOfKey, revokedSet, same, sha256hex, trialDays, trialOf, type Trial } from "./accounts.ts";

/**
 * Lyfra trial relay: lets someone try Lyfra with their AI for two weeks before setting up their own relay.
 *
 * Like a personal relay it stores nobody's data: the AI's questions go over a live link to the phone of the
 * account the key belongs to, and that phone answers from its own database. A key only ever reaches its own
 * phone. What differs from a personal relay:
 *   - anyone can join (a token the phone generates itself), so every account is limited: it ends TRIAL_DAYS
 *     after its first connect, and has a daily request allowance and a daily budget of waiting time;
 *   - every limit is counted in one place (Gate) that can't be raced, and new accounts per day are capped,
 *     so strangers can't use up the storage writes everyone shares;
 *   - it never delivers app updates (a relay open to strangers must not be able to hand out an APK);
 *   - TRIAL = "off" closes it for everyone at once.
 * It also takes the app's Feedback page reports (POST /feedback) and files them as GitHub issues.
 */
export interface Env {
  /** One live connection per account (Durable Object named "acct:<id>"). */
  PHONE: DurableObjectNamespace;
  /** Account ids with join times, and feedback kept when GitHub can't be reached. One write per new account. */
  UPDATES: KVNamespace;
  /** Every counter and single-use code (one object, so two requests can never both take the last place). */
  GATE: DurableObjectNamespace;
  /** Root secret that OAuth tokens are signed with. Changing it signs every AI out. */
  SHARED_SECRET: string;
  /** The operator's token: the account list. */
  DEPLOY_TOKEN: string;
  /** Comma-separated account ids that are cut off. */
  REVOKED?: string;
  /** "off" = the whole trial is closed: no phone links, no AI requests, no new accounts. */
  TRIAL?: string;
  /** Length of a trial in days (default 14). */
  TRIAL_DAYS?: string;
  /** Most accounts that may be in their trial at once. Unset = no cap. */
  MAX_ACCOUNTS?: string;
  /** Requests one account's AI may make in a day (default 2000). */
  DAILY_REQUESTS?: string;
  /** New accounts in a day, over everyone (default 300). Keeps storage writes far below the free plan's daily limit. */
  NEW_ACCOUNTS_PER_DAY?: string;
  /** Feedback: a fine-grained GitHub token (issues on the feedback repo only) and that repo. */
  GITHUB_TOKEN?: string;
  FEEDBACK_REPO?: string;
}

/** Seconds of waiting on a phone (offline, or connected but not answering) one account may cause in a day. */
const WAIT_BUDGET_MS = 15 * 60_000;

/**
 * The phone link for a trial account. Two differences from a personal relay, both so that one account
 * can't keep this object busy all day at everyone's cost:
 *   - an offline phone is reported after a second, not waited for;
 *   - time spent waiting on a slow or silent phone is added up per day (kept in storage, so it survives
 *     this object being put to sleep), and past the budget further questions are refused until tomorrow.
 */
export class PhoneLink extends BasePhoneLink {
  private slow: { day: number; ms: number } | null = null;
  protected async socket(waitMs: number): Promise<WebSocket | undefined> { return super.socket(Math.min(waitMs, 1000)); }
  async fetch(req: Request): Promise<Response> {
    if (req.headers.get("upgrade")?.toLowerCase() === "websocket" || new URL(req.url).pathname === "/status") return super.fetch(req);
    const today = Math.floor(Date.now() / 86_400_000);
    this.slow ??= (await this.ctx.storage.get<{ day: number; ms: number }>("slow")) ?? { day: today, ms: 0 };
    if (this.slow.day !== today) this.slow = { day: today, ms: 0 };
    if (this.slow.ms > WAIT_BUDGET_MS) return Response.json({ error: "This trial account's phone has been too slow to answer today. It resets tomorrow." }, { status: 429 });
    const t0 = Date.now();
    try { return await super.fetch(req); } finally {
      const ms = Date.now() - t0;
      if (ms > 3000) { this.slow.ms += ms; await this.ctx.storage.put("slow", this.slow); }
    }
  }
}

/**
 * Counters and single-use marks for the whole trial relay, in one Durable Object. Each request is handled
 * to the end before the next one starts, so "is there room, then take it" can't be won twice. Holds only
 * keys like "join:<hash of network>:<hour>" with a count and an expiry; expired ones are swept hourly.
 */
export class Gate extends DurableObject {
  async fetch(req: Request): Promise<Response> {
    const b = (await req.json()) as { op: "take" | "get" | "put"; key: string; limit?: number; ttl?: number; value?: string };
    const now = Date.now();
    const cur = await this.ctx.storage.get<{ n?: number; v?: string; exp: number }>(b.key);
    const live = cur && cur.exp > now ? cur : undefined;
    if (b.op === "get") return Response.json({ value: live?.v ?? null });
    const exp = now + (b.ttl ?? 3600) * 1000;
    if (b.op === "take") {
      const n = live?.n ?? 0;
      if (n >= (b.limit ?? 0)) return Response.json({ ok: false });
      await this.ctx.storage.put(b.key, { n: n + 1, exp: live?.exp ?? exp });
    } else await this.ctx.storage.put(b.key, { v: b.value ?? "1", exp });
    if ((await this.ctx.storage.getAlarm()) === null) await this.ctx.storage.setAlarm(now + 3_600_000);
    return Response.json({ ok: true });
  }
  async alarm(): Promise<void> {
    const now = Date.now();
    const all = await this.ctx.storage.list<{ exp: number }>();
    const dead = [...all].filter(([, v]) => !(v?.exp > now)).map(([k]) => k);
    for (let i = 0; i < dead.length; i += 128) await this.ctx.storage.delete(dead.slice(i, i + 128));
    if (all.size > dead.length) await this.ctx.storage.setAlarm(now + 3_600_000);
  }
}
const gate = (env: Env, body: Record<string, unknown>) =>
  env.GATE.get(env.GATE.idFromName("gate")).fetch("https://gate/", { method: "POST", body: JSON.stringify(body) }).then((r) => r.json() as Promise<{ ok?: boolean; value?: string | null }>);
/** Takes one of [limit] places under [key] (kept [ttl] seconds). False when there is none left, or the gate can't be asked. */
const take = (env: Env, key: string, limit: number, ttl: number) => gate(env, { op: "take", key, limit, ttl }).then((r) => r.ok === true, () => false);
/** What sign-in needs to remember a used code for ten minutes: the same get/put it uses on a personal relay's KV. */
const codeStore = (env: Env) => ({
  get: (key: string) => gate(env, { op: "get", key }).then((r) => r.value ?? null),
  put: (key: string, value: string, o?: { expirationTtl?: number }) => gate(env, { op: "put", key, value, ttl: o?.expirationTtl ?? 600 }).then(() => undefined),
}) as unknown as KVNamespace;
const today = () => Math.floor(Date.now() / 86_400_000);
const netHash = async (ip: string) => (await sha256hex("net|" + ip)).slice(0, 16);

const SECURITY_HEADERS = {
  "cache-control": "no-store", "x-content-type-options": "nosniff", "x-frame-options": "DENY",
  "referrer-policy": "no-referrer", "strict-transport-security": "max-age=63072000; includeSubDomains",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", ...SECURITY_HEADERS } });
const notFound = () => json({ error: "not found" }, 404);
const bearer = (req: Request) => req.headers.get("authorization")?.replace(/^Bearer\s+/i, "") ?? null;
function withSecurityHeaders(res: Response): Response {
  const r = new Response(res.body, res);
  for (const [k, v] of Object.entries(SECURITY_HEADERS)) r.headers.set(k, v);
  return r;
}
/** Percent-decoding that can't throw on a malformed link. */
const decode = (s: string) => { try { return decodeURIComponent(s); } catch { return ""; } };
const phoneOf = (env: Env, id: string) => env.PHONE.get(env.PHONE.idFromName("acct:" + id));

const ENDED = "Your free trial has ended. Set up your own relay to keep using Lyfra with your AI: the install guide shows how.";
const CLOSED = "The free trial is closed right now. Set up your own relay to use Lyfra with your AI: the install guide shows how.";
const FULL = "The free trial is full right now. Set up your own relay, or try again in a few days.";
const ended = () => json({ error: "trial_ended", message: ENDED }, 410);
const closed = () => json({ error: "trial_closed", message: CLOSED }, 503);

/** New accounts: 10 per network per hour (the address is hashed, not kept), and a ceiling per day over everyone. */
async function joinAllowed(env: Env, ip: string): Promise<boolean> {
  if (!(await take(env, `join:${await netHash(ip)}:${Math.floor(Date.now() / 3_600_000)}`, 10, 3700))) return false;
  return take(env, `new:${today()}`, Number(env.NEW_ACCOUNTS_PER_DAY) || 300, 90_000);
}
/** Accounts still inside their trial. Only counted when a new one asks to join and a cap is set. */
async function activeAccounts(env: Env, days: number): Promise<number> {
  let n = 0, cursor: string | undefined;
  const since = Date.now() - days * 86_400_000;
  do {
    const page = await env.UPDATES.list<{ joined?: number }>({ prefix: "acct:", cursor });
    n += page.keys.filter((k) => (k.metadata?.joined ?? 0) > since).length;
    cursor = page.list_complete ? undefined : page.cursor;
  } while (cursor);
  return n;
}
async function joinedAt(env: Env, id: string): Promise<number | null> {
  const v = await env.UPDATES.get(`acct:${id}`);
  if (!v) return null;
  const j = (JSON.parse(v) as { joined?: number }).joined;
  return typeof j === "number" ? j : null;
}
/** An account's trial, or null if there is no such account or it is cut off. */
async function trialFor(env: Env, id: string, revoked: Set<string>): Promise<Trial | null> {
  if (!ACCOUNT_ID.test(id) || revoked.has(id)) return null;
  const j = await joinedAt(env, id);
  return j === null ? null : trialOf(j, trialDays(env.TRIAL_DAYS));
}

type Device = { id: string; trial: Trial } | { refuse: Response } | null;
/**
 * The account a device token belongs to. On the phone's live connect ([ip] given) a new account is
 * recorded (rate-limited per network and per day, and refused when the trial is full). Anywhere else an
 * unknown token is simply unknown. That record is the only thing written for an account.
 */
async function device(env: Env, token: string | null, revoked: Set<string>, ip?: string): Promise<Device> {
  const id = await accountIdOf(token);
  if (!id || revoked.has(id)) return null;
  const days = trialDays(env.TRIAL_DAYS);
  let joined = await joinedAt(env, id);
  if (joined === null) {
    if (ip === undefined) return null;
    if (!(await joinAllowed(env, ip))) return { refuse: json({ error: "too_many", message: "Too many new trials from this network. Please try again in an hour." }, 429) };
    const cap = Number(env.MAX_ACCOUNTS);
    if (cap > 0 && (await activeAccounts(env, days)) >= cap) return { refuse: json({ error: "trial_full", message: FULL }, 503) };
    joined = Date.now();
    await env.UPDATES.put(`acct:${id}`, JSON.stringify({ joined }), { metadata: { joined } });
  }
  const trial = trialOf(joined, days);
  if (trial.state === "ended") return { refuse: ended() };
  return { id, trial };
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    if (url.protocol !== "https:" && url.hostname !== "localhost" && url.hostname !== "127.0.0.1") return json({ error: "https required" }, 403);
    if (!env.SHARED_SECRET || env.SHARED_SECRET.length < 32) return json({ error: "relay not set up" }, 503);
    const revoked = revokedSet(env.REVOKED);
    const open = env.TRIAL !== "off";
    const days = trialDays(env.TRIAL_DAYS);

    if (url.pathname === "/health") return json({ ok: true, trial: true });
    const icon = iconResponse(url.pathname);
    if (icon) return icon;

    // What the app shows before and during a trial. With a phone's token: that account's own days left.
    if (url.pathname === "/trial" && req.method === "GET") {
      const tok = bearer(req);
      if (!tok) return json({ open, days });
      const id = await accountIdOf(tok);
      const t = id ? await trialFor(env, id, revoked) : null;
      return json(t ? { open, days, state: t.state, ends: t.ends, daysLeft: t.daysLeft } : { open, days, state: "none" });
    }

    // The app's Feedback page, from anyone's copy of Lyfra: becomes an issue in the feedback repo.
    // Works even when the trial is closed. Kept in KV if GitHub can't be reached; the operator can list those.
    if (url.pathname === "/feedback") {
      if (req.method === "GET") return (await same(bearer(req), env.DEPLOY_TOKEN)) ? json({ feedback: await appFeedback.list(env.UPDATES) }) : notFound();
      if (req.method !== "POST") return notFound();
      const raw = await jsonCapped(req, 20_000);
      if (raw === undefined) return json({ error: "too long" }, 413);
      const f = appFeedback.shape(raw);
      if (!f) return json({ error: "empty" }, 400);
      // 5 an hour from one network, 200 a day in all.
      const net = await netHash(req.headers.get("cf-connecting-ip") ?? "unknown");
      if (!(await take(env, `fb:${net}:${Math.floor(Date.now() / 3_600_000)}`, 5, 3700)) || !(await take(env, `fb:all:${today()}`, 200, 90_000)))
        return json({ error: "Too many reports for now. Please try again in an hour." }, 429);
      try {
        // Contact details never go into the issue (the repo may be readable by others): that report is also kept here for the operator.
        const pub = f.contact ? { ...f, contact: undefined, text: `${f.text}\n\n(Contact details were given. They are kept on the relay, not here.)` } : f;
        const n = await appFeedback.fileToGitHub(env, pub, false, async () => { throw new Error("unsigned only"); });
        if (f.contact) await appFeedback.save(env.UPDATES, { ...f, text: `[issue ${n}] ${f.text}` });
        return json({ ok: true, issue: n });
      } catch {
        await appFeedback.save(env.UPDATES, f);
        return json({ ok: true, kept: true });
      }
    }

    // The operator: the account list (ids, join dates, whether the phone is connected). Nobody's data.
    if (url.pathname === "/admin/accounts" && req.method === "GET") {
      if (!(await same(bearer(req), env.DEPLOY_TOKEN))) return notFound();
      const out: unknown[] = [];
      let cursor: string | undefined;
      do {
        const page = await env.UPDATES.list<{ joined?: number }>({ prefix: "acct:", cursor });
        for (const k of page.keys) {
          const id = k.name.slice(5), t = trialOf(k.metadata?.joined ?? 0, days);
          const st = t.state === "active" ? await phoneStatus(phoneOf(env, id)).catch(() => null) : null;
          out.push({ account: id, joined: t.joined, ends: t.ends, state: revoked.has(id) ? "revoked" : t.state, online: st?.connected === true, calls_24h: st?.calls_24h ?? 0 });
        }
        cursor = page.list_complete ? undefined : page.cursor;
      } while (cursor);
      return json({ open, days, accounts: out });
    }
    if (url.pathname.startsWith("/admin/")) return notFound();

    // Everything below is the trial itself.
    if (!open) return closed();

    // Phone → relay: each phone's live link, in its own account's slot.
    if (url.pathname === "/live") {
      if (req.headers.get("upgrade")?.toLowerCase() !== "websocket") return notFound();
      const d = await device(env, bearer(req), revoked, req.headers.get("cf-connecting-ip") ?? "unknown");
      if (!d) return notFound();
      if ("refuse" in d) return d.refuse;
      return phoneOf(env, d.id).fetch(req);
    }

    // AI sign-in. Tokens carry the account ("acct:<id>"); a cut-off account's stop working at once, and
    // an ended trial's are refused where they are used (below).
    const oauthEnv = {
      MCP_SECRET: "trial-oauth|" + env.SHARED_SECRET, UPDATES: codeStore(env),
      accountOk: (name: string) => name.startsWith("acct:") && ACCOUNT_ID.test(name.slice(5)) && !revoked.has(name.slice(5)),
    };
    // The connector key the app shows names its account by hash. Only accounts that exist and are still in their trial.
    const keyFor = async (secret: string): Promise<KeySpec | null> => {
      const id = await accountIdOfKey(secret);
      const t = id ? await trialFor(env, id, revoked) : null;
      return t?.state === "active" ? { name: "acct:" + id, hash: "" } : null;
    };
    // The sign-in box is forgiving: people paste the whole connector link, or the device token, as often as the key.
    const signInKey = async (pasted: string): Promise<KeySpec | null> => {
      let secret = pasted.trim();
      if (secret.includes("/mcp/")) secret = decode(secret.slice(secret.lastIndexOf("/mcp/") + 5)).replace(/[/?#].*$/, "");
      const d = await device(env, secret, revoked);
      if (d && "id" in d) secret = await phoneConnectorKey(secret);
      return keyFor(secret);
    };
    const oauth = await handleOAuth(req, url, oauthEnv, signInKey);
    if (oauth) return oauth;

    // AI → the phone of the account the key or token belongs to. Nothing else is reachable.
    const mm = url.pathname.match(/^\/mcp(?:\/([^/]+))?\/?$/);
    if (mm) {
      const key = mm[1] ? await keyFor(decode(mm[1])) : await bearerKey(req, oauthEnv);
      if (!key) return mm[1] ? notFound() : unauthorized(url.origin);
      if (!key.name.startsWith("acct:")) return notFound();
      const id = key.name.slice(5);
      const t = await trialFor(env, id, revoked);
      if (!t) return notFound();
      if (t.state === "ended") return ended();
      if (!(await take(env, `req:${id}:${today()}`, Number(env.DAILY_REQUESTS) || 2000, 90_000)))
        return json({ error: "daily_allowance", message: "This trial account has used today's allowance. It resets tomorrow." }, 429);
      const phone = phoneOf(env, id);
      const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
      const sc = url.searchParams.get("scopes");
      const server = createServer(new RoutedDb(null, phoneQuery(phone), phoneExec(phone)), {
        origin: url.origin, redactPeople: true,
        phoneStatus: () => phoneStatus(phone),
        phoneCommand: (cmd) => phoneCommand(phone, cmd),
        phoneCall: (cmd) => phoneCall(phone, cmd),
        // No report_feedback tool here: people use the app's Feedback page instead.
        scopes: sc ? new Set([...sc.split(",").map((x) => x.trim()), "status"]) : undefined,
        readOnly: false, allowNotify: false,
      });
      await server.connect(transport);
      return withSecurityHeaders(await transport.handleRequest(req));
    }
    return notFound();
  },
} satisfies ExportedHandler<Env>;
