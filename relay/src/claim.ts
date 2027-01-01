/**
 * First-connect claim: a relay deployed WITHOUT a DEVICE_TOKEN secret belongs to the first phone that
 * connects to /live with a long random token (the app's "Generate token"). From then on only that
 * token is the device token, and the connector key the phone shows is the key for the AI. This removes
 * the "generate two secrets in a terminal" step from setting up a relay.
 *
 * What is kept (KV key "claim"): SHA-256 of the device token, SHA-256 of its connector key, and a random
 * signing secret for OAuth tokens. No token is stored in a readable form, and nothing about the user.
 *
 * A relay with DEVICE_TOKEN set never uses any of this. CLAIM = "off" disables claiming.
 * To hand the relay to another phone: delete the KV key "claim" (or set DEVICE_TOKEN).
 */
import { phoneConnectorKey } from "./connector.ts";

export type Claim = { device: string; connector: string; signing: string; at: number };
type Store = { get(key: string): Promise<string | null>; put(key: string, value: string): Promise<void> };

const enc = new TextEncoder();
const hex = (b: Uint8Array) => [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
export async function sha256Hex(s: string): Promise<string> { return hex(new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(s)))); }

/** Only a token as strong as the app generates (32 random bytes, hex) may claim a relay. */
export const claimable = (token: string | null | undefined): token is string => !!token && /^[0-9a-f]{64}$/.test(token);

export async function readClaim(kv: Store): Promise<Claim | null> {
  const raw = await kv.get("claim");
  if (!raw) return null;
  try {
    const c = JSON.parse(raw) as Claim;
    return c && typeof c.device === "string" && typeof c.connector === "string" && typeof c.signing === "string" ? c : null;
  } catch { return null; }
}

/** Records the claim and returns it. The caller has already checked that none exists. */
export async function makeClaim(kv: Store, token: string): Promise<Claim> {
  const signing = hex(crypto.getRandomValues(new Uint8Array(32)));
  const c: Claim = { device: await sha256Hex(token), connector: await sha256Hex(await phoneConnectorKey(token)), signing, at: Date.now() };
  await kv.put("claim", JSON.stringify(c));
  return c;
}
