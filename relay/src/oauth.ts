/**
 * OAuth 2.1 for the connector, with nothing stored: client ids, codes and tokens are HMAC-signed blobs.
 * The sign-in page asks for one of the relay's connector keys (the full MCP_SECRET or a limited key),
 * and the token carries that key's name, so it gets exactly that key's scopes.
 *
 * Signing key = SHA-256("oauth|" + MCP_SECRET): rotating MCP_SECRET signs everyone out. A token for a
 * limited key stops working as soon as that key is removed from MCP_KEYS (its hash is checked each time).
 * Codes are single-use (a hash is remembered in KV for 10 minutes) and need PKCE (S256).
 */

export type KeySpec = { name: string; hash: string; scopes?: string[]; readOnly?: boolean; notify?: boolean };
/** connectorHash: SHA-256 (hex) of the connector key the phone shows right now; tokens issued for an older one stop working. */
/** accountOk: only the trial relay sets it. There a token names an account ("acct:<id>"), valid while that account isn't cut off. */
type Env = { MCP_SECRET?: string; MCP_KEYS?: string; PHONE_CONNECTOR?: string; connectorHash?: string; UPDATES: KVNamespace; accountOk?: (name: string) => boolean };

const enc = new TextEncoder();
const b64u = (b: Uint8Array) => btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const fromB64u = (s: string) => Uint8Array.from(atob(s.replace(/-/g, "+").replace(/_/g, "/") + "===".slice((s.length + 3) % 4)), (c) => c.charCodeAt(0));
const sha256 = async (s: string) => new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(s)));

const ACCESS_TTL = 30 * 86_400;   // 30 days
const REFRESH_TTL = 365 * 86_400; // a year; refreshed tokens roll forward
const CODE_TTL = 300;

async function hmacKey(env: Env) {
  // Never sign or check with a guessable key: a relay without its secret issues and accepts nothing.
  if (!env.MCP_SECRET || env.MCP_SECRET.length < 32) throw new Error("no signing secret");
  return crypto.subtle.importKey("raw", await sha256("oauth|" + env.MCP_SECRET), { name: "HMAC", hash: "SHA-256" }, false, ["sign", "verify"]);
}
export async function sign(env: Env, payload: Record<string, unknown>): Promise<string> {
  const body = b64u(enc.encode(JSON.stringify(payload)));
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", await hmacKey(env), enc.encode(body)));
  return `${body}.${b64u(sig)}`;
}
export async function verify(env: Env, token: string | null | undefined, typ: string): Promise<Record<string, any> | null> {
  if (!token || token.length > 4096) return null;
  const [body, sig, extra] = token.split(".");
  if (!body || !sig || extra !== undefined) return null;
  let ok = false;
  try { ok = await crypto.subtle.verify("HMAC", await hmacKey(env), fromB64u(sig), enc.encode(body)); } catch { return null; }
  if (!ok) return null;
  let p: Record<string, any>;
  try { p = JSON.parse(new TextDecoder().decode(fromB64u(body))); } catch { return null; }
  if (p.t !== typ) return null;
  // Tokens and codes always carry an expiry; one without it was not issued by this code.
  if ((typ === "at" || typ === "rt" || typ === "code") && typeof p.exp !== "number") return null;
  if (typeof p.exp === "number" && p.exp < Date.now() / 1000) return null;
  return p;
}

/** The key a token was issued for, if it still exists. */
export function keyByName(env: Env, name: string, hash: string): KeySpec | null {
  // A personal relay never has accountOk, so account tokens (from a trial relay) are always refused on it.
  if (name.startsWith("acct:")) return env.accountOk?.(name) ? { name, hash: "" } : null;
  if (name === "full") return { name: "full", hash: "" };
  // Bound to the current device token: after it changes, tokens from the old connector key are refused.
  if (name === "phone-connector") return env.PHONE_CONNECTOR !== "off" && !!env.connectorHash && hash === env.connectorHash ? { name, hash } : null;
  if (!env.MCP_KEYS) return null;
  return (JSON.parse(env.MCP_KEYS) as KeySpec[]).find((k) => k.name === name && k.hash === hash) ?? null;
}

/** Bearer token on /mcp → the key it stands for. */
export async function bearerKey(req: Request, env: Env): Promise<KeySpec | null> {
  const tok = req.headers.get("authorization")?.match(/^Bearer\s+(\S+)$/i)?.[1];
  const p = await verify(env, tok, "at");
  return p ? keyByName(env, p.k, p.h) : null;
}

export function unauthorized(origin: string): Response {
  return new Response(JSON.stringify({ error: "invalid_token" }), {
    status: 401,
    headers: {
      "content-type": "application/json", "cache-control": "no-store",
      "www-authenticate": `Bearer resource_metadata="${origin}/.well-known/oauth-protected-resource"`,
    },
  });
}

const H = { "cache-control": "no-store", "x-content-type-options": "nosniff", "referrer-policy": "no-referrer" };
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json", "access-control-allow-origin": "*", ...H } });
const oauthError = (error: string, description: string, status = 400) => json({ error, error_description: description }, status);
const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]!);

/** Redirect targets a client may register: https anywhere, http only on this machine. */
export function allowedRedirect(u: string): boolean {
  try {
    const x = new URL(u);
    if (x.hash) return false;
    return x.protocol === "https:" || (x.protocol === "http:" && ["localhost", "127.0.0.1", "[::1]"].includes(x.hostname));
  } catch { return false; }
}

async function pkceOk(verifier: string | null, challenge: string): Promise<boolean> {
  if (!verifier || !/^[A-Za-z0-9._~-]{43,128}$/.test(verifier)) return false;
  return b64u(await sha256(verifier)) === challenge;
}

async function issueTokens(env: Env, k: string, h: string, cid: string) {
  const now = Math.floor(Date.now() / 1000);
  return {
    access_token: await sign(env, { t: "at", k, h, cid, exp: now + ACCESS_TTL }),
    token_type: "Bearer",
    expires_in: ACCESS_TTL,
    refresh_token: await sign(env, { t: "rt", k, h, cid, exp: now + REFRESH_TTL }),
  };
}

function page(origin: string, q: Record<string, string>, clientName: string, error = ""): Response {
  const host = (() => { try { return new URL(q.redirect_uri).host; } catch { return "?"; } })();
  const hidden = Object.entries(q).map(([k, v]) => `<input type="hidden" name="${esc(k)}" value="${esc(v)}">`).join("");
  const html = `<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Connect to Lyfra</title><style>
body{font-family:system-ui,sans-serif;background:#f5f3ff;margin:0;display:grid;place-items:center;min-height:100vh}
main{background:#fff;padding:28px;border-radius:20px;max-width:380px;box-shadow:0 8px 30px #6d28d922}
h1{font-size:22px;margin:0 0 8px}p{color:#555;line-height:1.45}input[type=password]{width:100%;box-sizing:border-box;padding:12px;border:1px solid #ccc;border-radius:10px;font-size:15px}
button{margin-top:14px;width:100%;padding:12px;border:0;border-radius:10px;background:#6d28d9;color:#fff;font-size:15px}.err{color:#b91c1c}small{color:#777}.to{background:#fef3c7;color:#78350f;padding:10px 12px;border-radius:10px;font-size:14px}
</style></head><body><main><img src="${origin}/icon.svg" width="44" height="44" alt="">
<h1>Connect ${esc(clientName)} to Lyfra</h1>
<p class="to">This gives <b>${esc(host)}</b> access to your Lyfra data. Only continue if you started this from your AI app and that address belongs to it. The name above is whatever the app calls itself.</p>
<p>Paste your connector key: the secret from your relay setup, or the one the Lyfra app shows in Settings → Your AI → AI connection (Copy key). It decides what this connection may see.</p>
${error ? `<p class="err">${esc(error)}</p>` : ""}
<form method="post" action="/authorize">${hidden}<input type="password" name="key" autocomplete="off" autofocus required placeholder="Connector key">
<button type="submit">Allow</button></form>
<p><small>After signing in you'll go back to ${esc(host)}.</small></p></main></body></html>`;
  return new Response(html, {
    status: error ? 401 : 200,
    headers: { "content-type": "text/html; charset=utf-8", "x-frame-options": "DENY",
      "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'", ...H },
  });
}

/**
 * Discovery, registration, sign-in and token endpoints. Returns null for paths that aren't OAuth.
 * [keyFor] checks a pasted key the same way the old /mcp/<key> URL did.
 */
export async function handleOAuth(req: Request, url: URL, env: Env, keyFor: (secret: string) => Promise<KeySpec | null>): Promise<Response | null> {
  const origin = url.origin;
  const p = url.pathname;
  if (req.method === "OPTIONS" && (p.startsWith("/.well-known/") || p === "/token" || p === "/register")) {
    return new Response(null, { status: 204, headers: { "access-control-allow-origin": "*", "access-control-allow-methods": "GET, POST", "access-control-allow-headers": "content-type, authorization, mcp-protocol-version" } });
  }
  if (p === "/.well-known/oauth-protected-resource" || p === "/.well-known/oauth-protected-resource/mcp") {
    return json({ resource: `${origin}/mcp`, authorization_servers: [origin], bearer_methods_supported: ["header"], resource_name: "Lyfra" });
  }
  if (p === "/.well-known/oauth-authorization-server" || p === "/.well-known/openid-configuration") {
    return json({
      issuer: origin,
      authorization_endpoint: `${origin}/authorize`,
      token_endpoint: `${origin}/token`,
      registration_endpoint: `${origin}/register`,
      response_types_supported: ["code"],
      grant_types_supported: ["authorization_code", "refresh_token"],
      code_challenge_methods_supported: ["S256"],
      token_endpoint_auth_methods_supported: ["none"],
      scopes_supported: ["mcp"],
    });
  }

  // Dynamic client registration: the client id itself carries the registered redirect URIs.
  if (p === "/register" && req.method === "POST") {
    let meta: { redirect_uris?: unknown; client_name?: unknown };
    try { meta = await req.json(); } catch { return oauthError("invalid_client_metadata", "body must be JSON"); }
    if (!meta || typeof meta !== "object") return oauthError("invalid_client_metadata", "body must be a JSON object");
    const uris = Array.isArray(meta.redirect_uris) ? meta.redirect_uris.filter((u): u is string => typeof u === "string") : [];
    if (!uris.length || uris.length > 5 || !uris.every(allowedRedirect)) return oauthError("invalid_redirect_uri", "redirect_uris must be https (or http on localhost)");
    const name = typeof meta.client_name === "string" ? meta.client_name.slice(0, 60) : "An app";
    const client_id = await sign(env, { t: "client", ru: uris, n: name });
    return json({ client_id, client_name: name, redirect_uris: uris, grant_types: ["authorization_code", "refresh_token"], response_types: ["code"], token_endpoint_auth_method: "none", client_id_issued_at: Math.floor(Date.now() / 1000) }, 201);
  }

  if (p === "/authorize") {
    const src = req.method === "POST" ? new URLSearchParams(await req.text()) : url.searchParams;
    const q: Record<string, string> = {};
    for (const k of ["response_type", "client_id", "redirect_uri", "state", "code_challenge", "code_challenge_method", "scope", "resource"]) {
      const v = src.get(k); if (v !== null) q[k] = v.slice(0, 2000);
    }
    const client = await verify(env, q.client_id, "client");
    // Without a valid client and redirect we can't send the user back, so the error is shown here.
    if (!client || !q.redirect_uri || !(client.ru as string[]).includes(q.redirect_uri)) {
      return new Response("This sign-in link isn't valid (unknown app or return address). Start again from the app.", { status: 400, headers: { "content-type": "text/plain", ...H } });
    }
    const back = (params: Record<string, string>) => {
      const r = new URL(q.redirect_uri);
      for (const [k, v] of Object.entries(params)) r.searchParams.set(k, v);
      if (q.state) r.searchParams.set("state", q.state);
      return new Response(null, { status: 302, headers: { location: r.toString(), ...H } });
    };
    // Shown here rather than sent back: a redirect without any sign-in would make this an open redirect.
    if (q.response_type !== "code" || !q.code_challenge || q.code_challenge_method !== "S256") {
      return new Response("This sign-in link isn't valid (the app must use the code flow with PKCE S256). Start again from the app.", { status: 400, headers: { "content-type": "text/plain", ...H } });
    }
    if (req.method !== "POST") return page(origin, q, client.n ?? "An app");
    const key = await keyFor(src.get("key")?.trim() ?? "");
    if (!key) return page(origin, q, client.n ?? "An app", "That key isn't right. Check it and try again.");
    const code = await sign(env, { t: "code", k: key.name, h: key.hash, cid: q.client_id, ru: q.redirect_uri, cc: q.code_challenge, exp: Math.floor(Date.now() / 1000) + CODE_TTL, n: crypto.randomUUID() });
    return back({ code });
  }

  if (p === "/token" && req.method === "POST") {
    const f = new URLSearchParams(await req.text());
    const grant = f.get("grant_type");
    if (grant === "authorization_code") {
      const c = await verify(env, f.get("code"), "code");
      if (!c) return oauthError("invalid_grant", "code is invalid or expired");
      if (f.get("client_id") && f.get("client_id") !== c.cid) return oauthError("invalid_grant", "code was issued to another client");
      if (f.get("redirect_uri") !== c.ru) return oauthError("invalid_grant", "redirect_uri doesn't match");
      if (!(await pkceOk(f.get("code_verifier"), c.cc))) return oauthError("invalid_grant", "PKCE check failed");
      const used = `oauth-code:${b64u(await sha256(f.get("code")!))}`;
      if (await env.UPDATES.get(used)) return oauthError("invalid_grant", "code already used");
      await env.UPDATES.put(used, "1", { expirationTtl: 600 });
      if (!keyByName(env, c.k, c.h)) return oauthError("invalid_grant", "that key no longer exists");
      return json(await issueTokens(env, c.k, c.h, c.cid));
    }
    if (grant === "refresh_token") {
      const r = await verify(env, f.get("refresh_token"), "rt");
      if (!r || !keyByName(env, r.k, r.h)) return oauthError("invalid_grant", "refresh token is invalid, expired or its key was removed");
      if (f.get("client_id") && f.get("client_id") !== r.cid) return oauthError("invalid_grant", "token was issued to another client");
      return json(await issueTokens(env, r.k, r.h, r.cid));
    }
    return oauthError("unsupported_grant_type", "use authorization_code or refresh_token");
  }
  return null;
}
