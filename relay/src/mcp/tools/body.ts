import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, range, today } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";

export const TOOLS = ["log_body", "get_body", "update_body", "delete_body"];
const cm = z.number().min(10).max(300).optional();

/** Every column a reading can have: tape measurements and smart-scale body composition. */
const FIELDS = {
  weight_kg: z.number().min(20).max(300).optional(),
  body_fat_pct: z.number().min(2).max(70).optional(),
  waist_cm: cm, chest_cm: cm, arm_cm: cm, hip_cm: cm, thigh_cm: cm,
  bmi: z.number().min(8).max(80).optional(),
  visceral_fat: z.number().min(1).max(60).optional().describe("Scale level (e.g. 1–59)"),
  muscle_kg: z.number().min(5).max(150).optional(),
  water_pct: z.number().min(20).max(85).optional(),
  bone_kg: z.number().min(0.5).max(10).optional(),
  protein_pct: z.number().min(5).max(40).optional(),
  bmr_kcal: z.number().min(500).max(5000).optional().describe("Basal metabolism"),
  body_age: z.number().min(10).max(120).optional(),
  body_score: z.number().min(0).max(100).optional(),
  ideal_weight_kg: z.number().min(20).max(300).optional(),
} as const;
type Field = keyof typeof FIELDS;
const NAMES = Object.keys(FIELDS) as Field[];

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_body", {
    title: "Log body measurements",
    description:
      "Record a body reading the user gives: weight, body fat, tape measurements (convert lb→kg ×0.4536, inches→cm ×2.54), and smart-scale composition " +
      "(BMI, visceral fat level, muscle mass, body water %, bone mass, protein %, basal metabolism, body age, body score, ideal weight). " +
      "One call per reading (a screenshot of the scale app = one reading). Only fields they gave; don't compute missing ones.",
    inputSchema: {
      ...FIELDS,
      note: z.string().max(200).optional(), date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
      at: z.string().regex(/^\d{1,2}:\d{2}$/).optional().describe("Time of the reading, IST"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async (a) => {
    const d = a.date && a.date <= today() ? a.date : today();
    let ts = d === today() ? Date.now() : Date.parse(`${d}T12:00:00Z`) - IST_OFFSET;
    if (a.at) { const p = Date.parse(`${d}T${a.at.padStart(5, "0")}:00Z`) - IST_OFFSET; if (!Number.isNaN(p) && p <= Date.now() + 3_600_000) ts = p; }
    const given = NAMES.filter((k) => a[k] != null);
    if (!given.length) return { isError: true, content: [{ type: "text" as const, text: "Give at least one measurement." }] };
    const id = crypto.randomUUID();
    await db.batch([{
      sql: `INSERT INTO body_log (id, ts, local_date, ${given.join(", ")}, note, deleted, updated_at) VALUES (?, ?, ?, ${given.map(() => "?").join(", ")}, ?, 0, ?)`,
      params: [id, ts, d, ...given.map((k) => a[k] ?? null), a.note ?? null, Date.now()],
    }]);
    return result(`Saved ${given.length} value${given.length === 1 ? "" : "s"} for ${d}.`, { id });
  });

  server.registerTool("get_body", {
    title: "Body measurements",
    description: "Body readings the user logged (weight, body fat, tape measurements, smart-scale composition), oldest first, each with its id, plus the change over the range. Smart-scale weigh-ins synced to Health Connect (Zepp Life, Mi Fitness, Google Fit…) are imported automatically: their note starts 'Health Connect · <app>' " +
      "and they carry weight, body fat, bone, water %, BMR and BMI where the app wrote them; visceral fat, body score, body age and protein % only come from what the user tells you or a screenshot. " +
      "Don't log a Health Connect weigh-in again with log_body; to add screenshot-only fields, log_body for that time and the import then leaves it alone.",
    inputSchema: dateRangeOf("179 days before end_date (180 days)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 180);
    const rows = await db.all<Record<string, number | string | null>>(
      `SELECT id, local_date, ${NAMES.join(", ")}, note FROM body_log WHERE deleted = 0 AND local_date BETWEEN ? AND ? ORDER BY ts`, r.start, r.end);
    const change: Record<string, number> = {};
    for (const k of NAMES) {
      const v = rows.map((x) => x[k]).filter((x): x is number => typeof x === "number");
      if (v.length >= 2) change[k] = Math.round((v.at(-1)! - v[0]) * 10) / 10;
    }
    // Leave out empty fields so each entry shows what was measured.
    const entries = rows.map((x) => Object.fromEntries(Object.entries(x).filter(([, v]) => v != null)));
    return result(`${rows.length} reading${rows.length === 1 ? "" : "s"} ${r.start}…${r.end}.`, { entries, change });
  });

  server.registerTool("update_body", {
    title: "Correct a body reading",
    description: "Change values of one reading by id (from get_body), e.g. a misread muscle mass. Only the fields given change; pass null to clear one.",
    inputSchema: {
      id: z.string().min(4).max(90),
      ...Object.fromEntries(NAMES.map((k) => [k, (FIELDS[k] as z.ZodOptional<z.ZodNumber>).unwrap().nullable().optional()])) as Record<Field, z.ZodOptional<z.ZodNullable<z.ZodNumber>>>,
      note: z.string().max(200).nullable().optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    const args = a as Record<string, unknown>;
    const cols = [...NAMES, "note"].filter((k) => args[k] !== undefined);
    if (!cols.length) return { isError: true, content: [{ type: "text" as const, text: "Nothing to change." }] };
    const cur = await db.first<{ id: string }>("SELECT id FROM body_log WHERE id = ? AND deleted = 0", a.id);
    if (!cur) return { isError: true, content: [{ type: "text" as const, text: "No reading with that id; get it from get_body." }] };
    await db.batch([{ sql: `UPDATE body_log SET ${cols.map((c) => `${c} = ?`).join(", ")}, updated_at = ? WHERE id = ?`, params: [...cols.map((c) => args[c] ?? null), Date.now(), a.id] }]);
    return result(`Updated ${cols.join(", ")}.`, { id: a.id });
  });

  server.registerTool("delete_body", {
    title: "Delete a body reading",
    description: "Remove a reading by id (from get_body) when the user asks.",
    inputSchema: { id: z.string().min(4).max(90) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    await db.batch([{ sql: "UPDATE body_log SET deleted = 1, updated_at = ? WHERE id = ?", params: [Date.now(), id] }]);
    return result("Deleted.", { id });
  });
}
