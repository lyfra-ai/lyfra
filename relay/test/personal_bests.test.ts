import { test } from "node:test";
import assert from "node:assert";
import { personalBests, setsOf } from "../src/mcp/tools/personal_bests.ts";

const w = (d: string, ts: number, ex: unknown[]) => ({ id: d, local_date: d, ts, exercises_json: JSON.stringify(ex) });

test("sets pair reps and weights per set", () => {
  assert.deepEqual(setsOf({ name: "x", reps: [12, 10], weight_kg: [40, 45] }), [{ kg: 40, reps: 12 }, { kg: 45, reps: 10 }]);
  assert.deepEqual(setsOf({ name: "x", sets: 3, reps: 8, weight_kg: 50 }).length, 3);
});

test("bests and the dates they were beaten", () => {
  const b = personalBests([
    w("2026-12-01", 1, [{ name: "Bench press", reps: [10, 8], weight_kg: [50, 55] }, { name: "Pull-up", reps: [8, 6] }]),
    w("2026-12-05", 2, [{ name: "bench press", reps: [8, 8], weight_kg: 55 }, { name: "Pull-up", reps: [10] }]),
    w("2026-12-09", 3, [{ name: "Bench Press", reps: [6], weight_kg: 60 }]),
  ]);
  const bench = b.find((x) => x.exercise.toLowerCase() === "bench press")!;
  assert.deepEqual(bench.heaviest, { kg: 60, reps: 6, date: "2026-12-09" });
  assert.equal(bench.sessions, 3);
  assert.deepEqual(bench.records.map((r) => r.what), ["60 kg × 6"]);
  const pull = b.find((x) => x.exercise === "Pull-up")!;
  assert.deepEqual(pull.most_reps, { reps: 10, kg: 0, date: "2026-12-05" });
  assert.equal(pull.heaviest, null);
});

test("plate-number machines: bests compare plates, never mixed with kg, no volume", () => {
  const row = (d: string, ts: number, ex: object) => ({ id: d, local_date: d, ts, exercises_json: JSON.stringify([ex]) });
  const b = personalBests([
    row("2026-12-10", 1, { name: "Seated leg curl", reps: [15, 15], plate: [8, 8] }),
    row("2026-12-14", 2, { name: "Seated leg curl", reps: [15, 15, 10], plate: [8, 9, 9] }),
  ])[0];
  assert.equal(b.unit, "plate");
  assert.deepEqual(b.heaviest, { kg: 9, reps: 15, date: "2026-12-14" });
  assert.equal(b.best_volume, null);
  assert.deepEqual(b.records, [{ date: "2026-12-14", what: "plate 9 × 15" }]);
});
