import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { DAY, istDate } from "../../time.ts";
import { result, untrusted } from "../util.ts";

export const TOOL = "get_places";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_places", {
    title: "Places",
    description: "Restaurants (from food orders and dining payments) and merchants, with first/last seen and visit counts. Useful for date ideas: places liked but not visited recently.",
    inputSchema: {
      type: z.enum(["restaurant", "merchant"]).optional(),
      not_visited_days: z.number().int().optional().describe("Only places not seen in at least this many days"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ type, not_visited_days }) => {
    const where = ["1=1"]; const p: unknown[] = [];
    if (type) { where.push("type = ?"); p.push(type); }
    if (not_visited_days) { where.push("last_seen < ?"); p.push(Date.now() - not_visited_days * DAY); }
    const rows = await db.all<{ name_norm: string; type: string; first_seen: number; last_seen: number; visit_count: number }>(
      `SELECT * FROM place WHERE ${where.join(" AND ")} ORDER BY visit_count DESC, last_seen DESC LIMIT 50`, ...p);
    return result(`${rows.length} places.`, rows.map((x) => ({
      ...untrusted({ name: x.name_norm }), type: x.type, visits: x.visit_count, first_seen: istDate(x.first_seen), last_seen: istDate(x.last_seen),
      days_since: Math.floor((Date.now() - x.last_seen) / DAY),
    })));
  });
}
