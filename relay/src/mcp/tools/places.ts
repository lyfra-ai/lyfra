import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

/** Places the user names ("I'm home, set it"). The phone takes its own fix and keeps it; no coordinates ever leave the phone. */
export const TOOLS = ["set_place", "relabel_place", "list_places", "remove_place", "get_current_location"];

const LABEL = z.string().regex(/^[a-z][a-z0-9 _-]{1,23}$/i).describe("home, office, gym, or your own name for it (e.g. parents)");
const offline = { isError: true, content: [{ type: "text" as const, text: "Places need the phone's live link; it isn't set up on this relay." }] };

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("set_place", {
    title: "Name the place the phone is at now",
    description:
      "When the user says where they are ('I'm home, set it', 'this is my gym'), the phone takes a fresh location fix and saves it under that label. " +
      "From then on time there counts as that place in get_location (home / office / gym; other names count as 'elsewhere' but label drives). " +
      "The coordinates stay on the phone; you only get the label and how accurate the fix was. Setting a label again moves it. " +
      "The user doesn't have to be there: give at (a past local time they were at the place, e.g. the middle of a stay from get_location) " +
      "and the spot is taken from location history. To fix two learned places the wrong way round (office ⇄ gym) use relabel_place with swap.",
    inputSchema: {
      label: LABEL,
      at: z.string().regex(/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}$/).optional().describe("a past local time the user was at the place, YYYY-MM-DDTHH:MM; leave out for right now"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ label, at }) => {
    if (!opts.phoneCall) return offline;
    if (at) {
      const r = await opts.phoneCall({ kind: "place_relabel", label: label.toLowerCase(), at, swap: false });
      if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't do it: ${r.error ?? "no location fixes around then"}.` : notConnected(r.status, "."), { status: r.status });
      const p = (r.rows?.[0] ?? {}) as { label?: string; accuracy_m?: number };
      return result(`Saved: where the phone was at ${at} is now "${p.label ?? label}" (circle about ${Math.max(150, Math.round(p.accuracy_m ?? 0))} m). The last 30 days were recounted.`, p);
    }
    const r = await opts.phoneCall({ kind: "place_set", label: label.toLowerCase() });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't save it: ${r.error ?? "no location fix"}.` : notConnected(r.status, "."), { status: r.status });
    const p = (r.rows?.[0] ?? {}) as { label?: string; accuracy_m?: number; precise?: boolean };
    const warn = p.precise === false ? " Precise location is off on the phone, so the spot is only approximate; turning it on makes this reliable." : "";
    return result(`Saved: the phone's current spot is now "${p.label ?? label}" (accurate to about ${Math.round(p.accuracy_m ?? 0)} m). The last week was recounted.${warn}`, p);
  });

  server.registerTool("relabel_place", {
    title: "Label or swap a place from anywhere",
    description:
      "Fix a place label without being there. Either take the spot another label points at (from: 'office', learned or saved) and call it label; " +
      "with swap: true the two trade spots (e.g. the phone learned office and gym the wrong way round: label 'gym', from 'office', swap true). " +
      "Or name where the phone was at a past moment (at: local time 'YYYY-MM-DDTHH:MM', e.g. the middle of a stay from get_location). " +
      "A label the user saves beats the learned one, and any fix within the saved place's circle (at least 150 m, so small drift doesn't make a new place) counts as it. " +
      "The last 30 days are recounted. Coordinates stay on the phone.",
    inputSchema: {
      label: LABEL,
      from: LABEL.optional().describe("an existing label whose spot this label should take"),
      at: z.string().regex(/^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}$/).optional().describe("local time the user was at the place, YYYY-MM-DDTHH:MM"),
      swap: z.boolean().optional().describe("with from: also give from this label's old spot"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false },
  }, async ({ label, from, at, swap }) => {
    if (!opts.phoneCall) return offline;
    if (!from === !at) return { isError: true, content: [{ type: "text" as const, text: "Give exactly one of from (a label) or at (a time)." }] };
    const r = await opts.phoneCall({ kind: "place_relabel", label: label.toLowerCase(), from: from?.toLowerCase(), at, swap: !!swap });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone couldn't do it: ${r.error ?? "unknown error"}.` : notConnected(r.status, "."), { status: r.status });
    const p = (r.rows?.[0] ?? {}) as { label?: string; swapped_with?: string | null; accuracy_m?: number; source?: string };
    const sw = p.swapped_with ? ` and "${p.swapped_with}" took the old "${p.label}" spot` : "";
    return result(`Done: "${p.label ?? label}" is now ${p.source ?? "set"} (circle about ${Math.max(150, Math.round(p.accuracy_m ?? 0))} m)${sw}. The last 30 days were recounted.`, p);
  });

  server.registerTool("list_places", {
    title: "Saved places",
    description: "Places the user named with set_place, and which places the phone learned by itself (home / office / gym). Labels only, never coordinates.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "place_list" });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const rows = r.rows ?? [];
    return result(rows.length ? `${rows.length} place${rows.length === 1 ? "" : "s"}: ${rows.map((x) => `${x.label} (${x.source})`).join(", ")}.` : "No places yet.", rows);
  });

  server.registerTool("remove_place", {
    title: "Forget a named place",
    description: "Remove a place the user set with set_place. Learned places come back on their own if the phone keeps seeing them.",
    inputSchema: { label: LABEL },
    annotations: { readOnlyHint: false, destructiveHint: true, idempotentHint: true, openWorldHint: false },
  }, async ({ label }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "place_remove", label: label.toLowerCase() });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const removed = (r.rows?.[0] as { removed?: boolean } | undefined)?.removed;
    return result(removed ? `Forgot "${label}".` : `No saved place called "${label}".`, { removed: !!removed });
  });

  server.registerTool("get_current_location", {
    title: "Where the user is right now",
    description:
      "The phone takes a fresh location fix now and returns the time, coordinates, accuracy, the place label (home / office / gym / elsewhere) " +
      "and the street, area and city. Use it when the user wants directions or what's nearby. Only works if the user turned on " +
      "'Tell my AI where I am when it asks' in Lyfra (Settings > Data & privacy); if it's off, say so instead of guessing.",
    inputSchema: {},
    annotations: { readOnlyHint: true, openWorldHint: false },
  }, async () => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "location_now" });
    if (r.status !== "delivered") return result(r.status === "failed" ? `No location: ${r.error ?? "no fix"}.` : notConnected(r.status, "."), { status: r.status });
    const p = (r.rows?.[0] ?? {}) as { ts?: number; lat?: number; lon?: number; accuracy_m?: number; place?: string; from_home?: string | null; street?: string | null; area?: string | null; city?: string | null; address?: string | null };
    const where = [p.street, p.area, p.city].filter(Boolean).join(", ") || p.address || "no street name available";
    const at = p.ts ? new Date(p.ts).toLocaleTimeString("en-IN", { timeZone: "Asia/Kolkata", hour: "2-digit", minute: "2-digit", hour12: false }) : "now";
    const label = p.place && p.place !== "elsewhere" ? ` (${p.place})` : p.from_home ? ` (${p.from_home})` : "";
    return result(`At ${at}: ${where}${label}, accurate to about ${Math.round(p.accuracy_m ?? 0)} m.`, p);
  });
}
