import { DatabaseSync } from "node:sqlite";
import type { Db } from "./db.ts";

/** node:sqlite adapter for the stdio server and tests. */
export class NodeDb implements Db {
  constructor(public sqlite: DatabaseSync) {}
  static open(path = ":memory:") { return new NodeDb(new DatabaseSync(path)); }
  async all<T>(sql: string, ...params: unknown[]): Promise<T[]> { return this.sqlite.prepare(sql).all(...(params as never[])) as T[]; }
  async first<T>(sql: string, ...params: unknown[]): Promise<T | null> { return (this.sqlite.prepare(sql).get(...(params as never[])) as T) ?? null; }
  async batch(statements: { sql: string; params: unknown[] }[]): Promise<void> {
    this.sqlite.exec("BEGIN");
    try { for (const s of statements) this.sqlite.prepare(s.sql).run(...(s.params as never[])); this.sqlite.exec("COMMIT"); }
    catch (e) { this.sqlite.exec("ROLLBACK"); throw e; }
  }
}
