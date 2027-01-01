import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { describe, it } from "node:test";
import { RoutedDb } from "../src/db.ts";
import { NodeDb } from "../src/sqlite-node.ts";

function fresh() {
  const db = NodeDb.open();
  for (const f of readdirSync(new URL("../migrations/", import.meta.url)).filter((x) => x.endsWith(".sql")).sort())
    db.sqlite.exec(readFileSync(new URL(`../migrations/${f}`, import.meta.url), "utf8"));
  return db;
}

describe("live mode routing", () => {
  const phone = fresh();
  const cloud = fresh();
  phone.sqlite.exec("INSERT INTO txn (source_ref, ts, local_date, amount_paise, direction) VALUES ('a', 1, '2026-12-01', 100, 'DEBIT')");
  cloud.sqlite.exec("INSERT INTO intake (id, ts, local_date, kind, name, deleted, updated_at) VALUES ('i1', 1, '2026-12-01', 'food', 'Dosa', 0, 1)");
  let calls = 0;
  const ask = async (sql: string, params: unknown[]) => { calls++; return phone.all<Record<string, unknown>>(sql, ...params); };

  it("reads detailed tables from the phone", async () => {
    const r = new RoutedDb(cloud, ask);
    assert.equal((await r.all("SELECT * FROM txn")).length, 1);
    assert.equal(r.offline, false);
  });
  it("sends Claude's writes to the phone, and queues them when it's offline", async () => {
    const sent: unknown[] = [];
    const r = new RoutedDb(cloud, ask, async (st) => { sent.push(...st); return "delivered"; });
    await r.batch([{ sql: "INSERT INTO intake (id, ts, local_date, kind, name, deleted, updated_at) VALUES (?, 1, '2026-12-01', 'food', 'Dosa', 0, 1)", params: ["i2"] }]);
    assert.equal(sent.length, 1);
    assert.equal(cloud.sqlite.prepare("SELECT COUNT(*) AS n FROM intake WHERE id = 'i2'").get()!.n, 0); // nothing stored in the cloud
    const q = new RoutedDb(cloud, ask, async () => "queued");
    await q.batch([{ sql: "UPDATE goal SET active = 0 WHERE id = ?", params: ["sleep"] }]);
    assert.equal(q.queued, true);
  });
  it("falls back to the cache once, and flags it", async () => {
    let tries = 0;
    const r = new RoutedDb(cloud, async () => { tries++; throw new Error("phone offline"); });
    assert.equal((await r.all("SELECT * FROM txn")).length, 0);
    await r.all("SELECT * FROM health_daily");
    assert.equal(r.offline, true);
    assert.equal(tries, 1);
  });
});

describe("mood tool", () => {
  it("joins mood with sleep, steps and weather", async () => {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const db = fresh();
    db.sqlite.exec("INSERT INTO mood_daily VALUES ('2026-11-30', 4, 1)");
    db.sqlite.exec("INSERT INTO weather_daily VALUES ('2026-11-30', 31.5, 23.1, 0.4, 2)");
    db.sqlite.exec("INSERT INTO health_daily (local_date, steps) VALUES ('2026-11-30', 9000)");
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(db).connect(a);
    const client = new Client({ name: "t", version: "1" });
    await client.connect(b);
    const r = (await client.callTool({ name: "get_mood", arguments: { start_date: "2026-11-30", end_date: "2026-11-30" } })) as { content: { text: string }[] };
    const data = JSON.parse(r.content[0].text.slice(r.content[0].text.indexOf("\n") + 1));
    assert.equal(data.days[0].mood, 4);
    assert.equal(data.days[0].steps, 9000);
    assert.equal(data.days[0].weather.t_max, 31.5);
  });
});

describe("goals, journal, labels", () => {
  it("sets a budget, reports progress, saves notes and label rules", async () => {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const { today, dayStart } = await import("../src/time.ts");
    const db = fresh();
    const T = today();
    db.sqlite.exec(`INSERT INTO txn (source_ref, ts, local_date, amount_paise, direction, category) VALUES ('x', ${dayStart(T) + 3_600_000}, '${T}', 150000, 'DEBIT', 'Food delivery')`);
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(db).connect(a);
    const c = new Client({ name: "t", version: "1" }); await c.connect(b);
    const call = async (name: string, args: Record<string, unknown> = {}) => {
      const r = (await c.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean };
      assert.ok(!r.isError, r.content[0].text);
      const t = r.content[0].text; return { summary: t.slice(0, t.indexOf("\n")), data: JSON.parse(t.slice(t.indexOf("\n") + 1)) };
    };
    await call("set_goal", { metric: "spend", target: 4000, category: "Food delivery" });
    await call("set_goal", { metric: "sleep", target: 7.5 });
    const g = await call("get_goals");
    const food = g.data.goals.find((x: { metric: string }) => x.metric === "spend");
    assert.equal(food.target, "₹4,000"); assert.equal(food.current, "₹1,500"); assert.equal(food.on_track, true);
    assert.equal(g.data.goals.find((x: { metric: string }) => x.metric === "sleep").target, "7h 30m");
    await call("remove_goal", { metric: "sleep" });
    assert.equal((await call("get_goals")).data.goals.length, 1);

    await call("log_note", { text: "Rough day, bad meeting", tags: ["work", "stress"], client_id: "abcd1" });
    await call("log_note", { text: "Rough day, bad meeting", tags: ["work", "stress"], client_id: "abcd1" }); // retry
    const n = await call("get_notes", { query: "stress" });
    assert.equal(n.data.length, 1);
    await call("delete_note", { id: n.data[0].id });
    assert.equal((await call("get_notes")).data.length, 0);

    const l = await call("label_spends", { match: "Ramesh", label: "fish" });
    assert.deepEqual(l.data, { match: "ramesh", label: "Fish" });
    assert.equal((db.sqlite.prepare("SELECT label FROM spend_label WHERE id = 'ramesh'").get() as { label: string }).label, "Fish");
  });
});

describe("workout log", () => {
  it("logs exercises and reports progress", async () => {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const { today, addDays } = await import("../src/time.ts");
    const db = fresh();
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(db).connect(a);
    const c = new Client({ name: "t", version: "1" }); await c.connect(b);
    const call = async (name: string, args: Record<string, unknown> = {}) => {
      const r = (await c.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean };
      assert.ok(!r.isError, r.content[0].text);
      const t = r.content[0].text; return { summary: t.slice(0, t.indexOf("\n")), data: JSON.parse(t.slice(t.indexOf("\n") + 1)) };
    };
    const w1 = await call("log_workout", { title: "Push day", date: addDays(today(), -7), felt: 4, felt_text: "strong",
      exercises: [{ name: "Bench press", muscle: "chest", sets: 3, reps: 8, weight_kg: 60 }] });
    assert.match(w1.summary, /1,440 kg total volume/);
    await call("log_workout", { title: "Push day", felt: 3, exercises: [{ name: "Bench press", muscle: "chest", sets: 3, reps: [8, 8, 6], weight_kg: [62.5, 62.5, 65] }, { name: "Push-up", muscle: "chest", sets: 2, reps: 20, weight_kg: 0 }] });
    const g = await call("get_workouts", { exercise: "bench" });
    assert.equal(g.data.sessions.length, 2);
    assert.equal(g.data.progress["bench press"].best_kg, 65);
    assert.equal(g.data.progress["bench press"].first_kg, 60);
    assert.equal(g.data.muscle_groups_trained.chest, 2);
  });
});

describe("key permissions", () => {
  async function toolNames(opts: Record<string, unknown>) {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(fresh(), opts).connect(a);
    const c = new Client({ name: "t", version: "1" }); await c.connect(b);
    return (await c.listTools()).tools.map((t) => t.name);
  }
  it("read-only key with notify: reads + notification/widget (and correcting them), nothing that changes data", async () => {
    const { WRITE_TOOLS } = await import("../src/mcp/server.ts");
    const names = await toolNames({ readOnly: true, allowNotify: true });
    assert.ok(names.includes("get_overview") && names.includes("send_notification"));
    assert.deepEqual(names.filter((n) => WRITE_TOOLS.has(n)).sort(), ["edit_message", "send_notification", "set_widget_message"]);
  });
  it("read-only without notify: no write tools at all", async () => {
    const { WRITE_TOOLS } = await import("../src/mcp/server.ts");
    assert.equal((await toolNames({ readOnly: true })).filter((n) => WRITE_TOOLS.has(n)).length, 0);
  });
  it("refuses a label that matches many payees", async () => {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const db = fresh();
    for (const [i, m] of ["UPI Ram", "UPI Shyam", "UPI Hari", "UPI Kunal"].entries())
      db.sqlite.exec(`INSERT INTO txn (source_ref, ts, local_date, amount_paise, direction, merchant_norm) VALUES ('u${i}', 1, '2026-12-01', 100, 'DEBIT', '${m}')`);
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(db).connect(a);
    const c = new Client({ name: "t", version: "1" }); await c.connect(b);
    const broad = (await c.callTool({ name: "label_spends", arguments: { match: "upi", label: "Fish" } })) as { isError?: boolean };
    assert.equal(broad.isError, true);
    const ok = (await c.callTool({ name: "label_spends", arguments: { match: "kunal", label: "Fish" } })) as { isError?: boolean };
    assert.ok(!ok.isError);
  });
});

describe("goal directions and tag limits", () => {
  it("fat defaults to at most; tags count the last 7 days", async () => {
    const { Client } = await import("@modelcontextprotocol/sdk/client/index.js");
    const { InMemoryTransport } = await import("@modelcontextprotocol/sdk/inMemory.js");
    const { createServer } = await import("../src/mcp/server.ts");
    const { today, dayStart } = await import("../src/time.ts");
    const db = fresh(); const T = today();
    db.sqlite.exec(`INSERT INTO intake (id, ts, local_date, kind, name, fat_g, tags, deleted, updated_at) VALUES ('a', ${dayStart(T)}, '${T}', 'food', 'Fish curry', 40, 'coconut,home_cooked', 0, 1), ('b', ${dayStart(T)}, '${T}', 'food', 'Pakora', 30, 'fried', 0, 1)`);
    const [a, b] = InMemoryTransport.createLinkedPair();
    await createServer(db).connect(a);
    const c = new Client({ name: "t", version: "1" }); await c.connect(b);
    const call = async (name: string, args: Record<string, unknown> = {}) => {
      const r = (await c.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean };
      assert.ok(!r.isError, r.content[0].text);
      const t = r.content[0].text; return JSON.parse(t.slice(t.indexOf("\n") + 1));
    };
    assert.equal((await call("set_goal", { metric: "fat", target: 70 })).direction, "at_most");
    assert.equal((await call("set_goal", { metric: "carbs", target: 260 })).direction, "at_least");
    assert.equal((await call("set_goal", { metric: "carbs", target: 200, direction: "at_most" })).direction, "at_most");
    await call("set_goal", { metric: "tag", category: "Coconut", target: 3 });
    const g = (await call("get_goals")).goals;
    const fat = g.find((x: { metric: string }) => x.metric === "fat");
    assert.equal(fat.rule, "at most"); assert.equal(fat.on_track, true);
    const tag = g.find((x: { metric: string }) => x.metric === "tag");
    assert.equal(tag.category, "coconut"); assert.equal(tag.current, "1×/week"); assert.equal(tag.on_track, true);
    assert.equal(g.find((x: { metric: string }) => x.metric === "carbs").rule, "at most");
  });
});

describe("feedback signing", () => {
  it("signs what the dev machine verifies; any edit breaks it", async () => {
    const { sign, body, footer } = await import("../src/feedback.ts");
    const r = { type: "bug" as const, title: "Spend missing", details: "₹370 not in get_spending_summary", tool: "get_spending_summary" };
    const title = "[bug] Spend missing", core = body(r);
    const sig = await sign("s3cret", "bug", "full", title, core);
    const text = core + footer("bug", "full", sig);
    const m = text.match(/<!-- lyfra-sig v1 (\S+) (\S+) ([0-9a-f]{64}) -->/)!;
    const coreBack = text.slice(0, text.lastIndexOf("\n\n---\nFiled by Claude"));
    assert.equal(await sign("s3cret", m[1], m[2], title, coreBack), m[3]);
    assert.notEqual(await sign("s3cret", m[1], m[2], title, coreBack + " (edited)"), m[3]);
    assert.notEqual(await sign("wrong", m[1], m[2], title, coreBack), m[3]);
  });
});
