import { test } from "node:test";
import assert from "node:assert";
import { liveStreak, streakAfter } from "../src/mcp/tools/todos.ts";

test("habit streaks match the phone", () => {
  assert.equal(streakAfter(null, 0, "2026-12-10", "daily"), 1);
  assert.equal(streakAfter("2026-12-09", 3, "2026-12-10", "daily"), 4);
  assert.equal(streakAfter("2026-12-10", 3, "2026-12-10", "daily"), 3);
  assert.equal(streakAfter("2026-12-07", 3, "2026-12-10", "daily"), 1);
  assert.equal(streakAfter("2026-12-03", 2, "2026-12-10", "weekly"), 3);
  assert.equal(liveStreak({ repeat: "daily", streak: 5, last_done: "2026-12-09" }, "2026-12-10"), 5);
  assert.equal(liveStreak({ repeat: "daily", streak: 5, last_done: "2026-12-08" }, "2026-12-10"), 0);
});
