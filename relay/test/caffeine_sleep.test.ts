import { test } from "node:test";
import assert from "node:assert";
import { caffeineVsSleep } from "../src/mcp/tools/caffeine_sleep.ts";

const IST = 5.5 * 3_600_000;
const at = (d: string, h: number) => Date.parse(`${d}T00:00:00Z`) - IST + h * 3_600_000;
const next = (d: string) => new Date(Date.parse(`${d}T12:00:00Z`) + 86_400_000).toISOString().slice(0, 10);

test("late caffeine compared with early / none; unlogged days left out", () => {
  const intake: Parameters<typeof caffeineVsSleep>[0] = [], sleep: Parameters<typeof caffeineVsSleep>[1] = [];
  const days = ["2026-11-01", "2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06"];
  days.forEach((d, i) => {
    const late = i % 2 === 0;
    intake.push({ local_date: d, ts: at(d, late ? 17 : 9), caffeine_mg: 90 });
    sleep.push({ local_date: next(d), start: at(d, 23), end: at(next(d), 7), duration_min: late ? 380 : 440, deep_min: late ? 50 : 70, awake_min: 30 });
  });
  sleep.push({ local_date: "2026-11-09", start: at("2026-11-08", 23), end: at("2026-11-09", 7), duration_min: 300, deep_min: 10, awake_min: 0 }); // no intake logged on 8th
  const r = caffeineVsSleep(intake, sleep);
  assert.equal(r.nights.length, 6);
  assert.deepEqual(r.compare, { early_nights: 3, late_nights: 3, asleep_diff_min: -60, deep_diff_min: -20 });
  assert.equal(r.buckets.find((b) => b.bucket === "16_18")!.nights, 3);
  assert.equal(r.nights[0].hours_before_bed, 6);
});
