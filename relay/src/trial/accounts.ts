/**
 * Accounts on the trial relay, with nothing secret stored.
 *
 * A phone joins with a token it generated itself. Its account id is a hash of the connector key that
 * token gives (see connector.ts), so the token and the key both lead to the same slot, nobody without one
 * of them reaches it, and neither is ever stored. Nobody's data
 * is stored here either: the relay forwards each question to that one phone, which answers from its
 * own database.
 *
 * Each account is a free trial: it works for TRIAL_DAYS after its first connect and is refused after.
 */
import { phoneConnectorKey } from "../connector.ts";

const enc = new TextEncoder();
const hex = (b: ArrayBuffer | Uint8Array) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
const B32 = "abcdefghijklmnopqrstuvwxyz234567";

/** Compare secrets without leaking content or length: hash both, then compare every byte. */
export async function same(a: string | null | undefined, b: string | null | undefined): Promise<boolean> {
  if (!a || !b) return false;
  const [x, y] = await Promise.all([a, b].map(async (s) => new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(s)))));
  let d = 0;
  for (let i = 0; i < x.length; i++) d |= x[i] ^ y[i];
  return d === 0;
}
function b32(r: Uint8Array): string {
  let bits = 0, val = 0, out = "";
  for (const b of r) { val = (val << 8) | b; bits += 8; while (bits >= 5) { out += B32[(val >>> (bits - 5)) & 31]; bits -= 5; } }
  return bits ? out + B32[(val << (5 - bits)) & 31] : out;
}

export const ACCOUNT_ID = /^[a-z2-7]{26}$/;

export function revokedSet(list: string | undefined): Set<string> {
  return new Set((list ?? "").split(",").map((s) => s.trim()).filter(Boolean));
}

/** The account a connector key (64 hex) belongs to, or null if it isn't one. */
export async function accountIdOfKey(key: string | null | undefined): Promise<string | null> {
  if (!key || !/^[0-9a-f]{64}$/.test(key)) return null;
  return b32(new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode("lyfra-trial|" + key))).slice(0, 16));
}
/** The account a self-generated device token belongs to, or null if it isn't a usable token. */
export async function accountIdOf(token: string | null | undefined): Promise<string | null> {
  if (!token || !/^[\x21-\x7e]{32,200}$/.test(token)) return null;
  return accountIdOfKey(await phoneConnectorKey(token));
}
export async function sha256hex(s: string): Promise<string> {
  return hex(await crypto.subtle.digest("SHA-256", enc.encode(s)));
}

export const DAY = 86_400_000;
export type Trial = { state: "active" | "ended"; joined: number; ends: number; daysLeft: number };
/** Where an account that joined at [joined] stands at [now]. The clock is the relay's; the phone can't move it. */
export function trialOf(joined: number, days: number, now = Date.now()): Trial {
  const ends = joined + days * DAY;
  return { state: now < ends ? "active" : "ended", joined, ends, daysLeft: Math.max(0, Math.ceil((ends - now) / DAY)) };
}
export function trialDays(v: string | undefined): number {
  const n = Number(v);
  return Number.isFinite(n) && n >= 1 && n <= 90 ? Math.floor(n) : 14;
}
