#!/usr/bin/env node
// Creates a GitHub Release on the PRIVATE repo with an APK and its SHA256SUMS.txt.
//   node tools/gh-release.mjs <version> <apk>
// Refuses to run unless GitHub says the repo is private: releases on a private repo are only
// visible to people with access. Never use this on a public repo; public releases come from the
// public export's own workflow, and only with the owner's explicit go-ahead.
import { readFileSync, existsSync } from "node:fs";
import { homedir } from "node:os";
import { createHash } from "node:crypto";
import { basename } from "node:path";

const REPO = process.env.LYFRA_PRIVATE_REPO || "<owner>/<private-repo>";
const [version, apk] = process.argv.slice(2);
if (!/^\d+\.\d+\.\d+$/.test(version || "") || !apk || !existsSync(apk)) {
  console.error("usage: node tools/gh-release.mjs <x.y.z> <path/to.apk>"); process.exit(2);
}
const TOKEN = readFileSync(`${homedir()}/.git-credentials`, "utf8").split("\n").find((l) => l.includes("github.com"))?.match(/:\/\/[^:]*:([^@]+)@/)?.[1];
if (!TOKEN) throw new Error("No GitHub credential in ~/.git-credentials");
const H = { authorization: `Bearer ${TOKEN}`, accept: "application/vnd.github+json", "user-agent": "lyfra-dev" };

async function api(url, opts = {}) {
  const r = await fetch(url.startsWith("http") ? url : `https://api.github.com/repos/${REPO}${url}`, { ...opts, headers: { ...H, ...(opts.headers || {}) } });
  const text = await r.text();
  if (!r.ok) throw new Error(`GitHub ${r.status}: ${text.slice(0, 300)}`);
  return text ? JSON.parse(text) : {};
}

const repo = await api("");
if (repo.private !== true || repo.visibility !== "private") {
  console.error(`Refusing: ${REPO} is not private (visibility: ${repo.visibility}).`); process.exit(1);
}
const tag = `v${version}`;
const existing = await fetch(`https://api.github.com/repos/${REPO}/releases/tags/${tag}`, { headers: H });
if (existing.ok) { console.error(`Release ${tag} already exists.`); process.exit(1); }

const bytes = readFileSync(apk);
const name = `lyfra-${tag}.apk`;
const sums = `${createHash("sha256").update(bytes).digest("hex")}  ${name}\n`;
const rel = await api("/releases", { method: "POST", headers: { "content-type": "application/json" },
  body: JSON.stringify({ tag_name: tag, target_commitish: "main", name: `Lyfra ${version}`, body: `Private build ${version}. Repo is private: only people with access can see this release.`, draft: false, prerelease: false }) });
const up = rel.upload_url.replace(/\{.*\}$/, "");
await api(`${up}?name=${encodeURIComponent(name)}`, { method: "POST", headers: { "content-type": "application/vnd.android.package-archive" }, body: bytes });
await api(`${up}?name=SHA256SUMS.txt`, { method: "POST", headers: { "content-type": "text/plain" }, body: sums });
console.log(`Created private release ${tag} on ${REPO} with ${name} (${basename(apk)}) and SHA256SUMS.txt`);
