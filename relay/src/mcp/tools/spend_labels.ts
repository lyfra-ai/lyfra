import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result } from "../util.ts";

export const TOOLS = ["label_spends", "remove_spend_label"];

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("label_spends", {
    title: "Label spends",
    description:
      "Save a rule the user gives you about their payments, e.g. 'spends to Fresh Catch are fish purchases' → match 'fresh catch', label 'Fish'. " +
      "The phone applies it to past and future transactions whose merchant or UPI name contains the match (case-insensitive), and the label becomes their category. " +
      "Use a short word from the payee's name as the match; only label what the user said.",
    inputSchema: {
      match: z.string().min(3).max(40).regex(/[a-z]{3}/i).describe("Part of the payee/merchant name, e.g. 'ramesh'; must point to one payee"),
      label: z.string().min(2).max(30).describe("Category to show, e.g. 'Fish', 'Milk', 'Rent', 'Maid'"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ match, label }) => {
    const m = match.trim().toLowerCase();
    const l = label.trim().replace(/^\w/, (c) => c.toUpperCase());
    // A label must be specific: a word that hits many payees ("upi", "bank") would relabel half the history.
    const hits = await db.all<{ m: string }>(
      "SELECT DISTINCT merchant_norm AS m FROM txn WHERE lower(merchant_norm) LIKE ? LIMIT 6", `%${m}%`).catch(() => []);
    if (hits.length > 3) {
      return { isError: true, content: [{ type: "text" as const, text:
        `"${m}" matches ${hits.length > 5 ? "more than 5" : hits.length} different payees, so it's too broad. Ask the user for a more specific part of the payee's name.` }] };
    }
    await db.batch([{
      sql: "INSERT INTO spend_label (id, match, label, active, updated_at) VALUES (?, ?, ?, 1, ?) ON CONFLICT(id) DO UPDATE SET label = excluded.label, active = 1, updated_at = excluded.updated_at",
      params: [m, m, l, Date.now()],
    }]);
    return result(`Saved: payments matching "${m}" will show as "${l}". The phone relabels past and future ones within a few seconds.`, { match: m, label: l });
  });

  server.registerTool("remove_spend_label", {
    title: "Remove a spend label",
    description: "Stop applying a label rule (past transactions go back to their automatic category on the phone).",
    inputSchema: { match: z.string().min(3).max(40) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ match }) => {
    await db.batch([{ sql: "UPDATE spend_label SET active = 0, updated_at = ? WHERE id = ?", params: [Date.now(), match.trim().toLowerCase()] }]);
    return result(`Label rule "${match}" removed.`, { match });
  });
}
