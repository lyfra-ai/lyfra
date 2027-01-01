const enc = new TextEncoder();
const hex = (b: Uint8Array) => [...b].map((x) => x.toString(16).padStart(2, "0")).join("");

/**
 * The connector key the phone shows in its setup screen (copy / QR): HMAC-SHA256(DEVICE_TOKEN, "lyfra-connector-v1"), hex.
 * Nothing extra is stored: whoever holds the device token can already act as the phone, and changing the token changes this key.
 */
export async function phoneConnectorKey(deviceToken: string): Promise<string> {
  const k = await crypto.subtle.importKey("raw", enc.encode(deviceToken), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return hex(new Uint8Array(await crypto.subtle.sign("HMAC", k, enc.encode("lyfra-connector-v1"))));
}
