import { describe, it } from "node:test";
import assert from "node:assert/strict";
import { say, tickPayload } from "../src/mcp/tools/gym.ts";

describe("get_gym_plan text", () => {
  it("shows Claude's session with ticks and asks to decide when none", () => {
    const base = { auto_suggest: false, suggestion: null, trained_today: false, recovery_score: 70, overdue: [], split: [], last_14_days: [{ date: "2026-12-05", title: "Back", muscles: ["back"] }] };
    assert.match(say({ ...base, today_session: null }), /No session set for today.*set_today_session.*2026-12-05 Back.*Recovery 70/);
    const s = { date: "2026-12-07", name: "Legs A", muscles: ["legs"], intensity: "moderate", note: null, done: 1, logged_as: "w-session-2026-12-07",
      exercises: [{ name: "Squat", sets: 4, reps: "8", weight_kg: 60, note: null, done: true, done_weight_kg: 62.5, done_reps: null },
        { name: "RDL", sets: 3, reps: "10", weight_kg: 50, note: null, done: false, done_weight_kg: null, done_reps: null }] };
    assert.match(say({ ...base, today_session: s }), /Legs A, moderate\. 1\/2 .*✓ Squat 4×8 @ 62.5 kg; ☐ RDL 3×10 @ 50 kg/);
  });
  it("copes with an older app's reply", () => {
    assert.match(say({ day: "Push", muscles: ["chest"], intensity: "heavy", reasons: [], done_today: false } as never), /Update the Lyfra app.*Push, heavy/);
  });
});

describe("tickPayload", () => {
  it("keeps per-set reps text and per-set weights", () => {
    assert.deepEqual(tickPayload({ name: "Hammer curl", reps: "12,12,7+12", weight_kg: [14, 14, 14, 10] }),
      { name: "Hammer curl", reps: "12,12,7+12", weight_kg: 10, weights: [14, 14, 14, 10] });
    assert.deepEqual(tickPayload({ name: "Row", reps: [10, 8], weight_kg: 40, note: "8th plate" }),
      { name: "Row", reps: "10,8", weight_kg: 40, weights: null, note: "8th plate" });
  });
});
