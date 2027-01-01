import { test } from "node:test";
import assert from "node:assert";
import { PHONE_SLOW, PhoneUnconfirmed, RoutedDb } from "../src/db.ts";

test("a slow phone is not reported as offline", async () => {
  const db = new RoutedDb(null, async () => { throw new Error("phone timeout"); }, async () => "timeout");
  await assert.rejects(db.all("SELECT 1 FROM intake"), (e: Error) => e.message === PHONE_SLOW);
  await assert.rejects(db.batch([{ sql: "INSERT INTO intake (id) VALUES (?)", params: ["x"] }]), (e: Error) => e instanceof PhoneUnconfirmed);
});
