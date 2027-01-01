import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, hm, range, today } from "../../time.ts";
import { z } from "zod";
import { dateRangeOf, result } from "../util.ts";

export const TOOL = "get_location";

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_location", {
    title: "Places & drives",
    description: "Where the user spent their days as labels only (home / office / gym / out; no_fix = time without a precise fix, not time away, learned on the phone; no coordinates or addresses are stored), km travelled, office vs WFH days, and drives (car Bluetooth or Android Auto) with duration and km. With timeline: true, also stays: where the user was and when (from–to, place label, and for 'elsewhere' a coarse 'about N km DIR of home'); last 14 days.",
    inputSchema: {
      ...dateRangeOf("6 days before end_date (7 days)"),
      timeline: z.boolean().optional().describe("Also return stays (time windows at each place) for the range"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, timeline }) => {
    const r = range(start_date, end_date, 7);
    const days = await db.all<{ local_date: string; home_min: number; office_min: number; elsewhere_min: number; unknown_min: number; gym_min: number | null; km: number; office_day: number }>(
      "SELECT * FROM location_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const trips = await db.all<{ start: number; end: number; local_date: string; source: string; km: number | null }>(
      "SELECT * FROM trip WHERE local_date BETWEEN ? AND ? ORDER BY start", r.start, r.end);
    const stays = timeline
      ? await db.all<{ start: number; end: number; local_date: string; label: string; area: string | null }>(
        'SELECT start, "end", local_date, label, area FROM place_stay WHERE local_date BETWEEN ? AND ? ORDER BY start LIMIT 400', r.start, r.end).catch(() => [])
      : [];
    const full = days.filter((d) => d.local_date < today());
    const office = full.filter((d) => d.office_day).length;
    const driveMin = trips.reduce((a, t) => a + (t.end - t.start) / 60000, 0);
    // The phone reports why places can't be learned (e.g. only approximate location allowed).
    const why = await db.first<{ last_error: string | null }>("SELECT last_error FROM collector_state WHERE collector = 'location'").catch(() => null);
    const nothing = days.every((d) => !d.home_min && !d.office_min && !d.elsewhere_min && !d.gym_min);
    return result(
      days.length || trips.length
        ? `${r.start}→${r.end}: ${office} office day${office === 1 ? "" : "s"} of ${full.length} full days; ${trips.length} drives (${hm(driveMin)}); ${Math.round(days.reduce((a, d) => a + (d.km ?? 0), 0))} km.` +
          (nothing ? ` No time at places yet${why?.last_error ? `: ${why.last_error}` : " (needs precise location and a few days of fixes)"}.` : "")
        : `No location data ${r.start}→${r.end} (location may be off on the phone).`,
      {
        days: days.map((d) => ({ date: d.local_date, home: hm(d.home_min), office: hm(d.office_min), gym: d.gym_min ? hm(d.gym_min) : undefined, out: hm(d.elsewhere_min), no_fix: d.unknown_min ? hm(d.unknown_min) : undefined, km: d.km, office_day: !!d.office_day, partial: d.local_date === today() || undefined })),
        drives: trips.map((t) => ({ date: t.local_date, from: clock(t.start), to: clock(t.end), minutes: Math.round((t.end - t.start) / 60000), km: t.km, via: t.source === "android_auto" ? "Android Auto" : "car Bluetooth" })),
        ...(timeline ? { stays: stays.map((s) => ({ date: s.local_date, from: clock(s.start), to: clock(s.end), place: s.label, ...(s.area ? { area: s.area } : {}) })) } : {}),
      },
    );
  });
}
