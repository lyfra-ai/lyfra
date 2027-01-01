import type { Db } from "../../db.ts";
import { addDays, hm, istDate } from "../../time.ts";

export type IntakeRow = {
  id: string; ts: number; local_date: string; kind: string; name: string; kcal: number | null; water_ml: number | null;
  protein_g: number | null; carbs_g: number | null; fat_g: number | null; sugar_g: number | null; caffeine_mg: number | null;
  alcohol_units: number | null; notes: string | null; confidence: number | null; tags: string | null;
};

/** Tag counts over the 7 days ending on [date] (coconut ×3, fried ×5…). */
export async function weekTags(db: Db, date: string): Promise<Record<string, number>> {
  const rows = await db.all<{ tags: string }>("SELECT tags FROM intake WHERE deleted = 0 AND tags IS NOT NULL AND local_date BETWEEN ? AND ?", addDays(date, -6), date);
  const out: Record<string, number> = {};
  for (const r of rows) for (const t of r.tags.split(",")) out[t] = (out[t] ?? 0) + 1;
  return Object.fromEntries(Object.entries(out).sort((a, b) => b[1] - a[1]));
}

export async function dayTotals(db: Db, date: string) {
  const t = await db.first<Record<string, number | null>>(
    `SELECT COUNT(*) AS items, SUM(kcal) AS kcal, SUM(water_ml) AS water_ml, SUM(protein_g) AS protein_g, SUM(carbs_g) AS carbs_g,
            SUM(fat_g) AS fat_g, SUM(sugar_g) AS sugar_g, SUM(caffeine_mg) AS caffeine_mg, SUM(alcohol_units) AS alcohol_units
     FROM intake WHERE local_date = ? AND deleted = 0`, date);
  const extra = await db.first<{ fiber: number | null; sodium: number | null }>("SELECT SUM(fiber_g) AS fiber, SUM(sodium_mg) AS sodium FROM intake WHERE local_date = ? AND deleted = 0", date).catch(() => null);
  const microRows = await db.all<{ m: string }>("SELECT micros_json AS m FROM intake WHERE local_date = ? AND deleted = 0 AND micros_json IS NOT NULL", date).catch(() => []);
  const micros: Record<string, number> = {};
  for (const r of microRows) for (const [k, v] of Object.entries(JSON.parse(r.m) as Record<string, number>)) micros[k] = Math.round(((micros[k] ?? 0) + v) * 10) / 10;
  const burned = await db.first<{ calories: number | null }>("SELECT calories FROM health_daily WHERE local_date = ?", date);
  const r = (x: number | null | undefined) => (x == null ? 0 : Math.round(x));
  return {
    date, items: t?.items ?? 0, kcal: r(t?.kcal), water_ml: r(t?.water_ml), protein_g: r(t?.protein_g), carbs_g: r(t?.carbs_g),
    fat_g: r(t?.fat_g), sugar_g: r(t?.sugar_g), caffeine_mg: r(t?.caffeine_mg), alcohol_units: Math.round((t?.alcohol_units ?? 0) * 10) / 10,
    fiber_g: Math.round(extra?.fiber ?? 0), sodium_mg: Math.round(extra?.sodium ?? 0), micros,
    burned_kcal_fitbit: burned?.calories != null ? Math.round(burned.calories) : null,
  };
}

export const totalsLine = (t: Awaited<ReturnType<typeof dayTotals>>) =>
  `${t.date}: ${t.kcal.toLocaleString("en-IN")} kcal eaten${t.burned_kcal_fitbit ? ` (Fitbit burned ${t.burned_kcal_fitbit.toLocaleString("en-IN")} so far)` : ""}, ` +
  `${(t.water_ml / 1000).toFixed(1)} L water, protein ${t.protein_g} g` + (t.caffeine_mg ? `, caffeine ${t.caffeine_mg} mg` : "") + ".";

export { addDays, hm, istDate };
