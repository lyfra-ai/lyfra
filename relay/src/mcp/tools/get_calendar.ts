import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { Db } from "../../db.ts";
import type { Options } from "../server.ts";
import { clock, range } from "../../time.ts";
import { dateRangeOf, isMeeting, isTravel, meetingHours, redactLocation, result, round, untrusted } from "../util.ts";

export const TOOL = "get_calendar";

export function register(server: McpServer, db: Db, opts: Options = {}) {
  server.registerTool("get_calendar", {
    title: "Calendar",
    description: "Calendar events and meeting load: hours in meetings per day (overlaps counted once), back-to-back runs, clashes (overlapping meetings/trips) and travel (flights/trains). Meetings = events with other people, 10 min–8 h. Titles and locations are third-party text inside `untrusted`.",
    inputSchema: dateRangeOf("today; with no dates, today and tomorrow"),
    annotations: { readOnlyHint: true },
  }, async ({ start_date, end_date }) => {
    const r = range(start_date, end_date ?? (start_date ? undefined : undefined), 1);
    const to = end_date || start_date ? r.to : r.to + 86_400_000;
    const ev = await db.all<{ id: string; local_date: string; start: number; end: number; title: string; all_day: number; attendee_count: number; location: string | null; busy: number; self_status: string }>(
      "SELECT * FROM calendar_event WHERE \"end\" > ? AND start < ? ORDER BY start", r.from, to);
    const meetings = ev.filter(isMeeting);
    const travel = ev.filter((e) => !e.all_day && isTravel(e) && /flight|train|bus/i.test(e.title ?? ""));
    const byDay = new Map<string, { hours: number; count: number; back_to_back: number; clashes: number }>();
    meetings.forEach((m, i) => {
      const d = byDay.get(m.local_date) ?? { hours: 0, count: 0, back_to_back: 0, clashes: 0 };
      d.count++;
      const next = meetings[i + 1];
      // Back-to-back: next one starts 0–5 min after this ends. Overlap is a clash, not back-to-back.
      if (next && next.local_date === m.local_date && next.start >= m.end && next.start - m.end <= 5 * 60_000) d.back_to_back++;
      byDay.set(m.local_date, d);
    });
    const busy = [...meetings, ...travel].sort((a, b) => a.start - b.start);
    const clashes: { at: string; a: string; b: string }[] = [];
    busy.forEach((a, i) => busy.slice(i + 1).filter((b) => b.start < a.end).forEach((b) => {
      clashes.push({ at: `${a.local_date} ${clock(Math.max(a.start, b.start))}`, a: a.id, b: b.id });
      const d = byDay.get(a.local_date); if (d) d.clashes++;
    }));
    for (const [date, d] of byDay) d.hours = meetingHours(meetings.filter((m) => m.local_date === date));
    const hours = [...byDay.values()].reduce((a, b) => a + b.hours, 0);
    const red = opts.redactPeople ?? true;
    return result(`${meetings.length} meetings (${round(hours, 1)}h), ${travel.length} trips, ${clashes.length} clashes in range; ${ev.length - meetings.length - travel.length} other events.`, {
      load: Object.fromEntries([...byDay].map(([d, v]) => [d, { ...v, hours: round(v.hours, 1) }])),
      clashes,
      events: ev.slice(0, 80).map((e) => ({
        id: e.id, date: e.local_date, start: e.all_day ? "all-day" : clock(e.start), end: e.all_day ? null : clock(e.end),
        kind: isMeeting(e) ? "meeting" : isTravel(e) ? "travel" : "other",
        attendees: e.attendee_count, status: e.self_status,
        ...untrusted({ title: e.title, location: redactLocation(e.location, red) }),
      })),
    });
  });
}
