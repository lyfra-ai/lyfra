import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { z } from "zod";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { result, notConnected } from "../util.ts";

/** The user's health file: profile (conditions, allergies, medicines…) and the reports they upload in the app. */
export const TOOLS = ["get_health_profile", "update_health_profile", "list_health_records", "get_health_record", "update_health_record"];

const offline = { isError: true, content: [{ type: "text" as const, text: "The health file needs the phone's live link; it isn't set up on this relay." }] };
const KIND = z.enum(["lab", "prescription", "scan", "report", "vaccination", "other"]);
const LIST = z.array(z.string().min(1).max(160)).max(40);
const VALUE = z.object({
  name: z.string().min(1).max(80).describe("As on the report, e.g. 'HbA1c', 'Vitamin D (25-OH)'"),
  value: z.union([z.number(), z.string().max(40)]),
  unit: z.string().max(20).optional(),
  ref_low: z.number().optional(), ref_high: z.number().optional(),
  flag: z.enum(["low", "high", "abnormal", "normal"]).optional(),
});
const PAGES_PER_CALL = 5;

export function register(server: McpServer, _db: Db, opts: Options = {}) {
  server.registerTool("get_health_profile", {
    title: "Health profile",
    description:
      "The user's own health profile from the app: birth year, sex, height, blood group, diet, conditions, allergies, medications, family history, doctor's notes; " +
      "plus how many health records they've uploaded and how many you haven't read yet. Check it before giving health, food or training advice and respect it (allergies, conditions, medicines). " +
      "Targets are in get_goals.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "health_profile_get" });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const row = (r.rows?.[0] ?? {}) as { profile?: Record<string, unknown>; records?: number; unread_records?: number };
    const p = row.profile ?? {};
    const keys = Object.keys(p);
    const unread = row.unread_records ?? 0;
    return result(
      (keys.length ? `Profile: ${keys.join(", ")}.` : "No health profile filled in yet (the user can add it in Health → My health file).") +
      ` ${row.records ?? 0} health record${row.records === 1 ? "" : "s"}` + (unread ? `, ${unread} not read yet: read them with get_health_record and save a summary and values with update_health_record.` : "."),
      row);
  });

  server.registerTool("update_health_profile", {
    title: "Update health profile",
    description: "Change the user's health profile only when they tell you something about themselves ('I'm allergic to peanuts', 'I started metformin 500 mg twice a day', 'I'm vegetarian now'). Lists replace the whole list, so read get_health_profile first and send the full list.",
    inputSchema: {
      set: z.object({
        birth_year: z.number().int().min(1900).max(2030).optional(), sex: z.string().max(20).optional(), height_cm: z.number().min(50).max(250).optional(),
        blood_group: z.string().max(5).optional(), diet: z.string().max(120).optional(),
        conditions: LIST.optional(), allergies: LIST.optional(), medications: LIST.optional().describe("One per item: 'name, dose, when'"),
        family_history: LIST.optional(), doctor_notes: z.string().max(2000).optional(),
      }).optional(),
      remove: z.array(z.enum(["birth_year", "sex", "height_cm", "blood_group", "diet", "conditions", "allergies", "medications", "family_history", "doctor_notes"])).optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async ({ set, remove }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "health_profile_set", set: set ?? {}, remove: remove ?? [] });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone refused it: ${r.error}.` : notConnected(r.status, "; nothing changed."), { status: r.status });
    return result("Saved to the health profile on the phone.", r.rows?.[0] ?? {});
  });

  server.registerTool("list_health_records", {
    title: "Health records",
    description: "Reports the user uploaded in the app (lab reports, prescriptions, scans…): date, kind, title, page count, their notes, your earlier summary, and the values you saved. " +
      "summary null = not read yet. Filter by value to follow one test over time (e.g. value 'hba1c').",
    inputSchema: {
      kind: KIND.optional(),
      since: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
      value: z.string().min(2).max(40).optional().describe("Only records with a value whose name contains this, showing just those values"),
    },
    annotations: { readOnlyHint: true },
  }, async ({ kind, since, value }) => {
    if (!opts.phoneCall) return offline;
    const r = await opts.phoneCall({ kind: "health_records_list", ...(kind ? { record_kind: kind } : {}), ...(since ? { since } : {}), ...(value ? { value } : {}) });
    if (r.status !== "delivered") return result(notConnected(r.status, "."), { status: r.status });
    const rows = (r.rows ?? []) as { summary?: string | null }[];
    const unread = rows.filter((x) => !x.summary).length;
    return result(rows.length ? `${rows.length} record${rows.length === 1 ? "" : "s"}${unread ? `, ${unread} not read yet` : ""}.` : "No matching health records.", rows);
  });

  server.registerTool("get_health_record", {
    title: "Read a health record",
    description: `The pages of one record as images (${PAGES_PER_CALL} per call; pass page_from for the rest), to read it. After reading a new one, save what it says with update_health_record (summary and values).`,
    inputSchema: { id: z.string().min(4).max(64), page_from: z.number().int().min(1).max(20).optional() },
    annotations: { readOnlyHint: true },
  }, async ({ id, page_from }) => {
    if (!opts.phoneCall) return offline;
    const content: ({ type: "text"; text: string } | { type: "image"; data: string; mimeType: string })[] = [];
    let of = 0;
    for (let p = page_from ?? 1; p < (page_from ?? 1) + PAGES_PER_CALL; p++) {
      const r = await opts.phoneCall({ kind: "health_record_page", id, page: p });
      if (r.status !== "delivered") { if (!content.length) return result(r.status === "failed" ? `Couldn't read it: ${r.error}.` : notConnected(r.status, "."), { status: r.status }); break; }
      const row = (r.rows?.[0] ?? {}) as { page?: number; of?: number; mime?: string; b64?: string };
      of = row.of ?? 0;
      if (row.page !== p || !row.b64) break;
      content.push({ type: "text", text: `Page ${p} of ${of}:` });
      content.push({ type: "image", data: row.b64, mimeType: row.mime ?? "image/jpeg" });
      if (p >= of) break;
    }
    const last = (page_from ?? 1) + content.length / 2 - 1;
    if (last < of) content.push({ type: "text", text: `${of - last} more page${of - last === 1 ? "" : "s"}: call again with page_from ${last + 1}.` });
    return { content };
  });

  server.registerTool("update_health_record", {
    title: "Save what a record says",
    description: "After reading a record: a short plain-language summary (what was tested, what's out of range, what to ask the doctor; no diagnosis) and the values (name, value, unit, reference range, flag). " +
      "Also fixes its title, date or kind. It shows in the app under My health file.",
    inputSchema: {
      id: z.string().min(4).max(64),
      summary: z.string().max(2000).optional(),
      values: z.array(VALUE).max(120).optional(),
      title: z.string().min(2).max(120).optional(),
      date: z.string().regex(/^\d{4}-\d{2}-\d{2}$/).optional(),
      kind: KIND.optional(),
    },
    annotations: { readOnlyHint: false, destructiveHint: false, idempotentHint: true, openWorldHint: false },
  }, async (a) => {
    if (!opts.phoneCall) return offline;
    const { kind: recordKind, ...rest } = a;
    const r = await opts.phoneCall({ kind: "health_record_update", ...rest, ...(recordKind ? { record_kind: recordKind } : {}) });
    if (r.status !== "delivered") return result(r.status === "failed" ? `The phone refused it: ${r.error}.` : notConnected(r.status, "; nothing saved."), { status: r.status });
    return result(`Saved${a.values ? ` ${a.values.length} values` : ""}${a.summary ? " and the summary" : ""} to the record.`, r.rows?.[0] ?? {});
  });
}
