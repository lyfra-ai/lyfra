import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, today } from "../../time.ts";
import { result } from "../util.ts";
import { dayTotals, totalsLine } from "./intake_common.ts";

export const TOOL = "log_water";

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_water", {
    title: "Log water",
    description: "Record plain water the user drank, from quick messages like 'had 1 L' or '2 glasses' (1 glass ≈ 250 ml). Kept separate from meals.",
    inputSchema: {
      ml: z.number().min(10).max(5000).describe("Millilitres of water"),
      at: z.string().regex(/^\d{1,2}:\d{2}$/).optional().describe("Time today, IST 'HH:MM'. Default: now"),
      client_id: z.string().min(4).max(80).optional().describe("Stable id so a retry never double-counts"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ ml, at, client_id }) => {
    if (client_id) {
      const e = await db.first<{ id: string }>("SELECT id FROM intake WHERE client_id = ?", client_id);
      if (e) return result(`Already logged (same client_id). Totals ${totalsLine(await dayTotals(db, today()))}`, { id: e.id });
    }
    let ts = Date.now();
    if (at) { const p = Date.parse(`${today()}T${at.padStart(5, "0")}:00Z`) - IST_OFFSET; if (!Number.isNaN(p) && p <= Date.now() + 3_600_000) ts = p; }
    const date = new Date(ts + IST_OFFSET).toISOString().slice(0, 10);
    const id = crypto.randomUUID();
    await db.batch([{
      sql: `INSERT OR IGNORE INTO intake (id, ts, local_date, kind, name, water_ml, source, updated_at, deleted, client_id, confidence)
            VALUES (?, ?, ?, 'water', 'Water', ?, 'claude', ?, 0, ?, 1)`,
      params: [id, ts, date, ml, Date.now(), client_id ?? null],
    }]);
    return result(`Logged ${Math.round(ml)} ml water. Totals ${totalsLine(await dayTotals(db, date))}`, { id });
  });
}
