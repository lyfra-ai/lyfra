# Where your data lives and who can see it

This is what the code does today, not a goal. If you find a place where it's wrong, please report it (see [SECURITY.md](../SECURITY.md)).

## 1. On the phone: encrypted at rest

| What | Where | Protection |
|---|---|---|
| Everything Lyfra collects and everything your assistant saves: health, sleep, heart, transactions parsed from SMS, notifications, calendar, screen time, raw location fixes, places and drives, food log, workouts, body, journal, tasks, goals, reminders, mood | Room database `lyfra.db` | **SQLCipher** (AES-256) with a random 32-byte key |
| Chat tab photos you leave for the assistant (shrunk to 1280 px) | App-private `files/inbox/` | **EncryptedFile** (AES-256-GCM), key in the **Android Keystore**; messages themselves are in `lyfra.db`. A photo crosses the relay (memory only) only when the assistant calls `get_inbox` |
| Health file: report pages you upload (photos or PDFs, rendered to page images on the phone) | App-private `files/records/` | **EncryptedFile** (AES-256-GCM), its own key in the **Android Keystore**; profile, summaries and values are in `lyfra.db`. A page crosses the relay (memory only) only when the assistant calls `get_health_record`. Reports show your name and lab details as printed |
| Scale screenshots: screenshots whose file name names your scale app (Settings → Scale screenshots) | App-private `files/inbox/` | **EncryptedFile** (AES-256-GCM), Keystore key. Copied only from matching screenshots; the gallery original is never changed. The copy crosses the relay (memory only) when the assistant opens it from the Chat inbox, and is deleted once it has been handled. Health Connect weigh-ins are imported into the Body log on the phone |
| Notification actions (Settings → Using your notifications): bill reminders → tasks, food delivery → "what did you eat?", deliveries/trips → widget, keep-in-touch messages | Todo table / app prefs (`lyfra_notif_actions`) | Parsed on the phone from notifications already being read; nothing new leaves the phone except the bill task (in the todo mirror like any task) and your typed food answer (Chat inbox). Keep-in-touch matches stay on the phone. `get_notification_digest` returns counts and parsed fields only, never notification text |
| Automations (rules the assistant sets, run by the phone) | `lyfra.db` | SQLCipher |
| Keep in touch: people you pick (name, number) and how often you want to talk | `lyfra.db` | SQLCipher; last call is read from the call log on the phone. The assistant only gets initials and day counts |
| The assistant's working copy (anonymised; see 3) | `mirror.db` | SQLCipher, same key |
| That database key, the relay token, places you named with `set_place` (coordinates) | `lyfra_secrets` | **EncryptedSharedPreferences**, wrapped by an AES-256-GCM key in the **Android Keystore** (never leaves the secure hardware) |
| Small settings and UI state: widget messages from the assistant (today only), copies of the assistant's notifications (2 days, so they can be corrected), wind-down settings, training split, last update result | App-private SharedPreferences | Android app sandbox (other apps can't read it), **not** additionally encrypted |
| Backups you make in Settings → Backup | A file you choose | Encrypted with your passphrase |

`android:allowBackup="false"`: Android's cloud backup never copies the app's data.

Raw SMS text is never stored or sent: only the parsed amount, payee, bank and category.

## 2. The relay: authenticated, stores nothing about you

The relay is a Cloudflare **Worker** with one **Durable Object** that holds the phone's WebSocket (not a Cloudflare Tunnel: nothing on the phone is exposed to the internet; the phone dials out).

- **The phone** connects to `/live` with `Authorization: Bearer <DEVICE_TOKEN>`.
- **Your assistant** connects to `/mcp/<key>`. The key is a 256-bit secret. The relay compares SHA-256 hashes in constant time. Limited keys (`MCP_KEYS`) are stored only as hashes, with scopes and read-only/notify flags the relay enforces.
- **App updates:** uploading needs `DEPLOY_TOKEN`; downloading needs `DEVICE_TOKEN`. Android also refuses any APK not signed with the app's own key.
- Every other path returns the same 404.

What the relay **stores**:
- the time the phone last connected;
- the times and close codes of recent link drops (for "why does it disconnect");
- the latest app build (the APK file, no personal data).

It has **no database** (D1 was deleted), and Workers logs are switched off (`observability.enabled = false`). The code doesn't log request bodies.

## 3. What Cloudflare can see in transit

TLS from the phone and from your assistant **terminates at Cloudflare**. Inside the Worker, the questions and the phone's answers are plaintext in memory while they pass through. So:

- **Cloudflare (the company) could technically read them** in transit, as with any service you run on Cloudflare. Nothing is written to disk by Lyfra.
- **What crosses the relay is already reduced on the phone:**
  - your name and e-mail addresses are removed;
  - other people's names become initials;
  - locations are labels ("home", "office"), never coordinates; outside known places only a coarse "about 12 km NE of home" (worked out on the phone, rounded to 5 km beyond 10 km);
  - weather uses your area rounded to about 10 km;
  - notification text is only included for apps you set to "Title + text".
- **Your assistant's provider** (e.g. Anthropic for Claude) sees the answers it asked for, under its own privacy terms.

**Not done today:** end-to-end encryption between the phone and the assistant. MCP clients can't decrypt app-level ciphertext, so the relay has to hand them readable answers. If you need Cloudflare out of the path entirely, run the relay somewhere you control (it's a standard Worker), or keep the live link off.

## 4. In one line per hop

```
Phone (SQLCipher + Keystore) ──TLS──▶ Cloudflare Worker (memory only, auth required, no logs) ──TLS──▶ Your assistant (its own terms)
```
