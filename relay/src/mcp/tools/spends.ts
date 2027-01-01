import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, rupees, today } from "../../time.ts";
import { result } from "../util.ts";

export const TOOLS = ["log_spend", "fix_spend", "delete_logged_spend"];

const DATE = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_spend", {
    title: "Log a spend",
    description:
      "Record money the user spent that no bank SMS will show: cash, a friend paid and they paid back, a foreign card, etc. " +
      "('paid 200 cash for vegetables'). It appears in their spending on the phone. Don't use it for payments the bank already reported; check get_transactions first if unsure.",
    inputSchema: {
      amount: z.number().positive().max(10_000_000).describe("Rupees"),
      category: z.string().min(2).max(30).describe("e.g. Groceries, Fish, Dining out, Fuel, Shopping, Health & fitness"),
      merchant: z.string().max(60).optional().describe("Who it was paid to, if said"),
      note: z.string().max(200).optional(),
      date: DATE.optional().describe("IST day. Default: today"),
      at: z.string().regex(/^\d{1,2}:\d{2}$/).optional(),
      client_id: z.string().min(4).max(80).optional().describe("Stable id so a retry never double-counts"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ amount, category, merchant, note, date, at, client_id }) => {
    const d = date && date <= today() ? date : today();
    let ts = d === today() ? Date.now() : Date.parse(`${d}T12:00:00Z`) - IST_OFFSET;
    if (at) { const p = Date.parse(`${d}T${at.padStart(5, "0")}:00Z`) - IST_OFFSET; if (!Number.isNaN(p) && p <= Date.now() + 3_600_000) ts = p; }
    const id = client_id ? `s-${client_id}` : crypto.randomUUID();
    await db.batch([{
      sql: "INSERT INTO manual_spend (id, ts, local_date, amount_paise, merchant, category, note, deleted, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?) ON CONFLICT(id) DO NOTHING",
      params: [id, ts, d, Math.round(amount * 100), merchant ?? null, category, note ?? null, Date.now()],
    }]);
    return result(`Logged ${rupees(amount * 100)} ${category}${merchant ? ` at ${merchant}` : ""} on ${d}. It shows in spending on the phone shortly.`, { id });
  });

  server.registerTool("fix_spend", {
    title: "Fix one transaction",
    description:
      "Change the category of one specific transaction, or leave it out of spending (e.g. 'that ₹1,250 Amazon order was a gift for mum' → category Gifts; " +
      "'the ₹5,000 to Rahul was a loan, not spending' → exclude). Best: pass its id from get_transactions (needed when two payments look the same). " +
      "Otherwise identify it by date and amount plus a word from the payee. " +
      "For every payment to a payee, use label_spends instead.",
    inputSchema: {
      id: z.string().min(4).max(120).optional().describe("The transaction's id from get_transactions; picks exactly one"),
      date: DATE.optional().describe("Needed without id"),
      amount: z.number().positive().optional().describe("Rupees, as shown in get_transactions; needed without id"),
      match: z.string().max(40).optional().describe("A word from the payee name, to tell apart same-amount payments"),
      category: z.string().min(2).max(30).optional(),
      exclude: z.boolean().optional().describe("true = not spending (loan, reimbursed, own transfer)"),
      note: z.string().max(200).optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ id: ref, date: d0, amount: a0, match, category, exclude, note }) => {
    if (!category && !exclude) return { isError: true, content: [{ type: "text" as const, text: "Give a category or exclude: true." }] };
    let date = d0, p = a0 != null ? Math.round(a0 * 100) : null, m = match?.trim().toLowerCase() ?? null;
    if (ref) {
      const t = await db.first<{ local_date: string; amount_paise: number }>("SELECT local_date, amount_paise FROM txn WHERE source_ref = ?", ref);
      if (!t) return { isError: true, content: [{ type: "text" as const, text: "No transaction with that id; get it from get_transactions." }] };
      date = t.local_date; p = t.amount_paise; m = `ref:${ref}`;
    }
    if (!date || p == null) return { isError: true, content: [{ type: "text" as const, text: "Give the transaction's id, or its date and amount." }] };
    const id = ref ? `ref:${ref}` : `${date}|${p}|${m ?? ""}`;
    await db.batch([{
      sql: "INSERT INTO txn_edit (id, local_date, amount_paise, match, category, exclude, note, deleted, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 0, ?) " +
        "ON CONFLICT(id) DO UPDATE SET category = excluded.category, exclude = excluded.exclude, note = excluded.note, deleted = 0, updated_at = excluded.updated_at",
      params: [id, date, p, m, category ?? null, exclude ? 1 : 0, note ?? null, Date.now()],
    }]);
    return result(exclude ? `The ${rupees(p)} on ${date} will be left out of spending.` : `The ${rupees(p)} on ${date} will show as ${category}.`, { id });
  });

  server.registerTool("delete_logged_spend", {
    title: "Delete a logged spend",
    description: "Remove a spend added with log_spend by mistake (id from that call).",
    inputSchema: { id: z.string().min(4).max(90) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    await db.batch([{ sql: "UPDATE manual_spend SET deleted = 1, updated_at = ? WHERE id = ?", params: [Date.now(), id] }]);
    return result("Deleted.", { id });
  });
}
