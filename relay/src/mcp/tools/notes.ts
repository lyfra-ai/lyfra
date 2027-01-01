import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET, clock, range, today } from "../../time.ts";
import { dateRangeOf, result } from "../util.ts";

export const TOOLS = ["log_note", "get_notes", "delete_note"];

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("log_note", {
    title: "Journal note",
    description:
      "Save a short journal note in the user's own words (how they feel, what happened, e.g. 'rough day, bad meeting' or 'felt great after the run'). " +
      "It's stored with the day's data and shown on their phone. Keep their wording; don't add advice to the note.",
    inputSchema: {
      text: z.string().min(2).max(2000),
      tags: z.array(z.string().regex(/^[a-z0-9_]{2,24}$/)).max(6).optional().describe("Short lowercase tags, e.g. work, stress, exercise, family"),
      date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("Day the note is about (IST). Default: today"),
      client_id: z.string().min(4).max(80).optional().describe("Stable id so a retry never saves twice"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ text, tags, date, client_id }) => {
    const id = client_id ? `n-${client_id}` : crypto.randomUUID();
    const now = Date.now();
    const d = date && date <= today() ? date : today();
    await db.batch([{
      sql: "INSERT INTO note (id, ts, local_date, text, tags, deleted, updated_at) VALUES (?, ?, ?, ?, ?, 0, ?) ON CONFLICT(id) DO NOTHING",
      params: [id, now, d, text.trim(), tags?.join(",") ?? null, now],
    }]);
    return result(`Saved to the ${d} journal.`, { id, date: d });
  });

  server.registerTool("get_notes", {
    title: "Journal notes",
    description: "The user's journal notes in a date range, optionally filtered by a word or tag. Pair with get_mood / get_overview to see what was going on those days.",
    inputSchema: { ...dateRangeOf("29 days before end_date (30 days)"), query: z.string().max(60).optional() },
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date, query }) => {
    const r = range(start_date, end_date, 30);
    const q = query ? `%${query.toLowerCase()}%` : null;
    const rows = await db.all<{ id: string; ts: number; local_date: string; text: string; tags: string | null }>(
      `SELECT id, ts, local_date, text, tags FROM note WHERE deleted = 0 AND local_date BETWEEN ? AND ?${q ? " AND (lower(text) LIKE ? OR lower(tags) LIKE ?)" : ""} ORDER BY ts`,
      ...[r.start, r.end, ...(q ? [q, q] : [])]);
    return result(`${rows.length} note${rows.length === 1 ? "" : "s"} ${r.start}…${r.end}.`,
      rows.map((n) => ({ id: n.id, date: n.local_date, time: clock(n.ts), text: n.text, tags: n.tags?.split(",") ?? [] })));
  });

  server.registerTool("delete_note", {
    title: "Delete a journal note",
    description: "Remove a journal note by id (from get_notes) when the user asks.",
    inputSchema: { id: z.string().min(4).max(90) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    await db.batch([{ sql: "UPDATE note SET deleted = 1, text = '', updated_at = ? WHERE id = ?", params: [Date.now(), id] }]);
    return result("Deleted.", { id });
  });
}

export { IST_OFFSET };
