/**
 * Local MCP server over stdio, reading a SQLite file with the relay schema (spec 7: test tools in
 * Claude Code / MCP Inspector before deploying). Usage:
 *   npm run stdio -- ./lyfra.sqlite
 * Get a copy of the deployed data with: npx wrangler d1 export lyfra --remote --output dump.sql
 * then: sqlite3 lyfra.sqlite < dump.sql
 */
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { readdirSync, readFileSync } from "node:fs";
import { createServer } from "./mcp/server.ts";
import { NodeDb } from "./sqlite-node.ts";

const path = process.argv[2] ?? "lyfra.sqlite";
const db = NodeDb.open(path);
for (const f of readdirSync(new URL("../migrations/", import.meta.url)).filter((x) => x.endsWith(".sql")).sort())
    db.sqlite.exec(readFileSync(new URL(`../migrations/${f}`, import.meta.url), "utf8"));
await createServer(db).connect(new StdioServerTransport());
