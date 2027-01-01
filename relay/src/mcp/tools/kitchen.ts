import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { DAY, addDays, clock, dayStart, today } from "../../time.ts";
import { result, untrusted } from "../util.ts";

/** Facts for meal ideas: food bought recently (from bank SMS and spend labels), what was eaten, and today's targets. */
export const TOOL = "get_kitchen";

/** Spend categories (built-in or the user's own spend labels) that are food bought to cook at home. */
export const HOME_FOOD = /^(groceries|vegetables?|veg|fruits?|fish|seafood|chicken|meat|mutton|eggs?|dairy|milk|bakery|bread|paneer|kirana|supermarket|provisions)$/i;
const EAT_OUT = /^(food delivery|dining out|takeaway|restaurants?|cafe)$/i;

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_kitchen", {
    title: "Kitchen: food bought and eaten",
    description:
      "For meal suggestions: food the user bought to cook at home in the last N days (by category or their own spend labels like Fish, Eggs, Vegetables; " +
      "merchant, amount, when, days ago), how much went on delivery/eating out, what they ate the last 3 days, and today's intake vs their calorie/protein/fiber targets. " +
      "Facts only: bank SMS has no item lists, so don't claim what's left; suggest meals that fit what was bought recently, their targets and their health profile (get_health_profile: allergies, conditions, diet), and ask if unsure.",
    inputSchema: { days: z.number().int().min(2).max(30).optional().describe("How far back to look at purchases (default 10)") },
    annotations: { readOnlyHint: true },
  }, async ({ days }) => {
    const n = days ?? 10;
    const d = today();
    const from = dayStart(addDays(d, -(n - 1))), to = dayStart(d) + DAY;
    const buys = await db.all<{ ts: number; local_date: string; amount_paise: number; merchant_norm: string; category: string }>(
      "SELECT ts, local_date, amount_paise, merchant_norm, category FROM txn WHERE direction = 'DEBIT' AND ts >= ? AND ts < ? ORDER BY ts DESC", from, to);
    const home = buys.filter((b) => HOME_FOOD.test(b.category ?? ""));
    const out = buys.filter((b) => EAT_OUT.test(b.category ?? ""));
    const byCat = new Map<string, typeof home>();
    for (const b of home) byCat.set(b.category, [...(byCat.get(b.category) ?? []), b]);
    const daysAgo = (date: string) => Math.round((dayStart(d) - dayStart(date)) / DAY);
    const meals = await db.all<{ local_date: string; ts: number; name: string; kcal: number | null; protein_g: number | null }>(
      "SELECT local_date, ts, name, kcal, protein_g FROM intake WHERE kind = 'food' AND deleted = 0 AND local_date BETWEEN ? AND ? ORDER BY ts", addDays(d, -2), d);
    const todayTot = meals.filter((m) => m.local_date === d).reduce((a, m) => ({ kcal: a.kcal + (m.kcal ?? 0), protein: a.protein + (m.protein_g ?? 0) }), { kcal: 0, protein: 0 });
    const fiber = await db.first<{ f: number | null }>("SELECT SUM(fiber_g) AS f FROM intake WHERE kind = 'food' AND deleted = 0 AND local_date = ?", d).catch(() => null);
    const goals = await db.all<{ metric: string; target: number }>("SELECT metric, target FROM goal WHERE active = 1 AND category IS NULL AND metric IN ('kcal','protein','fiber')").catch(() => []);
    const g = Object.fromEntries(goals.map((x) => [x.metric, x.target]));
    const cats = [...byCat.entries()].map(([category, l]) => ({
      category, times: l.length, last_bought: l[0].local_date, days_ago: daysAgo(l[0].local_date), spent: Math.round(l.reduce((a, b) => a + b.amount_paise, 0) / 100),
      purchases: l.slice(0, 5).map((b) => ({ date: b.local_date, time: clock(b.ts), amount: b.amount_paise / 100, ...untrusted({ merchant: b.merchant_norm }) })),
    })).sort((a, b) => a.days_ago - b.days_ago);
    const outSpend = Math.round(out.reduce((a, b) => a + b.amount_paise, 0) / 100);
    const summary = cats.length
      ? `Last ${n} days, bought to cook: ${cats.map((c) => `${c.category} (${c.days_ago === 0 ? "today" : `${c.days_ago}d ago`})`).join(", ")}. ` +
        `${out.length} delivery/eating-out orders, ₹${outSpend.toLocaleString("en-IN")}. Today so far ${Math.round(todayTot.kcal)} kcal, ${Math.round(todayTot.protein)} g protein` +
        (g.protein ? ` of ${g.protein} g` : "") + "."
      : `No food purchases for home in the last ${n} days (label grocery/fish/veg payments with label_spends so they're recognised). ${out.length} delivery/eating-out orders.`;
    return result(summary, {
      bought_for_home: cats,
      eating_out: { orders: out.length, spent: outSpend },
      recent_meals: meals.map((m) => ({ date: m.local_date, time: clock(m.ts), name: m.name, kcal: m.kcal, protein_g: m.protein_g })),
      today: { kcal: Math.round(todayTot.kcal), protein_g: Math.round(todayTot.protein), fiber_g: fiber?.f != null ? Math.round(fiber.f) : null,
        targets: { kcal_max: g.kcal ?? null, protein_g: g.protein ?? null, fiber_g: g.fiber ?? null } },
      note: "Bank SMS gives the shop and amount, not the items; recency is a hint, not stock.",
    });
  });
}
