// Checks a deployed trial relay from outside with two made-up phones: node --import tsx tools/trial-live-check.mjs https://<trial relay> (run from relay/). Prints no secrets.
import { createRequire } from "node:module";
const WebSocket = createRequire(new URL("../relay/package.json", import.meta.url))("ws");
import { randomBytes, createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { phoneConnectorKey } from "../relay/src/connector.ts";
const O = process.argv[2];
const deploy = readFileSync(process.env.HOME + "/.lyfra/trial-relay.deploy", "utf8").trim();
let pass = 0, fail = 0;
const ok = (name, cond, extra = "") => { cond ? pass++ : fail++; console.log((cond ? "PASS " : "FAIL ") + name + (extra ? "  [" + extra + "]" : "")); };
const j = async (r) => { try { return await r.json(); } catch { return null; } };

function phone(label, token) {
  const hits = [];
  const ws = new WebSocket(O.replace("https", "wss") + "/live?install=" + label + randomBytes(6).toString("hex"), { headers: { authorization: "Bearer " + token } });
  ws.on("message", (d) => {
    const m = JSON.parse(d.toString());
    hits.push(m);
    if (m.type === "cmd") ws.send(JSON.stringify({ id: m.id, rows: [{ ok: 1, who: label }] }));
    else if (m.id) ws.send(JSON.stringify({ id: m.id, rows: [{ who: label, n: 1 }] }));
  });
  const ready = new Promise((res) => { ws.on("open", () => res("open")); ws.on("unexpected-response", (_q, r) => res("http " + r.statusCode)); ws.on("error", (e) => res("error " + e.message)); });
  return { ws, hits, ready };
}
const INIT = (extra = {}) => ({ method: "POST", headers: { "content-type": "application/json", accept: "application/json, text/event-stream", ...extra } });
const rpc = (id, method, params) => JSON.stringify({ jsonrpc: "2.0", id, method, params });
const mcp = (path, method, params, headers) => fetch(O + path, { ...INIT(headers), body: rpc(1, method, params) });

// 1. basics
let r = await fetch(O + "/health"); ok("health answers", r.status === 200 && (await j(r))?.trial === true);
r = await fetch(O + "/trial"); let b = await j(r); ok("trial is open, 14 days", b?.open === true && b?.days === 14);
r = await fetch(O + "/admin/accounts"); ok("account list without a token: 404", r.status === 404);
r = await fetch(O + "/admin/accounts", { headers: { authorization: "Bearer wrong-token-wrong-token-wrong-token" } }); ok("account list with a wrong token: 404", r.status === 404);
r = await fetch(O + "/admin/accounts", { headers: { authorization: "Bearer " + deploy } }); b = await j(r); ok("account list with the operator's token: 200", r.status === 200 && Array.isArray(b?.accounts), "accounts before: " + (b?.accounts?.length ?? "?"));
for (const p of ["/update", "/update/latest", "/admin/invite", "/join", "/admin/feedback"]) { r = await fetch(O + p); ok("no " + p + " endpoint", r.status === 404); }
r = await fetch(O + "/feedback"); ok("kept feedback not listable without token", r.status === 404);

// 2. two phones, each with its own token
const tA = randomBytes(32).toString("hex"), tB = randomBytes(32).toString("hex");
const kA = await phoneConnectorKey(tA), kB = await phoneConnectorKey(tB);
r = await mcp("/mcp/" + kA, "initialize", { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } });
ok("a key is refused before its phone has ever connected", r.status === 404, "status " + r.status);
const A = phone("A", tA), B = phone("B", tB);
ok("phone A connects", (await A.ready) === "open"); ok("phone B connects", (await B.ready) === "open");
await new Promise((s) => setTimeout(s, 70000));
const bad = phone("X", "short"); ok("malformed token gets no link", (await bad.ready) !== "open", await bad.ready);
r = await fetch(O + "/trial", { headers: { authorization: "Bearer " + tA } }); b = await j(r); ok("phone A sees its own trial: active, 14 days left", b?.state === "active" && b?.daysLeft === 14, JSON.stringify(b && { state: b.state, daysLeft: b.daysLeft }));

// 3. AI with A's key reaches only A
const initP = { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "t", version: "1" } };
r = await mcp("/mcp/" + kA, "initialize", initP); ok("key A: initialize works", r.status === 200, "status " + r.status);
r = await mcp("/mcp/" + kA, "tools/list", {}); b = await j(r); const tools = b?.result?.tools?.map((t) => t.name) ?? [];
ok("key A: tools listed", tools.length > 5, tools.length + " tools");
ok("no report_feedback tool on the trial", !tools.includes("report_feedback"));
const a0 = A.hits.length, b0 = B.hits.length;
for (const t of ["get_data_status", "get_overview"]) if (tools.includes(t)) await (await mcp("/mcp/" + kA, "tools/call", { name: t, arguments: {} })).text();
ok("key A's questions reached phone A", A.hits.length > a0, (A.hits.length - a0) + " messages");
ok("key A's questions did NOT reach phone B", B.hits.length === b0, (B.hits.length - b0) + " messages");
const a1 = A.hits.length, b1 = B.hits.length;
for (const t of ["get_data_status", "get_overview"]) if (tools.includes(t)) await (await mcp("/mcp/" + kB, "tools/call", { name: t, arguments: {} })).text();
ok("key B's questions reached phone B", B.hits.length > b1, (B.hits.length - b1) + " messages");
ok("key B's questions did NOT reach phone A", A.hits.length === a1, (A.hits.length - a1) + " messages");

// 4. wrong keys
r = await mcp("/mcp/" + randomBytes(32).toString("hex"), "initialize", initP); ok("an unknown key: 404", r.status === 404);
r = await mcp("/mcp/" + tA, "initialize", initP); ok("the device token used as a key in the URL: refused", r.status === 404, "status " + r.status);
r = await mcp("/mcp", "initialize", initP); ok("no key and no sign-in: 401", r.status === 401);
r = await mcp("/mcp", "initialize", initP, { authorization: "Bearer " + randomBytes(32).toString("hex") }); ok("a made-up AI token: refused", r.status === 401 || r.status === 404, "status " + r.status);

// 5. AI sign-in (OAuth) with A's key gives a token for A only
const REDIRECT = "https://claude.ai/api/mcp/auth_callback";
const reg = await j(await fetch(O + "/register", { method: "POST", body: JSON.stringify({ redirect_uris: [REDIRECT], client_name: "Claude" }) }));
const verifier = randomBytes(32).toString("base64url");
const q = { response_type: "code", client_id: reg?.client_id, redirect_uri: REDIRECT, state: "s", code_challenge: createHash("sha256").update(verifier).digest("base64url"), code_challenge_method: "S256" };
r = await fetch(O + "/authorize", { method: "POST", body: new URLSearchParams({ ...q, key: "not-a-real-key" }), redirect: "manual" }); ok("sign-in with a wrong key gives no code", r.status !== 302, "status " + r.status);
r = await fetch(O + "/authorize", { method: "POST", body: new URLSearchParams({ ...q, key: kA }), redirect: "manual" });
ok("sign-in with key A is accepted", r.status === 302, "status " + r.status);
if (r.status === 302) {
  const code = new URL(r.headers.get("location")).searchParams.get("code");
  const form = { grant_type: "authorization_code", code, redirect_uri: REDIRECT, client_id: reg.client_id, code_verifier: verifier };
  const tok = await j(await fetch(O + "/token", { method: "POST", body: new URLSearchParams(form) }));
  ok("sign-in returns an AI token", !!tok?.access_token);
  r = await fetch(O + "/token", { method: "POST", body: new URLSearchParams(form) }); ok("the same sign-in code can't be used twice", r.status >= 400, "status " + r.status);
  const a2 = A.hits.length, b2 = B.hits.length;
  await (await mcp("/mcp", "tools/call", { name: "get_data_status", arguments: {} }, { authorization: "Bearer " + tok.access_token })).text();
  ok("AI token for A reached phone A", A.hits.length > a2); ok("AI token for A did NOT reach phone B", B.hits.length === b2);
}

// 6. offline phone is reported, not another phone's data
B.ws.close(); await new Promise((s) => setTimeout(s, 1500));
const a3 = A.hits.length;
r = await mcp("/mcp/" + kB, "tools/call", { name: "get_data_status", arguments: {} }); const txt = await r.text();
ok("with phone B offline, key B gets no data from phone A", A.hits.length === a3 && !txt.includes('"who":"A"') && !txt.includes('who\\":\\"A'));
A.ws.close(); try { bad.ws.terminate(); } catch {}
r = await fetch(O + "/admin/accounts", { headers: { authorization: "Bearer " + deploy } }); b = await j(r); console.log("accounts now: " + (b?.accounts?.length ?? "?"));
console.log(`\n${pass} passed, ${fail} failed`);
process.exit(fail ? 1 : 0);
