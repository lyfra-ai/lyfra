import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { range } from "../../time.ts";
import { avg, dateRangeOf, result, round } from "../util.ts";

export const TOOL = "get_heart";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_heart", {
    title: "Heart",
    description: "Resting heart rate, daily HR range, HRV (RMSSD, ms) and SpO2 by day.",
    inputSchema: dateRangeOf("6 days before end_date (7 days)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 7);
    const d = await db.all<{ local_date: string; resting_hr: number | null; hr_min: number | null; hr_max: number | null; hrv_ms: number | null; spo2_avg: number | null }>(
      "SELECT local_date, resting_hr, hr_min, hr_max, hrv_ms, spo2_avg FROM health_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const rhr = d.map((x) => x.resting_hr).filter((x): x is number => x != null);
    const hrv = d.map((x) => x.hrv_ms).filter((x): x is number => x != null);
    const half = Math.floor(rhr.length / 2);
    const trend = rhr.length >= 6 ? round(avg(rhr.slice(half))! - avg(rhr.slice(0, half))!, 1) : null;
    const spo2 = d.map((x) => x.spo2_avg).filter((x): x is number => x != null);
    const lows = d.map((x) => x.hr_min).filter((x): x is number => x != null);
    const highs = d.map((x) => x.hr_max).filter((x): x is number => x != null);
    // Report whatever exists; resting HR is often missing (only Google Fit writes it to Health Connect).
    // Lead with what was measured; say what's missing at the end.
    const parts = [
      lows.length ? `HR range ${Math.min(...lows)}–${Math.max(...highs)} bpm` : null,
      hrv.length ? `HRV avg ${round(avg(hrv))} ms (${hrv.length} of ${d.length} days)` : null,
      rhr.length ? `resting HR avg ${round(avg(rhr))} bpm${trend != null ? ` (${trend >= 0 ? "+" : ""}${trend} second half vs first)` : ""}` : null,
      spo2.length ? `SpO2 avg ${round(avg(spo2), 1)}%` : null,
    ].filter(Boolean);
    const missing = [!rhr.length && "resting HR", !spo2.length && "SpO2"].filter(Boolean);
    const summary = parts.length
      ? `${r.start}→${r.end}: ${parts.join("; ")}.` + (missing.length ? ` Not provided by the watch app in this range: ${missing.join(" and ")}.` : "")
      : "No heart data in range.";
    return result(summary, { range: [r.start, r.end], days: d.map((x) => ({ date: x.local_date, resting: round(x.resting_hr), min: x.hr_min, max: x.hr_max, hrv_ms: round(x.hrv_ms), spo2: round(x.spo2_avg, 1) })) });
  });
}
