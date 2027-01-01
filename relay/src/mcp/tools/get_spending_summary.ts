import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { DAY, range, rupees } from "../../time.ts";
import { NET_SPEND, dateRangeOf, result, untrusted } from "../util.ts";

export const TOOL = "get_spending_summary";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_spending_summary", {
    title: "Spending summary",
    description: "Net spend (purchases minus refunds) grouped by category or merchant, with the same-length previous period for comparison. Also reports money received, transferred, invested and card bills paid (excluded from spend).",
    inputSchema: { ...dateRangeOf("29 days before end_date (30 days)"), group_by: z.enum(["category", "merchant"]).optional() },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, group_by }) => {
    const r = range(start_date, end_date, 30);
    const span = r.to - r.from;
    const col = group_by === "merchant" ? "COALESCE(merchant_norm, 'Unknown')" : "category";
    const groups = async (from: number, to: number) => db.all<{ k: string; v: number; n: number }>(
      `SELECT ${col} AS k, ${NET_SPEND} AS v, COUNT(*) AS n FROM txn WHERE direction IN ('DEBIT','REFUND') AND ts >= ? AND ts < ? GROUP BY k HAVING v > 0 ORDER BY v DESC LIMIT 25`, from, to);
    const cur = await groups(r.from, r.to);
    const prev = new Map((await groups(r.from - span, r.from)).map((g) => [g.k, g.v]));
    const totals = await db.first<Record<string, number>>(
      `SELECT ${NET_SPEND} AS spent,
        SUM(CASE WHEN direction='CREDIT' THEN amount_paise ELSE 0 END) AS received,
        SUM(CASE WHEN direction='XFER' THEN amount_paise ELSE 0 END) AS transferred,
        SUM(CASE WHEN direction='INVEST' THEN amount_paise ELSE 0 END) AS invested,
        SUM(CASE WHEN direction='SELF' THEN amount_paise ELSE 0 END) AS card_bills
       FROM txn WHERE ts >= ? AND ts < ?`, r.from, r.to);
    const prevSpent = await db.first<{ s: number }>(`SELECT ${NET_SPEND} AS s FROM txn WHERE ts >= ? AND ts < ?`, r.from - span, r.from);
    const spent = totals?.spent ?? 0;
    const days = Math.round(span / DAY);
    return result(
      `${r.start}→${r.end} (${days} days): spent ${rupees(spent)} vs ${rupees(prevSpent?.s ?? 0)} in the previous ${days} days. ${group_by === "merchant" ? `${cur.length} merchants (names in data).` : `Top: ${cur.slice(0, 3).map((g) => `${g.k} ${rupees(g.v)}`).join(", ") || "none"}.`}`,
      {
        range: [r.start, r.end],
        totals_rupees: Object.fromEntries(Object.entries(totals ?? {}).map(([k, v]) => [k, (v ?? 0) / 100])),
        previous_period_spent: (prevSpent?.s ?? 0) / 100,
        groups: cur.map((g) => ({
          ...(group_by === "merchant" ? untrusted({ merchant: g.k }) : { category: g.k }),
          spent: g.v / 100, count: g.n, previous_period: (prev.get(g.k) ?? 0) / 100,
        })),
      },
    );
  });
}
