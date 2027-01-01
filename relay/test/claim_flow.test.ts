import { describe, it } from "node:test";
import assert from "node:assert";
import { randomBytes, timingSafeEqual } from "node:crypto";
// Node has no crypto.subtle.timingSafeEqual (Workers do).
(crypto.subtle as any).timingSafeEqual ??= (a: Uint8Array, b: Uint8Array) => timingSafeEqual(a, b);
const { default: worker } = await import("../src/index.ts");

function relay(extra: Record<string, unknown> = {}) {
  const m = new Map<string, string>();
  const env = {
    UPDATES: { get: async (k: string) => m.get(k) ?? null, put: async (k: string, v: string) => { m.set(k, v); }, getWithMetadata: async () => ({ value: null, metadata: null }) },
    PHONE: { idFromName: () => "id", get: () => ({ fetch: async () => new Response("phone-link") }) },
    ...extra,
  } as any;
  const call = (path: string, token?: string, ws = false) => worker.fetch(new Request("https://relay.example" + path, {
    headers: { ...(token ? { authorization: `Bearer ${token}` } : {}), ...(ws ? { upgrade: "websocket" } : {}) },
  }), env);
  return { m, call };
}
const strong = () => randomBytes(32).toString("hex");

describe("a relay deployed without secrets", () => {
  it("answers nothing but /health until a phone claims it", async () => {
    const { m, call } = relay();
    assert.equal((await call("/health")).status, 200);
    for (const p of ["/mcp", "/.well-known/oauth-authorization-server", "/authorize", "/update/latest"]) assert.equal((await call(p, strong())).status, 404, p);
    assert.equal(m.has("claim"), false);
  });

  it("is not claimed by a weak token or a plain request", async () => {
    const { m, call } = relay();
    assert.equal((await call("/live", "password123", true)).status, 404);
    assert.equal((await call("/live", strong(), false)).status, 404);
    assert.equal((await call("/live", undefined, true)).status, 404);
    assert.equal(m.has("claim"), false);
  });

  it("belongs to the first phone, and only to it", async () => {
    const { m, call } = relay(); const mine = strong(); const other = strong();
    assert.equal(await (await call("/live", mine, true)).text(), "phone-link");
    assert.equal(m.has("claim"), true);
    assert.equal((await call("/live", other, true)).status, 404);
    assert.equal(await (await call("/live", mine, true)).text(), "phone-link");
    assert.equal((await call("/update/latest", mine)).status, 200);
    assert.equal((await call("/update/latest", other)).status, 404);
    // Sign-in works now (its tokens are signed with the claim's own secret).
    assert.equal((await call("/.well-known/oauth-authorization-server")).status, 200);
  });

  it("CLAIM=off never lets a phone claim it", async () => {
    const { m, call } = relay({ CLAIM: "off" });
    assert.equal((await call("/live", strong(), true)).status, 404);
    assert.equal(m.has("claim"), false);
  });
});

describe("a relay with DEVICE_TOKEN set", () => {
  it("ignores claiming entirely", async () => {
    const token = strong();
    const { m, call } = relay({ DEVICE_TOKEN: token, MCP_SECRET: strong() });
    assert.equal((await call("/live", strong(), true)).status, 404);
    assert.equal(await (await call("/live", token, true)).text(), "phone-link");
    assert.equal(m.has("claim"), false);
  });

  it("needs no MCP_SECRET: sign-in is signed with a secret derived from the device token", async () => {
    const token = strong();
    const { call } = relay({ DEVICE_TOKEN: token });
    assert.equal(await (await call("/live", token, true)).text(), "phone-link");
    assert.equal((await call("/.well-known/oauth-authorization-server")).status, 200);
  });

  it("a short DEVICE_TOKEN and no MCP_SECRET: the phone connects but nothing can sign in", async () => {
    const { call } = relay({ DEVICE_TOKEN: "short-token" });
    assert.equal(await (await call("/live", "short-token", true)).text(), "phone-link");
    assert.equal((await call("/.well-known/oauth-authorization-server")).status, 404);
    assert.equal((await call("/mcp")).status, 404);
  });
});
