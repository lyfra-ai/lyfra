import { describe, it } from "node:test";
import assert from "node:assert";
import { createHash, randomBytes } from "node:crypto";
import { bearerKey, handleOAuth, allowedRedirect, type KeySpec } from "../src/oauth.ts";

const kv = new Map<string, string>();
const env = {
  MCP_SECRET: "s3cret-full-key-xxxxxxxxxxxxxxxx",
  MCP_KEYS: JSON.stringify([{ name: "routine", hash: createHash("sha256").update("routine-key").digest("hex"), scopes: ["health"], readOnly: true }]),
  UPDATES: { get: async (k: string) => kv.get(k) ?? null, put: async (k: string, v: string) => { kv.set(k, v); } } as unknown as KVNamespace,
};
const keyFor = async (s: string): Promise<KeySpec | null> =>
  s === env.MCP_SECRET ? { name: "full", hash: "" }
    : s === "routine-key" ? (JSON.parse(env.MCP_KEYS) as KeySpec[])[0] : null;
const O = "https://relay.example";
const call = (path: string, init?: RequestInit) => handleOAuth(new Request(O + path, init), new URL(O + path), env, keyFor);
const b64u = (b: Buffer) => b.toString("base64url");
const REDIRECT = "https://claude.ai/api/mcp/auth_callback";

async function signIn(key: string) {
  const reg = await (await call("/register", { method: "POST", body: JSON.stringify({ redirect_uris: [REDIRECT], client_name: "Claude" }) }))!.json() as { client_id: string };
  const verifier = b64u(randomBytes(32));
  const challenge = b64u(createHash("sha256").update(verifier).digest());
  const q = { response_type: "code", client_id: reg.client_id, redirect_uri: REDIRECT, state: "xyz", code_challenge: challenge, code_challenge_method: "S256" };
  const pageRes = (await call("/authorize?" + new URLSearchParams(q)))!;
  assert.equal(pageRes.status, 200);
  assert.match(await pageRes.text(), /Connect Claude to Lyfra/);
  const post = (await call("/authorize", { method: "POST", body: new URLSearchParams({ ...q, key }) }))!;
  return { reg, verifier, post };
}

describe("OAuth", () => {
  it("advertises itself", async () => {
    const pr = await (await call("/.well-known/oauth-protected-resource"))!.json() as { resource: string; authorization_servers: string[] };
    assert.equal(pr.resource, O + "/mcp");
    const as = await (await call("/.well-known/oauth-authorization-server"))!.json() as { token_endpoint: string; code_challenge_methods_supported: string[] };
    assert.equal(as.token_endpoint, O + "/token");
    assert.deepEqual(as.code_challenge_methods_supported, ["S256"]);
    assert.equal(await call("/elsewhere"), null);
  });

  it("signs in with the full key, then the token opens /mcp; codes are single-use; refresh works", async () => {
    const { reg, verifier, post } = await signIn(env.MCP_SECRET);
    assert.equal(post.status, 302);
    const loc = new URL(post.headers.get("location")!);
    assert.equal(loc.origin + loc.pathname, REDIRECT);
    assert.equal(loc.searchParams.get("state"), "xyz");
    const code = loc.searchParams.get("code")!;
    const form = { grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: reg.client_id, code_verifier: verifier };
    const tok = await (await call("/token", { method: "POST", body: new URLSearchParams(form) }))!.json() as { access_token: string; refresh_token: string };
    const k = await bearerKey(new Request(O + "/mcp", { headers: { authorization: `Bearer ${tok.access_token}` } }), env);
    assert.equal(k?.name, "full");
    const again = (await call("/token", { method: "POST", body: new URLSearchParams(form) }))!;
    assert.equal(again.status, 400);
    const ref = await (await call("/token", { method: "POST", body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: tok.refresh_token, client_id: reg.client_id }) }))!.json() as { access_token: string };
    assert.ok(ref.access_token);
    // A refresh token isn't an access token.
    assert.equal(await bearerKey(new Request(O + "/mcp", { headers: { authorization: `Bearer ${tok.refresh_token}` } }), env), null);
  });

  it("a wrong key stays on the page; a wrong PKCE verifier is refused", async () => {
    const bad = await signIn("nope");
    assert.equal(bad.post.status, 401);
    const { reg, post } = await signIn("routine-key");
    const code = new URL(post.headers.get("location")!).searchParams.get("code")!;
    const r = (await call("/token", { method: "POST", body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: reg.client_id, code_verifier: b64u(randomBytes(32)) }) }))!;
    assert.equal(r.status, 400);
  });

  it("a limited key's token keeps its scopes and dies when the key is removed", async () => {
    const { reg, verifier, post } = await signIn("routine-key");
    const code = new URL(post.headers.get("location")!).searchParams.get("code")!;
    const tok = await (await call("/token", { method: "POST", body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: reg.client_id, code_verifier: verifier }) }))!.json() as { access_token: string };
    const req = () => new Request(O + "/mcp", { headers: { authorization: `Bearer ${tok.access_token}` } });
    const k = await bearerKey(req(), env);
    assert.deepEqual(k?.scopes, ["health"]);
    assert.equal(k?.readOnly, true);
    assert.equal(await bearerKey(req(), { ...env, MCP_KEYS: "[]" }), null);
    // Rotating the main secret signs everyone out.
    assert.equal(await bearerKey(req(), { ...env, MCP_SECRET: "rotated" }), null);
  });

  it("only registers safe redirect addresses and rejects unknown ones at sign-in", async () => {
    assert.ok(allowedRedirect("http://localhost:6274/cb"));
    assert.ok(!allowedRedirect("http://evil.example/cb"));
    assert.ok(!allowedRedirect("javascript:alert(1)"));
    const r = (await call("/register", { method: "POST", body: JSON.stringify({ redirect_uris: ["http://evil.example/cb"] }) }))!;
    assert.equal(r.status, 400);
    const reg = await (await call("/register", { method: "POST", body: JSON.stringify({ redirect_uris: [REDIRECT] }) }))!.json() as { client_id: string };
    const res = (await call("/authorize?" + new URLSearchParams({ response_type: "code", client_id: reg.client_id, redirect_uri: "https://evil.example/cb", code_challenge: "x".repeat(43), code_challenge_method: "S256" })))!;
    assert.equal(res.status, 400);
  });
});
