# Lyfra relay

A small Cloudflare Worker that connects your AI assistant to the Lyfra app on your phone. **It stores nothing**: no database, no logs. Every tool call is forwarded to the phone over a live WebSocket (held by a Durable Object) and the phone answers from its own encrypted data. If the phone is offline, the tool says so.

It exposes an MCP server with 80+ tools (see `src/mcp/tools/`): reading sleep, activity, heart, recovery, training, money, calendar, screen time, places and more, and writing what the user asks (food, water, workouts, body measurements, journal, goals, spend labels, reminders, notifications, the widget note).

## Deploy (free tier, ~5 minutes)

You need [Node.js](https://nodejs.org/) (a current LTS version) and a free [Cloudflare account](https://dash.cloudflare.com/sign-up); `npm install` brings in [Wrangler](https://developers.cloudflare.com/workers/wrangler/).

```bash
cd relay
npm install
npx wrangler login                          # free Cloudflare account, opens your browser
npx wrangler kv namespace create UPDATES    # prints an id: see the note below
npx wrangler deploy                         # prints https://lyfra-relay.<you>.workers.dev
```

Before deploying, open `relay/wrangler.toml`, find the line `id = "..."` under `[[kv_namespaces]]`, and replace what is between the quotes with the id that was printed.

**Phone, straight away:** Lyfra → Settings → Your AI → AI connection → type the relay address, tap **Generate token**, then **Save & sync**. Settings shows "● Connected".

A relay deployed without secrets **belongs to the first phone that connects** with a generated token (`src/claim.ts`). From then on only that phone's token is accepted, so connect yours right after deploying. The relay keeps a hash of the token, a hash of its connector key and a random signing secret in KV (key `claim`): never the token itself, and nothing about you. To hand the relay to another phone, delete that key (`npx wrangler kv key delete claim --binding UPDATES --remote`) and connect the new phone.

**Assistant:** add a custom MCP connector with `https://lyfra-relay.<you>.workers.dev/mcp` (Claude: [claude.ai/customize/connectors](https://claude.ai/customize/connectors) → **+ Add** → **Add custom connector**; every Claude plan allows it, Free allows one), choose OAuth, and on the sign-in page paste the key from **Copy key** in the app. Clients without OAuth can use the whole **Copy link** (`/mcp/<key>`). Then ask things like "How did I sleep this week vs last?" or "Log this lunch" with a photo.

### Setting the secrets yourself (optional)

If you'd rather not use first-connect claiming, set the device token before the phone connects, and add `CLAIM = "off"` under `[vars]` in `wrangler.toml`:

```bash
openssl rand -hex 32 | npx wrangler secret put DEVICE_TOKEN   # then paste the same value in the app instead of Generate token
openssl rand -hex 32 | npx wrangler secret put MCP_SECRET     # optional: a master key, needed for limited keys (below)
```

## Connection keys

`MCP_SECRET` (optional, see above) is the full-access key. For anything else (a scheduled check-in, a second assistant) create a limited key; its permissions are enforced by the relay, not by the URL:

```bash
node scripts/keys.mjs create checkin --scopes overview,health,phone,food,goals,nudges,status --read-only --notify
node scripts/keys.mjs list
node scripts/keys.mjs revoke checkin
```

`--read-only` hides every tool that changes data; `--notify` still lets the key send notifications and write the widget note. Cloudflare only gets SHA-256 hashes of these keys (secret `MCP_KEYS`); the keys themselves stay in `.keys.json` on your machine (git-ignored). Adding `?scopes=` to a URL can only narrow a key's access, never widen it.

Treat connector URLs like passwords.

## Local development

```bash
npm test                                  # every tool via a real MCP client against seeded SQLite
npx wrangler dev --port 8790              # needs .dev.vars with DEVICE_TOKEN / MCP_SECRET
npm run stdio -- ./lyfra.sqlite        # stdio MCP server over a SQLite file (MCP Inspector, Claude Code)
```

To test the phone against a local relay: `adb reverse tcp:8790 tcp:8790` and relay URL `http://127.0.0.1:8790` (plain HTTP is allowed only for localhost).

`migrations/*.sql` define the schema of the phone's AI copy; the Android app bundles them as assets (`android/app/src/main/assets/mirror/`). When you add one, copy it there too.

## Endpoints

| Path | Auth | Purpose |
|---|---|---|
| `POST /mcp` | OAuth bearer token | MCP Streamable HTTP, stateless JSON responses |
| `POST /mcp/<key>` | key in path | the same, for clients without OAuth |
| `/.well-known/oauth-*`, `/register`, `/authorize`, `/token` | — | OAuth 2.1 with PKCE and dynamic registration; codes, client ids and tokens are signed, nothing is stored except used-code hashes for 10 min. Rotating `MCP_SECRET` signs every client out; removing a limited key ends its tokens |
| `GET /live` (WebSocket) | `Authorization: Bearer DEVICE_TOKEN` | the phone's live link: queries and commands in, answers out |
| `GET /health` | none | liveness |

Everything else returns the same 404.

## The trial relay (`src/trial`)

A second, separate Worker for the app's "Try free for 2 weeks". It reuses this relay's AI tools, phone link
and sign-in, and differs where it must because strangers share it:

- Any phone joins with a token it generates itself. The account is a hash of the connector key that token gives; nothing secret is stored, and one small record is written per account.
- Each account works for 14 days from its first connect (`TRIAL_DAYS`), counted on the relay. After that its
  phone link, connector key, AI sign-in and existing AI tokens are refused. A new token starts a new trial;
  the brakes on that are 10 new trials per network per hour and `NEW_ACCOUNTS_PER_DAY` over everyone.
- A key or token only ever reaches its own account's phone. `test/trial.test.ts` checks this.
- Limits: `DAILY_REQUESTS` per account per day, 15 minutes a day of waiting on a slow phone per account, optional
  `MAX_ACCOUNTS`, and `TRIAL = "off"` closes everything at once. All of them are counted in one Durable Object
  (`Gate`), so a burst of requests can't slip past them, and an offline phone is reported at once instead of waited for.
- What code can't stop: anyone can send requests until a free Cloudflare plan's daily request limit is used up.
  If that happens, put the Worker behind your own domain and add a Cloudflare rate-limiting rule.
- It has no app-update endpoints at all.
- `POST /feedback` takes the app's Feedback page reports and files them as GitHub issues. Titles are reduced to plain
  words, the text sits in a code fence, and contact details are kept on the relay instead of in the issue.
- It stores no personal data, but every question and answer passes through it in readable form. Whoever
  runs it must say so to the people using it; the app does, before a trial starts.

Deploy it on its own Cloudflare account, never beside a personal relay:

```bash
npx wrangler login
npx wrangler kv namespace create UPDATES -c wrangler.trial.toml   # put the id in wrangler.trial.toml
npx wrangler secret put SHARED_SECRET -c wrangler.trial.toml      # 64+ random characters
npx wrangler secret put DEPLOY_TOKEN -c wrangler.trial.toml       # your admin token
npx wrangler deploy -c wrangler.trial.toml
```
