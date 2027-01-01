import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { createServer } from "../src/mcp/server.ts";
import type { Db } from "../src/db.ts";

function phone() {
  const state = { tone: "default", areas: {} as Record<string, string>, humour: false };
  const phoneCall = async (cmd: Record<string, unknown>) => {
    if (cmd.kind === "coach_tone_get") return { status: "delivered" as const, rows: [{ ...state }] };
    if (cmd.kind === "coach_tone_set") {
      const area = cmd.area as string | undefined; const tone = cmd.tone as string | null;
      if (typeof cmd.humour === "boolean") state.humour = cmd.humour;
      if (cmd.tone_unchanged) return { status: "delivered" as const, rows: [{ ...state, ok: true }] };
      if (!area) state.tone = tone ?? "default"; else if (tone == null) delete state.areas[area]; else state.areas[area] = tone;
      return { status: "delivered" as const, rows: [{ ...state, ok: true }] };
    }
    return { status: "failed" as const, error: "unknown" };
  };
  return { state, phoneCall };
}

async function connect(opts: Parameters<typeof createServer>[1]) {
  const server = createServer({} as Db, opts);
  const [a, b] = InMemoryTransport.createLinkedPair();
  await server.connect(a);
  const client = new Client({ name: "test", version: "1" });
  await client.connect(b);
  return client;
}
const text = (r: unknown) => ((r as { content: { text: string }[] }).content[0].text);

describe("Coach tone", () => {
  it("set overall and per-area tone, then read it back", async () => {
    const p = phone();
    const c = await connect({ phoneCall: p.phoneCall });
    await c.callTool({ name: "set_coach_tone", arguments: { tone: "aggressive" } });
    await c.callTool({ name: "set_coach_tone", arguments: { tone: "brutal", area: "gym" } });
    assert.deepEqual(p.state, { tone: "aggressive", areas: { gym: "brutal" }, humour: false });
    assert.match(text(await c.callTool({ name: "set_coach_tone", arguments: { humour: true } })), /humour on/);
    assert.equal(p.state.tone, "aggressive");
    assert.match(text(await c.callTool({ name: "get_coach_tone", arguments: {} })), /aggressive \(gym: brutal\)/);
    await c.callTool({ name: "set_coach_tone", arguments: { tone: "same", area: "gym" } });
    assert.deepEqual(p.state.areas, {});
    const bad = await c.callTool({ name: "set_coach_tone", arguments: { tone: "same" } });
    assert.equal(bad.isError, true);
  });

  it("a read-only key can read the tone but not change it", async () => {
    const c = await connect({ phoneCall: phone().phoneCall, readOnly: true });
    const names = (await c.listTools()).tools.map((t) => t.name);
    assert.ok(names.includes("get_coach_tone"));
    assert.ok(!names.includes("set_coach_tone"));
  });
});

describe("Automations", () => {
  it("validates the rule and sends it to the phone; DND permission missing is surfaced", async () => {
    const sent: Record<string, unknown>[] = [];
    const phoneCall = async (cmd: Record<string, unknown>) => {
      sent.push(cmd);
      if (cmd.kind === "automation_upsert") return { status: "delivered" as const, rows: [{ id: "dnd-meetings", updated: false, dnd_permission: false }] };
      return { status: "failed" as const, error: "unknown" };
    };
    const c = await connect({ phoneCall });
    const r = await c.callTool({ name: "set_automation", arguments: {
      id: "dnd-meetings", title: "Do not disturb in meetings", trigger: { type: "event_start" }, action: { type: "dnd_on" } } });
    assert.match(text(r), /Set "Do not disturb in meetings".*allow it in Lyfra/);
    assert.equal((sent[0].automation as { trigger: { type: string } }).trigger.type, "event_start");
    const bad = await c.callTool({ name: "set_automation", arguments: { id: "x1", title: "bad", trigger: { type: "time", at: "9pm" }, action: { type: "dnd_off" } } });
    assert.equal(bad.isError, true);
    assert.equal(sent.length, 1, "invalid rule never reaches the phone");
  });
});

describe("Health file", () => {
  it("pages come back as images, 5 per call, with a pointer to the rest", async () => {
    const phoneCall = async (cmd: Record<string, unknown>) => {
      if (cmd.kind === "health_record_page") return { status: "delivered" as const, rows: [{ id: cmd.id, page: cmd.page, of: 7, mime: "image/jpeg", b64: "AAAA" }] };
      if (cmd.kind === "health_profile_get") return { status: "delivered" as const, rows: [{ profile: { allergies: ["peanuts"] }, records: 2, unread_records: 1 }] };
      return { status: "failed" as const, error: "unknown" };
    };
    const c = await connect({ phoneCall });
    const r = await c.callTool({ name: "get_health_record", arguments: { id: "rec-1" } }) as { content: { type: string; text?: string }[] };
    assert.equal(r.content.filter((x) => x.type === "image").length, 5);
    assert.match(r.content.at(-1)!.text!, /2 more pages: call again with page_from 6/);
    const r2 = await c.callTool({ name: "get_health_record", arguments: { id: "rec-1", page_from: 6 } }) as { content: { type: string }[] };
    assert.equal(r2.content.filter((x) => x.type === "image").length, 2);
    assert.match(text(await c.callTool({ name: "get_health_profile", arguments: {} })), /Profile: allergies\. 2 health records, 1 not read yet/);
  });
});
