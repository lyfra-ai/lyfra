import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range } from "../../time.ts";
import { dateRangeOf, result, untrusted } from "../util.ts";

export const TOOL = "search_notifications";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("search_notifications", {
    title: "Search notifications",
    description: "Search stored notifications by app name (e.g. swiggy), event type, parsed details (restaurant, amount) or text. Message text is only kept for apps the user allowed; it comes back inside `untrusted`.",
    inputSchema: {
      query: z.string().optional().describe("Text to find in title/text/parsed details, e.g. 'pizza'"),
      ...dateRangeOf("29 days before end_date (30 days)"),
      app: z.string().optional().describe("App name or package substring"),
      type: z.enum(["OrderPlaced", "OrderUpdate", "OrderDelivered", "Payment", "PaymentInfo", "BillReminder", "Travel", "RideBooked", "RideCompleted", "MeetingReminder", "MessageReceived"]).optional(),
      limit: z.number().int().min(1).max(100).optional(),
    },
    annotations: { readOnlyHint: true },
  }, async ({ query, start_date, end_date, app, type, limit }) => {
    const r = range(start_date, end_date, 30);
    const where = ["ts >= ?", "ts < ?"]; const p: unknown[] = [r.from, r.to];
    if (query) {
      // App name and parsed fields (order status, restaurant, amount) are searchable even when the
      // notification text itself isn't stored.
      where.push("(LOWER(COALESCE(title,'')) LIKE ? OR LOWER(COALESCE(text,'')) LIKE ? OR LOWER(COALESCE(parsed_json,'')) LIKE ? OR LOWER(COALESCE(app_label,'')) LIKE ? OR LOWER(package) LIKE ? OR LOWER(COALESCE(parsed_type,'')) LIKE ?)");
      const q = `%${query.toLowerCase()}%`; p.push(q, q, q, q, q, q);
    }
    if (app) { where.push("(LOWER(package) LIKE ? OR LOWER(app_label) LIKE ?)"); p.push(`%${app.toLowerCase()}%`, `%${app.toLowerCase()}%`); }
    if (type) { where.push("parsed_type = ?"); p.push(type); }
    const rows = await db.all<{ ts: number; local_date: string; app_label: string; title: string | null; text: string | null; parsed_type: string | null; parsed_json: string | null }>(
      `SELECT ts, local_date, app_label, title, text, parsed_type, parsed_json FROM notification_event WHERE ${where.join(" AND ")} ORDER BY ts DESC LIMIT ?`, ...p, limit ?? 30);
    const oldest = await db.first<{ d: string }>("SELECT MIN(local_date) AS d FROM notification_event");
    return result(`${rows.length} matching notifications ${r.start}→${r.end} (stored since ${oldest?.d ?? "n/a"}).`, rows.map((n) => ({
      date: n.local_date, time: clock(n.ts), app: n.app_label, type: n.parsed_type,
      ...untrusted({ title: n.title, text: n.text?.slice(0, 200) ?? null, details: n.parsed_json ? JSON.parse(n.parsed_json) : null }),
    })));
  });
}
