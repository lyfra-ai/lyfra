import { iconResponse } from "./icon.ts";
import { WebStandardStreamableHTTPServerTransport } from "@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js";
import { RoutedDb } from "./db.ts";
import { fileIssue } from "./feedback.ts";
import * as appFeedback from "./appfeedback.ts";
import { jsonCapped } from "./body.ts";
import { phoneCall, phoneCommand, phoneExec, phoneQuery, phoneStatus } from "./live.ts";
export { PhoneLink } from "./live.ts";
import { createServer } from "./mcp/server.ts";
import { phoneConnectorKey } from "./connector.ts";
import { bearerKey, handleOAuth, unauthorized } from "./oauth.ts";
import { claimable, makeClaim, readClaim, sha256Hex, type Claim } from "./claim.ts";

export interface Env {
  /** Holds the phone's live connection (live mode: detailed data stays on the phone). */
  PHONE: DurableObjectNamespace;
  /** Latest APK for the phone's self-updater. */
  UPDATES: KVNamespace;
  /** The developer machine's token for publishing APKs. */
  DEPLOY_TOKEN?: string;
  /** Private beta download link for testers (/beta/<BETA_TOKEN>/lyfra.apk). Unset = no beta link. */
  BETA_TOKEN?: string;
  /** Unset on a relay that is claimed by the first phone to connect (see claim.ts). */
  DEVICE_TOKEN?: string;
  MCP_SECRET?: string;
  /** "off" = never let a phone claim this relay; DEVICE_TOKEN must be set. */
  CLAIM?: string;
  /** Filled per request (never bindings): the claim, and the hash of the connector key the phone shows now. */
  claim?: Claim | null;
  connectorHash?: string;
  /** JSON list of limited keys: [{name, hash (sha256 hex of the secret), scopes, readOnly, notify}]. See scripts/keys.mjs. */
  MCP_KEYS?: string;
  /** Feedback: fine-grained token (issues on the feedback repo only), the repo, and the signing secret the dev machine checks. */
  GITHUB_TOKEN?: string;
  FEEDBACK_REPO?: string;
  FEEDBACK_SIGNING_KEY?: string;
  /** Optional secrets (not in code, so the repo can be open-sourced). */
  OWNER_NAME?: string;
  OWNER_LOCATION?: string;
  /** "off" to stop accepting the connector key the phone shows (derived from DEVICE_TOKEN). Default: on. */
  PHONE_CONNECTOR?: string;
  /** "off" to return other people's names and full calendar addresses. Default: redacted. */
  REDACT_PEOPLE?: string;
}

/** Compare secrets without leaking their content or length: SHA-256 both, then a timing-safe compare. */
const enc = new TextEncoder();
async function sha256(s: string): Promise<Uint8Array> { return new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(s))); }
const hex = (b: Uint8Array) => [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
async function same(a: string | null | undefined, b: string | undefined): Promise<boolean> {
  if (!a || !b) return false;
  const [x, y] = await Promise.all([sha256(a), sha256(b)]);
  return crypto.subtle.timingSafeEqual(x, y);
}

/** Is this bearer the phone's device token? The DEVICE_TOKEN secret, or on a claimed relay the token that claimed it. */
async function isDevice(bearer: string | null | undefined, env: Env): Promise<boolean> {
  if (env.DEVICE_TOKEN) return same(bearer, env.DEVICE_TOKEN);
  return !!bearer && !!env.claim && (await same(await sha256Hex(bearer), env.claim.device));
}

/** A connection key: what it may do is decided here, not by the URL. MCP_KEYS holds only hashes. */
type KeySpec = { name: string; hash: string; scopes?: string[]; readOnly?: boolean; notify?: boolean };
async function keyFor(secret: string, env: Env): Promise<KeySpec | null> {
  if (await same(secret, env.MCP_SECRET)) return { name: "full", hash: "" };
  // The connector key the phone shows: its hash is known per request (from DEVICE_TOKEN, or from the claim).
  if (env.PHONE_CONNECTOR !== "off" && env.connectorHash && secret && (await same(await sha256Hex(secret), env.connectorHash))) return { name: "phone-connector", hash: env.connectorHash };
  if (!env.MCP_KEYS) return null;
  const h = await sha256(secret);
  for (const k of JSON.parse(env.MCP_KEYS) as KeySpec[]) {
    // These names mean something else in tokens ("full" is the unrestricted key): a limited key can never carry one.
    if (k.name === "full" || k.name === "phone-connector" || k.name.startsWith("acct:")) continue;
    const kb = new Uint8Array((k.hash.match(/../g) ?? []).map((x) => parseInt(x, 16)));
    if (kb.length === h.length && crypto.subtle.timingSafeEqual(h, kb)) return k;
  }
  return null;
}

/** No caching anywhere (personal data), no sniffing, no embedding, no referrers. */
const SECURITY_HEADERS = {
  "cache-control": "no-store",
  "x-content-type-options": "nosniff",
  "x-frame-options": "DENY",
  "referrer-policy": "no-referrer",
  "strict-transport-security": "max-age=63072000; includeSubDomains",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", ...SECURITY_HEADERS } });
/** Every refusal looks the same, so probing reveals nothing about which paths exist. */
const notFound = () => json({ error: "not found" }, 404);

function withSecurityHeaders(res: Response): Response {
  const r = new Response(res.body, res);
  for (const [k, v] of Object.entries(SECURITY_HEADERS)) r.headers.set(k, v);
  return r;
}


export default {
  /**
   * A pass-through and nothing else: no database, nothing about you stored here. Claude's MCP requests
   * are answered by the phone over its live link (reads and writes); /health is a liveness check.
   */
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);

    // HTTPS only. A plain-HTTP request has already exposed whatever secret it carried, so it gets
    // refused rather than redirected (a redirect would teach clients that http works).
    if (url.protocol !== "https:" && url.hostname !== "localhost" && url.hostname !== "127.0.0.1") {
      return json({ error: "https required" }, 403);
    }

    if (url.pathname === "/health") return json({ ok: true });

    // A relay without a DEVICE_TOKEN secret belongs to the first phone that connects (claim.ts). Its OAuth
    // tokens are signed with the claim's own random secret; with neither, nothing can sign in at all.
    let claim: Claim | null = null;
    if (!env.DEVICE_TOKEN && env.CLAIM !== "off") {
      claim = await readClaim(env.UPDATES);
      const bearer = req.headers.get("authorization")?.replace(/^Bearer\s+/i, "");
      if (!claim && url.pathname === "/live" && req.headers.get("upgrade")?.toLowerCase() === "websocket" && claimable(bearer)) claim = await makeClaim(env.UPDATES, bearer);
    }
    // Per-request view of the configuration (bindings stay reachable through the prototype).
    env = Object.assign(Object.create(env), {
      claim,
      // MCP_SECRET is optional: without it, sign-in tokens are signed with a secret derived from the device token
      // (so only DEVICE_TOKEN has to be set), and the key for the AI is the one the phone shows.
      MCP_SECRET: env.MCP_SECRET ?? claim?.signing ?? (env.DEVICE_TOKEN && env.DEVICE_TOKEN.length >= 32 ? await sha256Hex("lyfra-oauth-signing|" + env.DEVICE_TOKEN) : undefined),
      connectorHash: env.DEVICE_TOKEN ? await sha256Hex(await phoneConnectorKey(env.DEVICE_TOKEN)) : claim?.connector,
    });
    // No secret to sign or check anything with: refuse rather than fall back to a guessable key.
    const needsSecret = url.pathname !== "/live" && !url.pathname.startsWith("/update/") && !url.pathname.startsWith("/beta/") && url.pathname !== "/feedback";
    if (needsSecret && (!env.MCP_SECRET || env.MCP_SECRET.length < 32)) return notFound();
    // Connector icon: public, it's only the logo.
    const icon = iconResponse(url.pathname);
    if (icon) return icon;

    // Phone → relay: the live connection Claude's questions are forwarded over.
    if (url.pathname === "/live") {
      if (req.headers.get("upgrade")?.toLowerCase() !== "websocket") return notFound();
      if (!(await isDevice(req.headers.get("authorization")?.replace(/^Bearer\s+/i, ""), env))) return notFound();
      return env.PHONE.get(env.PHONE.idFromName("phone")).fetch(req);
    }

    // App updates. The laptop publishes (deploy token); the phone checks and downloads (device token).
    // Android only installs an update signed with the same key as the installed app, so a bad upload can't replace it.
    // Private beta: testers install and update through Obtainium from this link; only people given it can download.
    const beta = url.pathname.match(/^\/beta\/([^/]+)\/lyfra\.apk$/);
    if (beta && (req.method === "GET" || req.method === "HEAD")) {
      if (!env.BETA_TOKEN || !(await same(beta[1], env.BETA_TOKEN))) return notFound();
      const m = await env.UPDATES.getWithMetadata<{ sha256?: string; versionName?: string; at?: number }>("apk", { type: "stream" });
      if (!m.value) return notFound();
      const headers: Record<string, string> = {
        "content-type": "application/vnd.android.package-archive", "content-disposition": `attachment; filename="lyfra-${m.metadata?.versionName ?? "latest"}.apk"`,
        ...SECURITY_HEADERS,
      };
      if (m.metadata?.sha256) headers.etag = `"${m.metadata.sha256}"`;
      if (m.metadata?.at) headers["last-modified"] = new Date(m.metadata.at).toUTCString();
      if (req.method === "HEAD") { await m.value.cancel(); return new Response(null, { headers }); }
      return new Response(m.value, { headers });
    }

    if (url.pathname.startsWith("/update/")) {
      const bearer = req.headers.get("authorization")?.replace(/^Bearer\s+/i, "");
      if (url.pathname === "/update/upload" && req.method === "PUT") {
        if (!(await same(bearer, env.DEPLOY_TOKEN))) return notFound();
        const apk = await req.arrayBuffer();
        if (apk.byteLength < 1_000_000 || apk.byteLength > 25 * 1024 * 1024) return json({ error: "bad size" }, 400);
        const sha = [...new Uint8Array(await crypto.subtle.digest("SHA-256", apk))].map((b) => b.toString(16).padStart(2, "0")).join("");
        if (sha !== req.headers.get("x-sha256")) return json({ error: "checksum mismatch" }, 400);
        const meta = { versionCode: Number(req.headers.get("x-version-code")), versionName: req.headers.get("x-version-name") ?? "", sha256: sha, size: apk.byteLength, at: Date.now() };
        if (!Number.isInteger(meta.versionCode) || meta.versionCode <= 0) return json({ error: "bad version" }, 400);
        await env.UPDATES.put("apk", apk, { metadata: meta });
        const pushed = await phoneCommand(env.PHONE.get(env.PHONE.idFromName("phone")), { kind: "update", versionCode: meta.versionCode }).catch(() => "offline");
        return json({ ok: true, ...meta, phone: pushed });
      }
      if (!(await isDevice(bearer, env)) || req.method !== "GET") return notFound();
      if (url.pathname === "/update/latest") {
        const m = await env.UPDATES.getWithMetadata("apk", { type: "stream" });
        if (!m.value) return json({ versionCode: 0 });
        await m.value.cancel();
        return json(m.metadata ?? { versionCode: 0 });
      }
      if (url.pathname === "/update/apk") {
        const m = await env.UPDATES.getWithMetadata("apk", { type: "stream" });
        if (!m.value) return notFound();
        return new Response(m.value, { headers: { "content-type": "application/vnd.android.package-archive", ...SECURITY_HEADERS } });
      }
      return notFound();
    }

    // Feedback page in the app, from anyone's copy of Lyfra. It becomes an issue in the feedback repo.
    // The owner's phone (device token) files a signed report that the developer's machine acts on;
    // everyone else's is filed unsigned and only read, unless the owner approves it. If GitHub is down
    // it's kept in KV so nothing is lost. The laptop can list those with the deploy token.
    if (url.pathname === "/feedback") {
      const bearer = req.headers.get("authorization")?.replace(/^Bearer\s+/i, "");
      if (req.method === "GET") return (await same(bearer, env.DEPLOY_TOKEN)) ? json({ feedback: await appFeedback.list(env.UPDATES) }) : notFound();
      if (req.method !== "POST") return notFound();
      const owner = !!bearer && (await isDevice(bearer, env));
      if (!owner && !(await appFeedback.allowed(env.UPDATES, req.headers.get("cf-connecting-ip") ?? "unknown"))) return json({ error: "Too many reports for now. Please try again in an hour." }, 429);
      const raw = await jsonCapped(req, 20_000);
      if (raw === undefined) return json({ error: "too long" }, 413);
      const f = appFeedback.shape(raw);
      if (!f) return json({ error: "empty" }, 400);
      try {
        const n = await appFeedback.fileToGitHub(env, f, owner, (r) => fileIssue(env, "phone-app", r));
        return json({ ok: true, issue: n });
      } catch {
        await appFeedback.save(env.UPDATES, f);
        return json({ ok: true, kept: true });
      }
    }

    // OAuth sign-in for the connector (discovery, registration, sign-in page, tokens). Nothing stored.
    const oauth = await handleOAuth(req, url, env, (s) => keyFor(s, env));
    if (oauth) return oauth;

    // Claude → relay: MCP over Streamable HTTP, stateless. Either /mcp with an OAuth bearer token,
    // or the older /mcp/<key> URL where the secret in the path is the auth.
    const m = url.pathname.match(/^\/mcp(?:\/([^/]+))?\/?$/);
    if (m) {
      const key = m[1] ? await keyFor(m[1], env) : await bearerKey(req, env);
      if (!key) return m[1] ? notFound() : unauthorized(url.origin);
      const phone = env.PHONE.get(env.PHONE.idFromName("phone"));
      const transport = new WebStandardStreamableHTTPServerTransport({ sessionIdGenerator: undefined, enableJsonResponse: true });
      // A key's own scopes always apply; ?scopes= can only narrow them further, never widen.
      const sc = url.searchParams.get("scopes");
      const asked = sc ? sc.split(",").map((x) => x.trim()) : null;
      const scopes = key.scopes ? (asked ? key.scopes.filter((x) => asked.includes(x)) : key.scopes) : asked;
      const server = createServer(new RoutedDb(null, phoneQuery(phone), phoneExec(phone)), {
        ownerName: env.OWNER_NAME, location: env.OWNER_LOCATION, origin: url.origin,
        redactPeople: env.REDACT_PEOPLE !== "off",
        phoneStatus: () => phoneStatus(phone),
        phoneCommand: (cmd) => phoneCommand(phone, cmd),
        phoneCall: (cmd) => phoneCall(phone, cmd),
        fileFeedback: (r) => fileIssue(env, key.name, r),
        scopes: scopes ? new Set([...scopes, "status"]) : undefined,
        readOnly: key.readOnly === true, allowNotify: key.notify === true,
      });
      await server.connect(transport);
      return withSecurityHeaders(await transport.handleRequest(req));
    }
    return notFound();
  },
} satisfies ExportedHandler<Env>;
