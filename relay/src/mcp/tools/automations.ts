import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

/** Rules you write and the phone runs by itself, instantly (no waiting for the next hourly check). */
export const TOOLS = ["set_automation", "list_automations", "delete_automation", "test_automation"];

const HHMM = z.string().regex(/^([01]?\d|2[0-3]):[0-5]\d$/);
const DAYS = z.string().regex(/^(daily|weekdays|weekends|((mon|tue|wed|thu|fri|sat|sun)(,(mon|tue|wed|thu|fri|sat|sun))*))$/).describe("daily (default), weekdays, weekends or e.g. 'mon,wed,fri'");
const PLACE = z.string().min(2).max(24).describe("home, office, gym, or a place named with set_place");

const TRIGGER = z.discriminatedUnion("type", [
  z.object({ type: z.literal("time"), at: HHMM, days: DAYS.optional() }),
  z.object({ type: z.literal("screen_on") }).describe("Each time the user picks up the phone (use a cooldown)"),
  z.object({ type: z.literal("app_open"), apps: z.array(z.string().min(2).max(80)).min(1).max(20).describe("App names as get_screen_time shows them, or package names") }),
  z.object({ type: z.literal("arrive"), place: PLACE }),
  z.object({ type: z.literal("leave"), place: PLACE }),
  z.object({ type: z.literal("battery_below"), pct: z.number().int().min(1).max(99) }),
  z.object({ type: z.literal("plugged") }),
  z.object({ type: z.literal("unplugged") }),
  z.object({ type: z.literal("event_start"), minutes_before: z.number().int().min(0).max(180).optional(), match: z.string().max(60).optional().describe("Only events whose title contains this; default any busy timed event") }),
  z.object({ type: z.literal("event_end"), match: z.string().max(60).optional() }),
  z.object({ type: z.literal("notification"), apps: z.array(z.string().min(2).max(80)).max(20).optional().describe("App names or packages; default any app"),
    match: z.string().max(60).optional().describe("Only if the title or text contains this (checked on the phone, not stored)") })
    .describe("When a notification arrives from these apps (needs apps or match)"),
  z.object({ type: z.literal("steps_below"), steps: z.number().int().min(100).max(100000), by: HHMM, days: DAYS.optional() }).describe("At 'by', only if today's steps are still under 'steps'"),
]);

const CONDITIONS = z.object({
  between: z.string().regex(/^\d{1,2}:\d{2}-\d{1,2}:\d{2}$/).optional().describe("Only between these times, e.g. 22:00-06:00 (wraps midnight)"),
  days: DAYS.optional(),
  steps_below: z.number().int().optional(), steps_above: z.number().int().optional(),
  at_place: PLACE.optional(), not_at_place: PLACE.optional(),
  in_meeting: z.boolean().optional().describe("A busy calendar event is on right now"),
  charging: z.boolean().optional(), battery_below: z.number().int().min(1).max(99).optional(),
}).describe("All must hold for it to run");

const ACTION = z.discriminatedUnion("type", [
  z.object({ type: z.literal("notify"), title: z.string().min(2).max(60), body: z.string().max(200).optional(), kind: z.enum(["walk", "water", "food", "screen", "sleep"]).optional() }),
  z.object({ type: z.literal("widget"), text: z.string().min(2).max(280) }),
  z.object({ type: z.literal("dnd_on"), minutes: z.number().int().min(5).max(720).optional().describe("Turn it back off after this long") }),
  z.object({ type: z.literal("dnd_off") }),
  z.object({ type: z.literal("pause_app") }).describe("Only with app_open: the breathing pause before the app opens"),
]);

const offline = { isError: true, content: [{ type: "text" as const, text: "Automations need the phone's live link; it isn't set up on this relay." }] };

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("set_automation", {
    title: "Create or change an automation",
    description:
      "A rule the PHONE runs by itself the moment its trigger happens, even offline and between your check-ins: trigger + optional conditions + action. " +
      "Use it instead of polling for things that need instant reactions. Examples: do not disturb during meetings (event_start → dnd_on, event_end → dnd_off); " +
      "smart do-not-disturb at night (time 22:30 → dnd_on, time 07:00 → dnd_off); a 6 pm nudge only if under 5,000 steps (steps_below); " +
      "sleep coaching (time 22:15 notify 'Wind down: bed in 45 min' with screen_on + between 23:30-02:00 + cooldown 30 → 'Still up at {time}…'); " +
      "pause before Instagram after 22:00 (app_open + between → pause_app); 'Leaving office → notify gym bag'; battery_below 20 when not at home; notification from Slack between 20:00-08:00 → dnd_on (after-hours work pings). " +
      "Text can use {steps} {battery} {app} {place} {time} {event}. Write messages in the user's coach tone. Same id updates a rule. " +
      "Only create automations the user asked for or agreed to; tell them what you set. Event-like triggers default to a 60-minute cooldown.",
    inputSchema: {
      id: z.string().regex(/^[a-z0-9_-]{2,40}$/).describe("Stable id, e.g. 'dnd-meetings'"),
      title: z.string().min(2).max(80).describe("Plain words, shown in the app"),
      trigger: TRIGGER,
      conditions: CONDITIONS.optional(),
      action: ACTION,
      cooldown_min: z.number().int().min(0).max(10080).optional().describe("Minimum minutes between runs"),
      active: z.boolean().optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "automation_upsert", automation: a });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone refused it: ${r.error ?? "invalid rule"}.` : notConnected(r.status, "; nothing was set."), { status: r.status, error: r.error });
    const row = (r.rows?.[0] ?? {}) as { updated?: boolean; dnd_permission?: boolean; overlay_permission?: boolean };
    const warn = [
      a.action.type.startsWith("dnd") && row.dnd_permission === false ? "It can't change do-not-disturb yet: ask the user to allow it in Lyfra → Settings → Automations." : "",
      a.action.type === "pause_app" && row.overlay_permission === false ? "The pause needs 'Display over other apps' for Lyfra." : "",
    ].filter(Boolean).join(" ");
    return result(`${row.updated ? "Updated" : "Set"} "${a.title}" on the phone; it runs on its own from now.${warn ? " " + warn : ""}`, { id: a.id, ...row });
  });

  server.registerTool("list_automations", {
    title: "Automations",
    description: "Automations on the phone (from you or the user): trigger, conditions, action, whether active, when each last ran and how often, and its last note (e.g. a missing permission).",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "automation_list" });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const rows = (r.rows ?? []) as { last_fired?: number | null }[];
    const ist = (ms: number) => new Date(ms + 330 * 60_000).toISOString().slice(0, 16).replace("T", " ");
    return result(rows.length ? `${rows.length} automation${rows.length === 1 ? "" : "s"}.` : "No automations yet.",
      rows.map((x) => ({ ...x, last_fired: x.last_fired ? ist(x.last_fired) : null })));
  });

  server.registerTool("test_automation", {
    title: "Try an automation now",
    description: "Run an automation's action once right now (ignores trigger, conditions and cooldown) so the user can see it works.",
    inputSchema: { id: z.string().min(2).max(40) },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async ({ id }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "automation_test", id });
    if (r.status !== "delivered") return result(r.status === "failed" ? `Couldn't run it: ${r.error}.` : notConnected(r.status, "."), { status: r.status });
    return result(`Ran it: ${(r.rows?.[0] as { result?: string } | undefined)?.result ?? "done"}.`, r.rows?.[0] ?? {});
  });

  server.registerTool("delete_automation", {
    title: "Delete an automation",
    description: "Remove an automation by id (from list_automations). To pause one instead, set_automation with active: false.",
    inputSchema: { id: z.string().min(2).max(40) },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ id }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "automation_delete", id });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const deleted = (r.rows?.[0] as { deleted?: boolean } | undefined)?.deleted;
    return result(deleted ? `Deleted ${id}.` : `No automation called ${id}.`, { deleted: !!deleted });
  });
}
