import { describe, it } from "node:test";
import assert from "node:assert";
import { createHash, createHmac, randomBytes } from "node:crypto";
import { claimable, makeClaim, readClaim, sha256Hex } from "../src/claim.ts";
import { phoneConnectorKey } from "../src/connector.ts";
import { keyByName, sign, verify } from "../src/oauth.ts";

const store = () => { const m = new Map<string, string>(); return { m, get: async (k: string) => m.get(k) ?? null, put: async (k: string, v: string) => { m.set(k, v); } }; };
const b64u = (b: Buffer) => b.toString("base64url");

describe("first-connect claim", () => {
  it("only a token as strong as the app generates may claim", () => {
    assert.equal(claimable(randomBytes(32).toString("hex")), true);
    for (const bad of [null, "", "password", "a".repeat(63), "A".repeat(64), "g".repeat(64), randomBytes(32).toString("hex") + "0"]) assert.equal(claimable(bad), false);
  });

  it("stores only hashes and a random signing secret, never the token", async () => {
    const kv = store(); const token = randomBytes(32).toString("hex");
    assert.equal(await readClaim(kv), null);
    const c = await makeClaim(kv, token);
    assert.equal(c.device, createHash("sha256").update(token).digest("hex"));
    assert.equal(c.connector, await sha256Hex(await phoneConnectorKey(token)));
    assert.match(c.signing, /^[0-9a-f]{64}$/);
    const raw = kv.m.get("claim")!;
    assert.ok(!raw.includes(token) && !raw.includes(await phoneConnectorKey(token)));
    assert.deepEqual(await readClaim(kv), c);
  });

  it("a damaged claim reads as none", async () => {
    const kv = store(); kv.m.set("claim", "{not json");
    assert.equal(await readClaim(kv), null);
    kv.m.set("claim", JSON.stringify({ device: 1 }));
    assert.equal(await readClaim(kv), null);
  });
});

describe("sign-in hardening", () => {
  const UPDATES = store() as unknown as KVNamespace;
  it("a relay without its secret signs and accepts nothing", async () => {
    // What a forger would compute if the missing secret were stringified.
    const body = b64u(Buffer.from(JSON.stringify({ t: "at", k: "full", h: "" })));
    const key = createHash("sha256").update("oauth|undefined").digest();
    const forged = `${body}.${b64u(createHmac("sha256", key).update(body).digest())}`;
    assert.equal(await verify({ UPDATES }, forged, "at"), null);
    await assert.rejects(sign({ UPDATES }, { t: "at" }));
    await assert.rejects(sign({ UPDATES, MCP_SECRET: "short" }, { t: "at" }));
  });

  it("a token without an expiry is refused", async () => {
    const env = { UPDATES, MCP_SECRET: "x".repeat(40) };
    assert.equal(await verify(env, await sign(env, { t: "at", k: "full", h: "" }), "at"), null);
    assert.ok(await verify(env, await sign(env, { t: "at", k: "full", h: "", exp: Math.floor(Date.now() / 1000) + 60 }), "at"));
  });

  it("tokens from the phone's connector key die when the device token changes", () => {
    const env = { UPDATES, MCP_SECRET: "x".repeat(40), connectorHash: "aa" };
    assert.ok(keyByName(env, "phone-connector", "aa"));
    assert.equal(keyByName(env, "phone-connector", "bb"), null);
    assert.equal(keyByName(env, "phone-connector", ""), null);
    assert.equal(keyByName({ ...env, connectorHash: undefined }, "phone-connector", ""), null);
    assert.equal(keyByName({ ...env, PHONE_CONNECTOR: "off" }, "phone-connector", "aa"), null);
  });
});
