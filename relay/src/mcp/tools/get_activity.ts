import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range, today } from "../../time.ts";
import { avg, dateRange, result, round } from "../util.ts";

export const TOOL = "get_activity";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_activity", {
    title: "Activity",
    description: "Steps, active minutes, calories and workouts (Fitbit via Health Connect).",
    inputSchema: { ...dateRange, granularity: z.enum(["day", "week"]).optional().describe("Default day.") },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, granularity }) => {
    const r = range(start_date, end_date, 7);
    const days = await db.all<{ local_date: string; steps: number | null; active_min: number | null; calories: number | null }>(
      "SELECT local_date, steps, active_min, calories FROM health_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const ex = await db.all<{ local_date: string; type: string; title: string | null; start: number; end: number }>(
      "SELECT local_date, type, title, start, \"end\" FROM exercise_session WHERE local_date BETWEEN ? AND ? ORDER BY start", r.start, r.end);
    let series: unknown = days.map((d) => ({ date: d.local_date, steps: d.steps, active_min: d.active_min, kcal: round(d.calories) }));
    if (granularity === "week") {
      const weeks = new Map<string, number[]>();
      for (const d of days) {
        const dt = new Date(d.local_date + "T00:00:00Z"); const monday = new Date(dt.getTime() - ((dt.getUTCDay() + 6) % 7) * 86_400_000);
        const k = monday.toISOString().slice(0, 10); weeks.set(k, [...(weeks.get(k) ?? []), d.steps ?? 0]);
      }
      series = [...weeks].map(([w, s]) => ({ week_of: w, avg_steps: round(avg(s)), total_steps: s.reduce((a, b) => a + b, 0) }));
    }
    // Averages use complete days only (today's step count is still growing).
    const steps = days.filter((d) => d.local_date < today()).map((d) => d.steps ?? 0).filter((s) => s > 0);
    const summary = steps.length ? `${r.start}→${r.end}: avg ${Math.round(avg(steps)!).toLocaleString("en-IN")} steps/day over full days${days.some((d) => d.local_date === today()) ? " (today partial, left out)" : ""}, ${ex.length} workouts.` : `No activity data ${r.start}→${r.end}.`;
    return result(summary, {
      range: [r.start, r.end], avg_steps: round(avg(steps)), series,
      workouts: ex.map((e) => ({ date: e.local_date, type: e.type, title: e.title, start: clock(e.start), minutes: Math.round((e.end - e.start) / 60000) })),
    });
  });
}
