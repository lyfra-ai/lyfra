import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { range } from "../../time.ts";
import { avg, dateRangeOf, result, round } from "../util.ts";

export const TOOL = "get_mood";

const WORDS = ["", "rough", "meh", "okay", "good", "great"];

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_mood", {
    title: "Mood & weather",
    description:
      "The user's own end-of-day mood ratings (1 = rough … 5 = great; entered by them, never inferred) side by side with that day's sleep, steps and weather (Open-Meteo, their area). Use it to look for what goes with good or bad days.",
    inputSchema: dateRangeOf("29 days before end_date (30 days)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 30);
    const mood = await db.all<{ local_date: string; mood: number }>("SELECT local_date, mood FROM mood_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const sleep = await db.all<{ local_date: string; m: number }>("SELECT local_date, SUM(duration_min) AS m FROM sleep_session WHERE local_date BETWEEN ? AND ? GROUP BY local_date", r.start, r.end);
    const steps = await db.all<{ local_date: string; steps: number }>("SELECT local_date, steps FROM health_daily WHERE local_date BETWEEN ? AND ?", r.start, r.end);
    const weather = await db.all<{ local_date: string; t_max: number; t_min: number; precip_mm: number; code: number }>(
      "SELECT local_date, t_max, t_min, precip_mm, code FROM weather_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const by = <T extends { local_date: string }>(l: T[]) => new Map(l.map((x) => [x.local_date, x]));
    const sm = by(sleep), st = by(steps), mm = by(mood);
    const days = weather.map((w) => ({
      date: w.local_date,
      mood: mm.get(w.local_date)?.mood ?? null,
      mood_word: WORDS[mm.get(w.local_date)?.mood ?? 0] || null,
      sleep_min: sm.get(w.local_date)?.m ?? null,
      steps: st.get(w.local_date)?.steps ?? null,
      weather: { t_max: w.t_max, t_min: w.t_min, rain_mm: w.precip_mm, code: w.code },
    }));
    // Mood days without a weather row still count.
    for (const m of mood) if (!days.some((d) => d.date === m.local_date)) days.push({ date: m.local_date, mood: m.mood, mood_word: WORDS[m.mood], sleep_min: sm.get(m.local_date)?.m ?? null, steps: st.get(m.local_date)?.steps ?? null, weather: null as never });
    days.sort((a, b) => a.date.localeCompare(b.date));
    const a = avg(mood.map((m) => m.mood));
    return result(
      mood.length ? `${mood.length} mood check-ins ${r.start}…${r.end}, average ${round(a, 1)}/5.` : `No mood check-ins ${r.start}…${r.end} (the phone asks at 21:00).`,
      { range: r, average_mood: round(a, 1), days },
    );
  });
}
