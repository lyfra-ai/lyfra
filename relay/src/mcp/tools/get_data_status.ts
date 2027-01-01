import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { DAY, istDate } from "../../time.ts";
import { result } from "../util.ts";

export const TOOL = "get_data_status";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_data_status", {
    title: "Data status",
    description: "When the phone last synced, each collector's last successful run and errors, and the date coverage of each data type. Call this if data looks missing.",
    inputSchema: {},
    annotations: { readOnlyHint: true },
  }, async () => {
    const sync = await db.first<{ ts: number; rows: number; device: string | null }>("SELECT ts, rows, device FROM sync_log ORDER BY ts DESC LIMIT 1");
    // device = "phone <version>[ bg-restricted][ | update: <last install result>][ | crash: <last crash>]"
    // Ask the phone directly when it's connected (the sync row can be an hour old, e.g. right after an update).
    const v = opts.phoneCall ? await opts.phoneCall({ kind: "app_version" }).catch(() => null) : null;
    const now = v?.status === "delivered" ? (v.rows?.[0] as { version_name?: string; version_code?: number; health_missing?: string[] } | undefined) : undefined;
    const healthMissing = now?.health_missing ?? null;
    const app = now?.version_name ?? sync?.device?.match(/^phone (\S+)/)?.[1] ?? null;
    const build = now?.version_code ?? (app ? Number(app.split(".").at(-1)) || null : null);
    const lastUpdate = sync?.device?.match(/ \| update: (.*?)(?= \| crash: |$)/)?.[1] ?? null;
    // Last crash (or screen error the app caught): exception type and Lyfra code locations only, no messages.
    const lastCrash = sync?.device?.split(" | crash: ")[1] ?? null;
    // The phone reports when Android may pause it in the background (battery optimisation on): the usual cause of drops.
    const bgRestricted = !!sync?.device?.includes("bg-restricted");
    const states = await db.all<{ collector: string; last_success: number | null; last_error: string | null; rows_last_run: number | null }>("SELECT collector, last_success, last_error, rows_last_run FROM collector_state");
    // Wind-down (pause before chosen apps / bedtime reminder): a status line from the phone, not a collector.
    const wd = states.find((c) => c.collector === "wind_down");
    const collectors = states.filter((c) => c.collector !== "wind_down");
    const windDown = wd ? { status: wd.last_error, working: !wd.rows_last_run, last_pause_shown: wd.last_success ? istDate(wd.last_success) + " " + new Date(wd.last_success + 330 * 60_000).toISOString().slice(11, 16) : null } : null;
    const cov = async (t: string, c: string) => db.first<{ from: string; to: string; rows: number; days: number }>(
      `SELECT MIN(${c}) AS "from", MAX(${c}) AS "to", COUNT(*) AS rows, COUNT(DISTINCT ${c}) AS days FROM ${t}`);
    const coverage = {
      health: await cov("health_daily", "local_date"), sleep: await cov("sleep_session", "local_date"),
      transactions: await cov("txn", "local_date"), screen_time: await cov("app_usage_hourly", "local_date"), calls: await cov("call_daily", "local_date"),
      calendar: await cov("calendar_event", "local_date"), notifications: await cov("notification_event", "local_date"),
    };
    const ageH = sync ? Math.round((Date.now() - sync.ts) / 3_600_000) : null;
    const live = opts.phoneStatus ? await opts.phoneStatus() : null;
    const liveLine = live == null ? "" : live.connected
      ? ` Phone live link: connected${live.last_ping ? `, last heard ${Math.round((Date.now() - live.last_ping) / 60_000)} min ago` : ""}; ${live.avg_ms != null ? `phone answers in ${live.avg_ms} ms on average (95% within ${live.p95_ms} ms, ${live.calls_24h} calls since the relay last started); ` : ""}${live.drops_24h} drop${live.drops_24h === 1 ? "" : "s"} in 24 h${live.drop_reasons_24h && Object.keys(live.drop_reasons_24h).length ? ` (${Object.entries(live.drop_reasons_24h).map(([k, v]) => `${k.replace("_", " ")} ${v}`).join(", ")})` : ""}.`
      : ` Phone live link: offline${live.last_drop ? ` since ${new Date(live.last_drop + 330 * 60_000).toISOString().slice(11, 16)} IST` : ""}; nothing is cached in the cloud, so data can't be read until it reconnects.`;
    const refused = live?.refused;
    const installLine = live == null ? "" : (live.install ? ` Link owned by install ${live.install}.` : "") +
      (refused && refused.t > Date.now() - 7 * 86_400_000 ? ` Another install (${refused.install}) tried to connect with the same token at ${new Date(refused.t + 330 * 60_000).toISOString().slice(0, 16).replace("T", " ")} IST and was refused; if that is the user's main phone, they tap "Use this phone" in its Settings, AI connection.` : "");
    const bgLine = bgRestricted ? " Android battery optimisation is ON for Lyfra, so the phone may pause it in the background and drop the link; ask the user to allow it (Lyfra → Settings → Claude connection → Allow in background)." : "";
    return result((sync ? `Last phone sync ${ageH}h ago (${istDate(sync.ts)}), ${sync.rows} rows.` : "The phone has never synced.") + (app ? ` App version ${app}${build ? ` (build ${build})` : ""}${now ? ", checked on the phone just now" : ""}${lastUpdate ? ` (last update: ${lastUpdate})` : ""}.` : "") + (lastCrash ? ` Last app error: ${lastCrash}.` : "") + liveLine + installLine + bgLine + (healthMissing?.length ? ` Health Connect permissions not granted: ${healthMissing.join(", ")} (the user can allow them on the Health tab).` : "") + (windDown?.status ? ` Wind-down (app pause): ${windDown.status}.` : ""), {
      app_version: app,
      app_build: build,
      app_version_live: !!now,
      health_connect_missing: healthMissing,
      background_restricted: bgRestricted,
      last_update: lastUpdate,
      last_crash: lastCrash,
      live_link: live,
      wind_down: windDown,
      last_sync: sync ? new Date(sync.ts).toISOString() : null,
      stale: ageH != null && ageH > 6,
      collectors: collectors.map((c) => ({ name: c.collector, last_ok: c.last_success ? new Date(c.last_success).toISOString() : null, error: c.last_error, stale: c.last_success ? Date.now() - c.last_success > DAY : true })),
      coverage,
    });
  });
}
