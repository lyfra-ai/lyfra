import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { before, describe, it } from "node:test";
import { ingest } from "../src/ingest.ts";
import { createServer } from "../src/mcp/server.ts";
import { NodeDb } from "../src/sqlite-node.ts";
import { DAY, addDays, dayStart, today } from "../src/time.ts";

const T = today();
const at = (date: string, h: number, m = 0) => dayStart(date) + h * 3_600_000 + m * 60_000;
let client: Client;
let db: NodeDb;

async function call(name: string, args: Record<string, unknown> = {}) {
  const r = (await client.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean };
  assert.ok(!r.isError, r.content?.[0]?.text);
  const text = r.content[0].text;
  const nl = text.indexOf("\n");
  return { summary: text.slice(0, nl), data: JSON.parse(text.slice(nl + 1)) };
}

before(async () => {
  db = NodeDb.open();
  for (const f of readdirSync(new URL("../migrations/", import.meta.url)).filter((x) => x.endsWith(".sql")).sort())
    db.sqlite.exec(readFileSync(new URL(`../migrations/${f}`, import.meta.url), "utf8"));
  const Y = addDays(T, -1);
  const days = Array.from({ length: 14 }, (_, i) => addDays(T, -i));
  await ingest(db, {
    device: "test",
    tables: [
      { name: "health_daily", rows: days.map((d, i) => ({ local_date: d, steps: 8000 + i * 100, active_min: 30, calories: 2100, resting_hr: 60 + (i % 3), hrv_ms: 50, spo2_avg: 97 })) },
      { name: "sleep_session", rows: days.map((d, i) => ({ id: "s" + d, start: at(d, -1) , end: at(d, 6, 30), local_date: d, duration_min: 420 + (i === 0 ? -50 : 0), deep_min: 60, light_min: 250, rem_min: 90, awake_min: 20, efficiency: 0.93 })) },
      { name: "txn", rows: [
        { source_ref: "a", ts: at(T, 9), local_date: T, amount_paise: 25000, direction: "DEBIT", merchant_norm: "Swiggy", category: "Food delivery", channel: "UPI", source: "sms" },
        { source_ref: "b", ts: at(T, 10), local_date: T, amount_paise: 2212500, direction: "SELF", merchant_norm: "Card bill", category: "Card bill payment", channel: "CARD", source: "sms" },
        { source_ref: "c", ts: at(Y, 20), local_date: Y, amount_paise: 70000, direction: "DEBIT", merchant_norm: "Flipkart", category: "Shopping", channel: "CARD", source: "sms" },
        { source_ref: "d", ts: at(Y, 21), local_date: Y, amount_paise: 20000, direction: "REFUND", merchant_norm: "Flipkart", category: "Shopping", channel: "CARD", source: "sms" },
        { source_ref: "e", ts: at(Y, 11), local_date: Y, amount_paise: 3000000, direction: "INVEST", merchant_norm: "Investments", category: "Investments", channel: "OTHER", source: "sms" },
      ] },
      { name: "calendar_event", rows: [
        { id: "1", start: at(T, 10), end: at(T, 11), local_date: T, title: "Standup", all_day: false, attendee_count: 5, busy: true, self_status: "accepted" },
        { id: "2", start: at(T, 11), end: at(T, 12), local_date: T, title: "Design review", all_day: false, attendee_count: 3, busy: true, self_status: "accepted" },
        { id: "3", start: at(T, 15), end: at(T, 16), local_date: T, title: "Declined thing", all_day: false, attendee_count: 2, busy: true, self_status: "declined" },
        { id: "4", start: at(T, 0), end: at(T, 23, 59), local_date: T, title: "Day-long busy block", all_day: false, attendee_count: 2, busy: true, self_status: "accepted" },
      ] },
      { name: "app_usage_hourly", rows: [
        { hour_start: at(T, 9), package: "com.instagram.android", app_label: "Instagram", local_date: T, fg_seconds: 1800, launches: 3 },
        { hour_start: at(T, 23), package: "com.google.android.youtube", app_label: "YouTube", local_date: T, fg_seconds: 1200, launches: 1 },
        { hour_start: at(T, 9), package: "com.sec.android.app.launcher", app_label: "Launcher", local_date: T, fg_seconds: 900, launches: 9 },
        { hour_start: at(Y, 10), package: "com.instagram.android", app_label: "Instagram", local_date: Y, fg_seconds: 3600, launches: 4 },
        { hour_start: at(Y, 11), package: "com.samsung.android.incallui", app_label: "Call", local_date: Y, fg_seconds: 3600, launches: 4 },
      ] },
      { name: "notification_event", rows: [
        { id: 1, ts: at(T, 13), local_date: T, package: "in.swiggy.android", app_label: "Swiggy", title: "Order confirmed", text: "Your order from Pizza Place is being prepared", parsed_type: "OrderPlaced", parsed_json: "{\"restaurant\":\"Pizza Place\"}" },
      ] },
      { name: "place", rows: [{ name_norm: "Sunset Grill", type: "restaurant", first_seen: Date.now() - 90 * DAY, last_seen: Date.now() - 45 * DAY, visit_count: 3, source: "notif" }] },
      { name: "insight", rows: [
        { id: 1, ts: Date.now(), local_date: T, rule_id: "pattern:rhythm.sleep_window", title: "Your sleep window", body: "Usually asleep around 23:50", data_json: "{\"group\":\"Rhythm\",\"n\":30}", user_action: "silent" },
        { id: 2, ts: Date.now(), local_date: T, rule_id: "morning_briefing", title: "Good morning", body: "Slept 6h 10m", user_action: "tapped" },
      ] },
      { name: "battery_status", rows: [{ id: 1, ts: Date.now(), level: 64, plugged: "NONE", forecast: "At your usual pace, ~5h 40m left", screen_on_rate: 11.2, screen_off_rate: 0.9 }] },
      { name: "call_daily", rows: [{ local_date: T, incoming: 3, outgoing: 2, missed: 1, total_min: 14 }] },
      { name: "collector_state", rows: [{ collector: "health", last_run: Date.now(), last_success: Date.now(), last_error: null, rows_last_run: 76 }] },
    ],
  });
  const server = createServer(db);
  const [a, b] = InMemoryTransport.createLinkedPair();
  await server.connect(a);
  client = new Client({ name: "test", version: "1" });
  await client.connect(b);
});

describe("MCP tools", () => {
  it("lists all 83 tools", async () => {
    const { tools } = await client.listTools();
    assert.equal(tools.length, 83);
    for (const t of ["get_overview", "get_sleep", "get_activity", "get_heart", "get_transactions", "get_spending_summary", "get_calendar", "get_screen_time", "get_battery", "search_notifications", "get_places", "get_insights", "get_data_status", "get_calls"])
      assert.ok(tools.some((x) => x.name === t), t);
  });

  it("get_overview summarises today", async () => {
    const { summary, data } = await call("get_overview");
    assert.match(summary, /slept 6h 10m/);
    assert.equal(data.meetings.length, 2, "declined meeting excluded");
    assert.equal(data.spend.total, 250, "card bill not counted as spend");
  });

  it("get_sleep averages", async () => {
    const { data } = await call("get_sleep", { start_date: addDays(T, -6), end_date: T });
    assert.equal(data.nights.length, 7);
    assert.equal(data.nights.at(-1).asleep, "6h 10m");
  });

  it("get_sleep counts nights, not sessions (naps add to the night)", async () => {
    await ingest(db, { tables: [{ name: "sleep_session", rows: [{ id: "nap", start: at(T, 14), end: at(T, 14, 30), local_date: T, duration_min: 30, deep_min: 0, light_min: 30, rem_min: 0, awake_min: 0 }] }] });
    const { data } = await call("get_sleep", { start_date: T, end_date: T });
    assert.equal(data.nights.length, 1);
    assert.equal(data.nights[0].asleep, "6h 40m");
    assert.equal(data.nights[0].sessions, 2);
    await db.batch([{ sql: "DELETE FROM sleep_session WHERE id = 'nap'", params: [] }]);
  });

  it("get_spending_summary nets refunds and excludes card bills/investments", async () => {
    const { data } = await call("get_spending_summary", { start_date: addDays(T, -1), end_date: T });
    assert.equal(data.totals_rupees.spent, 250 + 700 - 200);
    assert.equal(data.totals_rupees.card_bills, 22125);
    assert.equal(data.totals_rupees.invested, 30000);
    assert.equal(data.groups.find((g: { category: string }) => g.category === "Shopping").spent, 500);
  });

  it("get_transactions filters by merchant and direction", async () => {
    const { data } = await call("get_transactions", { start_date: addDays(T, -1), end_date: T, merchant: "flip" });
    assert.equal(data.length, 2);
    const refunds = await call("get_transactions", { start_date: addDays(T, -1), end_date: T, direction: "REFUND" });
    assert.equal(refunds.data.length, 1);
    await db.batch([{ sql: "UPDATE txn SET near = 'elsewhere (about 5 km N of home)', near_min = 12 WHERE direction = 'REFUND'", params: [] }]);
    const near = await call("get_transactions", { start_date: addDays(T, -1), end_date: T, direction: "REFUND" });
    assert.equal(near.data[0].near, "elsewhere (about 5 km N of home)");
    assert.equal(near.data[0].near_min, 12);
    assert.equal(data[0].near, undefined);
  });

  it("get_calendar counts back-to-back meetings", async () => {
    const { data } = await call("get_calendar", { start_date: T, end_date: T });
    assert.equal(data.load[T].count, 2);
    assert.equal(data.load[T].back_to_back, 1);
    assert.equal(data.load[T].hours, 2, "24h block ignored");
  });

  it("get_screen_time hides launchers/calls, averages full days only, reports late night", async () => {
    const { summary, data } = await call("get_screen_time", { start_date: addDays(T, -1), end_date: T });
    assert.equal(data.apps.length, 2, "launcher and in-call screen excluded");
    assert.equal(data.apps[0].app, "Instagram");
    assert.equal(data.apps[0].per_day, "1h 00m", "yesterday only; today is partial");
    assert.match(summary, /today is partial/);
    const today = await call("get_screen_time", { start_date: T, end_date: T });
    assert.equal(today.data.late_night_total, "20m");
  });

  it("search_notifications finds text", async () => {
    const { data } = await call("search_notifications", { query: "pizza" });
    assert.equal(data.length, 1);
    assert.equal(data[0].untrusted.details.restaurant, "Pizza Place", "third-party text only inside untrusted");
    const byApp = await call("search_notifications", { query: "swiggy" });
    assert.equal(byApp.data.length, 1, "app name is searchable");
  });

  it("get_places for date ideas", async () => {
    const { data } = await call("get_places", { type: "restaurant", not_visited_days: 30 });
    assert.equal(data[0].untrusted.name, "Sunset Grill");
  });

  it("get_insights separates patterns and nudges", async () => {
    const { data } = await call("get_insights");
    assert.equal(data.patterns.length, 1);
    assert.equal(data.nudges[0].response, "tapped");
  });

  it("get_heart, get_activity, get_battery, get_data_status respond", async () => {
    assert.ok((await call("get_heart")).data.days.length >= 7);
    assert.ok((await call("get_activity", { granularity: "week" })).data.series.length >= 1);
    assert.equal((await call("get_battery")).data.now.level, 64);
    assert.match((await call("get_data_status")).summary, /Last phone sync/);
    await ingest(db, { tables: [{ name: "collector_state", rows: [{ collector: "wind_down", last_run: null, last_success: null, last_error: "Not working: needs Usage access for Lyfra", rows_last_run: 1 }] }] });
    const ds = await call("get_data_status");
    assert.match(ds.summary, /Wind-down \(app pause\): Not working: needs Usage access/);
    assert.equal(ds.data.wind_down.working, false);
    assert.ok(!ds.data.collectors.some((c: { name: string }) => c.name === "wind_down"));
  });

  it("get_heart summary reports HRV even without resting HR", async () => {
    const { summary } = await call("get_heart", { start_date: addDays(T, -30), end_date: addDays(T, -20) });
    assert.match(summary, /No heart data in range|resting HR/);
    await ingest(db, { tables: [{ name: "health_daily", rows: [{ local_date: addDays(T, 1), hrv_ms: 44, hr_min: 47, hr_max: 150 }] }] });
    const r = await call("get_heart", { start_date: addDays(T, 1), end_date: addDays(T, 1) });
    assert.match(r.summary, /HR range 47–150 bpm; HRV avg 44 ms.*Not provided by the watch app in this range: resting HR/);
  });

  it("get_calls sums the range", async () => {
    const { summary } = await call("get_calls", { start_date: T, end_date: T });
    assert.match(summary, /5 calls \(3 in, 2 out\), 1 missed, 0 rejected, 0 blocked; 14 min/);
  });

  it("redacts people's names in transactions; scopes limit tools", async () => {
    await ingest(db, { tables: [{ name: "txn", rows: [{ source_ref: "p1", ts: at(T, 8), local_date: T, amount_paise: 50000, direction: "XFER", merchant_norm: "Maya Devi Kapoor", category: "Transfers", channel: "UPI", source: "sms" }] }] });
    const { data } = await call("get_transactions", { start_date: T, end_date: T, direction: "XFER" });
    assert.equal(data[0].untrusted.merchant, "M. D. K.");
    const limited = createServer(db, { scopes: new Set(["health", "status"]) });
    const [a, b] = InMemoryTransport.createLinkedPair();
    await limited.connect(a);
    const c2 = new Client({ name: "t2", version: "1" }); await c2.connect(b);
    const names = (await c2.listTools()).tools.map((t) => t.name).sort();
    assert.deepEqual(names, ["delete_body", "delete_workout", "get_activity", "get_body", "get_data_status", "get_gym_plan", "get_health_profile", "get_health_record", "get_heart", "get_mood", "get_personal_bests", "get_recovery", "get_sleep", "get_training", "get_workouts", "list_health_records", "log_body", "log_workout", "refresh_phone", "report_feedback", "set_today_session", "set_training_split", "tick_session_exercises", "update_body", "update_health_profile", "update_health_record"]);
  });

  it("get_kitchen lists food bought for home by category and eating out separately", async () => {
    await ingest(db, { tables: [{ name: "txn", rows: [
      { source_ref: "k1", ts: at(T, 9), local_date: T, amount_paise: 45000, direction: "DEBIT", merchant_norm: "Fish market", category: "Fish", channel: "UPI", source: "sms" },
      { source_ref: "k2", ts: at(addDays(T, -2), 18), local_date: addDays(T, -2), amount_paise: 12000, direction: "DEBIT", merchant_norm: "Egg shop", category: "Eggs", channel: "UPI", source: "sms" },
      { source_ref: "k3", ts: at(T, 13), local_date: T, amount_paise: 38000, direction: "DEBIT", merchant_norm: "Swiggy", category: "Food delivery", channel: "UPI", source: "sms" },
    ] }] });
    const { summary, data } = await call("get_kitchen", {});
    assert.match(summary, /Fish \(today\), Eggs \(2d ago\)/);
    assert.equal(data.bought_for_home.length, 2);
    assert.ok(data.eating_out.orders >= 1);
    await db.batch([{ sql: "DELETE FROM txn WHERE source_ref IN ('k1','k2','k3')", params: [] }]);
  });

  it("food log: log, totals, delete", async () => {
    const r = await call("log_intake", { items: [
      { kind: "food", name: "Fish thali", kcal: 750, protein_g: 35, carbs_g: 90, fat_g: 25 },
      { kind: "drink", name: "Water", water_ml: 500 },
    ], eaten_at: "13:10" });
    assert.match(r.summary, /Logged 2 items \(≈750 kcal, 500 ml\)/);
    assert.equal(r.data.logged_ids.length, 2);
    const g = await call("get_intake");
    assert.equal(g.data.totals.at(-1).kcal, 750);
    assert.equal(g.data.totals.at(-1).water_ml, 500);
    const d = await call("delete_intake", { ids: [r.data.logged_ids[0]] });
    assert.match(d.summary, /Removed 1 entry/);
    assert.equal((await call("get_intake")).data.totals.at(-1).kcal, 0);
  });

  it("food log: idempotent client_id, tags, separate water", async () => {
    const before = (await call("get_intake")).data.totals.at(-1);
    const item = { client_id: "photo-123-a", kind: "food", name: "Prawn curry rice", kcal: 650, tags: ["coconut", "seafood"], confidence: 0.5 };
    await call("log_intake", { items: [item] });
    const again = await call("log_intake", { items: [item] });
    assert.match(again.summary, /Logged 0 items.*1 already logged/);
    await call("log_water", { ml: 1000, client_id: "water-1" });
    await call("log_water", { ml: 1000, client_id: "water-1" });
    const g = await call("get_intake");
    assert.equal(g.data.totals.at(-1).kcal - before.kcal, 650, "logged once despite the retry");
    assert.equal(g.data.totals.at(-1).water_ml - before.water_ml, 1000, "water logged once");
    assert.equal(g.data.tags_last_7_days.coconut, 1);
    assert.match(g.summary, /coconut ×1/);
  });

  it("food log: same item already in the day's log is not added twice unless allow_same (#75)", async () => {
    const before = (await call("get_intake")).data.totals.at(-1)?.kcal ?? 0;
    await call("log_intake", { items: [{ kind: "food", name: "Methi bhaji with moong", kcal: 180 }] });
    const dup = await call("log_intake", { items: [{ kind: "food", name: "methi bhaji, with moong", kcal: 175 }] });
    assert.match(dup.summary, /Logged 0 items.*not added again/);
    await call("log_intake", { items: [{ kind: "food", name: "Methi bhaji with moong", kcal: 180 }], allow_same: true });
    const after = (await call("get_intake")).data.totals.at(-1).kcal;
    assert.equal(after - before, 360, "once by the guard, once more with allow_same");
  });

  it("ingest explicit deletes by key", async () => {
    await ingest(db, { tables: [{ name: "place", rows: [{ name_norm: "Gone Cafe", type: "restaurant", first_seen: 1, last_seen: 2, visit_count: 1, source: "x" }] }] });
    await ingest(db, { tables: [{ name: "place", rows: [], deletes: [{ name_norm: "Gone Cafe", type: "restaurant" }] }] });
    const { data } = await call("get_places", {});
    assert.ok(!data.some((p: { untrusted: { name: string } }) => p.untrusted.name === "Gone Cafe"));
  });

  it("location (labels only) and drives; phone extras with alarm vs wake", async () => {
    const Y = addDays(T, -1);
    await ingest(db, { tables: [
      { name: "location_daily", rows: [{ local_date: Y, home_min: 900, office_min: 420, elsewhere_min: 120, unknown_min: 0, km: 24.5, places_visited: 3, office_day: true }] },
      { name: "trip", rows: [{ start: at(Y, 9), end: at(Y, 9, 30), local_date: Y, source: "bluetooth", km: 11.8 }] },
      { name: "phone_daily", rows: [{ local_date: T, mobile_mb: 850, photos: 12, media_min: 45, headphone_min: 60, alarm_at: at(T, 6, 0) }] },
    ] });
    const loc = await call("get_location", { start_date: Y, end_date: T });
    assert.match(loc.summary, /1 office day of 1 full days; 1 drives \(30m\); 25 km/);
    assert.equal(loc.data.drives[0].via, "car Bluetooth");
    assert.equal(loc.data.stays, undefined);
    await ingest(db, { tables: [{ name: "place_stay", rows: [
      { start: at(Y, 8), end: at(Y, 8, 50), local_date: Y, label: "home", area: null },
      { start: at(Y, 19), end: at(Y, 19, 40), local_date: Y, label: "elsewhere", area: "about 12 km SE of home" },
    ] }] });
    const tl = await call("get_location", { start_date: Y, end_date: T, timeline: true });
    assert.equal(tl.data.stays.length, 2);
    assert.equal(tl.data.stays[1].area, "about 12 km SE of home");
    assert.equal(tl.data.stays[0].area, undefined);
    const ex = await call("get_phone_extras", { start_date: T, end_date: T });
    assert.match(ex.summary, /woke on average 30 min after the alarm/); // seeded sleep ends 06:30
  });

  it("ingest replace window drops rows deleted on the phone", async () => {
    await ingest(db, { tables: [{ name: "txn", replace: { column: "ts", from: at(T, 0) }, rows: [] }] });
    const { data } = await call("get_transactions", { start_date: T, end_date: T });
    assert.equal(data.length, 0);
  });
});

describe("Reports from the owner (Dec 2026)", () => {
  const D = addDays(T, -3);
  async function callErr(name: string, args: Record<string, unknown>) {
    const r = (await client.callTool({ name, arguments: args })) as { content: { text: string }[]; isError?: boolean };
    return { isError: !!r.isError, text: r.content[0].text };
  }

  it("fix_spend by id tells two identical payments apart; double charges are flagged", async () => {
    await ingest(db, { tables: [{ name: "txn", rows: [
      { source_ref: "sms:x1", ts: at(D, 18, 22), local_date: D, amount_paise: 324000, direction: "DEBIT", merchant_norm: "Home Store", category: "Shopping", channel: "CARD", account_last4: "1111", source: "sms", bank: "HDFC" },
      { source_ref: "sms:x2", ts: at(D, 18, 23), local_date: D, amount_paise: 324000, direction: "DEBIT", merchant_norm: "Home Store", category: "Shopping", channel: "CARD", account_last4: "2222", source: "sms", bank: "AXIS" },
    ] }] });
    const tx = await call("get_transactions", { start_date: D, end_date: D });
    assert.match(tx.summary, /2 payments look like possible double charges/);
    assert.deepEqual(tx.data.map((t: { id: string }) => t.id).sort(), ["sms:x1", "sms:x2"]);
    assert.ok(tx.data.every((t: { possible_double_charge?: boolean }) => t.possible_double_charge));
    assert.equal(tx.data.find((t: { id: string }) => t.id === "sms:x1").via, "HDFC CARD ··1111");
    const f = await call("fix_spend", { id: "sms:x2", exclude: true });
    assert.match(f.summary, /₹3,240 on .* left out/);
    const edit = await db.first<{ match: string; amount_paise: number }>("SELECT match, amount_paise FROM txn_edit WHERE id = 'ref:sms:x2'");
    assert.deepEqual({ ...edit }, { match: "ref:sms:x2", amount_paise: 324000 });
    assert.ok((await callErr("fix_spend", { id: "nope", exclude: true })).isError);
    assert.ok((await callErr("fix_spend", { exclude: true })).isError);
  });

  it("set_goal: tag limits use the logged tags and may be 0", async () => {
    await call("set_goal", { metric: "tag", category: "alcohol", target: 0 });
    await call("set_goal", { metric: "tag", category: "Outside food", target: 4 });
    const bad = await callErr("set_goal", { metric: "tag", category: "eating out", target: 4 });
    assert.ok(bad.isError); assert.match(bad.text, /outside_food/);
    assert.ok((await callErr("set_goal", { metric: "steps", target: 0 })).isError);
    const g = await call("get_goals", {});
    assert.ok(g.data.goals.some((x: { metric: string; category: string }) => x.metric === "tag" && x.category === "outside_food"));
  });

  it("Notes tab: add, list, complete a repeating one, delete", async () => {
    const a = await call("todo_add", { title: "Pay rent", due_date: T, priority: "high", remind_at: "9:00", tags: ["home"], repeat: "weekly", checklist: [{ text: "check amount" }] });
    await call("todo_add", { title: "Old thing", due_date: addDays(T, -2) });
    let l = await call("todo_list", {});
    assert.match(l.summary, /2 tasks, 1 overdue, 1 due today/);
    const rent = l.data.find((x: { id: string }) => x.id === a.data.id);
    assert.equal(rent.reminder, "09:00"); assert.equal(rent.priority, "high"); assert.deepEqual(rent.checklist, [{ text: "check amount", done: false }]);
    const done = await call("todo_update", { id: a.data.id, status: "done" });
    assert.match(done.summary, new RegExp(`next due ${addDays(T, 7)}`));
    l = await call("todo_list", { tag: "home" });
    assert.equal(l.data[0].status, "todo"); assert.equal(l.data[0].due, addDays(T, 7));
    await call("todo_delete", { id: a.data.id });
    l = await call("todo_list", { query: "rent" });
    assert.equal(l.data.length, 0);
  });

  it("weekly report is read from the phone's copy", async () => {
    const none = await call("get_weekly_report", {});
    assert.match(none.summary, /No weekly report yet/);
    db.sqlite.prepare("INSERT INTO weekly_report (week_start, json, updated_at) VALUES (?, ?, 1)").run("2026-11-23",
      JSON.stringify({ title: "23 Nov – 29 Nov", focus: "Sleep: be in bed earlier.", highlights: [], sections: [], metrics: { days_covered: 7 } }));
    const r = await call("get_weekly_report", { week: "2026-11-26" });
    assert.match(r.summary, /Week 23 Nov – 29 Nov\. Focus: Sleep/);
  });
});

describe("Body composition (Dec 2026)", () => {
  it("logs every scale field, reads them back, corrects and deletes a reading", async () => {
    const D = addDays(T, -1);
    const a = await call("log_body", { date: D, at: "07:15", weight_kg: 82.4, bmi: 25.1, body_fat_pct: 21.3, visceral_fat: 9, muscle_kg: 61.2, water_pct: 55.8, bone_kg: 3.2, protein_pct: 17.6, bmr_kcal: 1720, body_age: 31, body_score: 78, ideal_weight_kg: 74.5 });
    assert.match(a.summary, /Saved 12 values/);
    let g = await call("get_body", { start_date: D, end_date: D });
    const e = g.data.entries.find((x: { id: string }) => x.id === a.data.id);
    assert.equal(e.visceral_fat, 9); assert.equal(e.bmr_kcal, 1720); assert.equal(e.waist_cm, undefined);
    await call("update_body", { id: a.data.id, muscle_kg: 60.9, body_age: null });
    g = await call("get_body", { start_date: D, end_date: D });
    const u = g.data.entries.find((x: { id: string }) => x.id === a.data.id);
    assert.equal(u.muscle_kg, 60.9); assert.equal(u.body_age, undefined);
    await call("delete_body", { id: a.data.id });
    g = await call("get_body", { start_date: D, end_date: D });
    assert.ok(!g.data.entries.some((x: { id: string }) => x.id === a.data.id));
  });
});
