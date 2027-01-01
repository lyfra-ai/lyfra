import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, clock, range } from "../../time.ts";
import { dateRangeOf, result, untrusted } from "../util.ts";

export const TOOLS = ["get_notification_digest"];

const WORK_CHAT = new Set(["com.Slack", "com.microsoft.teams", "com.google.android.apps.dynamite", "com.discord"]);
const HHMM = z.string().regex(/^([01]?\d|2[0-3]):[0-5]\d$/);

type N = { ts: number; package: string; app_label: string | null; parsed_type: string | null; parsed_json: string | null };
type Span = { start: number; end: number };

const minuteOfDay = (ts: number) => { const d = new Date(ts + IST_OFFSET); return d.getUTCHours() * 60 + d.getUTCMinutes(); };
const mins = (hhmm: string) => { const [h, m] = hhmm.split(":").map(Number); return h * 60 + m; };
const inside = (ts: number, spans: Span[]) => spans.some((s) => ts >= s.start && ts < s.end);

export type Digest = ReturnType<typeof digest>;

/** Pure: counts per app and when they landed (asleep, in a meeting, outside work hours), plus the events worth knowing about. */
export function digest(rows: N[], sleep: Span[], meetings: Span[], days: number, workStart = "09:00", workEnd = "19:00") {
  const ws = mins(workStart), we = mins(workEnd);
  const afterHours = (ts: number) => { const m = minuteOfDay(ts); return ws <= we ? m < ws || m >= we : m < ws && m >= we; };
  const byApp = new Map<string, { app: string; count: number; during_sleep: number; in_meetings: number; after_hours: number }>();
  const byHour = Array<number>(24).fill(0);
  let asleep = 0, meeting = 0, after = 0, workAfter = 0;
  const bills: unknown[] = [], deliveries: unknown[] = [], travel: unknown[] = [], food: unknown[] = [];
  let payments = 0;
  for (const n of rows) {
    const app = n.app_label ?? n.package;
    const a = byApp.get(app) ?? { app, count: 0, during_sleep: 0, in_meetings: 0, after_hours: 0 };
    a.count++;
    byHour[Math.floor(minuteOfDay(n.ts) / 60)]++;
    if (inside(n.ts, sleep)) { a.during_sleep++; asleep++; }
    if (inside(n.ts, meetings)) { a.in_meetings++; meeting++; }
    if (afterHours(n.ts)) { a.after_hours++; after++; if (WORK_CHAT.has(n.package)) workAfter++; }
    byApp.set(app, a);
    const f = n.parsed_json ? (() => { try { return JSON.parse(n.parsed_json!) as Record<string, string>; } catch { return {}; } })() : {};
    const at = `${new Date(n.ts + IST_OFFSET).toISOString().slice(0, 10)} ${clock(n.ts)}`;
    switch (n.parsed_type) {
      case "BillReminder": bills.push({ at, app, amount: f.amount ?? null, due: f.due ?? null }); break;
      case "OrderDelivered": case "OrderUpdate": if (n.parsed_type === "OrderDelivered" || f.today === "1") deliveries.push({ at, app, status: n.parsed_type === "OrderDelivered" ? "delivered" : "arriving today" }); break;
      case "OrderPlaced": food.push({ at, app, ...untrusted({ restaurant: f.restaurant ?? null }) }); break;
      case "Travel": travel.push({ at, app, mode: f.mode ?? null, number: f.number ?? null, time: f.time ?? null }); break;
      case "Payment": payments++; break;
    }
  }
  const apps = [...byApp.values()].sort((x, y) => y.count - x.count);
  const per = (x: number) => Math.round((x / Math.max(days, 1)) * 10) / 10;
  return {
    total: rows.length, per_day: per(rows.length), days,
    during_sleep: asleep, in_meetings: meeting, outside_work_hours: after, work_chat_outside_hours: workAfter,
    work_hours: `${workStart}-${workEnd}`, sleep_known: sleep.length > 0,
    top_apps: apps.slice(0, 15),
    noisiest_while_asleep: apps.filter((a) => a.during_sleep > 0).sort((x, y) => y.during_sleep - x.during_sleep).slice(0, 5).map((a) => ({ app: a.app, count: a.during_sleep })),
    noisiest_in_meetings: apps.filter((a) => a.in_meetings > 0).sort((x, y) => y.in_meetings - x.in_meetings).slice(0, 5).map((a) => ({ app: a.app, count: a.in_meetings })),
    by_hour: byHour,
    worth_knowing: { bills, deliveries: deliveries.slice(-10), travel: travel.slice(-10), food_orders: food.slice(-10), payments },
  };
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_notification_digest", {
    title: "Notification digest and interruptions",
    description:
      "What the user's phone notifications add up to, without their text: how many per app, how many arrived while they slept (from sleep data), " +
      "in calendar meetings, and outside work hours (work chat like Slack/Teams counted separately), by hour; plus the ones worth knowing about " +
      "(bill reminders with due dates, deliveries, flights/trains, food orders). Use it for an evening digest ('47 notifications today, 9 while you were in meetings, " +
      "nothing important missed except the Airtel bill due Friday'), or to spot what interrupts them and suggest a fix they can agree to " +
      "(e.g. an automation: notification from Slack after 20:00 → dnd_on, or turning an app's notifications off). Use search_notifications for details of one.",
    inputSchema: {
      ...dateRangeOf("today only"),
      work_start: HHMM.optional().describe("Default 09:00"),
      work_end: HHMM.optional().describe("Default 19:00"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, work_start, work_end }) => {
    const r = range(start_date, end_date, 1);
    const days = Math.round((r.to - r.from) / 86_400_000);
    const [rows, sleep, cal] = await Promise.all([
      db.all<N>("SELECT ts, package, app_label, parsed_type, parsed_json FROM notification_event WHERE ts >= ? AND ts < ? ORDER BY ts LIMIT 20000", r.from, r.to),
      db.all<Span>('SELECT start, "end" AS end FROM sleep_session WHERE "end" > ? AND start < ?', r.from, r.to),
      db.all<Span>('SELECT start, "end" AS end FROM calendar_event WHERE "end" > ? AND start < ? AND COALESCE(all_day,0) = 0 AND COALESCE(busy,1) = 1', r.from, r.to),
    ]);
    const d = digest(rows, sleep, cal, days, work_start, work_end);
    const head = `${d.total} notifications ${r.start === r.end ? `on ${r.start}` : `${r.start}→${r.end} (${d.per_day}/day)`}: ` +
      `${d.during_sleep} while asleep${d.sleep_known ? "" : " (no sleep data)"}, ${d.in_meetings} in meetings, ${d.outside_work_hours} outside ${d.work_hours}` +
      `${d.work_chat_outside_hours ? ` (${d.work_chat_outside_hours} work chat)` : ""}. ` +
      (d.top_apps.length ? `Most: ${d.top_apps.slice(0, 3).map((a) => `${a.app} ${a.count}`).join(", ")}.` : "") +
      (d.worth_knowing.bills.length ? ` ${d.worth_knowing.bills.length} bill reminder(s).` : "");
    return result(head, d);
  });
}
