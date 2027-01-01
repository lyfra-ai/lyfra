import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

export const TOOLS = ["get_weekly_report", "set_weekly_note"];

/** Monday of the week a YYYY-MM-DD day falls in. */
function monday(d: string): string {
  const t = new Date(`${d}T12:00:00Z`);
  t.setUTCDate(t.getUTCDate() - ((t.getUTCDay() + 6) % 7));
  return t.toISOString().slice(0, 10);
}

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("set_weekly_note", {
    title: "Note on the weekly report",
    description:
      "Leave a short note (2–4 sentences, in the user's coach tone) on a week's report card; it shows at the top of the card in the app and comes back as coach_note. " +
      "Write it from get_weekly_report's real numbers: one thing that went well, one to watch, and the focus. Good for a Sunday-evening or Monday check-in. Empty text removes it.",
    inputSchema: {
      week: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("Any day in the week (IST). Default: the latest week"),
      text: z.string().max(600),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ week, text }) => {
    if (!opts.phoneCall) return { isError: true, content: [{ type: "text" as const, text: "The phone's live link isn't set up on this relay." }] };
    const ws = week ? monday(week) : (await db.first<{ week_start: string }>("SELECT week_start FROM weekly_report ORDER BY week_start DESC LIMIT 1"))?.week_start ?? monday(new Date(Date.now() + 5.5 * 3_600_000).toISOString().slice(0, 10));
    const r = await opts.phoneCall({ kind: "weekly_note", week_start: ws, text: text.trim() || null });
    if (r.status !== "delivered") return result(notConnected(r.status, "; the note wasn't saved."), { status: r.status });
    if (r.error) return { isError: true, content: [{ type: "text" as const, text: `The phone couldn't save it (${r.error}); it may need a Lyfra update.` }] };
    return result(text.trim() ? `Saved on the week of ${ws}; it shows on the weekly card.` : `Removed the note on the week of ${ws}.`, { week_start: ws });
  });

  server.registerTool("get_weekly_report", {
    title: "Weekly report card",
    description:
      "The user's weekly report card (Monday–Sunday), the same one their phone shows on Sundays: sleep, steps, workouts, weight/body fat, days food and water targets were hit, " +
      "spend by category vs last week, eating-out count, screen time, late nights, streaks, highlights and one focus for next week. Real data only; the current week is 'so far'. " +
      "Good for commenting on their week or comparing weeks. coach_note is the note you left on that week with set_weekly_note (null if none).",
    inputSchema: {
      week: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("Any day in the week wanted (IST). Default: the latest week"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ week }) => {
    const row = week
      ? await db.first<{ week_start: string; json: string }>("SELECT week_start, json FROM weekly_report WHERE week_start = ?", monday(week))
      : await db.first<{ week_start: string; json: string }>("SELECT week_start, json FROM weekly_report ORDER BY week_start DESC LIMIT 1");
    if (!row) {
      const have = await db.all<{ week_start: string }>("SELECT week_start FROM weekly_report ORDER BY week_start DESC LIMIT 12");
      return result(have.length ? `No report for that week. Weeks available: ${have.map((h) => h.week_start).join(", ")}.` : "No weekly report yet; the phone builds it on its next refresh.", { weeks: have.map((h) => h.week_start) });
    }
    const r = JSON.parse(row.json) as { title: string; focus: string | null; highlights: string[]; metrics: { days_covered: number } };
    const partial = r.metrics.days_covered < 7 ? ` (${r.metrics.days_covered} days so far)` : "";
    return result(`Week ${r.title}${partial}.${r.focus ? ` Focus: ${r.focus}` : ""}`, r);
  });
}
