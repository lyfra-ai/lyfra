/** The request body as text, or null if it is longer than [max] bytes. Stops reading at the cap, whatever Content-Length says. */
export async function readCapped(req: Request, max: number): Promise<string | null> {
  if (Number(req.headers.get("content-length") ?? 0) > max) return null;
  const reader = req.body?.getReader();
  if (!reader) return "";
  const chunks: Uint8Array[] = [];
  let n = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    n += value.byteLength;
    if (n > max) { await reader.cancel().catch(() => {}); return null; }
    chunks.push(value);
  }
  const all = new Uint8Array(n);
  let o = 0;
  for (const c of chunks) { all.set(c, o); o += c.byteLength; }
  return new TextDecoder().decode(all);
}
/** JSON from a capped body: undefined if too long, null if not JSON. */
export async function jsonCapped(req: Request, max: number): Promise<unknown | undefined> {
  const t = await readCapped(req, max);
  if (t === null) return undefined;
  try { return JSON.parse(t); } catch { return null; }
}
