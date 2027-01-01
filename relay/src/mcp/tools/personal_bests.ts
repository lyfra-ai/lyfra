import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result } from "../util.ts";

export const TOOLS = ["get_personal_bests"];

type Ex = { name: string; muscle?: string | null; sets?: number | null; reps?: number | number[] | string | null; weight_kg?: number | number[] | null; plate?: number | number[] | null };
type Row = { id: string; local_date: string; ts: number; exercises_json: string };

const arr = (x: unknown): number[] =>
  x == null ? [] : Array.isArray(x) ? x.map(Number).filter((n) => Number.isFinite(n)) : Number.isFinite(Number(x)) ? [Number(x)] : [];

/** Plate-number exercises (stack machines) compare plates instead of kg. */
export const unitOf = (e: Ex): "kg" | "plate" => (arr(e.weight_kg).some((x) => x > 0) || !arr(e.plate).length ? "kg" : "plate");

/** Each set of an exercise as {kg, reps}: arrays line up by set; a single value applies to every set. For a plate exercise, kg holds the plate number. */
export function setsOf(e: Ex): { kg: number; reps: number }[] {
  const r = arr(e.reps), w = unitOf(e) === "plate" ? arr(e.plate) : arr(e.weight_kg);
  const n = e.sets ?? Math.max(r.length, w.length, 1);
  if (!r.length) return [];
  return Array.from({ length: Math.min(n, 50) }, (_, i) => ({ kg: w[i] ?? w.at(-1) ?? 0, reps: r[i] ?? r.at(-1) ?? 0 })).filter((s) => s.reps > 0);
}

export type Best = {
  exercise: string; muscle: string | null; sessions: number; unit: "kg" | "plate";
  heaviest: { kg: number; reps: number; date: string } | null;      // heaviest set; same weight → more reps wins
  most_reps: { reps: number; kg: number; date: string } | null;     // most reps in one set (bodyweight work)
  best_volume: { kg: number; date: string } | null;                 // Σ kg × reps in one session
  last: { date: string; top_kg: number; volume_kg: number };
  records: { date: string; what: string }[];                        // when each best was beaten (not the first session)
};

/** All-time bests per exercise from logged workouts, oldest first. Only real logged sets; nothing estimated (no 1RM formulas). */
export function personalBests(rows: Row[]): Best[] {
  const by = new Map<string, Best>();
  for (const w of [...rows].sort((a, b) => a.ts - b.ts)) {
    let list: Ex[] = [];
    try { list = JSON.parse(w.exercises_json) as Ex[]; } catch { continue; }
    for (const e of list) {
      if (!e?.name) continue;
      const sets = setsOf(e);
      if (!sets.length) continue;
      const key = e.name.trim().toLowerCase();
      const unit = unitOf(e);
      const b = by.get(key) ?? { exercise: e.name.trim(), muscle: e.muscle ?? null, sessions: 0, unit, heaviest: null, most_reps: null, best_volume: null, last: { date: w.local_date, top_kg: 0, volume_kg: 0 }, records: [] };
      const first = b.sessions === 0;
      b.sessions++;
      const top = sets.reduce((a, s) => (s.kg > a.kg || (s.kg === a.kg && s.reps > a.reps) ? s : a));
      const reps = sets.reduce((a, s) => (s.reps > a.reps || (s.reps === a.reps && s.kg > a.kg) ? s : a));
      if (b.unit !== unit) continue; // switched between kg and plates: don't compare the two
      const vol = unit === "kg" ? Math.round(sets.reduce((a, s) => a + s.kg * s.reps, 0)) : 0;
      const load = (x: number) => (unit === "plate" ? `plate ${x}` : `${x} kg`);
      if (top.kg > 0 && (!b.heaviest || top.kg > b.heaviest.kg || (top.kg === b.heaviest.kg && top.reps > b.heaviest.reps))) {
        if (!first) b.records.push({ date: w.local_date, what: `${load(top.kg)} × ${top.reps}` });
        b.heaviest = { kg: top.kg, reps: top.reps, date: w.local_date };
      }
      if (top.kg === 0 && (!b.most_reps || reps.reps > b.most_reps.reps)) {
        if (!first && b.most_reps) b.records.push({ date: w.local_date, what: `${reps.reps} reps` });
        b.most_reps = { reps: reps.reps, kg: reps.kg, date: w.local_date };
      }
      if (vol > 0 && (!b.best_volume || vol > b.best_volume.kg)) {
        if (!first) b.records.push({ date: w.local_date, what: `session volume ${vol} kg (sum of weight × reps across sets; not the weight on the bar)` });
        b.best_volume = { kg: vol, date: w.local_date };
      }
      b.last = { date: w.local_date, top_kg: top.kg, volume_kg: vol };
      by.set(key, b);
    }
  }
  return [...by.values()].sort((a, b) => b.last.date.localeCompare(a.last.date) || a.exercise.localeCompare(b.exercise));
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_personal_bests", {
    title: "Gym personal bests",
    description:
      "All-time bests per exercise from every logged workout: heaviest set (kg × reps; for plate-number machines unit is 'plate' and kg fields hold the plate number), most reps in a set for bodyweight work, best session volume, " +
      "the last session, and the dates each best was beaten. recent_records lists bests set in the last `days` days. Only real logged sets, no 1RM estimates. " +
      "Use it to congratulate a new best, or to suggest adding weight when the same weight has been done for the target reps.",
    inputSchema: {
      exercise: z.string().max(60).optional().describe("Only exercises whose name contains this"),
      days: z.number().int().min(1).max(90).optional().describe("Window for recent_records (default 14)"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ exercise, days }) => {
    const rows = await db.all<Row>("SELECT id, local_date, ts, exercises_json FROM workout_log WHERE deleted = 0 ORDER BY ts");
    const want = exercise?.toLowerCase();
    const bests = personalBests(rows).filter((b) => !want || b.exercise.toLowerCase().includes(want));
    const since = new Date(Date.now() + 5.5 * 3_600_000 - (days ?? 14) * 86_400_000).toISOString().slice(0, 10);
    const recent = bests.flatMap((b) => b.records.filter((r) => r.date >= since).map((r) => ({ exercise: b.exercise, ...r }))).sort((a, b) => b.date.localeCompare(a.date));
    return result(`${bests.length} exercise${bests.length === 1 ? "" : "s"}; ${recent.length} best${recent.length === 1 ? "" : "s"} beaten since ${since}.`, {
      recent_records: recent, exercises: bests,
    });
  });
}
