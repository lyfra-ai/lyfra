import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { addDays, dayStart, hm, rupees, today } from "../../time.ts";
import { NET_SPEND, result, round } from "../util.ts";
import { TAGS } from "./log_intake.ts";

export const TOOLS = ["set_goal", "remove_goal", "get_goals"];

const METRIC = z.enum(["sleep", "steps", "screen", "water", "spend", "kcal", "protein", "carbs", "fat", "fiber", "sugar", "sodium", "tag"]);
type Metric = z.infer<typeof METRIC>;
/** Stored target units: sleep/screen minutes, steps, water ml, spend rupees (per month). */
const toStored = (m: Metric, v: number) => (m === "sleep" || m === "screen" ? Math.round(v * 60) : m === "water" ? Math.round(v * 1000) : Math.round(v));
const UNIT: Partial<Record<Metric, string>> = { kcal: " kcal", protein: " g", carbs: " g", fat: " g", fiber: " g", sugar: " g", sodium: " mg", tag: "×/week" };
const show = (m: Metric, v: number) =>
  m === "sleep" || m === "screen" ? hm(v) : m === "water" ? `${(v / 1000).toFixed(1)} L` : m === "spend" ? rupees(v * 100) : Math.round(v).toLocaleString("en-IN") + (UNIT[m] ?? "");
/** Default direction when none is given: limits vs targets. */
const AT_MOST = new Set<Metric>(["screen", "spend", "kcal", "fat", "sugar", "sodium", "tag"]);
const atMost = (g: { metric: Metric; direction?: string | null }) => (g.direction ? g.direction === "at_most" : AT_MOST.has(g.metric));
const NUTRIENT_COL: Partial<Record<Metric, string>> = { kcal: "kcal", protein: "protein_g", carbs: "carbs_g", fat: "fat_g", fiber: "fiber_g", sugar: "sugar_g", sodium: "sodium_mg" };
const HIDDEN = "('com.sec.android.app.launcher','com.android.systemui','com.samsung.android.honeyboard','app.lyfra')";

type GoalRow = { id: string; metric: Metric; category: string | null; target: number; active: number; updated_at: number; source: string | null; direction?: string | null };

async function progress(db: Db, g: GoalRow) {
  const d = today();
  const from7 = addDays(d, -7), to7 = addDays(d, -1);
  switch (g.metric) {
    case "sleep": {
      const last = await db.first<{ m: number }>("SELECT SUM(duration_min) AS m FROM sleep_session WHERE local_date = ?", d);
      const wk = await db.first<{ a: number }>("SELECT AVG(m) AS a FROM (SELECT SUM(duration_min) AS m FROM sleep_session WHERE local_date BETWEEN ? AND ? GROUP BY local_date)", from7, to7);
      return { current: last?.m ?? null, current_label: "last night", avg_7d: round(wk?.a) };
    }
    case "steps": {
      const t = await db.first<{ s: number }>("SELECT steps AS s FROM health_daily WHERE local_date = ?", d);
      const wk = await db.first<{ a: number }>("SELECT AVG(steps) AS a FROM health_daily WHERE local_date BETWEEN ? AND ? AND steps > 0", from7, to7);
      return { current: t?.s ?? null, current_label: "today so far", avg_7d: round(wk?.a) };
    }
    case "screen": {
      const t = await db.first<{ s: number }>(`SELECT SUM(fg_seconds) / 60.0 AS s FROM app_usage_hourly WHERE local_date = ? AND package NOT IN ${HIDDEN}`, d);
      const wk = await db.first<{ a: number }>(`SELECT AVG(s) AS a FROM (SELECT SUM(fg_seconds) / 60.0 AS s FROM app_usage_hourly WHERE local_date BETWEEN ? AND ? AND package NOT IN ${HIDDEN} GROUP BY local_date)`, from7, to7);
      return { current: round(t?.s), current_label: "today so far", avg_7d: round(wk?.a) };
    }
    case "water": {
      const t = await db.first<{ s: number }>("SELECT SUM(water_ml) AS s FROM intake WHERE local_date = ? AND deleted = 0", d);
      return { current: t?.s ?? 0, current_label: "today so far", avg_7d: null };
    }
    case "kcal": case "protein": case "carbs": case "fat": case "fiber": case "sugar": case "sodium": {
      const col = NUTRIENT_COL[g.metric]!;
      const t = await db.first<{ s: number }>(`SELECT SUM(${col}) AS s FROM intake WHERE local_date = ? AND deleted = 0`, d).catch(() => null);
      return { current: Math.round(t?.s ?? 0), current_label: "logged today", avg_7d: null };
    }
    case "tag": {
      // Food-log items carrying this tag in the last 7 days (e.g. coconut 2 of 3 this week).
      const rows = await db.all<{ tags: string }>("SELECT tags FROM intake WHERE deleted = 0 AND tags IS NOT NULL AND local_date BETWEEN ? AND ?", addDays(d, -6), d).catch(() => []);
      const n = rows.filter((r) => r.tags.split(",").includes(g.category ?? "")).length;
      return { current: n, current_label: "last 7 days", avg_7d: null };
    }
    case "spend": {
      const monthStart = d.slice(0, 8) + "01";
      const s = await db.first<{ s: number }>(
        `SELECT ${NET_SPEND} AS s FROM txn WHERE ts >= ? AND ts < ?${g.category ? " AND category = ?" : ""}`,
        ...[dayStart(monthStart), Date.now() + 1, ...(g.category ? [g.category] : [])]);
      const spent = Math.max(0, (s?.s ?? 0) / 100);
      const day = Number(d.slice(8, 10));
      const days = new Date(Number(d.slice(0, 4)), Number(d.slice(5, 7)), 0).getDate();
      return { current: Math.round(spent), current_label: "this month so far", projected_month_end: Math.round((spent / day) * days) };
    }
  }
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("set_goal", {
    title: "Set a goal or budget",
    description:
      "Create or change one of the user's goals; it shows on their phone with progress and nudges. Metrics: sleep (hours a night, at least), steps (a day, at least), " +
      "screen (hours a day, at most), water (litres a day, at least), spend (₹ a month, at most; optional category such as 'Food delivery', 'Shopping', 'Dining out'), " +
      "daily nutrition targets: kcal, protein, carbs, fat, fiber, sugar (grams), sodium (mg), and weekly food-tag limits: metric 'tag' with category = a food-log tag " +
      "(coconut, fried, sugar, red_meat, alcohol, outside_food…) and target = times per week. Defaults: fat, kcal, sugar, sodium, screen, spend and tags are limits (at most); " +
      "the rest are targets (at least). Pass direction when the user means otherwise. " +
      "When the user asks what they should eat, base targets on what they tell you (weight, training, goal) and say how you worked them out. " +
      "Only set what the user asked for.",
    inputSchema: {
      metric: METRIC,
      target: z.number().min(0).describe("0 only for a tag limit (none at all). Hours for sleep/screen, steps, litres for water, rupees per month for spend, kcal, grams (protein/carbs/fat/fiber/sugar), mg for sodium"),
      category: z.string().min(2).max(40).optional().describe("spend: a spending category (omit for the overall budget); tag: the food tag, e.g. 'coconut'"),
      direction: z.enum(["at_least", "at_most"]).optional().describe("Override the default: at_least for a target, at_most for a limit"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ metric, target, category, direction }) => {
    if (metric === "tag" && !category) return { isError: true, content: [{ type: "text" as const, text: "A tag limit needs category = the tag, e.g. 'coconut'." }] };
    if (metric === "tag" && !(TAGS as readonly string[]).includes(category!.toLowerCase().replace(/\s+/g, "_")))
      return { isError: true, content: [{ type: "text" as const, text: `Unknown food tag '${category}'. Tags meals are logged with: ${TAGS.join(", ")} (e.g. sweets → sweet, eating out → outside_food).` }] };
    if (target === 0 && metric !== "tag") return { isError: true, content: [{ type: "text" as const, text: "Target must be above 0 (only a tag limit can be 0)." }] };
    // Spend categories keep their name ("Food delivery"); food tags are lowercase ("red_meat").
    const cat = metric === "tag" ? category?.toLowerCase().replace(/\s+/g, "_") ?? null : metric === "spend" ? category ?? null : null;
    const dir = direction ?? (AT_MOST.has(metric) ? "at_most" : "at_least");
    const id = metric + (cat ? `:${cat}` : "");
    const stored = toStored(metric, target);
    await db.batch([{
      sql: "INSERT INTO goal (id, metric, category, target, active, updated_at, source, direction) VALUES (?, ?, ?, ?, 1, ?, 'claude', ?) ON CONFLICT(id) DO UPDATE SET target = excluded.target, active = 1, updated_at = excluded.updated_at, source = 'claude', direction = excluded.direction",
      params: [id, metric, cat, stored, Date.now(), dir],
    }]);
    const per = metric === "spend" ? " a month" : metric === "sleep" ? " a night" : metric === "tag" ? "" : " a day";
    return result(`Goal set: ${metric}${cat ? ` (${cat})` : ""} ${dir === "at_most" ? "at most" : "at least"} ${show(metric, stored)}${per}. It shows on the phone now.`, { id, direction: dir });
  });

  server.registerTool("remove_goal", {
    title: "Remove a goal",
    description: "Turn off one of the user's goals or budgets.",
    inputSchema: { metric: METRIC, category: z.string().max(40).optional() },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ metric, category }) => {
    const id = metric + (metric === "tag" && category ? `:${category.toLowerCase().replace(/\s+/g, "_")}` : metric === "spend" && category ? `:${category}` : "");
    await db.batch([{ sql: "UPDATE goal SET active = 0, updated_at = ?, source = 'claude' WHERE id = ?", params: [Date.now(), id] }]);
    return result(`Goal ${id} removed.`, { id });
  });

  server.registerTool("get_goals", {
    title: "Goals and progress",
    description: "The user's active goals and budgets with progress: last night's sleep, steps and screen time today, water today, spend this month and the month-end projection.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const goals = await db.all<GoalRow>("SELECT * FROM goal WHERE active = 1 ORDER BY metric, category");
    if (!goals.length) return result("No goals set yet. Suggest one only if the user asks.", { goals: [] });
    const out = [];
    for (const g of goals) {
      const p = await progress(db, g);
      const cur = p.current;
      const ok = cur == null ? null : atMost(g) ? cur <= g.target : cur >= g.target;
      out.push({
        metric: g.metric, category: g.category, rule: atMost(g) ? "at most" : "at least",
        target: show(g.metric, g.target), current: cur == null ? null : show(g.metric, cur), current_is: p.current_label,
        on_track: ok, ...("avg_7d" in p && p.avg_7d != null ? { avg_7d: show(g.metric, p.avg_7d) } : {}),
        ...("projected_month_end" in p ? { projected_month_end: show("spend", p.projected_month_end ?? 0) } : {}),
        set_by: g.source ?? "phone",
      });
    }
    return result(`${goals.length} goal${goals.length > 1 ? "s" : ""}; ${out.filter((o) => o.on_track === true).length} on track.`, { goals: out });
  });
}
