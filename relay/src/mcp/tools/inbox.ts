import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { IST_OFFSET } from "../../time.ts";
import { result, notConnected } from "../util.ts";

/**
 * The phone's Chat tab: meal photos, gym photos and notes the user left for you while you weren't
 * available. Everything stays on the phone; photos pass through the relay in memory only.
 */
export const TOOLS = ["get_inbox", "reply_inbox"];

const offline = { isError: true, content: [{ type: "text" as const, text: "The Chat inbox needs the phone's live link; it isn't set up on this relay." }] };
const MAX_PHOTOS = 6;

type Msg = { id: string; ts: number; author: string; text: string | null; has_photo: boolean; status: string; handled_note: string | null };
const ist = (ts: number) => new Date(ts + IST_OFFSET).toISOString().slice(0, 16).replace("T", " ");

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("get_inbox", {
    title: "Check the Chat inbox",
    description:
      "Call this FIRST in every conversation. Returns what the user left for you in the app's Chat tab while you weren't available: " +
      "meal photos, gym photos, screenshots and notes, each with the time they sent it (IST) and the photos themselves. " +
      "Handle each pending item as if they had just sent it to you, using the time they sent it (e.g. a meal photo → estimate it and log_intake at that time; " +
      "a gym note or machine photo → log_workout; a weigh-in → log_body). Then call reply_inbox once with a short reply and every item you handled. " +
      "If an item is unclear, ask in your reply_inbox text and leave it pending. Use days to also see recent handled messages for context.",
    inputSchema: {
      days: z.number().int().min(1).max(90).optional().describe("Also include handled messages from the last N days (default: pending only)"),
      photos: z.boolean().optional().describe("Attach the photos of pending messages (default true)"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ days, photos }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "inbox_list", ...(days ? { days } : {}) });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't read the inbox: ${r.error ?? "error"}.` : notConnected(r.status, ", so the inbox can't be read right now."), { status: r.status });
    const msgs = (r.rows ?? []) as Msg[];
    const pending = msgs.filter((m) => m.author === "me" && m.status === "pending");
    const rows = msgs.map((m) => ({ id: m.id, sent_at: ist(m.ts), from: m.author === "me" ? "user" : "you", text: m.text, has_photo: m.has_photo, status: m.status, ...(m.handled_note ? { handled_note: m.handled_note } : {}) }));
    const content: ({ type: "text"; text: string } | { type: "image"; data: string; mimeType: string })[] = [{
      type: "text",
      text: (pending.length ? `${pending.length} pending message${pending.length === 1 ? "" : "s"} from the user. Handle them, then call reply_inbox.` : "Nothing pending in the inbox.") +
        "\n" + JSON.stringify(rows),
    }];
    if (photos !== false) {
      const withPhoto = pending.filter((m) => m.has_photo).slice(0, MAX_PHOTOS);
      for (const m of withPhoto) {
        const p = await opts.phoneCall({ kind: "inbox_photo", id: m.id });
        const row = (p.rows?.[0] ?? {}) as { b64?: string; mime?: string };
        if (p.status === "delivered" && row.b64) {
          content.push({ type: "text", text: `Photo for message ${m.id} (sent ${ist(m.ts)} IST${m.text ? `, "${m.text.slice(0, 80)}"` : ""}):` });
          content.push({ type: "image", data: row.b64, mimeType: row.mime ?? "image/jpeg" });
        } else content.push({ type: "text", text: `Couldn't fetch the photo for message ${m.id}.` });
      }
      const more = pending.filter((m) => m.has_photo).length - withPhoto.length;
      if (more > 0) content.push({ type: "text", text: `${more} more photo${more === 1 ? "" : "s"} pending: handle these first, then call get_inbox again.` });
    }
    return { content };
  });

  server.registerTool("reply_inbox", {
    title: "Reply in the Chat tab",
    description:
      "After handling inbox items, post your reply in the app's Chat (the user sees it like a chat message and gets a notification) and mark what you handled. " +
      "Give each handled message a short note of what you did, e.g. 'Logged lunch: 640 kcal, 38 g protein'. Leave unclear items out of handled so they stay pending.",
    inputSchema: {
      text: z.string().min(1).max(4000).describe("Your reply, shown as a chat message from Claude"),
      handled: z.array(z.object({
        id: z.string().min(1).max(64).describe("Message id from get_inbox"),
        note: z.string().max(300).optional().describe("What you did with it, shown under that message"),
      })).max(50).optional().describe("Messages you dealt with; they're marked done"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async ({ text, handled }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "inbox_reply", text, handled: handled ?? [] });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't save the reply: ${r.error ?? "error"}.` : notConnected(r.status, "; the reply wasn't delivered."), { status: r.status });
    const marked = (r.rows?.[0] as { marked?: number } | undefined)?.marked ?? 0;
    return result(`Reply posted in Chat${handled?.length ? `; ${marked} of ${handled.length} message${handled.length === 1 ? "" : "s"} marked done` : ""}.`, { marked });
  });
}
