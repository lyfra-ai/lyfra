import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

/** People the user chose to keep in touch with, and how long since they last spoke (from the phone's call log). */
export const TOOL = "get_keep_in_touch";

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("get_keep_in_touch", {
    title: "Keep in touch",
    description: "People the user picked in the app to stay in touch with (initials only; names and numbers stay on the phone): how often they want to talk, days since the last call, and how overdue. " +
      "The phone already nudges at most once a day; use this for weekly reviews or when the user asks who they should call. They add or change people in Settings → Keep in touch.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCall) return { isError: true, content: [{ type: "text" as const, text: "This needs the phone's live link." }] };
    const r = await opts.phoneCall({ kind: "keep_in_touch", redact: opts.redactPeople ?? true });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const rows = (r.rows ?? []) as { person: string; overdue_days: number }[];
    const overdue = rows.filter((x) => x.overdue_days > 0);
    return result(rows.length
      ? `${rows.length} people on the list; ${overdue.length ? `overdue: ${overdue.map((x) => `${x.person} (${x.overdue_days} days over)`).join(", ")}` : "nobody overdue"}.`
      : "Nobody on the keep-in-touch list yet (Settings → Keep in touch).", rows);
  });
}
