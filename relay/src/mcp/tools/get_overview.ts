import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { DAY, addDays, clock, dayStart, hm, rupees, today } from "../../time.ts";
import { coachTone } from "./coach.ts";
import { NET_SPEND, isMeeting, isTravel, result, round, untrusted } from "../util.ts";

export const TOOL = "get_overview";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_overview", {
    title: "Overview",
    description: "One-shot snapshot of a day: last night's sleep, steps, resting HR, meetings, spend, screen time, battery, and recent nudges. Start here for general questions.",
    inputSchema: { date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("YYYY-MM-DD (IST). Defaults to today.") },
    annotations: { readOnlyHint: true },
  }, async ({ date }) => {
    const d = date ?? today();
    const from = dayStart(d), to = from + DAY;
    // All independent: ask the phone in parallel (each is a round trip through the live link).
    const [sleep, sleep7, h, events, spent, top, screen, battery, food, nudges, mood, wx, coach] = await Promise.all([
      db.first<{ m: number; s: number; e: number }>("SELECT SUM(duration_min) AS m, MIN(start) AS s, MAX(\"end\") AS e FROM sleep_session WHERE local_date = ?", d),
      db.first<{ a: number }>("SELECT AVG(m) AS a FROM (SELECT SUM(duration_min) AS m FROM sleep_session WHERE local_date BETWEEN ? AND ? GROUP BY local_date)", addDays(d, -7), addDays(d, -1)),
      db.first<{ steps: number; resting_hr: number; calories: number }>("SELECT steps, resting_hr, calories FROM health_daily WHERE local_date = ?", d),
      db.all<{ start: number; end: number; title: string; all_day: number; busy: number; self_status: string; attendee_count: number }>("SELECT start, \"end\", title, all_day, busy, self_status, attendee_count FROM calendar_event WHERE start >= ? AND start < ? ORDER BY start", from, to),
      db.first<{ s: number }>(`SELECT ${NET_SPEND} AS s FROM txn WHERE ts >= ? AND ts < ?`, from, to),
      db.all<{ category: string; v: number }>(`SELECT category, ${NET_SPEND} AS v FROM txn WHERE direction IN ('DEBIT','REFUND') AND ts >= ? AND ts < ? GROUP BY category HAVING v > 0 ORDER BY v DESC LIMIT 3`, from, to),
      db.first<{ s: number }>("SELECT SUM(fg_seconds) AS s FROM app_usage_hourly WHERE local_date = ? AND package NOT IN ('com.sec.android.app.launcher','com.android.systemui','app.lyfra','app.lyfra')", d),
      db.first<{ level: number; forecast: string }>("SELECT level, forecast FROM battery_status WHERE id = 1"),
      db.first<{ kcal: number | null; water: number | null; n: number }>("SELECT SUM(kcal) AS kcal, SUM(water_ml) AS water, COUNT(*) AS n FROM intake WHERE local_date = ? AND deleted = 0", d),
      db.all<{ title: string; body: string }>("SELECT title, body FROM insight WHERE local_date = ? AND rule_id NOT LIKE 'pattern:%' ORDER BY ts DESC LIMIT 5", d),
      db.first<{ mood: number }>("SELECT mood FROM mood_daily WHERE local_date = ?", d),
      db.first<{ t_max: number; t_min: number; precip_mm: number; code: number }>("SELECT t_max, t_min, precip_mm, code FROM weather_daily WHERE local_date = ?", d),
      coachTone(opts),
    ]);
    const meetings = events.filter(isMeeting);
    const trips = events.filter((e) => !e.all_day && isTravel(e) && /flight|train|bus/i.test(e.title ?? ""));

    const parts = [
      sleep?.m ? `slept ${hm(sleep.m)}${sleep7?.a ? ` (7-day avg ${hm(sleep7.a)})` : ""}` : null,
      h?.steps != null ? `${h.steps.toLocaleString("en-IN")} steps` : null,
      `${meetings.length} meetings`,
      trips.length ? `${trips.length} trip${trips.length > 1 ? "s" : ""}` : null,
      `spent ${rupees(spent?.s ?? 0)}`,
      screen?.s ? `screen ${hm(screen.s / 60)}` : null,
      mood ? `mood ${mood.mood}/5` : null,
      food?.n ? `ate ${Math.round(food.kcal ?? 0)} kcal, drank ${((food.water ?? 0) / 1000).toFixed(1)} L` : null,
    ].filter(Boolean);
    return result(`${d}: ${parts.join(", ")}.`, {
      date: d,
      sleep: sleep?.m ? { asleep: hm(sleep.m), bed: clock(sleep.s), wake: clock(sleep.e), avg_7d: sleep7?.a ? hm(sleep7.a) : null } : null,
      health: h ? { steps: h.steps, resting_hr: round(h.resting_hr), kcal: round(h.calories) } : null,
      meetings: meetings.map((m) => ({ at: clock(m.start), until: clock(m.end), ...untrusted({ title: m.title }) })),
      travel: trips.map((m) => ({ at: clock(m.start), until: clock(m.end), ...untrusted({ title: m.title }) })),
      partial_day: d === today(),
      spend: { total: (spent?.s ?? 0) / 100, top_categories: top.map((t) => ({ category: t.category, amount: t.v / 100 })) },
      screen_time: screen?.s ? hm(screen.s / 60) : null,
      battery: battery ? { level: battery.level, forecast: battery.forecast } : null,
      food_log: food?.n ? { entries: food.n, kcal: Math.round(food.kcal ?? 0), water_ml: Math.round(food.water ?? 0) } : null,
      mood: mood ? { rating: mood.mood, scale: "1 rough … 5 great, the user's own rating" } : null,
      weather: wx ? { t_max: wx.t_max, t_min: wx.t_min, rain_mm: wx.precip_mm, wmo_code: wx.code } : null,
      nudges_today: nudges.map((n) => untrusted(n)),
      coach_tone: coach ? { tone: coach.tone, areas: coach.areas, humour: coach.humour ?? false, humour_style: coach.humour ? coach.humour_style ?? "light" : null } : { tone: "default", areas: {}, note: "phone not reachable; default assumed" },
    });
  });
}
