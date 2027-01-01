import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, clock, range, today } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";

export const TOOLS = ["log_workout", "get_workouts", "delete_workout"];

const Exercise = z.object({
  name: z.string().min(2).max(60).describe("e.g. 'Bench press', 'Squat', 'Pull-up', 'Run'"),
  muscle: z.string().max(40).optional().describe("Main muscle group: chest, back, legs, shoulders, arms, core, full body, cardio"),
  sets: z.number().int().min(1).max(50).optional(),
  reps: z.union([z.number().int().min(1).max(500), z.array(z.number().int().min(1).max(500)).max(50)]).optional()
    .describe("Reps per set: one number if every set was the same, else a list per set"),
  weight_kg: z.union([z.number().min(0).max(500), z.array(z.number().min(0).max(500)).max(50)]).optional()
    .describe("Weight in kg (convert lb ×0.4536); a list if it changed per set; 0 for bodyweight"),
  plate: z.union([z.number().min(1).max(60), z.array(z.number().min(1).max(60)).max(50)]).optional()
    .describe("Instead of kg, for stack machines tracked by plate (pin) number, e.g. 'leg curl, 9th plate x15': plate 9; a list if it changed per set"),
  duration_min: z.number().min(0).max(600).optional(),
  distance_km: z.number().min(0).max(300).optional(),
  notes: z.string().max(200).optional(),
});

type Row = { id: string; ts: number; local_date: string; title: string; exercises_json: string; felt: number | null; felt_text: string | null; duration_min: number | null; notes: string | null };
type Ex = z.infer<typeof Exercise>;

const arr = <T>(x: T | T[] | undefined): T[] => (x == null ? [] : Array.isArray(x) ? x : [x]);
/** Total lifted = Σ reps × weight over sets. */
function volume(e: Ex): number {
  const sets = e.sets ?? Math.max(arr(e.reps).length, arr(e.weight_kg).length, 1);
  let v = 0;
  for (let i = 0; i < sets; i++) {
    const r = arr(e.reps)[i] ?? arr(e.reps).at(-1) ?? 0;
    const w = arr(e.weight_kg)[i] ?? arr(e.weight_kg).at(-1) ?? 0;
    v += r * w;
  }
  return Math.round(v);
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_workout", {
    title: "Log a workout",
    description:
      "Record a workout the user describes: a title, each exercise with muscle group, sets, reps and weight (kg, or plate number on a stack machine), and how it felt. " +
      "Only record what they said; leave out anything not mentioned. Shown on their phone next to Fitbit's sessions.",
    inputSchema: {
      title: z.string().min(2).max(60).describe("e.g. 'Push day', 'Legs', '5 km run'"),
      exercises: z.array(Exercise).min(1).max(30),
      felt: z.number().int().min(1).max(5).optional().describe("How it felt: 1 awful … 5 great"),
      felt_text: z.string().max(200).optional().describe("Their words, e.g. 'strong', 'tired, slept badly'"),
      duration_min: z.number().int().min(1).max(600).optional(),
      notes: z.string().max(500).optional(),
      date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("Day of the workout (IST). Default: today"),
      at: z.string().regex(/^\d{1,2}:\d{2}$/).optional().describe("Start time 'HH:MM' IST, if mentioned"),
      client_id: z.string().min(4).max(80).optional().describe("Stable id so a retry never saves twice"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ title, exercises, felt, felt_text, duration_min, notes, date, at, client_id }) => {
    const d = date && date <= today() ? date : today();
    let ts = Date.now();
    if (at) { const p = Date.parse(`${d}T${at.padStart(5, "0")}:00Z`) - IST_OFFSET; if (!Number.isNaN(p) && p <= Date.now() + 3_600_000) ts = p; }
    else if (d !== today()) ts = Date.parse(`${d}T12:00:00Z`) - IST_OFFSET;
    const id = client_id ? `w-${client_id}` : crypto.randomUUID();
    const now = Date.now();
    await db.batch([{
      sql: "INSERT INTO workout_log (id, ts, local_date, title, exercises_json, felt, felt_text, duration_min, notes, deleted, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?) ON CONFLICT(id) DO NOTHING",
      params: [id, ts, d, title, JSON.stringify(exercises), felt ?? null, felt_text ?? null, duration_min ?? null, notes ?? null, now],
    }]);
    const vol = exercises.reduce((a, e) => a + volume(e), 0);
    return result(`Logged "${title}" on ${d}: ${exercises.length} exercise${exercises.length > 1 ? "s" : ""}${vol ? `, ${vol.toLocaleString("en-IN")} kg total volume` : ""}.`, { id, date: d });
  });

  server.registerTool("get_workouts", {
    title: "Workout log",
    description:
      "Workouts the user logged through Claude (exercises, sets, reps, weight, how it felt), plus per-exercise progress across the range: " +
      "sessions, best weight, latest weight and total volume. Fitbit's own sessions are in get_activity.",
    inputSchema: { ...dateRangeOf("89 days before end_date (90 days)"), exercise: z.string().max(60).optional().describe("Only this exercise (substring)") },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, exercise }) => {
    const r = range(start_date, end_date, 90);
    const rows = await db.all<Row>("SELECT * FROM workout_log WHERE deleted = 0 AND local_date BETWEEN ? AND ? ORDER BY ts", r.start, r.end);
    const want = exercise?.toLowerCase();
    const sessions = rows.map((w) => {
      const ex = (JSON.parse(w.exercises_json) as Ex[]).filter((e) => !want || e.name.toLowerCase().includes(want));
      return { id: w.id, date: w.local_date, time: clock(w.ts), title: w.title, felt: w.felt, felt_text: w.felt_text, duration_min: w.duration_min, notes: w.notes,
        exercises: ex.map((e) => ({ ...e, volume_kg: volume(e) || undefined })) };
    }).filter((s) => s.exercises.length);
    const prog = new Map<string, { sessions: number; best_kg: number; latest_kg: number | null; first_kg: number | null; volume_kg: number; muscle?: string; best_plate?: number; latest_plate?: number }>();
    for (const s of sessions) for (const e of s.exercises) {
      const k = e.name.trim().toLowerCase();
      const top = Math.max(0, ...arr(e.weight_kg));
      const p = prog.get(k) ?? { sessions: 0, best_kg: 0, latest_kg: null, first_kg: null, volume_kg: 0, muscle: e.muscle };
      p.sessions++; p.best_kg = Math.max(p.best_kg, top); p.latest_kg = top || p.latest_kg; p.first_kg ??= top || null; p.volume_kg += volume(e);
      // Plate numbers aren't kg, so they're tracked on their own (no volume).
      const plate = Math.max(0, ...arr(e.plate));
      if (plate) { p.best_plate = Math.max(p.best_plate ?? 0, plate); p.latest_plate = plate; }
      prog.set(k, p);
    }
    const muscles: Record<string, number> = {};
    for (const s of sessions) for (const e of s.exercises) if (e.muscle) muscles[e.muscle.toLowerCase()] = (muscles[e.muscle.toLowerCase()] ?? 0) + 1;
    return result(`${sessions.length} logged workout${sessions.length === 1 ? "" : "s"} ${r.start}…${r.end}.`, {
      sessions, progress: Object.fromEntries(prog), muscle_groups_trained: muscles,
    });
  });

  server.registerTool("delete_workout", {
    title: "Delete a logged workout",
    description: "Remove a workout logged by mistake (id from get_workouts).",
    inputSchema: { id: z.string().min(4).max(90) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    await db.batch([{ sql: "UPDATE workout_log SET deleted = 1, updated_at = ? WHERE id = ?", params: [Date.now(), id] }]);
    return result("Deleted.", { id });
  });
}
