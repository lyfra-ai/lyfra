import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../src/mcp/server.ts";
import type { Db } from "../src/db.ts";

/** A fake phone: two pending messages (one with a photo) and whatever Claude replies. */
function phone() {
  const msgs = [
    { id: "m1", ts: Date.parse("2026-12-05T07:30:00Z"), author: "me", text: "lunch at office", has_photo: true, status: "pending", handled_note: null as string | null },
    { id: "m2", ts: Date.parse("2026-12-05T12:00:00Z"), author: "me", text: "leg day done", has_photo: false, status: "pending", handled_note: null as string | null },
  ];
  const calls: Record<string, unknown>[] = [];
  const phoneCall = async (cmd: Record<string, unknown>) => {
    calls.push(cmd);
    if (cmd.kind === "inbox_list") return { status: "delivered" as const, rows: msgs.filter((m) => m.status === "pending") };
    if (cmd.kind === "inbox_photo") return { status: "delivered" as const, rows: [{ id: cmd.id, mime: "image/jpeg", b64: "AAAA" }] };
    if (cmd.kind === "inbox_reply") {
      const h = cmd.handled as { id: string; note?: string }[];
      for (const x of h) { const m = msgs.find((y) => y.id === x.id); if (m) { m.status = "done"; m.handled_note = x.note ?? null; } }
      return { status: "delivered" as const, rows: [{ marked: h.length }] };
    }
    return { status: "failed" as const, error: "unknown" };
  };
  return { msgs, calls, phoneCall };
}

async function connect(opts: Parameters<typeof createServer>[1]) {
  const server = createServer({} as Db, opts);
  const [a, b] = InMemoryTransport.createLinkedPair();
  await server.connect(a);
  const client = new Client({ name: "test", version: "1" });
  await client.connect(b);
  return client;
}

describe("Chat inbox", () => {
  it("get_inbox returns pending messages with their photos, in IST", async () => {
    const p = phone();
    const c = await connect({ phoneCall: p.phoneCall });
    const r = (await c.callTool({ name: "get_inbox", arguments: {} })) as { content: { type: string; text?: string; data?: string }[] };
    assert.match(r.content[0].text!, /2 pending messages/);
    assert.match(r.content[0].text!, /"sent_at":"2026-12-05 13:00"/);
    const img = r.content.filter((x) => x.type === "image");
    assert.equal(img.length, 1);
    assert.equal(img[0].data, "AAAA");
    assert.deepEqual(p.calls.map((x) => x.kind), ["inbox_list", "inbox_photo"]);
  });

  it("reply_inbox posts the reply and marks handled items done with their notes", async () => {
    const p = phone();
    const c = await connect({ phoneCall: p.phoneCall });
    const r = (await c.callTool({ name: "reply_inbox", arguments: { text: "Logged lunch and leg day.", handled: [{ id: "m1", note: "Logged lunch: 640 kcal" }] } })) as { content: { text: string }[] };
    assert.match(r.content[0].text, /1 of 1 message marked done/);
    assert.equal(p.msgs[0].status, "done");
    assert.equal(p.msgs[0].handled_note, "Logged lunch: 640 kcal");
    assert.equal(p.msgs[1].status, "pending");
  });

  it("a read-only key can read the inbox but not reply", async () => {
    const c = await connect({ phoneCall: phone().phoneCall, readOnly: true });
    const names = (await c.listTools()).tools.map((t) => t.name);
    assert.ok(names.includes("get_inbox"));
    assert.ok(!names.includes("reply_inbox"));
  });

  it("says so when the phone is offline", async () => {
    const c = await connect({ phoneCall: async () => ({ status: "offline" as const }) });
    const r = (await c.callTool({ name: "get_inbox", arguments: {} })) as { content: { text: string }[] };
    assert.match(r.content[0].text, /isn't connected/);
  });
});
