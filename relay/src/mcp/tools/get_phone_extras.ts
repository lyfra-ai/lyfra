import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, hm, range } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";

export const TOOL = "get_phone_extras";

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_phone_extras", {
    title: "Phone extras",
    description: "Small daily signals: mobile/Wi-Fi data used, photos taken (counts only), music/podcast/video listening minutes, earbud time, the morning alarm vs when the user actually woke (Fitbit), and when bedtime / Do Not Disturb mode was switched on.",
    inputSchema: dateRangeOf("6 days before end_date (7 days)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 7);
    const days = await db.all<{ local_date: string; mobile_mb: number | null; wifi_mb: number | null; photos: number | null; media_min: number | null; headphone_min: number | null; alarm_at: number | null; bedtime_mode_at: number | null }>(
      "SELECT * FROM phone_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const wakes = new Map((await db.all<{ local_date: string; e: number }>(
      "SELECT local_date, MAX(\"end\") e FROM sleep_session WHERE local_date BETWEEN ? AND ? GROUP BY local_date", r.start, r.end)).map((x) => [x.local_date, x.e]));
    const late = days.filter((d) => d.alarm_at && wakes.get(d.local_date)).map((d) => (wakes.get(d.local_date)! - d.alarm_at!) / 60000);
    const avgLate = late.length ? Math.round(late.reduce((a, b) => a + b, 0) / late.length) : null;
    const sum = (k: "mobile_mb" | "photos" | "media_min" | "headphone_min") => days.reduce((a, d) => a + (d[k] ?? 0), 0);
    return result(
      days.length ? `${r.start}→${r.end}: ${Math.round(sum("mobile_mb"))} MB mobile data, ${sum("photos")} photos, ${hm(sum("media_min"))} listening, ${hm(sum("headphone_min"))} with earbuds` +
        (avgLate != null ? `; woke on average ${Math.abs(avgLate)} min ${avgLate >= 0 ? "after" : "before"} the alarm (${late.length} days)` : "") + "." : `No phone signals ${r.start}→${r.end}.`,
      { days: days.map((d) => ({
        date: d.local_date, mobile_mb: d.mobile_mb, wifi_mb: d.wifi_mb, photos: d.photos, listening: d.media_min != null ? hm(d.media_min) : null,
        earbuds: d.headphone_min != null ? hm(d.headphone_min) : null, alarm: d.alarm_at ? clock(d.alarm_at) : null,
        woke: wakes.get(d.local_date) ? clock(wakes.get(d.local_date)!) : null, bedtime_mode_on: d.bedtime_mode_at ? clock(d.bedtime_mode_at) : null,
      })) },
    );
  });
}
