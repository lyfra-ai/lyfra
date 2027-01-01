/**
 * report_feedback → a GitHub issue in the private feedback repo, signed so the developer's machine
 * only acts on reports that really came through one of the owner's connector keys.
 */
export type FeedbackType = "bug" | "feature" | "feedback";
export type Report = { type: FeedbackType; title: string; details: string; tool?: string; expected?: string };
export type Filed = { url: string; number: number; deduped: boolean };

const enc = new TextEncoder();
const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");

/** HMAC-SHA256 over exactly what the developer's machine checks: type, key name, title and body. */
export async function sign(secret: string, type: string, key: string, title: string, core: string): Promise<string> {
  const k = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  return hex(await crypto.subtle.sign("HMAC", k, enc.encode(`${type}\n${key}\n${title}\n${core}`)));
}

export function body(r: Report): string {
  return [
    r.details.trim(),
    r.expected ? `\n**Expected:** ${r.expected.trim()}` : "",
    r.tool ? `\n**Tool:** \`${r.tool}\`` : "",
  ].join("");
}

export const footer = (type: string, key: string, sig: string) =>
  `\n\n---\nFiled by Claude through Lyfra (key: ${key}).\n<!-- lyfra-sig v1 ${type} ${key} ${sig} -->`;

export async function fileIssue(env: { GITHUB_TOKEN?: string; FEEDBACK_REPO?: string; FEEDBACK_SIGNING_KEY?: string }, key: string, r: Report): Promise<Filed> {
  if (!env.GITHUB_TOKEN || !env.FEEDBACK_REPO || !env.FEEDBACK_SIGNING_KEY) throw new Error("Feedback isn't set up on this relay yet (GITHUB_TOKEN missing).");
  const api = `https://api.github.com/repos/${env.FEEDBACK_REPO}`;
  const headers = {
    authorization: `Bearer ${env.GITHUB_TOKEN}`, accept: "application/vnd.github+json",
    "user-agent": "lyfra-relay", "x-github-api-version": "2022-11-28", "content-type": "application/json",
  };
  const title = `[${r.type}] ${r.title.trim()}`;
  const core = body(r);
  const signed = core + footer(r.type, key, await sign(env.FEEDBACK_SIGNING_KEY, r.type, key, title, core));
  // Same open report already filed: add to it instead of opening a duplicate.
  const open = await fetch(`${api}/issues?state=open&labels=from-claude&per_page=100`, { headers });
  if (open.ok) {
    const same = ((await open.json()) as { number: number; title: string; html_url: string }[])
      .find((i) => i.title.trim().toLowerCase() === title.toLowerCase());
    if (same) {
      const c = await fetch(`${api}/issues/${same.number}/comments`, { method: "POST", headers, body: JSON.stringify({ body: signed }) });
      if (!c.ok) throw new Error(`GitHub ${c.status}`);
      return { url: same.html_url, number: same.number, deduped: true };
    }
  }
  const res = await fetch(`${api}/issues`, { method: "POST", headers, body: JSON.stringify({ title, body: signed, labels: [r.type, "from-claude"] }) });
  if (!res.ok) throw new Error(`GitHub ${res.status}: ${(await res.text()).slice(0, 200)}`);
  const j = (await res.json()) as { html_url: string; number: number };
  return { url: j.html_url, number: j.number, deduped: false };
}
