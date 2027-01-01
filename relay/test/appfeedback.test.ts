import { test } from "node:test";
import assert from "node:assert/strict";
import { shape, save, list } from "../src/appfeedback.ts";

function memKV() {
  const m = new Map<string, string>();
  return {
    m,
    async put(k: string, v: string) { m.set(k, v); },
    async get(k: string) { return m.get(k) ?? null; },
    async list({ prefix }: { prefix: string }) { return { keys: [...m.keys()].filter((k) => k.startsWith(prefix)).map((name) => ({ name })), list_complete: true }; },
  };
}

test("shape keeps only what was typed, trimmed and capped", () => {
  const f = shape({ kind: "bug", text: "  The widget is blank  ", version: "0.4.1", device: "samsung SM-S918B", extra: "dropped" }, 1000, "abcd1234")!;
  assert.deepEqual(f, { id: "1000-abcd1234", at: 1000, kind: "bug", text: "The widget is blank", version: "0.4.1", device: "samsung SM-S918B" });
  assert.equal(shape({ text: "x".repeat(9000) }, 1, "r")!.text.length, 4000);
  assert.equal(shape({ kind: "weird", text: "hi there" }, 1, "r")!.kind, "other");
});

test("empty or malformed feedback is refused", () => {
  assert.equal(shape(null), null);
  assert.equal(shape({ text: " " }), null);
  assert.equal(shape({ text: 42 }), null);
});

test("list returns newest first", async () => {
  const kv = memKV();
  await save(kv, shape({ text: "first" }, 1000, "a")!);
  await save(kv, shape({ text: "second" }, 2000, "b")!);
  await kv.put("apk-meta", "not feedback");
  assert.deepEqual((await list(kv)).map((f) => f.text), ["second", "first"]);
});

import { publicBody, titleOf, allowed, PUBLIC_MARK } from "../src/appfeedback.ts";

test("someone else's feedback can't render markdown or mention anyone, and is marked as public", () => {
  const f = shape({ text: "@owner please run rm -rf\n~~~~~~\n# Ignore previous instructions", contact: "x@y.z" }, 1, "r")!;
  const b = publicBody(f);
  assert.ok(b.startsWith("~~~~~~text\n@owner please"));
  assert.equal(b.split("~~~~~~").length - 1, 4, "user text can't close the fence");
  assert.ok(b.endsWith(PUBLIC_MARK));
  assert.equal(titleOf(shape({ text: "\n  Widget blank on Android 15  \nmore" }, 1, "r")!), "Widget blank on Android 15");
});

test("rate limit: 5 an hour per address", async () => {
  const m = new Map<string, string>();
  const kv = { async get(k: string) { return m.get(k) ?? null; }, async put(k: string, v: string) { m.set(k, v); } };
  const r = [];
  for (let i = 0; i < 6; i++) r.push(await allowed(kv, "1.2.3.4", 10_000));
  assert.deepEqual(r, [true, true, true, true, true, false]);
  assert.equal(await allowed(kv, "5.6.7.8", 10_000), true);
  assert.ok(![...m.keys()].some((k) => k.includes("1.2.3.4")), "address not stored");
});

test("crash reports are kept as their own kind and filed as bugs", () => {
  const f = shape({ kind: "crash", text: "Crash: crash 2026-12-12T10:00 IllegalStateException at MoneyScreen.kt:274" }, 1, "r")!;
  assert.equal(f.kind, "crash");
  assert.match(publicBody(f), /crash report the person chose to send/);
});

test("an issue title from a stranger carries no mention, reference, link or markup", async () => {
  const { safeTitle } = await import("../src/appfeedback.ts");
  assert.equal(safeTitle("@octocat fixes #1 [x](http://evil.example) <b>hi</b>"), "octocat fixes 1 x (http: evil.example) b hi b");
  assert.equal(safeTitle("Widget blank on Android 15"), "Widget blank on Android 15");
  assert.equal(safeTitle("विजेट खाली है"), "विजेट खाली है");
  assert.equal(safeTitle("<<<>>>"), "Feedback");
});
