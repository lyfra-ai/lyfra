import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";
import { dayTotals, totalsLine, weekTags, type IntakeRow } from "./intake_common.ts";

export const TOOL = "get_intake";

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_intake", {
    title: "Food & water log",
    description: "What the user ate and drank (logged via Claude): per-day calories eaten (photo estimates, ±20–30%) vs Fitbit calories burned, water, macros, caffeine, tag counts for the last 7 days (coconut, fried, sugar…), and each entry with its id.",
    inputSchema: dateRangeOf("today (1 day)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 1);
    const rows = await db.all<IntakeRow>("SELECT * FROM intake WHERE local_date BETWEEN ? AND ? AND deleted = 0 ORDER BY ts", r.start, r.end);
    const dates = [...new Set(rows.map((x) => x.local_date))];
    if (!dates.includes(r.end)) dates.push(r.end);
    const totals = await Promise.all(dates.sort().map((d) => dayTotals(db, d)));
    const tags = await weekTags(db, r.end);
    const tagLine = Object.entries(tags).slice(0, 4).map(([k, v]) => `${k.replace("_", " ")} ×${v}`).join(", ");
    return result((totals.length === 1 ? `Totals ${totalsLine(totals[0])}` : `${rows.length} entries over ${totals.length} days.`) + (tagLine ? ` Last 7 days: ${tagLine}.` : ""), {
      totals, tags_last_7_days: tags,
      entries: rows.map((x) => ({ id: x.id, date: x.local_date, time: clock(x.ts), kind: x.kind, name: x.name, kcal: x.kcal, water_ml: x.water_ml,
        protein_g: x.protein_g, carbs_g: x.carbs_g, fat_g: x.fat_g, caffeine_mg: x.caffeine_mg, alcohol_units: x.alcohol_units, notes: x.notes,
        confidence: x.confidence, tags: x.tags ? x.tags.split(",") : [], estimate: x.kind !== "water" })),
    });
  });
}
