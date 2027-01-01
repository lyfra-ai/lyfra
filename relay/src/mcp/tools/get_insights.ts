import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";

export const TOOL = "get_insights";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_insights", {
    title: "Insights",
    description: "What Lyfra has learned about the user (patterns: rhythm, sleep, money, phone, work, correlations with sample sizes) plus nudges it sent and how the user responded.",
    inputSchema: dateRangeOf("13 days before end_date (nudges only; patterns are always returned)"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date, 14);
    const patterns = await db.all<{ title: string; body: string; data_json: string | null; local_date: string }>(
      "SELECT title, body, data_json, local_date FROM insight WHERE rule_id LIKE 'pattern:%' ORDER BY ts DESC");
    const nudges = await db.all<{ ts: number; local_date: string; rule_id: string; title: string; body: string; user_action: string | null }>(
      "SELECT ts, local_date, rule_id, title, body, user_action FROM insight WHERE rule_id NOT LIKE 'pattern:%' AND ts >= ? AND ts < ? ORDER BY ts DESC LIMIT 50", r.from, r.to);
    return result(`${patterns.length} learned patterns; ${nudges.length} nudges ${r.start}→${r.end}.`, {
      patterns: patterns.map((x) => ({ title: x.title, finding: x.body, ...(x.data_json ? JSON.parse(x.data_json) : {}), computed: x.local_date })),
      nudges: nudges.map((n) => ({ date: n.local_date, time: clock(n.ts), rule: n.rule_id, title: n.title, body: n.body, response: n.user_action ?? "none" })),
    });
  });
}
