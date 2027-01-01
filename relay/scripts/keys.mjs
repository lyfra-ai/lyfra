#!/usr/bin/env node
// Connection keys for the Lyfra relay. Each key gets its own permissions, enforced by the relay.
//   node scripts/keys.mjs list
//   node scripts/keys.mjs create <name> [--scopes a,b,c] [--read-only] [--notify]
//   node scripts/keys.mjs revoke <name>
// Secrets stay in .keys.json (owner-only, git-ignored); Cloudflare gets only their SHA-256 hashes (MCP_KEYS).
import { createHash, randomBytes } from "node:crypto";
import { existsSync, readFileSync, writeFileSync, chmodSync } from "node:fs";
import { execFileSync } from "node:child_process";

const FILE = new URL("../.keys.json", import.meta.url);
const load = () => (existsSync(FILE) ? JSON.parse(readFileSync(FILE, "utf8")) : { keys: [] });
const save = (d) => { writeFileSync(FILE, JSON.stringify(d, null, 2)); chmodSync(FILE, 0o600); };
const push = (d) => {
  const spec = d.keys.map(({ name, secret, scopes, readOnly, notify }) => ({ name, hash: createHash("sha256").update(secret).digest("hex"), scopes, readOnly, notify }));
  execFileSync("npx", ["wrangler", "secret", "put", "MCP_KEYS"], { input: JSON.stringify(spec), stdio: ["pipe", "ignore", "inherit"] });
};

const [cmd, name, ...rest] = process.argv.slice(2);
const flag = (f) => rest.includes(f);
const opt = (f) => { const i = rest.indexOf(f); return i >= 0 ? rest[i + 1] : undefined; };
const d = load();
if (cmd === "list") {
  for (const k of d.keys) console.log(`${k.name}: scopes=${k.scopes?.join(",") ?? "all"} readOnly=${!!k.readOnly} notify=${!!k.notify} created=${k.created}`);
} else if (cmd === "create" && name) {
  if (name === "full" || name === "phone-connector" || name.startsWith("acct:")) { console.error(`"${name}" is a reserved name: pick another.`); process.exit(2); }
  d.keys = d.keys.filter((k) => k.name !== name);
  d.keys.push({ name, secret: randomBytes(32).toString("hex"), scopes: opt("--scopes")?.split(","), readOnly: flag("--read-only"), notify: flag("--notify"), created: new Date().toISOString() });
  save(d); push(d);
  console.log(`Key "${name}" created. Its connector URL is in .keys.json (keep it private).`);
} else if (cmd === "revoke" && name) {
  d.keys = d.keys.filter((k) => k.name !== name); save(d); push(d);
  console.log(`Key "${name}" revoked.`);
} else {
  console.log("usage: keys.mjs list | create <name> [--scopes a,b] [--read-only] [--notify] | revoke <name>");
}
