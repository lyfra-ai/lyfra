import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result } from "../util.ts";
import { dayTotals, totalsLine } from "./intake_common.ts";

export const TOOL = "delete_intake";

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("delete_intake", {
    title: "Remove food & drink entries",
    description: "Remove wrongly logged food/drink entries by id (ids come from log_intake or get_intake). Only affects the food log.",
    inputSchema: { ids: z.array(z.string().uuid()).min(1).max(20) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ ids }) => {
    const rows = await db.all<{ id: string; local_date: string }>(
      `SELECT id, local_date FROM intake WHERE deleted = 0 AND id IN (${ids.map(() => "?").join(",")})`, ...ids);
    // Soft delete, so the phone learns about it on its next pull.
    await db.batch(rows.map((r) => ({ sql: "UPDATE intake SET deleted = 1, updated_at = ? WHERE id = ?", params: [Date.now(), r.id] })));
    const dates = [...new Set(rows.map((r) => r.local_date))];
    const totals = await Promise.all(dates.map((d) => dayTotals(db, d)));
    return result(`Removed ${rows.length} entr${rows.length === 1 ? "y" : "ies"}.${totals[0] ? ` Totals ${totalsLine(totals[0])}` : ""}`, { removed: rows.map((r) => r.id), totals });
  });
}
