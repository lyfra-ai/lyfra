/**
 * Feedback written in the app's Feedback page. Stored in the relay's KV (Cloudflare), one entry per
 * message, so the developer's machine can list it. Only what the person typed plus app version and
 * phone model; nothing else from the phone.
 */
export type AppFeedback = { id: string; at: number; kind: "bug" | "idea" | "other" | "crash"; text: string; contact?: string; version?: string; device?: string };

const KINDS = new Set(["bug", "idea", "other", "crash"]);
const clip = (v: unknown, n: number) => (typeof v === "string" ? v.trim().slice(0, n) : "");

/** Validates and shapes an incoming report; null if it's empty or malformed. */
export function shape(body: unknown, now = Date.now(), rand = crypto.randomUUID().slice(0, 8)): AppFeedback | null {
  if (!body || typeof body !== "object") return null;
  const b = body as Record<string, unknown>;
  const text = clip(b.text, 4000);
  if (text.length < 2) return null;
  const kind = (KINDS.has(String(b.kind)) ? b.kind : "other") as AppFeedback["kind"];
  const out: AppFeedback = { id: `${now}-${rand}`, at: now, kind, text };
  const contact = clip(b.contact, 200); if (contact) out.contact = contact;
  const version = clip(b.version, 40); if (version) out.version = version;
  const device = clip(b.device, 80); if (device) out.device = device;
  return out;
}

type KV = { put(k: string, v: string, o?: { metadata?: unknown }): Promise<void>; list(o: { prefix: string; cursor?: string }): Promise<{ keys: { name: string }[]; list_complete: boolean; cursor?: string }>; get(k: string): Promise<string | null> };

export async function save(kv: KV, f: AppFeedback): Promise<void> {
  await kv.put(`feedback:${f.id}`, JSON.stringify(f));
}

/** Newest first. */
export async function list(kv: KV, limit = 200): Promise<AppFeedback[]> {
  const names: string[] = [];
  let cursor: string | undefined;
  do {
    const page = await kv.list({ prefix: "feedback:", cursor });
    names.push(...page.keys.map((k) => k.name));
    cursor = page.list_complete ? undefined : page.cursor;
  } while (cursor);
  const recent = names.sort().reverse().slice(0, limit);
  const rows = await Promise.all(recent.map((n) => kv.get(n)));
  return rows.flatMap((r) => (r ? [JSON.parse(r) as AppFeedback] : []));
}

// ---------- To GitHub: an issue in the feedback repo ----------
export const PUBLIC_MARK = "<!-- lyfra-app-feedback -->";
const TYPE = { bug: "bug", idea: "feature", other: "feedback", crash: "bug" } as const;

export function titleOf(f: AppFeedback): string {
  const first = f.text.split("\n").find((l) => l.trim())?.trim() ?? "Feedback";
  return first.length > 70 ? `${first.slice(0, 67)}…` : first;
}

/**
 * Feedback from anyone else: the text goes inside a code fence, so nothing in it renders as markdown,
 * links or @mentions. The marker tells the developer's tools not to act on it unless the owner approves it.
 */
/** Version and phone model sit outside the code fence, so only harmless characters get through (no @mentions, links or markup). */
/** An issue title from a stranger's text: letters, digits and plain punctuation only, so no @mention, #reference, link or markup survives. */
export const safeTitle = (s: string) => s.replace(/[^\p{L}\p{M}\p{N} .,'()+:?!-]/gu, " ").replace(/\s+/g, " ").trim().slice(0, 70) || "Feedback";
const plain = (s: string | undefined) => (s ?? "").replace(/[^A-Za-z0-9 ._()+-]/g, "").slice(0, 80);

export function publicBody(f: AppFeedback): string {
  const fence = "~~~~~~";
  const safe = (s: string) => s.replaceAll(fence, "~ ~ ~");
  return [
    `${fence}text`, safe(f.text), fence,
    f.contact ? `\n**Contact:**\n${fence}text\n${safe(f.contact)}\n${fence}` : "",
    `\nApp ${plain(f.version) || "?"} · ${plain(f.device) || "unknown phone"} · ${f.kind === "crash" ? "crash report the person chose to send" : "sent from the Lyfra Feedback page"}`,
    `\n${PUBLIC_MARK}`,
  ].join("\n");
}

type GhEnv = { GITHUB_TOKEN?: string; FEEDBACK_REPO?: string; FEEDBACK_SIGNING_KEY?: string };

export async function fileToGitHub(env: GhEnv, f: AppFeedback, owner: boolean, fileSigned: (r: { type: "bug" | "feature" | "feedback"; title: string; details: string }) => Promise<{ number: number }>): Promise<number> {
  if (owner) return (await fileSigned({ type: TYPE[f.kind], title: titleOf(f), details: f.text })).number;
  if (!env.GITHUB_TOKEN || !env.FEEDBACK_REPO) throw new Error("feedback repo not set up");
  const res = await fetch(`https://api.github.com/repos/${env.FEEDBACK_REPO}/issues`, {
    method: "POST",
    headers: {
      authorization: `Bearer ${env.GITHUB_TOKEN}`, accept: "application/vnd.github+json", "user-agent": "lyfra-relay",
      "x-github-api-version": "2022-11-28", "content-type": "application/json",
    },
    body: JSON.stringify({ title: `[${TYPE[f.kind]}] ${safeTitle(titleOf(f))}`, body: publicBody(f), labels: [TYPE[f.kind], "from-app", ...(f.kind === "crash" ? ["crash"] : [])] }),
  });
  if (!res.ok) throw new Error(`GitHub ${res.status}`);
  return ((await res.json()) as { number: number }).number;
}

/** At most [perHour] reports an hour from one address (hashed; the address itself isn't kept), and [perDay] in all. */
export async function allowed(kv: { get(k: string): Promise<string | null>; put(k: string, v: string, o?: { expirationTtl?: number }): Promise<void> }, ip: string, now = Date.now(), perHour = 5, perDay = 200): Promise<boolean> {
  const h = [...new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(`fb|${ip}`)))].slice(0, 8).map((b) => b.toString(16).padStart(2, "0")).join("");
  const hour = Math.floor(now / 3_600_000), day = Math.floor(now / 86_400_000);
  const ipKey = `rl:fb:${h}:${hour}`, dayKey = `rl:fb:all:${day}`;
  const [a, b] = await Promise.all([kv.get(ipKey), kv.get(dayKey)]);
  if (Number(a ?? 0) >= perHour || Number(b ?? 0) >= perDay) return false;
  await Promise.all([kv.put(ipKey, String(Number(a ?? 0) + 1), { expirationTtl: 7200 }), kv.put(dayKey, String(Number(b ?? 0) + 1), { expirationTtl: 172_800 })]);
  return true;
}
