import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { dayStart, rupees, today } from "../../time.ts";
import { result, untrusted } from "../util.ts";

export const TOOL = "get_subscriptions";

const GENERIC = new Set(["india", "payments", "payment", "bill", "bills", "services", "service", "digital", "online", "private", "limited",
  "technologies", "tech", "media", "entertainment", "subscription", "store", "google", "apple", "play", "autopay", "mandate", "recurring"]);
/** Words in a merchant name that could name its app (same as the phone's SubRenewals.tokens). */
export const tokens = (m: string) => [...new Set(m.toLowerCase().split(/[^a-z]+/).filter((w) => w.length >= 4 && !GENERIC.has(w)))];

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("get_subscriptions", {
    title: "Subscriptions and renewals",
    description: "Recurring monthly payments detected from bank SMS (same merchant, near-identical amount, once a month), with the last payment and the expected next one. " +
      "When an app in the user's screen-time history matches the merchant: days since it was last opened, and unused_30d. The phone reminds the user 2 days before each renewal.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const rows = await db.all<{ merchant: string; amount_paise: number; category: string | null; last_paid: string; next_due: string; months: number }>(
      "SELECT * FROM subscription ORDER BY next_due");
    const t = dayStart(today());
    const total = rows.reduce((a, r) => a + r.amount_paise, 0);
    // Whether the matching app was opened lately: only when a package in the screen-time history matches the merchant.
    const pk = await db.all<{ package: string; last: number }>("SELECT package, MAX(hour_start) AS last FROM app_usage_hourly WHERE fg_seconds > 0 GROUP BY package").catch(() => []);
    const first = (await db.first<{ f: number | null }>("SELECT MIN(hour_start) AS f FROM app_usage_hourly").catch(() => null))?.f ?? null;
    const tracked = first ? Math.floor((Date.now() - first) / 86_400_000) : 0;
    const useOf = (m: string) => {
      const w = tokens(m);
      const hit = pk.find((p) => w.some((x) => p.package.toLowerCase().includes(x)));
      return hit ? { app_package: hit.package, days_since_opened: Math.floor((Date.now() - hit.last) / 86_400_000) } : null;
    };
    return result(rows.length ? `${rows.length} recurring payments, about ${rupees(total)} a month.` : "No recurring monthly payments detected.",
      rows.map((r) => ({
        ...untrusted({ merchant: r.merchant }), amount: r.amount_paise / 100, category: r.category, last_paid: r.last_paid, next_due: r.next_due,
        due_in_days: Math.round((dayStart(r.next_due) - t) / 86_400_000), months_seen: r.months,
        ...(useOf(r.merchant) ?? {}),
      })).map((x) => ({ ...x, unused_30d: tracked >= 30 && "days_since_opened" in x ? (x.days_since_opened as number) >= 30 : undefined })));
  });
}
