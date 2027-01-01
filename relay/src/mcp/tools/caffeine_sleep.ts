import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result } from "../util.ts";

export const TOOLS = ["get_caffeine_sleep"];

const IST = 5.5 * 3_600_000;
type Intake = { local_date: string; ts: number; caffeine_mg: number | null };
type Sleep = { local_date: string; start: number; end: number; duration_min: number; deep_min: number; awake_min: number };

const minuteOf = (ts: number) => Math.floor(((ts + IST) % 86_400_000) / 60_000);
const hm = (m: number) => `${String(Math.floor(m / 60) % 24).padStart(2, "0")}:${String(Math.round(m % 60)).padStart(2, "0")}`;
const addDay = (d: string, n: number) => new Date(Date.parse(`${d}T12:00:00Z`) + n * 86_400_000).toISOString().slice(0, 10);
const avg = (l: number[]) => (l.length ? Math.round(l.reduce((a, b) => a + b, 0) / l.length) : null);

export const BUCKETS = [
  { key: "none", label: "No caffeine", from: -1, to: -1 },
  { key: "before_12", label: "Last before 12:00", from: 0, to: 12 * 60 },
  { key: "12_14", label: "Last 12:00–14:00", from: 12 * 60, to: 14 * 60 },
  { key: "14_16", label: "Last 14:00–16:00", from: 14 * 60, to: 16 * 60 },
  { key: "16_18", label: "Last 16:00–18:00", from: 16 * 60, to: 18 * 60 },
  { key: "after_18", label: "Last after 18:00", from: 18 * 60, to: 24 * 60 },
] as const;

/**
 * Each day's last caffeine (from logged intake) against that night's main sleep. A day counts as "no caffeine" only
 * when other food or drink was logged that day; days with nothing logged are left out (unknown, not zero).
 */
export function caffeineVsSleep(intake: Intake[], sleep: Sleep[]) {
  const logged = new Set(intake.map((i) => i.local_date));
  const caf = new Map<string, { last: number; mg: number }>();
  for (const i of intake) if ((i.caffeine_mg ?? 0) > 0) {
    const c = caf.get(i.local_date) ?? { last: -1, mg: 0 };
    caf.set(i.local_date, { last: Math.max(c.last, minuteOf(i.ts)), mg: c.mg + (i.caffeine_mg ?? 0) });
  }
  // Main sleep of the night after day D = longest session that wakes on D+1.
  const night = new Map<string, Sleep>();
  for (const s of sleep) { const n = night.get(s.local_date); if (!n || s.duration_min > n.duration_min) night.set(s.local_date, s); }
  const days = [...logged].sort().flatMap((d) => {
    const s = night.get(addDay(d, 1));
    if (!s) return [];
    const c = caf.get(d);
    const bed = minuteOf(s.start);
    return [{ date: d, last_caffeine: c ? hm(c.last) : null, caffeine_mg: c ? Math.round(c.mg) : 0, bedtime: hm(bed), asleep_min: s.duration_min, deep_min: s.deep_min, awake_min: s.awake_min,
      hours_before_bed: c ? Math.round((((bed < 12 * 60 ? bed + 1440 : bed) - c.last) / 60) * 10) / 10 : null, _last: c?.last ?? -1 }];
  });
  const buckets = BUCKETS.map((b) => {
    const l = days.filter((x) => (b.key === "none" ? x._last < 0 : x._last >= b.from && x._last < b.to));
    return { bucket: b.key, label: b.label, nights: l.length, avg_asleep_min: avg(l.map((x) => x.asleep_min)), avg_deep_min: avg(l.map((x) => x.deep_min)), avg_awake_min: avg(l.map((x) => x.awake_min)) };
  });
  // Compare: last caffeine after 14:00 vs none / before 14:00, only with ≥3 nights on each side.
  const early = days.filter((x) => x._last < 14 * 60), late = days.filter((x) => x._last >= 14 * 60);
  const compare = early.length >= 3 && late.length >= 3 ? {
    early_nights: early.length, late_nights: late.length,
    asleep_diff_min: avg(late.map((x) => x.asleep_min))! - avg(early.map((x) => x.asleep_min))!,
    deep_diff_min: avg(late.map((x) => x.deep_min))! - avg(early.map((x) => x.deep_min))!,
  } : null;
  return { nights: days.map(({ _last, ...x }) => x), buckets, compare };
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_caffeine_sleep", {
    title: "Caffeine timing vs sleep",
    description:
      "For each day with logged food/drink: when the last caffeine was (from logged intake with caffeine_mg) and that night's main sleep (asleep, deep, awake minutes, bedtime). " +
      "Grouped by last-caffeine time (none, before 12, 12–14, 14–16, 16–18, after 18) with averages, and a late-vs-early comparison once there are ≥3 nights each. " +
      "Days with nothing logged are left out (unknown, not 'no caffeine'). Real logged data only; say how many nights a figure rests on.",
    inputSchema: { days: z.number().int().min(14).max(365).optional().describe("How far back (default 90)") },
    annotations: { readOnlyHint: true },
  }, async ({ days }) => {
    const n = days ?? 90;
    const from = new Date(Date.now() + IST - n * 86_400_000).toISOString().slice(0, 10);
    const intake = await db.all<Intake>("SELECT local_date, ts, caffeine_mg FROM intake WHERE deleted = 0 AND kind != 'water' AND local_date >= ?", from);
    const sleep = await db.all<Sleep>("SELECT local_date, start, end, duration_min, deep_min, awake_min FROM sleep_session WHERE local_date >= ?", from);
    const r = caffeineVsSleep(intake, sleep);
    const c = r.compare;
    const head = !r.nights.length ? "No days with both logged intake and that night's sleep yet."
      : c ? `${r.nights.length} nights. After caffeine past 14:00 you slept ${Math.abs(c.asleep_diff_min)} min ${c.asleep_diff_min < 0 ? "less" : "more"} (deep ${c.deep_diff_min >= 0 ? "+" : "−"}${Math.abs(c.deep_diff_min)} min) than on earlier/no-caffeine days (${c.late_nights} vs ${c.early_nights} nights).`
      : `${r.nights.length} nights; not enough on each side (≥3 late and ≥3 early) to compare yet.`;
    return result(head, r);
  });
}
