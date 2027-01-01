import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

/** How strict the user wants their coach to be: set in the app (Settings → Coach tone) or by asking Claude. */
export const TOOLS = ["get_coach_tone", "set_coach_tone"];

export const TONES = ["gentle", "default", "aggressive", "brutal"] as const;
export const AREAS = ["gym", "food", "money", "phone", "sleep"] as const;
export const HUMOUR_STYLES = ["light", "cheeky", "roast"] as const;
export type CoachTone = { tone: string; areas: Record<string, string>; humour?: boolean; humour_style?: string; set_at?: number | null };

export const TONE_GUIDE =
  "gentle = soft suggestions, lots of encouragement, rarely push; default = kind and encouraging, accept a skipped day without pressure; " +
  "aggressive = push noticeably harder (insist on the gym, firmer about putting the phone down, spending and food limits), follow up while a goal is off track; " +
  "brutal = very strict and direct ('remove that from your plate', 'no, go to the gym now'), no sugar-coating, hold them to every target. " +
  "At every level: never insult or shame, and health and safety win (no pushing through pain, illness, injury or eating too little). " +
  "Humour (a separate switch; when on, humour_style says which kind): only joke about Lyfra data (steps, workouts, food, sleep, phone use, spending numbers), never about anything else in the user's chat. " +
  "Wins (steps target hit, workout done, protein hit, under budget) always get warm, genuine praise in the normal tone, never a roast. " +
  "light = a bit of wit and a playful line now and then. " +
  "cheeky and roast switch on only when the user is slipping, to stop them: a skipped workout, a missed target late in the day, spending over budget, eating something off-plan, or eating more than advised (told 18-20 g of peanuts, says 35 g). Otherwise they sound like light. " +
  "cheeky = gentle teasing about the slip; roast = goes all in on it, then gives the fix. " +
  "Example, a skipped incline walk and 6,600 steps at 9 PM: " +
  "light: \"6,600 steps so far. A short walk now gets you close to 10k, and it makes up for the incline you skipped.\" " +
  "cheeky: \"6,600 steps, and the incline treadmill is still wondering where you went. A 30-minute walk and we'll call it even.\" " +
  "roast: \"6,600 steps? The incline walk sent a missing-person report. Shoes on, 3,400 steps, no excuses.\" " +
  "Example, a win (workout done, 11,000 steps), any style: \"Workout done and 11,000 steps. That's a properly good day, well done.\" " +
  "Every style: never joke about their body, weight, health conditions, injuries or money worries, and no jokes on bad news, illness or anything serious. When humour is off, no jokes.";

/** The phone's current setting, or null when the phone can't be reached. */
export async function coachTone(opts: Options): Promise<CoachTone | null> {
  if (!opts.phoneCall) return null;
  const r = await opts.phoneCall({ kind: "coach_tone_get" }).catch(() => null);
  if (!r || r.status !== "delivered") return null;
  const row = (r.rows?.[0] ?? {}) as Partial<CoachTone>;
  return { tone: row.tone ?? "default", areas: row.areas ?? {}, humour: row.humour ?? false, humour_style: row.humour_style ?? "light", set_at: row.set_at ?? null };
}

export const describeTone = (t: CoachTone) =>
  `${t.tone}${Object.keys(t.areas).length ? ` (${Object.entries(t.areas).map(([a, v]) => `${a}: ${v}`).join(", ")})` : ""}, humour ${t.humour ? `on (${t.humour_style ?? "light"})` : "off"}`;

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("get_coach_tone", {
    title: "Coach tone",
    description: `How strict the user wants you to be as their coach, overall and per area (${AREAS.join(", ")}). Match it in every message: chat, check-ins, widget, notifications and Chat replies. ${TONE_GUIDE}`,
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const t = await coachTone(opts);
    if (!t) return result(notConnected("offline", "; use the default tone (kind and encouraging)."), { tone: "default", areas: {} });
    return result(`Coach tone: ${describeTone(t)}. ${TONE_GUIDE}`, { tone: t.tone, areas: t.areas, humour: t.humour ?? false, humour_style: t.humour ?? false ? t.humour_style ?? "light" : null });
  });

  server.registerTool("set_coach_tone", {
    title: "Set coach tone",
    description: "Change how strict you are, switch humour on/off, or pick its style, only when the user asks ('be brutal about the gym', 'go easy on me this week', 'make me laugh', 'roast me', 'no jokes'). " +
      "Without area, tone sets the overall tone; with area it overrides just that area, and tone 'same' removes the override. humour is one switch for everything; humour_style (light, cheeky, roast) turns humour on too.",
    inputSchema: {
      tone: z.enum([...TONES, "same"]).optional(),
      humour: z.boolean().optional().describe("Humour on or off"),
      humour_style: z.enum(HUMOUR_STYLES).optional().describe("light (default), cheeky (teases slip-ups) or roast (goes all in on slip-ups); wins always get warm praise"),
      area: z.enum(AREAS).optional().describe("Only this area; omit for the overall tone"),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ tone, area, humour: humour0, humour_style }) => {
    const humour = humour0 ?? (humour_style ? true : undefined);
    if (!opts.phoneCall) return { isError: true, content: [{ type: "text" as const, text: "The phone's live link isn't set up on this relay." }] };
    if (tone === "same" && !area) return { isError: true, content: [{ type: "text" as const, text: "'same' needs an area." }] };
    if (!tone && humour === undefined) return { isError: true, content: [{ type: "text" as const, text: "Give a tone, humour, or both." }] };
    const r = await opts.phoneCall({ kind: "coach_tone_set", tone: tone === "same" ? null : tone ?? null, ...(tone ? {} : { tone_unchanged: true }),
      ...(area ? { area } : {}), ...(humour !== undefined ? { humour } : {}), ...(humour_style ? { humour_style } : {}) });
    if (r.status !== "delivered") return result(notConnected(r.status, "; nothing changed."), { status: r.status });
    const row = (r.rows?.[0] ?? {}) as CoachTone & { ok?: boolean };
    if (row.ok === false) return { isError: true, content: [{ type: "text" as const, text: "The phone refused that value." }] };
    if (humour !== undefined && row.humour === undefined) return { isError: true, content: [{ type: "text" as const, text: "The phone app is too old for the humour switch; update Lyfra." }] };
    if (humour_style && row.humour_style === undefined) return { isError: true, content: [{ type: "text" as const, text: "The phone app is too old for humour styles; update Lyfra." }] };
    return result(`Coach tone is now ${describeTone({ tone: row.tone, areas: row.areas ?? {}, humour: row.humour, humour_style: row.humour_style })}. It shows in the app under Settings → Coach tone.`, { tone: row.tone, areas: row.areas ?? {}, humour: row.humour ?? false, humour_style: row.humour_style ?? null });
  });
}
