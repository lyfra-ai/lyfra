import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range } from "../../time.ts";
import { dateRange, result, round } from "../util.ts";

export const TOOL = "get_battery";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_battery", {
    title: "Phone battery",
    description: "Current phone battery level and time-to-empty forecast (computed on the phone), learned drain rates, Lyfra's own daily battery cost, and night-time charging times.",
    inputSchema: dateRange,
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 7);
    const b = await db.first<{ ts: number; level: number; plugged: string; forecast: string; screen_on_rate: number; screen_off_rate: number }>("SELECT * FROM battery_status WHERE id = 1");
    const cost = await db.all<{ date: string; est_battery_pct: number }>("SELECT date, est_battery_pct FROM app_self_cost WHERE date BETWEEN ? AND ? ORDER BY date", r.start, r.end);
    const plugs = await db.all<{ local_date: string; plug_in: number | null }>("SELECT local_date, plug_in FROM rhythm_night WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    return result(b ? `Battery ${b.level}%${b.plugged !== "NONE" ? " (charging)" : ""} as of ${clock(b.ts)}. ${b.forecast ?? ""}` : "No battery status synced yet.", {
      now: b ? { level: b.level, plugged: b.plugged, as_of: clock(b.ts), forecast: b.forecast, drain_pct_per_hour: { screen_on: round(b.screen_on_rate, 1), screen_off: round(b.screen_off_rate, 1) } } : null,
      lyfra_self_cost_pct: cost.map((c) => ({ date: c.date, pct: round(c.est_battery_pct, 2) })),
      night_plug_in: plugs.filter((p) => p.plug_in).map((p) => ({ night_before: p.local_date, at: clock(p.plug_in!) })),
    });
  });
}
