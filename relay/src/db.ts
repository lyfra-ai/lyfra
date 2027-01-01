/** Minimal async SQL interface so the same tools run on D1 (Worker) and node:sqlite (stdio/tests). */
export interface Db {
  all<T = Record<string, unknown>>(sql: string, ...params: unknown[]): Promise<T[]>;
  first<T = Record<string, unknown>>(sql: string, ...params: unknown[]): Promise<T | null>;
  /** Runs statements atomically. */
  batch(statements: { sql: string; params: unknown[] }[]): Promise<void>;
}

export class D1Db implements Db {
  constructor(private d1: D1Database) {}
  async all<T>(sql: string, ...params: unknown[]): Promise<T[]> {
    const r = await this.d1.prepare(sql).bind(...params).all<T>();
    return r.results ?? [];
  }
  async first<T>(sql: string, ...params: unknown[]): Promise<T | null> {
    return (await this.d1.prepare(sql).bind(...params).first<T>()) ?? null;
  }
  async batch(statements: { sql: string; params: unknown[] }[]): Promise<void> {
    for (let i = 0; i < statements.length; i += 80) {
      await this.d1.batch(statements.slice(i, i + 80).map((s) => this.d1.prepare(s.sql).bind(...s.params)));
    }
  }
}

/** Runs one read-only query on the phone and returns its rows (throws if the phone can't answer). */
export type PhoneQuery = (sql: string, params: unknown[]) => Promise<Record<string, unknown>[]>;

/** Tables Claude writes. In live mode they live on the phone; D1 copies are only a legacy fallback. */
export const PHONE_TABLES = ["intake", "goal", "note", "spend_label", "workout_log", "manual_spend", "txn_edit", "body_log", "todo"];
const PHONE_TABLE_RX = new RegExp(`\\b(${PHONE_TABLES.join("|")})\\b`, "i");

/** Runs write statements on the phone (or queues them until it reconnects). */
export type PhoneExec = (statements: { sql: string; params: unknown[] }[]) => Promise<"delivered" | "queued" | "offline" | "failed" | "timeout">;

/** Thrown when the phone can't be reached; the tool call fails with this message. */
export const PHONE_OFFLINE = "Your phone isn't connected to Lyfra right now (no internet, or the app was stopped). Nothing is stored in the cloud, so try again once the phone is online.";

/** The phone got the change over a live connection but didn't confirm in time: it was probably saved. */
export const PHONE_UNCONFIRMED = "The phone is connected and received this, but didn't confirm within 20 s, so it was probably saved. Check (e.g. get_intake / todo_list) before retrying; never tell the user it failed without checking.";
/** A read reached the phone but it was slow to answer. */
export const PHONE_SLOW = "The phone is connected but didn't answer in time (it may be rebuilding its copy). Try again in a moment.";

export class PhoneUnconfirmed extends Error { constructor() { super(PHONE_UNCONFIRMED); } }

/**
 * Reads and writes go to the phone over its live link; nothing is stored in the cloud. [d1] is only
 * used by local tools (tests, the stdio server over a SQLite file).
 */
export class RoutedDb implements Db {
  offline = false;
  queued = false;
  constructor(private d1: Db | null, private phone: PhoneQuery | null, private phoneExec: PhoneExec | null = null) {}
  async all<T>(sql: string, ...params: unknown[]): Promise<T[]> {
    if (this.phone != null && !this.offline) {
      try { return (await this.phone(sql, params)) as T[]; }
      catch (e) {
        if (!(e instanceof Error && /offline|timeout|50\d/.test(e.message))) throw e; // a real SQL error, not connectivity
        if (/timeout/.test(e.message)) throw new Error(PHONE_SLOW);   // connected, just slow: not "offline"
        this.offline = true;
      }
    }
    if (!this.d1) throw new Error(PHONE_OFFLINE);
    return this.d1.all<T>(sql, ...params);
  }
  async first<T>(sql: string, ...params: unknown[]): Promise<T | null> {
    return (await this.all<T>(sql, ...params))[0] ?? null;
  }
  async batch(statements: { sql: string; params: unknown[] }[]) {
    if (this.phoneExec && statements.length && statements.every((s) => PHONE_TABLE_RX.test(s.sql))) {
      const r = await this.phoneExec(statements);
      if (r === "queued") this.queued = true;
      if (r === "offline") throw new Error(PHONE_OFFLINE);
      if (r === "timeout") throw new PhoneUnconfirmed();
      if (r === "failed") throw new Error("The phone couldn't save that (it rejected the change). Nothing was changed.");
      return;
    }
    if (!this.d1) throw new Error(PHONE_OFFLINE);
    return this.d1.batch(statements);
  }
}

/** Shown with any tool answer that had to come from the cloud cache. */
export const OFFLINE_NOTE =
  "Note: the phone didn't answer (offline or asleep), so this comes from the cloud cache, which only holds daily summaries " +
  "(sleep, steps, heart, calls, time at home/office, phone use) and the food log. Transactions, calendar, notifications, screen time " +
  "and places live only on the phone: say so rather than reporting zero, and suggest trying again when the phone is online.";
