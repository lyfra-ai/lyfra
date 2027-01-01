import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { addDays, hm, range, today } from "../../time.ts";
import { dateRangeOf, result, round } from "../util.ts";

export const TOOLS = ["get_recovery", "get_training"];

type Rec = { local_date: string; score: number | null; hrv_ms: number | null; hrv_base: number | null; resting_hr: number | null; rhr_base: number | null; sleep_min: number | null; need_min: number; debt_7d_min: number; bedtime_target: string | null };

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_recovery", {
    title: "Recovery",
    description:
      "Morning recovery score (0–100, 50 = the user's normal), computed on the phone from measured data only: overnight HRV and resting HR vs their 30-day median, " +
      "and last night's sleep vs their need. Also 7-day sleep debt and an 'asleep by' time from their usual wake time. Use it to suggest how hard to train or when to sleep.",
    inputSchema: dateRangeOf("13 days before end_date (14 days)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 14);
    const rows = await db.all<Rec>("SELECT * FROM recovery_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const last = rows.at(-1);
    const scores = rows.map((x) => x.score).filter((x): x is number => x != null);
    const label = (s: number | null) => (s == null ? "not enough data" : s >= 75 ? "ready" : s >= 50 ? "moderate" : "take it easy");
    return result(
      last ? `${last.local_date}: recovery ${last.score ?? "—"} (${label(last.score)}); sleep debt ${hm(last.debt_7d_min)} over 7 days${last.bedtime_target ? `; asleep by ${last.bedtime_target} tonight for ${hm(last.need_min)}` : ""}.` : "No recovery data yet (needs ~10 days of HRV/resting HR).",
      {
        latest: last ? {
          date: last.local_date, score: last.score, label: label(last.score),
          hrv: last.hrv_ms != null ? { ms: round(last.hrv_ms), normal: round(last.hrv_base), change_pct: last.hrv_base ? Math.round((last.hrv_ms / last.hrv_base - 1) * 100) : null } : null,
          resting_hr: last.resting_hr != null ? { bpm: round(last.resting_hr), normal: round(last.rhr_base) } : null,
          sleep: last.sleep_min != null ? { slept: hm(last.sleep_min), need: hm(last.need_min) } : null,
          sleep_debt_7d: hm(last.debt_7d_min), asleep_by: last.bedtime_target,
        } : null,
        average: scores.length ? Math.round(scores.reduce((a, b) => a + b, 0) / scores.length) : null,
        days: rows.map((x) => ({ date: x.local_date, score: x.score })),
      });
  });

  server.registerTool("get_training", {
    title: "Training load",
    description:
      "Training over 8 weeks: weekly active minutes (Fitbit), workout sessions, load ratio (last 7 days vs the 4 weeks before; >1.5 = ramping up fast, injury risk), " +
      "and from the gym log: sets per muscle group in the last 14 days and days since each was trained.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const t = today();
    const daily = await db.all<{ local_date: string; active_min: number | null }>("SELECT local_date, active_min FROM health_daily WHERE local_date BETWEEN ? AND ?", addDays(t, -55), t);
    const byDate = new Map(daily.map((d) => [d.local_date, d.active_min ?? 0]));
    const weeks = Array.from({ length: 8 }, (_, w) => Array.from({ length: 7 }, (_, i) => byDate.get(addDays(t, -(w * 7 + i))) ?? 0).reduce((a, b) => a + b, 0)).reverse();
    const sessions = await db.all<{ local_date: string }>("SELECT local_date FROM exercise_session WHERE local_date >= ? AND (\"end\" - start) >= 1200000", addDays(t, -55));
    const acute = weeks.at(-1)!; const chronic = weeks.slice(-5, -1).reduce((a, b) => a + b, 0) / 4;
    // The gym log may not exist yet on a fresh relay; training still works without it.
    const logs = await db.all<{ local_date: string; exercises_json: string }>("SELECT local_date, exercises_json FROM workout_log WHERE deleted = 0 AND local_date >= ?", addDays(t, -60)).catch(() => []);
    const sets: Record<string, number> = {}; const lastTrained: Record<string, string> = {};
    for (const l of logs) for (const e of JSON.parse(l.exercises_json) as { muscle?: string; sets?: number }[]) {
      const m = e.muscle?.toLowerCase(); if (!m) continue;
      if (l.local_date >= addDays(t, -13)) sets[m] = (sets[m] ?? 0) + (e.sets ?? 1);
      if ((lastTrained[m] ?? "") < l.local_date) lastTrained[m] = l.local_date;
    }
    const ratio = chronic > 0 ? Math.round((acute / chronic) * 10) / 10 : null;
    return result(`Active ${acute} min in the last 7 days${ratio != null ? ` (${ratio}× the 4-week average${ratio > 1.5 ? ": ramping up fast" : ratio < 0.8 ? ": easing off" : ""})` : ""}; ${logs.length} gym-log sessions in 60 days.`, {
      weekly_active_min: weeks, load_ratio: ratio,
      fitbit_sessions_per_week: Array.from({ length: 8 }, (_, w) => sessions.filter((s) => s.local_date > addDays(t, -((w + 1) * 7)) && s.local_date <= addDays(t, -(w * 7))).length).reverse(),
      gym_sets_last_14d: sets,
      days_since_trained: Object.fromEntries(Object.entries(lastTrained).map(([m, d]) => [m, Math.round((Date.parse(t) - Date.parse(d)) / 86_400_000)])),
    });
  });
}
