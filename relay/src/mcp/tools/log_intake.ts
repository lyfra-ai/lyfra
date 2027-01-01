import { PHONE_UNCONFIRMED, PhoneUnconfirmed } from "../../db.ts";
import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, today } from "../../time.ts";
import { result } from "../util.ts";
import { dayTotals, totalsLine } from "./intake_common.ts";

export const TOOL = "log_intake";

/** Tags matter more than calories for the user's goals (liver, cholesterol): counted per week. */
export const TAGS = ["coconut", "fried", "sugar", "sweet", "red_meat", "processed", "alcohol", "caffeine", "dairy", "high_salt",
  "outside_food", "home_cooked", "vegetables", "fruit", "whole_grain", "seafood"] as const;

const item = z.object({
  client_id: z.string().min(4).max(80).optional().describe("Your own stable id for this item; resending the same client_id never creates a duplicate"),
  kind: z.enum(["food", "drink"]).describe("food, or a non-water drink (tea, coffee, juice, beer…). Use log_water for plain water"),
  name: z.string().min(1).max(120).describe("Short description, e.g. 'Chicken thali (rice, dal, 2 rotis)', 'Filter coffee', 'Water'"),
  kcal: z.number().min(0).max(5000).optional().describe("Estimated calories for the portion shown"),
  water_ml: z.number().min(0).max(5000).optional().describe("Fluid volume in ml for drinks (water, tea, juice, beer…). 0 for food unless it's soup"),
  protein_g: z.number().min(0).max(500).optional(),
  carbs_g: z.number().min(0).max(1000).optional(),
  fat_g: z.number().min(0).max(500).optional(),
  sugar_g: z.number().min(0).max(500).optional(),
  fiber_g: z.number().min(0).max(200).optional(),
  sodium_mg: z.number().min(0).max(20000).optional(),
  micros: z.object({
    vitamin_a_mcg: z.number().min(0).max(20000).optional(), vitamin_c_mg: z.number().min(0).max(5000).optional(),
    vitamin_d_mcg: z.number().min(0).max(500).optional(), vitamin_b12_mcg: z.number().min(0).max(1000).optional(),
    iron_mg: z.number().min(0).max(200).optional(), calcium_mg: z.number().min(0).max(5000).optional(),
    potassium_mg: z.number().min(0).max(10000).optional(), magnesium_mg: z.number().min(0).max(2000).optional(),
    zinc_mg: z.number().min(0).max(200).optional(),
  }).optional().describe("Vitamins and minerals for the portion, best estimate from typical nutrition tables; leave out what you can't estimate"),
  caffeine_mg: z.number().min(0).max(2000).optional(),
  alcohol_units: z.number().min(0).max(50).optional().describe("Standard drinks (1 = 10 g alcohol)"),
  notes: z.string().max(300).optional().describe("Assumptions, e.g. 'assumed 1 cup rice, ghee on roti'"),
  confidence: z.number().min(0).max(1).optional().describe("How sure the estimate is: ~0.5 typical photo, 0.8 packaged with label, 0.3 unclear photo"),
  tags: z.array(z.enum(TAGS)).max(10).optional().describe("Health-relevant traits: coconut (incl. coconut milk/oil), fried, sugar, red_meat, alcohol, outside_food…"),
});

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_intake", {
    title: "Log food & drink",
    description:
      "Record food or drinks the user had (usually estimated from a photo they shared) into their Lyfra food log; it shows on their phone. " +
      "Estimate realistic portions for the kind of food they eat; prefer slightly conservative calories; fill water_ml for drinks; " +
      "always set tags (e.g. coconut, fried, sugar) and confidence (photo estimates are ±20–30%). " +
      "Pass a client_id per item so retries never duplicate. For plain water use log_water. " +
      "Tell the user what you logged and the day's new totals. This tool can only add food/drink entries.",
    inputSchema: {
      items: z.array(item).min(1).max(20),
      eaten_at: z.string().regex(/^(\d{4}-\d{2}-\d{2}[ T])?\d{1,2}:\d{2}$/).optional()
        .describe("When it was eaten, IST: 'HH:MM' (today) or 'YYYY-MM-DD HH:MM'. Default: now"),
      allow_same: z.boolean().optional()
        .describe("Set true only when the user really had the same item again that day (a second cup of tea). Otherwise an item already in that day's log under the same name is not added twice"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async ({ items, eaten_at, allow_same }) => {
    let ts = Date.now();
    if (eaten_at) {
      const [d, t] = eaten_at.includes(":") && eaten_at.length > 5 ? eaten_at.split(/[ T]/) : [today(), eaten_at];
      const parsed = Date.parse(`${d}T${t.padStart(5, "0")}:00Z`) - IST_OFFSET;
      if (!Number.isNaN(parsed) && parsed <= Date.now() + 3_600_000 && parsed > Date.now() - 7 * 86_400_000) ts = parsed;
    }
    const date = new Date(ts + IST_OFFSET).toISOString().slice(0, 10);
    const now = Date.now();
    const ids: string[] = [];
    let skipped = 0;
    const fresh: typeof items = [];
    const same: string[] = [];
    // Already in that day's log under the same name (#75: entries logged twice, once while the link reached
    // another install and again later). Not added again unless allow_same says it really was had twice.
    const dayRows = allow_same ? [] : await db.all<{ id: string; name: string; kcal: number | null }>(
      "SELECT id, name, kcal FROM intake WHERE local_date = ? AND deleted = 0", date).catch(() => []);
    const norm = (x: string) => x.toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
    for (const i of items) {
      // Idempotent: an item whose client_id was already logged is not inserted again.
      const existing = i.client_id ? await db.first<{ id: string }>("SELECT id FROM intake WHERE client_id = ?", i.client_id) : null;
      if (existing) { ids.push(existing.id); skipped++; continue; }
      const dup = dayRows.find((r) => norm(r.name) === norm(i.name) && (r.kcal == null || i.kcal == null || Math.abs(r.kcal - i.kcal) <= Math.max(10, r.kcal * 0.1)));
      if (dup) { ids.push(dup.id); same.push(i.name); continue; }
      fresh.push(i);
    }
    const rows = fresh.map((i) => {
      const id = crypto.randomUUID(); ids.push(id);
      return {
        sql: `INSERT OR IGNORE INTO intake (id, ts, local_date, kind, name, kcal, water_ml, protein_g, carbs_g, fat_g, sugar_g, caffeine_mg, alcohol_units, notes, source, updated_at, deleted, client_id, confidence, tags, fiber_g, sodium_mg, micros_json)
              VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'claude', ?, 0, ?, ?, ?, ?, ?, ?)`,
        params: [id, ts, date, i.kind, i.name, i.kcal ?? null, i.water_ml ?? null, i.protein_g ?? null, i.carbs_g ?? null, i.fat_g ?? null,
          i.sugar_g ?? null, i.caffeine_mg ?? null, i.alcohol_units ?? null, i.notes ?? null, now, i.client_id ?? null, i.confidence ?? null,
          i.tags?.length ? i.tags.join(",") : null, i.fiber_g ?? null, i.sodium_mg ?? null, i.micros && Object.keys(i.micros).length ? JSON.stringify(i.micros) : null],
      };
    });
    const fromId = ids.length - rows.length;
    try { await db.batch(rows); } catch (e) {
      if (!(e instanceof PhoneUnconfirmed)) throw e;
      // the phone got it but didn't confirm in time. Look for the rows before calling it a failure.
      await new Promise((r) => setTimeout(r, 1500));
      const want = ids.slice(fromId);
      const found = await db.all<{ id: string }>(`SELECT id FROM intake WHERE id IN (${want.map(() => "?").join(",")})`, ...want).catch(() => null);
      if (!found || found.length < want.length) {
        return { isError: true, content: [{ type: "text" as const, text: `${PHONE_UNCONFIRMED} ${found ? `${found.length} of ${want.length} items are confirmed so far.` : ""} Resending with the same client_id is safe (no duplicates).` }] };
      }
    }
    const t = await dayTotals(db, date);
    const kcal = fresh.reduce((a, i) => a + (i.kcal ?? 0), 0), ml = fresh.reduce((a, i) => a + (i.water_ml ?? 0), 0);
    return result(
      `Logged ${fresh.length} item${fresh.length === 1 ? "" : "s"} (≈${Math.round(kcal)} kcal, ${Math.round(ml)} ml)${skipped ? `; ${skipped} already logged (same client_id)` : ""}${same.length ? `; not added again, already in ${date}'s log: ${same.join(", ")} (if the user really had it twice, log it again with allow_same: true)` : ""}. Totals ${totalsLine(t)}`,
      { logged_ids: ids, totals: t });
  });
}
