import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { hm, range, today } from "../../time.ts";
import { dateRange, result } from "../util.ts";

const HIDDEN = ["com.sec.android.app.launcher", "com.android.systemui", "com.samsung.android.honeyboard", "app.lyfra", "com.google.android.apps.nexuslauncher",
  // Calls and Android Auto (car display) aren't time spent using the phone.
  "com.samsung.android.incallui", "com.android.incallui", "com.google.android.projection.gearhead"];

export const TOOL = "get_screen_time";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_screen_time", {
    title: "Screen time",
    description: "Phone screen time per app and per day, unlocks, and late-night use (23:00–05:00).",
    inputSchema: { ...dateRange, app: z.string().optional().describe("App name or package substring, e.g. instagram") },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, app }) => {
    const r = range(start_date, end_date, 7);
    const hidden = HIDDEN.map(() => "?").join(",");
    const appFilter = app ? " AND (LOWER(package) LIKE ? OR LOWER(app_label) LIKE ?)" : "";
    const ap = app ? [`%${app.toLowerCase()}%`, `%${app.toLowerCase()}%`] : [];
    const perApp = await db.all<{ package: string; app_label: string | null; s: number; l: number }>(
      `SELECT package, MAX(app_label) AS app_label, SUM(fg_seconds) AS s, SUM(launches) AS l FROM app_usage_hourly WHERE hour_start >= ? AND hour_start < ? AND package NOT IN (${hidden})${appFilter} GROUP BY package ORDER BY s DESC LIMIT 20`,
      r.from, r.to, ...HIDDEN, ...ap);
    const perDay = await db.all<{ local_date: string; s: number }>(
      `SELECT local_date, SUM(fg_seconds) AS s FROM app_usage_hourly WHERE hour_start >= ? AND hour_start < ? AND package NOT IN (${hidden})${appFilter} GROUP BY local_date ORDER BY local_date`,
      r.from, r.to, ...HIDDEN, ...ap);
    const late = await db.all<{ hour_start: number; fg_seconds: number }>(
      `SELECT hour_start, fg_seconds FROM app_usage_hourly WHERE hour_start >= ? AND hour_start < ? AND package NOT IN (${hidden})${appFilter}`, r.from, r.to, ...HIDDEN, ...ap);
    const lateSec = late.filter((x) => { const h = new Date(x.hour_start + 330 * 60_000).getUTCHours(); return h >= 23 || h < 5; }).reduce((a, b) => a + b.fg_seconds, 0);
    const unlocks = await db.first<{ u: number }>("SELECT SUM(unlocks) AS u FROM screen_session WHERE start >= ? AND start < ?", r.from, r.to);
    // Averages use complete days only; today is partial.
    const t = today();
    const full = perDay.filter((d) => d.local_date < t);
    const fullSet = new Set(full.map((d) => d.local_date));
    const total = full.reduce((a, b) => a + b.s, 0);
    const days = Math.max(full.length, 1);
    const fullApps = await db.all<{ package: string; s: number }>(
      `SELECT package, SUM(fg_seconds) AS s FROM app_usage_hourly WHERE hour_start >= ? AND hour_start < ? AND package NOT IN (${hidden})${appFilter} AND local_date < ? GROUP BY package`,
      r.from, r.to, ...HIDDEN, ...ap, t);
    const fullBy = new Map(fullApps.map((a) => [a.package, a.s]));
    // Per-day figures in the summary; the period totals are in the data (a 7-day total next to a
    // daily average read as "Instagram 19h").
    return result(`${r.start}→${r.end}: ${hm(total / 60 / days)}/day on average over ${days} days; top apps per day: ${perApp.slice(0, 3).map((a) => `${a.app_label ?? a.package} ${hm((fullBy.get(a.package) ?? 0) / 60 / days)}`).join(", ")}${perDay.some((d) => !fullSet.has(d.local_date)) ? " (today is partial and left out)" : ""}.`, {
      range: [r.start, r.end], avg_per_day: hm(total / 60 / days), unlocks: unlocks?.u ?? null, late_night_total: hm(lateSec / 60),
      per_day: perDay.map((d) => ({ date: d.local_date, time: hm(d.s / 60), partial: !fullSet.has(d.local_date) || undefined })),
      apps: perApp.map((a) => ({ app: a.app_label ?? a.package, per_day: hm((fullBy.get(a.package) ?? 0) / 60 / days), total: hm(a.s / 60), total_minutes: Math.round(a.s / 60), launches: a.l })),
      launches_note: "a launch = coming back to the app after at least 60 s elsewhere",
    });
  });
}
