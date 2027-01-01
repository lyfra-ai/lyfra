import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { addDays, clock, hm, range } from "../../time.ts";
import { avg, dateRange, result, round } from "../util.ts";

type S = { local_date: string; start: number; end: number; duration_min: number; deep_min: number; light_min: number; rem_min: number; awake_min: number; efficiency: number | null };

export const TOOL = "get_sleep";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_sleep", {
    title: "Sleep",
    description: "Sleep sessions from Fitbit (via Health Connect): duration, stages, efficiency, bed/wake times, plus 7- and 30-day averages. Dates are the morning you woke up (IST).",
    inputSchema: dateRange,
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 7);
    const rows = await db.all<S>("SELECT * FROM sleep_session WHERE local_date BETWEEN ? AND ? ORDER BY start", r.start, r.end);
    // One entry per night (date woken up). Naps / split sleep on the same date are added together;
    // bed/wake/efficiency come from the longest session.
    const byDate = new Map<string, S[]>();
    for (const s of rows) byDate.set(s.local_date, [...(byDate.get(s.local_date) ?? []), s]);
    const nights = [...byDate].map(([date, l]) => {
      const main = l.reduce((a, b) => (b.duration_min > a.duration_min ? b : a));
      const sum = (k: keyof S) => l.reduce((a, b) => a + ((b[k] as number) ?? 0), 0);
      return {
        date, bed: clock(main.start), wake: clock(main.end), asleep: hm(sum("duration_min")), asleep_min: sum("duration_min"),
        deep_min: sum("deep_min"), light_min: sum("light_min"), rem_min: sum("rem_min"), awake_min: sum("awake_min"),
        efficiency_pct: main.efficiency == null ? null : Math.round(main.efficiency * 100),
        sessions: l.length,
      };
    });
    const avgOver = async (days: number) => {
      const from = addDays(r.end, -(days - 1));
      const xs = await db.all<{ m: number }>("SELECT SUM(duration_min) AS m FROM sleep_session WHERE local_date BETWEEN ? AND ? GROUP BY local_date", from, r.end);
      return round(avg(xs.map((x) => x.m)));
    };
    const a = avg(nights.map((n) => n.asleep_min));
    const a7 = await avgOver(7), a30 = await avgOver(30);
    const summary = nights.length
      ? `${nights.length} nights ${r.start}→${r.end}: avg ${hm(a!)} asleep (7-day avg ${a7 ? hm(a7) : "n/a"}, 30-day ${a30 ? hm(a30) : "n/a"}).`
      : `No sleep data ${r.start}→${r.end}.`;
    return result(summary, { range: [r.start, r.end], avg_asleep_min: round(a), avg_7d_min: a7, avg_30d_min: a30, nights });
  });
}
