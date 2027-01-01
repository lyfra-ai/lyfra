import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range, rupees } from "../../time.ts";
import { dateRangeOf, redactPerson, result, untrusted } from "../util.ts";

export const TOOL = "get_transactions";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_transactions", {
    title: "Transactions",
    description: "Bank/UPI/card transactions parsed from SMS and payment-app notifications. direction: DEBIT (purchase), REFUND, CREDIT (money in), XFER (sent to people/accounts), INVEST, SELF (credit-card bill payment). Amounts in rupees. Each has an id: pass it to fix_spend to change exactly that one. near = where the user was around the payment (a place label like home/office/gym or one they named, else 'elsewhere (about N km DIR of home)'), from the location fix nearest in time; near_min = minutes between that fix and the payment. Helps place merchants the user doesn't recognise. No coordinates.",
    inputSchema: {
      ...dateRangeOf("29 days before end_date (30 days)"),
      category: z.string().optional().describe("e.g. Food delivery, Shopping, Groceries, Fuel, Dining out, Local shops, Bills, Transfers, Investments"),
      merchant: z.string().optional().describe("Case-insensitive substring, e.g. swiggy"),
      min_amount: z.number().optional().describe("Rupees"),
      direction: z.enum(["DEBIT", "REFUND", "CREDIT", "XFER", "INVEST", "SELF"]).optional(),
      limit: z.number().int().min(1).max(200).optional(),
    },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, category, merchant, min_amount, direction, limit }) => {
    const r = range(start_date, end_date, 30);
    const where = ["ts >= ?", "ts < ?"]; const p: unknown[] = [r.from, r.to];
    if (category) { where.push("LOWER(category) = LOWER(?)"); p.push(category); }
    if (merchant) { where.push("(LOWER(merchant_norm) LIKE ? OR LOWER(vpa) LIKE ?)"); p.push(`%${merchant.toLowerCase()}%`, `%${merchant.toLowerCase()}%`); }
    if (min_amount != null) { where.push("amount_paise >= ?"); p.push(Math.round(min_amount * 100)); }
    if (direction) { where.push("direction = ?"); p.push(direction); }
    type Row = { source_ref: string; bank: string | null; ts: number; local_date: string; amount_paise: number; direction: string; merchant_norm: string; category: string; channel: string; account_last4: string; source: string; near: string | null; near_min: number | null };
    const q = (cols: string) => db.all<Row>(
      `SELECT source_ref, bank, ts, local_date, amount_paise, direction, merchant_norm, category, channel, account_last4, source${cols} FROM txn WHERE ${where.join(" AND ")} ORDER BY ts DESC LIMIT ?`, ...p, limit ?? 100);
    // Older app builds have no near columns yet.
    const rows = await q(", near, near_min").catch(() => q(""));
    const spent = rows.reduce((a, t) => a + (t.direction === "DEBIT" ? t.amount_paise : t.direction === "REFUND" ? -t.amount_paise : 0), 0);
    const red = opts.redactPeople ?? true;
    const isPerson = (t: { category: string; direction: string }) => t.category === "Transfers" || t.direction === "XFER" || t.direction === "CREDIT";
    // Same amount paid 2+ times within 10 minutes: likely a retry that charged twice.
    const doubles = new Set<string>();
    const debits = rows.filter((t) => t.direction === "DEBIT");
    for (const a of debits) for (const b of debits) if (a !== b && a.amount_paise === b.amount_paise && Math.abs(a.ts - b.ts) <= 600_000) doubles.add(a.source_ref);
    const refunded = (t: { amount_paise: number; ts: number }) => rows.some((x) => (x.direction === "REFUND" || x.direction === "CREDIT") && x.amount_paise === t.amount_paise && x.ts > t.ts);
    const dupNote = doubles.size ? ` ${doubles.size} payments look like possible double charges (same amount within 10 min): see possible_double_charge.` : "";
    return result(`${rows.length} transactions ${r.start}→${r.end}; net spend among them ${rupees(spent)}.${dupNote}`, rows.map((t) => ({
      id: t.source_ref, date: t.local_date, time: clock(t.ts), amount: t.amount_paise / 100, direction: t.direction,
      category: t.category, via: [t.bank, t.channel].filter(Boolean).join(" ") + (t.account_last4 ? ` ··${t.account_last4}` : ""),
      ...(t.near ? { near: t.near, near_min: t.near_min ?? undefined } : {}),
      ...(doubles.has(t.source_ref) ? { possible_double_charge: true, refund_seen: refunded(t) } : {}),
      ...untrusted({ merchant: isPerson(t) && !/^(UPI transfer|Own account|Salary|Investments|Card bill)/.test(t.merchant_norm ?? "") ? redactPerson(t.merchant_norm, red) : t.merchant_norm }),
    })));
  });
}
