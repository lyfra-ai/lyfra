import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

export const TOOLS = ["refresh_phone", "send_notification", "set_widget_message", "edit_message", "schedule_reminder", "list_reminders", "cancel_reminder"];

/** Short id for a widget message / notification, so it can be corrected later. */
const newId = () => crypto.randomUUID().slice(0, 8);
const said = (status: string, ok: string, off: string) => status === "delivered" ? ok : status === "failed" ? "The phone couldn't do it." : off;

const HHMM = z.string().regex(/^([01]?\d|2[0-3]):[0-5]\d$/);
const offline = { isError: true, content: [{ type: "text" as const, text: "Notifications need the phone's live link (live mode); it isn't set up on this relay." }] };

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("send_notification", {
    title: "Notify the phone now",
    description:
      "Show a notification on the user's phone right now. Use for timely, specific nudges, e.g. from an hourly check: 'Only 1,200 steps since 10:00, a 10-minute walk after this call?' " +
      "or 'Instagram 50 min this hour, maybe park the phone for a bit'. Keep titles under 40 characters and bodies to one or two sentences. " +
      "Fails if the phone isn't connected.",
    inputSchema: {
      title: z.string().min(2).max(60),
      body: z.string().min(2).max(300),
      kind: z.enum(["walk", "water", "food", "screen", "sleep", "other"]).optional().describe("Shown as an icon/channel on the phone"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async ({ title, body, kind }) => {
    if (!opts.phoneCommand) return offline;
    const id = newId();
    const status = await opts.phoneCommand({ kind: "notify", id, title, body, category: kind ?? "other" });
    return result(said(status, `Shown on the phone (id ${id}; edit_message can correct or remove it).`, notConnected(status, ", so nothing was shown.")), { status, id: status === "delivered" ? id : null });
  });

  server.registerTool("refresh_phone", {
    title: "Refresh the phone's data",
    description:
      "Ask the phone to collect fresh data now (steps, screen time, SMS, calendar, health) and update what you read. " +
      "Call it at the start of a scheduled check-in, then wait ~20 seconds before reading. Changes nothing.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCommand) return offline;
    const status = await opts.phoneCommand({ kind: "refresh" });
    return result(status === "delivered" ? "The phone is refreshing; read again in about 20 seconds." : notConnected(status, " right now."), { status });
  });

  server.registerTool("set_widget_message", {
    title: "Write on the home-screen widget",
    description:
      "Replace the message on the user's Lyfra home-screen widget: the first thing they see when they unlock the phone. " +
      "Use it for the current most useful observation or suggestion about their day (water, movement, spending pace, sleep, heart, focus…), " +
      "in 1–3 short sentences with real numbers, warm and specific, no lecturing. It stays until the next message, so it should still make sense later; " +
      "say what time-sensitive things refer to ('since 2 pm'). Prefer this over send_notification for routine check-ins.",
    inputSchema: {
      text: z.string().min(2).max(280),
      kind: z.enum(["walk", "water", "food", "screen", "sleep", "money", "heart", "good", "other"]).optional().describe("Sets the icon and colour"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ text, kind }) => {
    if (!opts.phoneCommand) return offline;
    const id = newId();
    const status = await opts.phoneCommand({ kind: "widget", id, text, category: kind ?? "other" });
    return result(said(status, `The widget now shows it (id ${id}).`, notConnected(status, ", so the widget wasn't updated.")), { status, id: status === "delivered" ? id : null });
  });

  server.registerTool("edit_message", {
    title: "Correct or remove an earlier message",
    description:
      "Fix or delete a widget message or notification you sent earlier, by the id set_widget_message / send_notification returned. " +
      "Use it when a log is corrected (a meal removed, a spend fixed) so old messages don't keep showing wrong numbers. " +
      "With text: the message is replaced (a notification is re-shown quietly with the new text). With delete: it's removed from the widget / notification shade.",
    inputSchema: {
      id: z.string().min(4).max(40),
      text: z.string().min(2).max(280).optional().describe("New text (for a notification: the new body)"),
      title: z.string().min(2).max(60).optional().describe("Notification only: new title"),
      delete: z.boolean().optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id, text, title, delete: del }) => {
    if (!opts.phoneCall) return offline;
    if (!del && !text && !title) return { isError: true, content: [{ type: "text" as const, text: "Give new text/title, or delete: true." }] };
    const r = await opts.phoneCall({ kind: "message_edit", id, text: text ?? null, title: title ?? null, delete: !!del });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't change it: ${r.error ?? "unknown error"}.` : notConnected(r.status, "."), { status: r.status });
    const found = (r.rows?.[0] as { found?: string } | undefined)?.found ?? "none";
    return result(found === "none" ? `No message with id ${id} on the phone (widget messages are kept for today only).` : `${del ? "Removed" : "Updated"} the ${found === "both" ? "widget message and notification" : found}.`, { id, found });
  });

  server.registerTool("schedule_reminder", {
    title: "Schedule a reminder",
    description:
      "Create or update a reminder the phone fires on its own, even offline. Examples: lunch at 13:00 on weekdays; water every 90 min from 09:00 to 21:00 " +
      "(skip_if 'water_logged' skips it if water was logged in the last hour); a walk at 16:00 skipped if they already walked ('walked'). " +
      "Pass the same id to change one. Only create reminders the user asked for.",
    inputSchema: {
      id: z.string().regex(/^[a-z0-9_-]{2,40}$/).optional().describe("Stable id, e.g. 'water', 'lunch', 'walk-4pm'. Default: from the title"),
      title: z.string().min(2).max(60),
      body: z.string().max(200).optional(),
      time: HHMM.describe("First (or only) time each day, IST"),
      every_min: z.number().int().min(15).max(720).optional().describe("Repeat every N minutes from time until end_time"),
      end_time: HHMM.optional().describe("Last time for repeating reminders"),
      days: z.enum(["daily", "weekdays", "weekends"]).or(z.string().regex(/^(mon|tue|wed|thu|fri|sat|sun)(,(mon|tue|wed|thu|fri|sat|sun))*$/)).optional()
        .describe("daily (default), weekdays, weekends, or e.g. 'mon,wed,fri'"),
      date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional().describe("A one-off on this date instead of repeating days"),
      skip_if: z.enum(["water_logged", "walked", "ate"]).optional().describe("water_logged: water in the last 60 min; walked: 1,000+ steps in the last hour; ate: food logged in the last 2 h"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    if (!opts.phoneCommand) return offline;
    const id = a.id ?? a.title.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "").slice(0, 40);
    const reminder = { id, title: a.title, body: a.body ?? null, time: a.time, every_min: a.every_min ?? null, end_time: a.end_time ?? null,
      days: a.date ? null : a.days ?? "daily", date: a.date ?? null, skip_if: a.skip_if ?? null };
    const status = await opts.phoneCommand({ kind: "reminder_upsert", reminder });
    const when = a.every_min ? `every ${a.every_min} min from ${a.time} to ${a.end_time ?? "22:00"}` : `at ${a.time}`;
    return result(`Reminder "${a.title}" ${when}, ${a.date ?? reminder.days}${a.skip_if ? ` (skipped if ${a.skip_if.replace("_", " ")})` : ""}. ` +
      (status === "delivered" ? "Set on the phone." : "Not set: the phone isn't connected. Try again later."), { id, status });
  });

  server.registerTool("list_reminders", {
    title: "Reminders",
    description: "Reminders currently set on the phone (from you or the user).",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const rows = await db.all("SELECT id, title, body, time, every_min, end_time, days, date, skip_if, created_by FROM reminder WHERE active = 1 ORDER BY time");
    return result(rows.length ? `${rows.length} reminders set.` : "No reminders set.", rows);
  });

  server.registerTool("cancel_reminder", {
    title: "Cancel a reminder",
    description: "Turn off a reminder by id (from list_reminders).",
    inputSchema: { id: z.string().min(2).max(40) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    if (!opts.phoneCommand) return offline;
    const status = await opts.phoneCommand({ kind: "reminder_delete", id });
    return result(status === "delivered" ? `Reminder ${id} cancelled.` : "Not cancelled: the phone isn't connected. Try again later.", { id, status });
  });
}
