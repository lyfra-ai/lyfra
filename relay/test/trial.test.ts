import { describe, it } from "node:test";
import assert from "node:assert";
import { createHash, randomBytes } from "node:crypto";
import worker, { Gate, PhoneLink, type Env } from "../src/trial/index.ts";
import { accountIdOf, trialDays, trialOf, DAY } from "../src/trial/accounts.ts";
import { phoneConnectorKey } from "../src/connector.ts";
import { keyByName } from "../src/oauth.ts";

const O = "https://trial.example";
const SECRET = "x".repeat(40) + "trial-secret";
const DEPLOY = "deploy-token-for-tests";

function makeEnv(extra: Partial<Env> = {}) {
  const kv = new Map<string, { v: string; meta?: unknown }>();
  const phones: string[] = []; // every account slot a request was sent to
  const UPDATES = {
    get: async (k: string) => kv.get(k)?.v ?? null,
    put: async (k: string, v: string, o?: { metadata?: unknown }) => { kv.set(k, { v, meta: o?.metadata }); },
    list: async ({ prefix }: { prefix: string }) => ({ list_complete: true, keys: [...kv.entries()].filter(([k]) => k.startsWith(prefix)).map(([name, e]) => ({ name, metadata: e.meta })) }),
  } as unknown as KVNamespace;
  const PHONE = {
    idFromName: (n: string) => n,
    get: (n: string) => { phones.push(n); return { fetch: async () => new Response(JSON.stringify({ phone: n })) }; },
  } as unknown as DurableObjectNamespace;
  // The real Gate, on a map instead of Durable Object storage.
  const gs = new Map<string, unknown>();
  const storage = {
    get: async (k: string) => gs.get(k), put: async (k: string, v: unknown) => { gs.set(k, v); },
    delete: async (ks: string[]) => { for (const k of ks) gs.delete(k); }, list: async () => new Map(gs),
    getAlarm: async () => null, setAlarm: async () => {},
  };
  const theGate = new Gate({ storage } as unknown as DurableObjectState, {} as never);
  const GATE = { idFromName: (n: string) => n, get: () => ({ fetch: (u: string, init: RequestInit) => theGate.fetch(new Request(u, init)) }) } as unknown as DurableObjectNamespace;
  const env: Env = { PHONE, UPDATES, GATE, SHARED_SECRET: SECRET, DEPLOY_TOKEN: DEPLOY, ...extra };
  /** Pretend this account joined [daysAgo] days ago. */
  const age = (id: string, daysAgo: number) => { const joined = Date.now() - daysAgo * DAY; kv.set(`acct:${id}`, { v: JSON.stringify({ joined }), meta: { joined } }); };
  return { env, kv, phones, age, gs, theGate };
}
const call = (env: Env, path: string, init?: RequestInit) => worker.fetch(new Request(O + path, init), env);
const newToken = () => randomBytes(32).toString("hex");
const liveReq = (tok: string, ip = randomBytes(4).toString("hex")) => ({ headers: { upgrade: "websocket", authorization: `Bearer ${tok}`, "cf-connecting-ip": ip } });
const INIT = { method: "POST", headers: { "content-type": "application/json", accept: "application/json, text/event-stream" },
  body: JSON.stringify({ jsonrpc: "2.0", id: 1, method: "initialize", params: { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } } }) };
const withBearer = (t: string) => ({ ...INIT, headers: { ...INIT.headers, authorization: `Bearer ${t}` } });
const REDIRECT = "https://claude.ai/api/mcp/auth_callback";

async function signIn(env: Env, pasted: string) {
  const reg = (await (await call(env, "/register", { method: "POST", body: JSON.stringify({ redirect_uris: [REDIRECT], client_name: "Claude" }) })).json()) as { client_id: string };
  const verifier = randomBytes(32).toString("base64url");
  const q = { response_type: "code", client_id: reg.client_id, redirect_uri: REDIRECT, state: "s", code_challenge: createHash("sha256").update(verifier).digest("base64url"), code_challenge_method: "S256" };
  const post = await call(env, "/authorize", { method: "POST", body: new URLSearchParams({ ...q, key: pasted }) });
  if (post.status !== 302) return null;
  const code = new URL(post.headers.get("location")!).searchParams.get("code")!;
  const tok = (await (await call(env, "/token", { method: "POST", body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: reg.client_id, code_verifier: verifier }) })).json()) as { access_token: string; refresh_token: string };
  return { ...tok, client: reg.client_id };
}

describe("trial relay: isolation between accounts", () => {
  it("each phone's live link lands in its own slot; bad tokens touch no phone", async () => {
    const { env, phones } = makeEnv();
    const tA = newToken(), tB = newToken();
    assert.equal((await call(env, "/live", liveReq(tA))).status, 200);
    assert.equal((await call(env, "/live", liveReq(tB))).status, 200);
    assert.deepEqual(phones, [`acct:${await accountIdOf(tA)}`, `acct:${await accountIdOf(tB)}`]);
    for (const bad of ["short", "", "a b".repeat(20), "x".repeat(300)]) assert.equal((await call(env, "/live", liveReq(bad))).status, 404, bad.slice(0, 10));
    assert.equal((await call(env, "/live", { headers: { upgrade: "websocket" } })).status, 404, "no token");
    assert.equal((await call(env, "/live", { headers: { authorization: `Bearer ${tA}` } })).status, 404, "not a websocket");
    assert.equal(phones.length, 2);
  });

  it("a connector key reaches only its own phone, and only after that phone has connected", async () => {
    const { env, phones } = makeEnv();
    const tA = newToken(), tB = newToken();
    const kA = await phoneConnectorKey(tA), kB = await phoneConnectorKey(tB);
    assert.equal((await call(env, `/mcp/${kA}`, INIT)).status, 404, "unknown until the phone connects");
    await call(env, "/live", liveReq(tA)); await call(env, "/live", liveReq(tB));
    phones.length = 0;
    assert.equal((await call(env, `/mcp/${kA}`, INIT)).status, 200);
    assert.equal((await call(env, `/mcp/${kB}`, INIT)).status, 200);
    assert.deepEqual(phones, [`acct:${await accountIdOf(tA)}`, `acct:${await accountIdOf(tB)}`]);
    phones.length = 0;
    // Things that must never reach a phone: the device token as a key, an account id, a made-up key, no key.
    for (const bad of [tA, (await accountIdOf(tA))!, "f".repeat(64), `${await accountIdOf(tA)}.${kB}`]) assert.equal((await call(env, `/mcp/${bad}`, INIT)).status, 404);
    assert.equal((await call(env, "/mcp", INIT)).status, 401);
    assert.equal((await call(env, "/mcp/%E0%A4%A", INIT)).status, 404, "a malformed link is a plain 404, not a crash");
    assert.equal((await call(env, "/mcp", withBearer(kA))).status, 401, "a connector key is not an OAuth token");
    assert.equal(phones.length, 0);
  });

  it("AI sign-in gives a token for that one account; another account's phone is never reached with it", async () => {
    const { env, phones } = makeEnv();
    const tA = newToken(), tB = newToken();
    await call(env, "/live", liveReq(tA)); await call(env, "/live", liveReq(tB));
    assert.equal(await signIn(env, newToken()), null, "a token that never connected can't sign in");
    const a = (await signIn(env, await phoneConnectorKey(tA)))!;
    assert.ok(a.access_token);
    assert.ok(await signIn(env, ` ${O}/mcp/${await phoneConnectorKey(tA)} `), "the whole link works in the sign-in box");
    assert.ok(await signIn(env, tA), "so does the device token");
    phones.length = 0;
    assert.equal((await call(env, "/mcp", withBearer(a.access_token))).status, 200);
    assert.deepEqual(phones, [`acct:${await accountIdOf(tA)}`]);
    assert.equal((await call(env, "/mcp", withBearer(a.access_token.slice(0, -2) + "zz"))).status, 401, "a tampered token is refused");
    // Cutting the account off kills the token and its refresh.
    env.REVOKED = (await accountIdOf(tA))!;
    assert.equal((await call(env, "/mcp", withBearer(a.access_token))).status, 401);
    assert.equal((await call(env, "/token", { method: "POST", body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: a.refresh_token, client_id: a.client }) })).status, 400);
    assert.equal((await call(env, "/live", liveReq(tA))).status, 404);
    assert.equal((await call(env, `/mcp/${await phoneConnectorKey(tA)}`, INIT)).status, 404);
  });

  it("a token signed by another relay's secret is refused", async () => {
    const one = makeEnv(), two = makeEnv({ SHARED_SECRET: "y".repeat(40) + "other-secret" });
    const t = newToken();
    await call(one.env, "/live", liveReq(t)); await call(two.env, "/live", liveReq(t));
    const tok = (await signIn(one.env, t))!;
    assert.equal((await call(two.env, "/mcp", withBearer(tok.access_token))).status, 401);
  });
});

describe("trial relay: the 14 days", () => {
  it("counts from the first connect on the relay's clock", () => {
    const now = 1_800_000_000_000;
    assert.deepEqual(trialOf(now, 14, now), { state: "active", joined: now, ends: now + 14 * DAY, daysLeft: 14 });
    assert.equal(trialOf(now - 13.5 * DAY, 14, now).daysLeft, 1);
    assert.equal(trialOf(now - 14 * DAY + 1, 14, now).state, "active");
    assert.equal(trialOf(now - 14 * DAY, 14, now).state, "ended");
    assert.equal(trialOf(now - 30 * DAY, 14, now).daysLeft, 0);
    assert.equal(trialDays(undefined), 14); assert.equal(trialDays("7"), 7); assert.equal(trialDays("0"), 14); assert.equal(trialDays("abc"), 14); assert.equal(trialDays("9999"), 14);
  });

  it("after 14 days the phone link, the connector key, sign-in and existing AI tokens all stop, with a clear message", async () => {
    const { env, phones, age } = makeEnv();
    const t = newToken(), id = (await accountIdOf(t))!, key = await phoneConnectorKey(t);
    await call(env, "/live", liveReq(t));
    const tok = (await signIn(env, key))!;
    age(id, 13.9);
    assert.equal((await call(env, "/live", liveReq(t))).status, 200, "still inside the trial");
    assert.equal((await call(env, `/mcp/${key}`, INIT)).status, 200);
    age(id, 14.1);
    phones.length = 0;
    const live = await call(env, "/live", liveReq(t));
    assert.equal(live.status, 410);
    assert.equal(((await live.json()) as { error: string }).error, "trial_ended");
    assert.equal((await call(env, `/mcp/${key}`, INIT)).status, 404, "the key no longer names an account");
    const byToken = await call(env, "/mcp", withBearer(tok.access_token));
    assert.equal(byToken.status, 410);
    assert.match(((await byToken.json()) as { message: string }).message, /own relay/);
    assert.equal(await signIn(env, key), null);
    assert.equal(await signIn(env, t), null);
    assert.equal(phones.length, 0, "no phone is touched for an ended trial");
    // Reconnecting does not restart the clock.
    assert.equal((await call(env, "/live", liveReq(t))).status, 410);
  });

  it("the app can ask how many days are left, for its own account only", async () => {
    const { env, age } = makeEnv({ TRIAL_DAYS: "14" });
    assert.deepEqual(await (await call(env, "/trial")).json(), { open: true, days: 14 });
    const t = newToken(), id = (await accountIdOf(t))!;
    const q = async (tok: string) => (await (await call(env, "/trial", { headers: { authorization: `Bearer ${tok}` } })).json()) as { state: string; daysLeft?: number };
    assert.equal((await q(t)).state, "none", "asking does not create an account");
    await call(env, "/live", liveReq(t));
    assert.deepEqual([(await q(t)).state, (await q(t)).daysLeft], ["active", 14]);
    age(id, 10.5);
    assert.equal((await q(t)).daysLeft, 4);
    age(id, 20);
    assert.equal((await q(t)).state, "ended");
    assert.equal((await q(newToken())).state, "none");
  });
});

describe("trial relay: limits and the off switch", () => {
  it("new trials are limited per network", async () => {
    const { env } = makeEnv();
    const ok: number[] = [];
    for (let i = 0; i < 12; i++) ok.push((await call(env, "/live", liveReq(newToken(), "1.2.3.4"))).status);
    assert.equal(ok.filter((s) => s === 200).length, 10);
    assert.equal(ok.filter((s) => s === 429).length, 2);
    assert.equal((await call(env, "/live", liveReq(newToken(), "5.6.7.8"))).status, 200, "another network is unaffected");
  });

  it("the network's address is not kept", async () => {
    const { env, kv, gs } = makeEnv();
    await call(env, "/live", liveReq(newToken(), "203.0.113.77"));
    assert.ok(gs.size > 0);
    assert.ok(![...kv.keys(), ...[...kv.values()].map((e) => e.v), ...gs.keys(), JSON.stringify([...gs.values()])].some((s) => s.includes("203.0.113.77")));
  });

  it("nothing about a token or key is stored readably", async () => {
    const { env, kv, gs } = makeEnv();
    const t = newToken(), key = await phoneConnectorKey(t);
    await call(env, "/live", liveReq(t)); await signIn(env, key);
    const all = [...kv.keys(), ...[...kv.values()].map((e) => e.v), ...gs.keys(), JSON.stringify([...gs.values()])].join("\n");
    assert.ok(!all.includes(t) && !all.includes(key));
    assert.deepEqual([...kv.keys()], [`acct:${await accountIdOf(t)}`], "one record per account, nothing else");
  });

  it("MAX_ACCOUNTS caps trials in progress; ended ones free a place; existing accounts keep working", async () => {
    const { env, age } = makeEnv({ MAX_ACCOUNTS: "2" });
    const a = newToken(), b = newToken(), c = newToken();
    assert.equal((await call(env, "/live", liveReq(a))).status, 200);
    assert.equal((await call(env, "/live", liveReq(b))).status, 200);
    const full = await call(env, "/live", liveReq(c));
    assert.equal(full.status, 503);
    assert.equal(((await full.json()) as { error: string }).error, "trial_full");
    assert.equal((await call(env, "/live", liveReq(a))).status, 200, "an existing account is not shut out");
    age((await accountIdOf(b))!, 15);
    assert.equal((await call(env, "/live", liveReq(c))).status, 200);
  });

  it("TRIAL=off closes phone links, AI requests and sign-in at once, but not feedback or health", async () => {
    const { env, phones } = makeEnv();
    const t = newToken(), key = await phoneConnectorKey(t);
    await call(env, "/live", liveReq(t));
    const tok = (await signIn(env, key))!;
    env.TRIAL = "off"; phones.length = 0;
    for (const r of [await call(env, "/live", liveReq(t)), await call(env, `/mcp/${key}`, INIT), await call(env, "/mcp", withBearer(tok.access_token)), await call(env, "/authorize?x=1"), await call(env, "/live", liveReq(newToken()))]) {
      assert.equal(r.status, 503);
      assert.equal(((await r.json()) as { error: string }).error, "trial_closed");
    }
    assert.equal(phones.length, 0);
    assert.equal((await call(env, "/health")).status, 200);
    assert.deepEqual(await (await call(env, "/trial")).json(), { open: false, days: 14 });
    assert.equal((await call(env, "/feedback", { method: "POST", body: JSON.stringify({ kind: "bug", text: "it broke" }), headers: { "cf-connecting-ip": "9.9.9.9" } })).status, 200);
  });

  it("a burst of sign-ups at the same moment can't get past the limits (no race)", async () => {
    const { env, kv } = makeEnv();
    const codes = await Promise.all(Array.from({ length: 200 }, () => call(env, "/live", liveReq(newToken(), "1.2.3.4")).then((r) => r.status)));
    assert.equal(codes.filter((c) => c === 200).length, 10);
    assert.equal([...kv.keys()].filter((k) => k.startsWith("acct:")).length, 10, "ten storage writes, not two hundred");
  });

  it("new accounts in a day are capped over all networks, without shutting out existing ones", async () => {
    const { env } = makeEnv({ NEW_ACCOUNTS_PER_DAY: "3" });
    const first = newToken();
    const codes = [(await call(env, "/live", liveReq(first))).status];
    for (let i = 0; i < 4; i++) codes.push((await call(env, "/live", liveReq(newToken()))).status);
    assert.deepEqual(codes, [200, 200, 200, 429, 429]);
    assert.equal((await call(env, "/live", liveReq(first))).status, 200);
  });

  it("one account's daily allowance stops only that account", async () => {
    const { env, phones } = makeEnv({ DAILY_REQUESTS: "3" });
    const tA = newToken(), tB = newToken();
    await call(env, "/live", liveReq(tA)); await call(env, "/live", liveReq(tB));
    const kA = await phoneConnectorKey(tA);
    const codes: number[] = [];
    for (let i = 0; i < 5; i++) codes.push((await call(env, `/mcp/${kA}`, INIT)).status);
    assert.deepEqual(codes, [200, 200, 200, 429, 429]);
    phones.length = 0;
    assert.equal((await call(env, `/mcp/${kA}`, INIT)).status, 429);
    assert.equal(phones.length, 0, "past the allowance the phone isn't touched");
    assert.equal((await call(env, `/mcp/${await phoneConnectorKey(tB)}`, INIT)).status, 200);
    assert.equal((await call(env, "/live", liveReq(tA))).status, 200, "the phone link itself is not cut");
  });

  it("the allowance can't be raced either", async () => {
    const { env } = makeEnv({ DAILY_REQUESTS: "5" });
    const t = newToken(); await call(env, "/live", liveReq(t));
    const k = await phoneConnectorKey(t);
    const codes = await Promise.all(Array.from({ length: 40 }, () => call(env, `/mcp/${k}`, INIT).then((r) => r.status)));
    assert.equal(codes.filter((c) => c === 200).length, 5);
  });

  it("the phone link reports an offline phone at once and refuses past the day's waiting budget", async () => {
    const day = Math.floor(Date.now() / 86_400_000);
    const mk = (slow?: { day: number; ms: number }) => {
      const st = new Map<string, unknown>(slow ? [["slow", slow]] : []);
      const ctx = { storage: { get: async (k: string) => st.get(k), put: async (k: string, v: unknown) => { st.set(k, v); } }, getWebSockets: () => [] };
      return new PhoneLink(ctx as unknown as DurableObjectState, {} as never);
    };
    const q = () => new Request("https://phone/query", { method: "POST", body: JSON.stringify({ sql: "SELECT 1", params: [] }) });
    const t0 = Date.now();
    assert.equal((await mk().fetch(q())).status, 503, "offline");
    assert.ok(Date.now() - t0 < 3000, "without the 12 second wait a personal relay allows");
    assert.equal((await mk({ day, ms: 16 * 60_000 }).fetch(q())).status, 429, "over budget today");
    assert.equal((await mk({ day: day - 1, ms: 16 * 60_000 }).fetch(q())).status, 503, "yesterday's waiting doesn't count");
  });

  it("used sign-in codes and counters expire and are swept", async () => {
    const { env, gs, theGate } = makeEnv();
    await call(env, "/live", liveReq(newToken()));
    assert.ok(gs.size >= 2);
    for (const [k, v] of gs) gs.set(k, { ...(v as object), exp: Date.now() - 1 });
    await theGate.alarm();
    assert.equal(gs.size, 0);
  });
});

describe("trial relay: what it must not do", () => {
  it("a personal relay never accepts a trial account's token", () => {
    assert.equal(keyByName({ MCP_SECRET: "x".repeat(40), UPDATES: {} as KVNamespace }, "acct:aaaaaaaaaaaaaaaaaaaaaaaaaa", ""), null);
  });

  it("has no app-update, invite or join endpoints, and the admin list needs the operator's token", async () => {
    const { env } = makeEnv();
    const t = newToken();
    await call(env, "/live", liveReq(t));
    for (const p of ["/update/latest", "/update/apk", "/beta/latest", "/join", "/admin/invite", "/sync", "/ingest", "/admin/accounts"]) {
      assert.equal((await call(env, p, { headers: { authorization: `Bearer ${t}` } })).status, 404, p);
      assert.equal((await call(env, p, { method: "POST", headers: { authorization: `Bearer ${t}` } })).status, 404, p);
    }
    assert.equal((await call(env, "/update/upload", { method: "PUT", headers: { authorization: `Bearer ${DEPLOY}` }, body: "x" })).status, 404, "even the operator can't publish an APK here");
    const list = await call(env, "/admin/accounts", { headers: { authorization: `Bearer ${DEPLOY}` } });
    assert.equal(list.status, 200);
    const body = (await list.json()) as { accounts: { account: string; state: string }[] };
    assert.deepEqual(body.accounts.map((a) => [a.account, a.state]), [[await accountIdOf(t), "active"]]);
  });

  it("refuses plain http and an unset secret", async () => {
    const { env } = makeEnv();
    assert.equal((await worker.fetch(new Request("http://trial.example/health"), env)).status, 403);
    assert.equal((await call(makeEnv({ SHARED_SECRET: "short" }).env, "/health")).status, 503);
  });
});

describe("trial relay: feedback from the app", () => {
  it("is kept when GitHub isn't set up, limited per network, and only the operator can list it", async () => {
    const { env } = makeEnv();
    const post = (text: string, ip = "7.7.7.7") => call(env, "/feedback", { method: "POST", body: JSON.stringify({ kind: "idea", text, version: "0.6.1", device: "Test Phone" }), headers: { "cf-connecting-ip": ip } });
    assert.deepEqual(await (await post("please add dark mode")).json(), { ok: true, kept: true });
    assert.equal((await post("")).status, 400);
    assert.equal((await call(env, "/feedback")).status, 404);
    const listed = (await (await call(env, "/feedback", { headers: { authorization: `Bearer ${DEPLOY}` } })).json()) as { feedback: { text: string }[] };
    assert.deepEqual(listed.feedback.map((f) => f.text), ["please add dark mode"]);
    const codes: number[] = [];
    for (let i = 0; i < 6; i++) codes.push((await post("again " + i, "8.8.8.8")).status);
    assert.ok(codes.includes(429));
    assert.equal((await call(env, "/feedback", { method: "POST", body: "x", headers: { "content-length": "999999" } })).status, 413);
    assert.equal((await call(env, "/feedback", { method: "POST", body: JSON.stringify({ text: "y".repeat(30_000) }), headers: { "cf-connecting-ip": "6.6.6.6" } })).status, 413, "a long body is refused whatever its header says");
    const burst = await Promise.all(Array.from({ length: 30 }, (_, i) => post("burst " + i, "4.4.4.4").then((r) => r.status)));
    assert.equal(burst.filter((c) => c === 200).length, 5, "the hourly limit holds against a burst");
  });
});
