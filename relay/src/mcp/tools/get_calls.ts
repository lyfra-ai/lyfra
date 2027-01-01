import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { range } from "../../time.ts";
import { dateRange, result } from "../util.ts";

export const TOOL = "get_calls";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_calls", {
    title: "Calls",
    description: "Daily phone call counts: answered incoming/outgoing, missed, rejected (incl. spam auto-reject) and blocked, plus talk minutes. No numbers or names are collected.",
    inputSchema: dateRange,
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 7);
    const days = await db.all<{ local_date: string; incoming: number; outgoing: number; missed: number; total_min: number; rejected: number | null; blocked: number | null }>(
      "SELECT * FROM call_daily WHERE local_date BETWEEN ? AND ? ORDER BY local_date", r.start, r.end);
    const sum = (k: "incoming" | "outgoing" | "missed" | "total_min" | "rejected" | "blocked") => days.reduce((a, b) => a + (b[k] ?? 0), 0);
    return result(
      days.length ? `${r.start}→${r.end}: ${sum("incoming") + sum("outgoing")} calls (${sum("incoming")} in, ${sum("outgoing")} out), ${sum("missed")} missed, ${sum("rejected")} rejected, ${sum("blocked")} blocked; ${sum("total_min")} min talking.` : `No call data ${r.start}→${r.end}.`,
      { range: [r.start, r.end], days: days.map((d) => ({ date: d.local_date, incoming: d.incoming, outgoing: d.outgoing, missed: d.missed, rejected: d.rejected ?? 0, blocked: d.blocked ?? 0, minutes: d.total_min })) },
    );
  });
}
