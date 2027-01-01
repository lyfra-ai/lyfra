import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";
import { today } from "../../time.ts";

/** Gym day planner: computed on the phone from the workout log, the user's split and today's recovery. */
export const TOOLS = ["get_gym_plan", "set_training_split", "set_today_session", "tick_session_exercises"];

const offline = { isError: true, content: [{ type: "text" as const, text: "The gym planner needs the phone's live link; it isn't set up on this relay." }] };
type Ex = { name: string; sets: number | null; reps: string | null; weight_kg: number | null; note: string | null; done: boolean; done_weight_kg: number | null; done_reps: string | null; done_weights?: number[] | null; done_note?: string | null };
type Session = { date: string; name: string; muscles: string[]; intensity: string | null; note: string | null; exercises: Ex[]; done: number; logged_as: string | null; finished?: boolean; done_note?: string | null };
type Suggestion = { day: string | null; muscles: string[]; intensity: string; reasons: string[]; done_today: boolean };
type Plan = {
  today_session: Session | null; auto_suggest: boolean; suggestion: Suggestion | null; trained_today: boolean; recovery_score: number | null;
  overdue: { muscle: string; days_since: number }[]; split: string[]; last_14_days: { date: string; title: string; muscles: string[] }[];
};
const exLine = (e: Ex) => `${e.done ? "✓" : "☐"} ${e.name}` +
  (e.done && e.done_reps ? ` reps ${e.done_reps}` : e.sets && e.reps ? ` ${e.sets}×${e.reps}` : "") +
  (e.done_weights?.length ? ` @ ${e.done_weights.join("/")} kg` : e.done_weight_kg ?? e.weight_kg ? ` @ ${e.done_weight_kg ?? e.weight_kg} kg` : "") +
  (e.done_note ? ` (${e.done_note})` : "");
export function say(p: Plan): string {
  // An older app still sends just the automatic pick.
  if (!("today_session" in p)) { const o = p as unknown as Suggestion; return `Update the Lyfra app to set sessions. Its automatic pick: ${o.day ?? o.muscles?.join(" + ")}, ${o.intensity}.`; }
  const s = p.today_session;
  const parts: string[] = [];
  if (s) parts.push(`Today's session (set by you): ${s.name}${s.intensity ? `, ${s.intensity}` : ""}. ${s.exercises.length ? `${s.done}/${s.exercises.length} exercises ticked off: ${s.exercises.map(exLine).join("; ")}.` : ""}${s.finished ? " Finished (off the widget)." : ""}${s.done_note ? ` Note: ${s.done_note}.` : ""}`.trim());
  else if (p.trained_today) parts.push("Already trained today.");
  else parts.push("No session set for today. Decide from their last 14 days, recovery and goals, then call set_today_session." +
    (p.auto_suggest && p.suggestion ? ` The app's automatic pick (they turned it on): ${p.suggestion.day ?? p.suggestion.muscles.join(" + ")}, ${p.suggestion.intensity}.` : ""));
  parts.push(p.last_14_days?.length ? `Last 14 days: ${p.last_14_days.map((d) => `${d.date} ${d.title}`).join(", ")}.` : "No workouts logged in the last 14 days.");
  if (p.recovery_score != null) parts.push(`Recovery ${p.recovery_score}/100.`);
  if (p.overdue?.length) parts.push(`Not trained for a while: ${p.overdue.slice(0, 3).map((o) => o.days_since >= 99 ? o.muscle : `${o.muscle} (${o.days_since} d)`).join(", ")}.`);
  return parts.join(" ");
}

/** What the phone gets for one ticked exercise: reps as text ("14,14,12"), a single weight_kg, or per-set weights. */
export function tickPayload(e: { reps?: number | string | number[]; weight_kg?: number | number[]; [k: string]: unknown }) {
  const { reps, weight_kg, ...rest } = e;
  const w = Array.isArray(weight_kg) ? weight_kg : null;
  return { ...rest, reps: reps == null ? null : Array.isArray(reps) ? reps.join(",") : String(reps),
    weight_kg: w ? (w.at(-1) ?? null) : (weight_kg ?? null), weights: w && w.length > 1 ? w : null };
}

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("get_gym_plan", {
    title: "Today's gym plan",
    description:
      "Today's gym session as you set it (set_today_session), with which exercises the user has ticked off in the app, plus what you need to decide one: " +
      "their workouts in the last 14 days, this morning's recovery score, their split names, and groups not trained for 8+ days. " +
      "The app does NOT pick a workout by itself (unless the user turned its automatic pick on); you decide from their actual week, and they may skip days.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "gym_plan" });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const p = r.rows?.[0] as Plan | undefined;
    return p ? result(say(p), p) : result("The phone sent no plan.", null);
  });

  server.registerTool("set_training_split", {
    title: "Set the training split",
    description:
      "Save the user's training split (the named days they use), e.g. Push (chest, shoulders, triceps), Pull (back, biceps), Legs (legs). It is reference for you; " +
      "the day's actual session is what you set with set_today_session. " +
      "Use the same muscle names as log_workout (chest, back, legs, shoulders, arms, biceps, triceps, core, full body). Replaces the previous split; " +
      "send an empty list to go back to rotating through what they train.",
    inputSchema: {
      days: z.array(z.object({ name: z.string().min(1).max(30), muscles: z.array(z.string().min(2).max(30)).min(1).max(8) })).max(10),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ days }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "split_set", days });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't save it: ${r.error}.` : notConnected(r.status, "."), { status: r.status });
    const p = r.rows?.[0] as Plan | undefined;
    return result(`Split saved: ${days.map((d) => d.name).join(", ") || "none"}.`, p ?? null);
  });

  server.registerTool("set_today_session", {
    title: "Set today's gym session",
    description:
      "Set the gym session for today (or a given date): name, muscle groups, intensity, a note, and the ordered exercise list with sets × reps, target weight and cues. " +
      "It shows on the phone's widget and the Today screen, where the user ticks exercises off; ticked ones are logged automatically as that day's workout " +
      "(get_workouts, id w-session-DATE), so do NOT log those again with log_workout; when the user tells you in chat what they did, use tick_session_exercises. Setting it again replaces the session (ticks on same-named exercises are kept). " +
      "clear: true removes it. auto_suggest turns the app's own automatic pick on or off (off by default; only change it if the user asks).",
    inputSchema: {
      name: z.string().min(1).max(60).optional().describe("e.g. 'Legs A', 'Back & biceps'"),
      muscles: z.array(z.string().min(2).max(30)).max(8).optional().describe("Same names as log_workout: chest, back, legs, shoulders, arms, biceps, triceps, core, full body, cardio"),
      intensity: z.enum(["light", "moderate", "heavy", "deload", "rest"]).optional(),
      note: z.string().max(300).optional().describe("One line, e.g. why this session today"),
      exercises: z.array(z.object({
        name: z.string().min(2).max(60),
        muscle: z.string().max(30).optional(),
        sets: z.number().int().min(1).max(20).optional(),
        reps: z.union([z.number().int().min(1).max(200), z.string().max(20)]).optional().describe("8, or a range like '8-10', or '30 s'"),
        weight_kg: z.number().min(0).max(500).optional().describe("Target weight; 0 for bodyweight"),
        note: z.string().max(120).optional().describe("Cue, e.g. 'knees ≤90°'"),
      })).max(20).optional(),
      date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("Default: today (IST)"),
      clear: z.boolean().optional(),
      auto_suggest: z.boolean().optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ name, muscles, intensity, note, exercises, date, clear, auto_suggest }) => {
    if (!opts.phoneCall) return offline;
    if (!clear && !name && auto_suggest === undefined) return result("Give the session a name (or clear: true).", null);
    const cmd: Record<string, unknown> = { kind: "gym_session_set", clear: !!clear };
    if (auto_suggest !== undefined) { cmd.auto_suggest_set = true; cmd.auto_suggest = auto_suggest; }
    if (!clear && name) cmd.session = { date: date ?? today(), name, muscles: muscles ?? [], intensity: intensity ?? null, note: note ?? null,
      exercises: (exercises ?? []).map((e) => ({ ...e, reps: e.reps == null ? null : String(e.reps) })) };
    const r = await opts.phoneCall(cmd);
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't save it: ${r.error}.` : notConnected(r.status, "."), { status: r.status });
    const p = r.rows?.[0] as Plan | undefined;
    const head = clear ? "Today's session cleared." : name ? `Set ${date && date !== today() ? date : "today"}: ${name}${exercises?.length ? ` with ${exercises.length} exercises` : ""}; it's on the widget and Today screen.` : "";
    const auto = auto_suggest === undefined ? "" : ` Automatic pick turned ${auto_suggest ? "on" : "off"}.`;
    return result(`${head}${auto}`.trim(), p ?? null);
  });

  server.registerTool("tick_session_exercises", {
    title: "Tick off today's session exercises",
    description:
      "When the user tells you what they did in today's session (set with set_today_session), record it here instead of log_workout: " +
      "tick each exercise by name with the actual sets, reps and kg. A swapped exercise (e.g. DB press instead of machine press): give its name and swap_for " +
      "with the planned one; an extra exercise is added. all_done ticks the rest as done. The ticked exercises become that day's single workout entry " +
      "(id w-session-DATE), and the widget and Today screen show the progress. If they logged a session with log_workout already, delete that one (delete_workout) after ticking here. " +
      "Keep the detail: reps per set as '14,14,12' (a drop set as '7+12', logged as two sets), weight_kg as a list per logged set when it changed, " +
      "and a note per exercise for what doesn't fit (machine plate numbers like '8th plate ×7 then 7th ×12', cues, pain). " +
      "finish: true closes the session when they're done even if some exercises were skipped (it leaves the widget; the workout stays); done_note is a note on the whole session.",
    inputSchema: {
      exercises: z.array(z.object({
        name: z.string().min(2).max(60).describe("As in the plan, or the exercise they did instead"),
        done: z.boolean().optional().describe("Default true; false un-ticks"),
        sets: z.number().int().min(1).max(20).optional(),
        reps: z.union([z.number().int().min(1).max(200), z.string().max(60), z.array(z.number().int().min(1).max(200)).max(30)]).optional()
          .describe("e.g. 10, or '10,8,8' per set; a drop set as '7+12'"),
        weight_kg: z.union([z.number().min(0).max(500), z.array(z.number().min(0).max(500)).max(30)]).optional()
          .describe("Actual weight in kg, or a list per logged set (drop-set parts count as sets); 0 for bodyweight. Leave out if only plate numbers are known and put them in note"),
        note: z.string().max(200).optional().describe("Plate numbers, cues, how it felt"),
        swap_for: z.string().max(60).optional().describe("The planned exercise this one replaced"),
        muscle: z.string().max(30).optional(),
      })).max(25).default([]),
      all_done: z.boolean().optional(),
      finish: z.boolean().optional().describe("true: the session is over (leaves the widget); false reopens it"),
      done_note: z.string().max(300).optional().describe("A note on the whole session"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ exercises, all_done, finish, done_note }) => {
    if (!opts.phoneCall) return offline;
    if (!exercises.length && !all_done && finish === undefined && !done_note) return result("Nothing to tick.", null);
    const r = await opts.phoneCall({ kind: "gym_session_tick", all_done: !!all_done, finish: finish ?? null, done_note: done_note ?? null,
      exercises: exercises.map(tickPayload) });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't record it: ${r.error}.` : notConnected(r.status, "."), { status: r.status });
    const p = r.rows?.[0] as Plan | undefined;
    return result(p ? say(p) : "Recorded.", p ?? null);
  });
}
