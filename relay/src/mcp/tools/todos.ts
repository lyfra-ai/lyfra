import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { addDays, today } from "../../time.ts";
import { result } from "../util.ts";

/** The Tasks tab on the phone: to-dos the user and Claude both edit. (Journal entries are log_note.) */
export const TOOLS = ["todo_add", "todo_update", "todo_list", "todo_delete"];

const DATE = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const TIME = z.string().regex(/^\d{1,2}:\d{2}$/);
const STATUS = z.enum(["todo", "doing", "done"]);
const PRIORITY = z.enum(["high", "medium", "low"]);
const PRI_NUM = { high: 1, medium: 2, low: 3 } as const;
const PRI_WORD = ["", "high", "medium", "low"];
const TAG = z.string().regex(/^[a-z0-9_ -]{2,24}$/i);
const CHECK = z.object({ text: z.string().min(1).max(200), done: z.boolean().optional() });
const LINK = z.object({ kind: z.enum(["spend", "workout", "meal"]), id: z.string().min(2).max(120) });

type Row = {
  id: string; title: string; description: string | null; status: string; due_date: string | null; priority: number | null; remind_at: string | null;
  tags: string | null; repeat: string | null; checklist_json: string | null; link_kind: string | null; link_id: string | null;
  created_at: number; completed_at: number | null; updated_at: number;
  nag_every_min?: number | null; max_snoozes?: number | null; nags?: number; snoozes?: number; dismissals?: number;
  streak?: number; best_streak?: number; last_done?: string | null;
};

const dayGap = (a: string, b: string) => Math.round((Date.parse(`${b}T12:00:00Z`) - Date.parse(`${a}T12:00:00Z`)) / 86_400_000);

/** Same as the phone's Todos.streakAfter: +1 if last done the day (week) before, unchanged if already done today, else 1. */
export function streakAfter(lastDone: string | null, streak: number, day: string, repeat: string): number {
  if (!lastDone) return 1;
  const gap = dayGap(lastDone, day);
  if (gap <= 0) return Math.max(streak, 1);
  if (repeat === "daily" && gap === 1) return streak + 1;
  if (repeat === "weekly" && gap >= 1 && gap <= 13) return streak + 1;
  return 1;
}

/** The streak as it stands on `d`: 0 once a day (or week) has been missed. */
export function liveStreak(r: Pick<Row, "repeat" | "streak" | "last_done">, d: string): number {
  if (!r.repeat || !r.last_done) return 0;
  return dayGap(r.last_done, d) <= (r.repeat === "daily" ? 1 : 13) ? (r.streak ?? 0) : 0;
}
const NAG = z.number().int().min(5).max(240).describe("Nag until done: after the reminder, notify again every N minutes until it's done, snoozed or moved");
const SNOOZES = z.number().int().min(0).max(10).describe("Snoozes allowed before it can't be swiped away and opens a full-screen card (default 2)");

const hhmm = (t: string) => t.padStart(5, "0");
const tagsOf = (t?: string[]) => (t?.length ? t.map((x) => x.trim().toLowerCase().replace(/\s+/g, "_")).join(",") : null);
const checklistOf = (c?: { text: string; done?: boolean }[]) => (c?.length ? JSON.stringify(c.map((x) => ({ text: x.text, done: !!x.done }))) : null);

function view(r: Row) {
  const d = today();
  return {
    id: r.id, title: r.title, description: r.description, status: r.status, due: r.due_date,
    overdue: r.status !== "done" && !!r.due_date && r.due_date < d, due_today: r.status !== "done" && r.due_date === d,
    priority: r.priority ? PRI_WORD[r.priority] : null, reminder: r.remind_at, tags: r.tags?.split(",") ?? [], repeat: r.repeat,
    checklist: r.checklist_json ? JSON.parse(r.checklist_json) : [], link: r.link_kind ? { kind: r.link_kind, id: r.link_id } : null,
    created: new Date(r.created_at).toISOString(), completed: r.completed_at ? new Date(r.completed_at).toISOString() : null,
    // Nagging tasks: how often it came back and what the user did with it (ignored = swiped away).
    // Habit streak (repeating tasks): consecutive days / weeks done; 0 once one was missed.
    ...(r.repeat ? { streak: { current: liveStreak(r, d), best: r.best_streak ?? 0, last_done: r.last_done ?? null } } : {}),
    ...(r.nag_every_min ? { nag: { every_min: r.nag_every_min, max_snoozes: r.max_snoozes ?? 2, reminded: r.nags ?? 0, snoozed: r.snoozes ?? 0, swiped_away: r.dismissals ?? 0 } } : {}),
  };
}

export function register(server: McpServer, db: Db, _opts: Options = {}) {
  server.registerTool("todo_add", {
    title: "Add a task",
    description:
      "Add a task / to-do to the Tasks tab on the user's phone ('remind me to renew the car insurance by Friday', 'shopping list: eggs, oats'). " +
      "A reminder time sends a phone notification on the due date (or every day/week if it repeats). Overdue and due-today tasks show on the home-screen widget. " +
      "For things the user keeps ignoring, set nag_every_min (with remind_at): it comes back every N minutes with Done / Snooze / Tomorrow until they act; after max_snoozes it can't be swiped away. " +
      "todo_list shows how often each nagging task was reminded, snoozed and swiped away, and for repeating tasks (habits) the current and best streak. " +
      "For a diary-style entry about their day, use log_note instead.",
    inputSchema: {
      title: z.string().min(1).max(120),
      description: z.string().max(2000).optional(),
      status: STATUS.optional().describe("Default todo"),
      due_date: DATE.optional().describe("IST day"),
      priority: PRIORITY.optional(),
      remind_at: TIME.optional().describe("HH:MM IST; needs due_date unless it repeats (then it starts today)"),
      tags: z.array(TAG).max(6).optional(),
      repeat: z.enum(["daily", "weekly"]).optional().describe("Completing it moves the due date on by a day / week"),
      checklist: z.array(CHECK).max(30).optional(),
      link: LINK.optional().describe("Tie it to a transaction id (get_transactions), workout id or meal id"),
      nag_every_min: NAG.optional(),
      max_snoozes: SNOOZES.optional(),
      client_id: z.string().min(4).max(80).optional().describe("Stable id so a retry never adds it twice"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    const id = a.client_id ? `t-${a.client_id}` : crypto.randomUUID();
    const now = Date.now();
    const due = a.due_date ?? (a.repeat || a.remind_at ? today() : null);
    if (a.nag_every_min && !a.remind_at) return { isError: true, content: [{ type: "text" as const, text: "nag_every_min needs remind_at (when the nagging starts)." }] };
    const nag = a.nag_every_min ? [{ sql: "UPDATE todo SET nag_every_min = ?, max_snoozes = ? WHERE id = ?", params: [a.nag_every_min, a.max_snoozes ?? null, id] }] : [];
    await db.batch([{
      sql: `INSERT INTO todo (id, title, description, status, due_date, priority, remind_at, tags, "repeat", checklist_json, link_kind, link_id, created_at, completed_at, deleted, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?) ON CONFLICT(id) DO NOTHING`,
      params: [id, a.title.trim(), a.description?.trim() ?? null, a.status ?? "todo", due, a.priority ? PRI_NUM[a.priority] : null, a.remind_at ? hhmm(a.remind_at) : null,
        tagsOf(a.tags), a.repeat ?? null, checklistOf(a.checklist), a.link?.kind ?? null, a.link?.id ?? null, now, a.status === "done" ? now : null, now],
    }, ...nag]);
    return result(`Added "${a.title}" to Tasks${due ? ` (due ${due}${a.remind_at ? `, reminder ${hhmm(a.remind_at)}` : ""})` : ""}${a.nag_every_min ? `, nagging every ${a.nag_every_min} min until done` : ""}.`, { id });
  });

  server.registerTool("todo_update", {
    title: "Edit or complete a task",
    description:
      "Change a task by id (from todo_list): mark it done or in progress, move the due date, change priority, reminder, tags, checklist (send the whole list with done flags). " +
      "Marking a repeating item done moves it to its next due date instead.",
    inputSchema: {
      id: z.string().min(4).max(90),
      title: z.string().min(1).max(120).optional(),
      description: z.string().max(2000).optional(),
      status: STATUS.optional(),
      due_date: DATE.nullable().optional().describe("null clears it"),
      priority: PRIORITY.nullable().optional(),
      remind_at: TIME.nullable().optional(),
      tags: z.array(TAG).max(6).optional(),
      repeat: z.enum(["daily", "weekly"]).nullable().optional(),
      checklist: z.array(CHECK).max(30).optional(),
      link: LINK.nullable().optional(),
      nag_every_min: NAG.nullable().optional().describe("null turns nagging off"),
      max_snoozes: SNOOZES.nullable().optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    const cur = await db.first<Row>("SELECT * FROM todo WHERE id = ? AND deleted = 0", a.id);
    if (!cur) return { isError: true, content: [{ type: "text" as const, text: "No task with that id; get it from todo_list." }] };
    const now = Date.now();
    const set: Record<string, unknown> = {};
    if (a.title !== undefined) set.title = a.title.trim();
    if (a.description !== undefined) set.description = a.description.trim() || null;
    if (a.due_date !== undefined) set.due_date = a.due_date;
    if (a.priority !== undefined) set.priority = a.priority ? PRI_NUM[a.priority] : null;
    if (a.remind_at !== undefined) set.remind_at = a.remind_at ? hhmm(a.remind_at) : null;
    if (a.tags !== undefined) set.tags = tagsOf(a.tags);
    if (a.repeat !== undefined) set.repeat = a.repeat;
    if (a.checklist !== undefined) set.checklist_json = checklistOf(a.checklist);
    if (a.link !== undefined) { set.link_kind = a.link?.kind ?? null; set.link_id = a.link?.id ?? null; }
    if (a.nag_every_min !== undefined) set.nag_every_min = a.nag_every_min;
    if (a.max_snoozes !== undefined) set.max_snoozes = a.max_snoozes;
    if (a.nag_every_min && !(a.remind_at ?? cur.remind_at)) return { isError: true, content: [{ type: "text" as const, text: "nag_every_min needs a reminder time (remind_at)." }] };
    let msg = "Updated.";
    if (a.status !== undefined) {
      const repeat = (a.repeat !== undefined ? a.repeat : cur.repeat) as string | null;
      if (a.status === "done" && repeat) {
        // Repeating: done for now, back on the list for the next day / week.
        const from = (set.due_date as string | null | undefined) ?? cur.due_date ?? today();
        let next = addDays(from, repeat === "daily" ? 1 : 7);
        while (next <= today()) next = addDays(next, repeat === "daily" ? 1 : 7);
        const day = today();
        const st = streakAfter(cur.last_done ?? null, cur.streak ?? 0, day, repeat);
        Object.assign(set, { status: "todo", due_date: next, completed_at: now, streak: st, best_streak: Math.max(cur.best_streak ?? 0, st), last_done: day });
        if (cur.checklist_json) set.checklist_json = JSON.stringify((JSON.parse(cur.checklist_json) as { text: string }[]).map((c) => ({ text: c.text, done: false })));
        msg = `Done; next due ${next}.${st >= 2 ? ` Streak: ${st} ${repeat === "daily" ? "days" : "weeks"} in a row.` : ""}`;
      } else {
        set.status = a.status;
        set.completed_at = a.status === "done" ? now : null;
        if (a.status === "done") msg = "Marked done.";
      }
    }
    set.updated_at = now;
    const cols = Object.keys(set);
    await db.batch([{ sql: `UPDATE todo SET ${cols.map((c) => `"${c}" = ?`).join(", ")} WHERE id = ?`, params: [...cols.map((c) => set[c]), a.id] }]);
    return result(msg, { id: a.id });
  });

  server.registerTool("todo_list", {
    title: "Tasks",
    description: "The Tasks tab: to-dos with status, due date, priority, reminder, tags, checklist. Filter by status, priority, tag, words, or due (overdue / today / week).",
    inputSchema: {
      status: z.enum(["todo", "doing", "done", "open"]).optional().describe("open = todo or doing (default)"),
      priority: PRIORITY.optional(),
      tag: z.string().max(24).optional(),
      due: z.enum(["overdue", "today", "week"]).optional(),
      query: z.string().max(60).optional(),
      limit: z.number().int().min(1).max(200).optional(),
    },
    annotations: { readOnlyHint: true },
  }, async ({ status, priority, tag, due, query, limit }) => {
    const where = ["deleted = 0"]; const p: unknown[] = [];
    const st = status ?? "open";
    if (st === "open") where.push("status != 'done'"); else { where.push("status = ?"); p.push(st); }
    if (priority) { where.push("priority = ?"); p.push(PRI_NUM[priority]); }
    if (tag) { where.push("(',' || tags || ',') LIKE ?"); p.push(`%,${tag.toLowerCase().replace(/\s+/g, "_")},%`); }
    const d = today();
    if (due === "overdue") { where.push("due_date < ?"); p.push(d); }
    if (due === "today") { where.push("due_date = ?"); p.push(d); }
    if (due === "week") { where.push("due_date <= ?"); p.push(addDays(d, 7)); }
    if (query) { where.push("(lower(title) LIKE ? OR lower(description) LIKE ?)"); p.push(`%${query.toLowerCase()}%`, `%${query.toLowerCase()}%`); }
    const rows = await db.all<Row>(
      `SELECT * FROM todo WHERE ${where.join(" AND ")} ORDER BY status = 'done', due_date IS NULL, due_date, priority IS NULL, priority, created_at DESC LIMIT ?`, ...p, limit ?? 100);
    const items = rows.map(view);
    const over = items.filter((i) => i.overdue).length, tod = items.filter((i) => i.due_today).length;
    return result(`${items.length} task${items.length === 1 ? "" : "s"}${over ? `, ${over} overdue` : ""}${tod ? `, ${tod} due today` : ""}.`, items);
  });

  server.registerTool("todo_delete", {
    title: "Delete a task",
    description: "Remove a task by id (from todo_list) when the user asks.",
    inputSchema: { id: z.string().min(4).max(90) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    await db.batch([{ sql: "UPDATE todo SET deleted = 1, updated_at = ? WHERE id = ?", params: [Date.now(), id] }]);
    return result("Deleted.", { id });
  });
}
