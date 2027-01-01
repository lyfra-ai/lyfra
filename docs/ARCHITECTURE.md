# Architecture

Lyfra has two parts: an **Android app** that collects and keeps your data, and a **relay** (a Cloudflare Worker) that lets an AI assistant talk to the app. All data lives on the phone.

## Android app (`android/`)

Kotlin, Jetpack Compose, Hilt, Room on SQLCipher, WorkManager.

| Module | What it does |
|---|---|
| `core:model` | Plain types and time helpers (IST, DD/MM/YYYY) |
| `core:data` | Room database (encrypted), DAOs, preferences, Keystore-backed secrets |
| `collectors:sms` | Bank/UPI SMS parser, merchant normalisation, card-bill and refund linking |
| `collectors:notifications` | Notification listener: orders, rides, payments, reminders; per-app privacy policy |
| `collectors:usage` | Screen time from UsageStats (verified against Digital Wellbeing) |
| `collectors:calendar` | Calendar events, meetings, travel |
| `collectors:health` | Health Connect: sleep, steps, heart, HRV, workouts, weight; writes food and water |
| `collectors:location` | Fused location every ~30 min, learned places (home/office), drives via car Bluetooth |
| `collectors:battery` | Battery samples, used as signals about you (bedtime, first pickup) |
| `insights` | Pattern engine (descriptive stats and correlations with stated n), recovery score, sleep regularity, monthly report |
| `rules` | Nudges with quiet hours, daily caps, cooldowns and auto-mute |
| `app` | UI, widgets, workers, the live link and the phone's copy for the AI |

**Background work:** one foreground service (live signals and the live link) and one hourly job (collectors, rules, the AI copy, weather). Nightly pattern runs while charging.

**The AI copy ("mirror"):** an anonymised, encrypted SQLite database on the phone using the relay's schema (`relay/migrations/*.sql`, bundled as app assets). Assistant queries run on a **read-only** connection; assistant writes are limited to INSERT/UPDATE on the tables it may change, then imported into the app's own database.

## Relay (`relay/`)

TypeScript, Cloudflare Workers, a Durable Object, `@modelcontextprotocol/sdk`.

- `/mcp/<key>`: MCP over Streamable HTTP (stateless). Each key has permissions enforced here (scopes, read-only, may-notify).
- `/live`: the phone's WebSocket, held by a Durable Object with hibernation. Each tool's SQL is forwarded to the phone and the answer returned; commands (notification, widget, reminders) are delivered the same way.
- `/health`: liveness.

There is **no database**. The Durable Object keeps only connection timing (last connect, drop count).

## Data flow for one question

1. You ask your assistant "how did I sleep this week?".
2. It calls `get_sleep` on your relay.
3. The tool's SQL goes over the live link to your phone, runs on the read-only AI copy, and the rows come back.
4. The tool formats the answer (people's names reduced to initials, third-party text marked untrusted) and returns it.
