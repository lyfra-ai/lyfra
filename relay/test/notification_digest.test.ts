import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { digest } from "../src/mcp/tools/notification_digest.ts";

// 2026-12-09 in IST: midnight = 2026-12-08T18:30Z
const day = Date.UTC(2026, 11, 8, 18, 30);
const at = (h: number, m = 0) => day + (h * 60 + m) * 60_000;

describe("get_notification_digest", () => {
  it("counts sleep, meetings, after hours and picks out bills", () => {
    const rows = [
      { ts: at(2, 10), package: "com.whatsapp", app_label: "WhatsApp", parsed_type: "MessageReceived", parsed_json: null },
      { ts: at(11), package: "com.Slack", app_label: "Slack", parsed_type: "MessageReceived", parsed_json: null },
      { ts: at(11, 20), package: "com.Slack", app_label: "Slack", parsed_type: "MessageReceived", parsed_json: null },
      { ts: at(21), package: "com.Slack", app_label: "Slack", parsed_type: "MessageReceived", parsed_json: null },
      { ts: at(13), package: "com.dreamplug.androidapp", app_label: "CRED", parsed_type: "BillReminder", parsed_json: '{"amount":"12,450","due":"15 Dec"}' },
    ];
    const d = digest(rows, [{ start: at(0, 30), end: at(7) }], [{ start: at(11), end: at(12) }], 1);
    assert.equal(d.total, 5);
    assert.equal(d.during_sleep, 1);
    assert.equal(d.in_meetings, 2);
    assert.equal(d.outside_work_hours, 2);   // 02:10 and 21:00
    assert.equal(d.work_chat_outside_hours, 1);
    assert.equal(d.top_apps[0].app, "Slack");
    assert.deepEqual(d.worth_knowing.bills, [{ at: "2026-12-09 13:00", app: "CRED", amount: "12,450", due: "15 Dec" }]);
    assert.equal(d.by_hour[11], 2);
  });
});
