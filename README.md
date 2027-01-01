<div align="center">

# Lyfra

**Your life, seen by your AI. Kept on your phone.**

Lyfra connects your AI to your phone, so it can see your health, money, calendar and habits, and help you through your day. Ask how you slept, where your money went, or whether you're on track at the gym. Everything stays encrypted on your phone, and a small relay you run yourself passes questions through without storing anything.

![License: AGPL v3](https://img.shields.io/badge/license-AGPL--3.0-blue) ![Platform: Android 10+](https://img.shields.io/badge/platform-Android%2010%2B-3ddc84) ![Status: public beta](https://img.shields.io/badge/status-public%20beta-orange) ![MCP](https://img.shields.io/badge/MCP-80%2B%20tools-7c3aed) [![Buy me a coffee](https://img.shields.io/badge/Buy%20me%20a%20coffee-FFDD00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/shubhang)

</div>

---

> "How did I sleep this week compared to what I spent?"
> "Log this lunch." *(photo)*
> "Keep my food-delivery spend under ₹4,000 this month."
> "You've been sitting since 11. Walk before your 3 pm call?" *(your assistant, on your home screen)*

Fitness, money and calendar apps each know a slice of your life, and none of them talk to your AI. Lyfra gives your assistant the whole picture, without sending your life to someone else's server.

## What it does

### Your day at a glance
Today's sleep, steps, spend and screen time as rings, then places and drives, meetings, calls and food on one page. The same rings sit on a home-screen widget, with a note your AI writes to it.

<table><tr><td valign="top"><img src="docs/screenshots/app-today.jpg" width="230" alt="Today screen"></td><td valign="top"><img src="docs/screenshots/focus/widget-today.png" width="400" alt="Widget with rings, one reminder and notes from your AI"></td></tr></table>

### Money, from your bank SMS
Spending by category and place from bank SMS and payment-app notifications, with card bills and refunds handled. Subscriptions get renewal reminders, budgets get alerts, and an odd charge gets flagged. Raw SMS text never leaves the phone.

<table><tr><td valign="top"><img src="docs/screenshots/app-money.jpg" width="230" alt="Money: today's spends and subscriptions"></td><td valign="top"><img src="docs/screenshots/focus/late-night-charge.jpg" width="400" alt="A 4 am card charge flagged while you slept"><br><br><img src="docs/screenshots/focus/renewal.jpg" width="400" alt="Subscription renewal reminder"></td></tr></table>

### Sleep and recovery
Sleep stages and regularity, heart rate and HRV, and a morning recovery score against your own 30-day baseline, via Health Connect (Fitbit, Samsung Health, Google Fit…). At night it tells you when to put the phone down, using what you actually did today.

<table><tr><td valign="top"><img src="docs/screenshots/app-sleep.jpg" width="230" alt="Sleep: stages, bed and wake times, regularity"></td><td valign="top"><img src="docs/screenshots/focus/phone-down.jpg" width="400" alt="11 pm: put the phone down"><br><br><img src="docs/screenshots/focus/wind-down.jpg" width="400" alt="Wind-down nudge"></td></tr></table>

### Moving more
Step pace through the day, a nudge when you've been sitting, and the walk that worked for you on past days.

<table><tr><td valign="top"><img src="docs/screenshots/focus/steps-at-3pm.jpg" width="400" alt="Steps at 3 pm, with what worked before"><br><br><img src="docs/screenshots/focus/quick-walk.jpg" width="400" alt="Quick walk nudge"></td></tr></table>

### Food and water
Meals with calories, macros and vitamins, logged by telling your AI (a photo works). Water, meal and walk reminders skip themselves when you've already done it.

<table><tr><td valign="top"><img src="docs/screenshots/app-food.jpg" width="230" alt="Food and water"></td><td valign="top"><img src="docs/screenshots/focus/lunch-nudge.jpg" width="400" alt="Lunch nudge before back-to-back meetings"></td></tr></table>

### Gym
Workouts with sets, reps and kg, logged from a quick chat. Your AI plans the next session knowing yesterday's load, and checks each set as you send it.

<table><tr><td valign="top"><img src="docs/screenshots/c05-back-day-plan.jpg" width="230" alt="Today's gym plan from your AI"></td><td valign="top"><img src="docs/screenshots/c01-incline.jpg" width="230" alt="Coaching that knows yesterday’s load"></td><td valign="top"><img src="docs/screenshots/c02-gym-sets.jpg" width="230" alt="Sets logged from a chat"></td></tr></table>

### Meetings, trips and battery
Meeting clashes, a "time to leave" nudge learned from your drives, and a heads-up to charge before a call, train or flight.

<table><tr><td valign="top"><img src="docs/screenshots/focus/meetings-overlap.jpg" width="400" alt="Meetings overlap"><br><br><img src="docs/screenshots/focus/charge-before-flight.jpg" width="400" alt="Charge before a flight"><br><br><img src="docs/screenshots/focus/battery-mid-call.jpg" width="400" alt="Battery will die mid-call"></td></tr></table>

### Screen time
A short breathing pause before the apps you choose, and a daily limit your AI keeps an eye on.

<table><tr><td valign="top"><img src="docs/screenshots/focus/battery-and-instagram.jpg" width="400" alt="Instagram limit check-in"></td></tr></table>

### Talk to your AI
Connect Claude, ChatGPT or any MCP assistant. It gets 80+ tools: it reads everything above and writes what you tell it (meals, water, workouts, body measurements, journal notes, goals and budgets, spend labels like "payments to the corner shop are vegetables", cash spends). It can send you a notification, write on your widget or schedule reminders. Pair it with a scheduled task for a check-in every half hour, in the coach tone you pick.

<table><tr><td valign="top"><img src="docs/screenshots/app-tasks.jpg" width="230" alt="Tasks with tags, dates and reminders"></td><td valign="top"><img src="docs/screenshots/app-coach-tone.jpg" width="230" alt="Coach tone and humour"></td></tr></table>

<table><tr><td valign="top"><img src="docs/screenshots/app-health-file.jpg" width="230" alt="My health file"></td><td valign="top"><img src="docs/screenshots/app-insights.jpg" width="230" alt="What Lyfra has learned about you"></td></tr></table>

Also: a health file (conditions, medicines, reports) your AI reads from the first message, plain-statistics insights about you ("after late meals you sleep 34 min less"), never estimates dressed up as facts, and encrypted backups you control.

Every feature is explained in detail on the [website](website/features/index.html), and there's a shareable [PDF overview](docs/Lyfra.pdf).

<sub>Real screenshots of the app. Every name, place, amount, task, meeting and health detail in them is made up, and other notifications are blurred. The chat screens are the Claude app using Lyfra as a connector. Full screens in <a href="docs/screenshots">docs/screenshots</a>.</sub>

## Privacy, by design

- Everything is collected and stored **on your phone**, in an encrypted database (SQLCipher, key in the Android Keystore).
- The relay is a pass-through: when your assistant asks something, the question goes to your phone over a live connection and the phone answers. **Nothing about you is stored in the cloud.** If the phone is offline, the assistant is told so and nothing is cached.
- What the assistant sees is anonymised first: your name and e-mail addresses never leave the phone, and other people's names are reduced to initials. Your exact location stays on the phone too, unless you turn on *Tell my AI where I am when it asks*; then it gets a fresh fix and street name only when it asks.
- Connection keys are per-assistant and enforced on the relay: e.g. a read-only key for a scheduled check-in that can talk to you but can't change your data.
- Raw SMS text is never sent anywhere. Weather uses your area rounded to ~10 km.
- No analytics and no trackers. If the app crashes, it asks before sending a report, and shows you the whole report first: the error type and where in the code it happened, plus app version and phone model.

See [docs/DATA-FLOW.md](docs/DATA-FLOW.md) for exactly where your data lives and what each hop can see, and [SECURITY.md](SECURITY.md) for the threat model and how to report a vulnerability.

## Get started

### 1. Install the app
Download the latest APK from [Releases](../../releases), open it on your phone and allow the install. Android 10 or newer. Lyfra isn't on the Play Store.

If Play Protect blocks it ("App blocked to protect your device", common in India), turn off **Scan apps with Play Protect** in the Play Store just for the install, then turn it straight back on. Play Protect flags Lyfra for two reasons: it reads SMS and notifications, and it isn't on the Play Store, so Google has not reviewed it. Any app installed from a file that asks for these permissions gets the same warning. Lyfra's code is public, and every release lists the APK's checksum and signing fingerprint so you can check the file is the real one. On Android 13+, allow **restricted settings** for Lyfra (Settings → Apps → Lyfra → ⋮) before granting notification access. Step-by-step: [docs/INSTALL.md](docs/INSTALL.md), or the shareable [install guide PDF](docs/Lyfra-Install.pdf).

The setup walkthrough asks for one permission at a time and says why. **Every one is optional**: skip any, change it later in Settings, and the dashboard works with whatever you allow.

| Permission | What Lyfra uses it for | What it keeps |
|---|---|---|
| SMS | Reads bank and UPI alerts to track spending, including the last 6 months | Parsed payments only (amount, payee, last 4 digits, balance). Never message text, OTPs or promos |
| Notification access | Spots food orders, deliveries, rides, payments and meeting reminders as they arrive | Title and text for order and payment apps; sender or a count for chat and mail apps. Adjustable per app |
| Health Connect | Steps, sleep, heart rate, weight and workouts from your watch or band; saves the food and water you log | Daily and hourly health numbers |
| Usage access | Screen time per app, unlocks, late-night use | Minutes per app per hour. Never what you do inside an app |
| Calendar | Meetings on your day and meeting-load insights | Title, time, location and attendee count |
| Location (and background location) | Learns places like home and office by itself: office days, time out, distance | Exact coordinates stay on the phone; your AI only sees labels |
| Bluetooth | Logs a drive when the car connects, listening time when earbuds do | Start and end times, never device names |
| Photos | Counts how many photos you take each day | Counts and times. Never opens or uploads a photo |
| Call log | Daily call counts and talk time, and nudges to call people you pick | Counts and minutes per day; picked names stay on the phone |
| Show notifications | The small always-on status notification, reminders and nudges | Nothing |
| Battery exemption | Lets Lyfra keep collecting in the background (it wakes at most once an hour) | Nothing |
| Display over other apps | The wind-down pause on top of apps you choose | Nothing |
| Do Not Disturb access | Automations that switch Do Not Disturb on and off, e.g. in meetings | Nothing |
| Install unknown apps | Lyfra updating itself, when you tap update | Nothing |

Everything stays in an encrypted database on the phone.

### 2. Connect your AI (optional, ~10 minutes)
You deploy your own relay on Cloudflare's free tier, so no one else (including us) is in the middle. No secrets to create: the relay belongs to the first phone that connects.

**Not ready to set one up?** From version 0.6.6 there is a free 2-week trial: tap **Try free for 2 weeks** in the same place (the walkthrough's *Your relay* step and Settings → AI connection). It connects your phone to a trial relay run by Lyfra's developer. It stores none of your data, but your AI's questions and your phone's answers pass through it in readable form, so for those two weeks you are trusting its operator; with your own relay nobody else is in between. The trial ends 14 days after your first connection. Its code is in this repository too: [relay/src/trial](relay/src/trial).

You need [Node.js](https://nodejs.org/) (a current LTS version) and a free [Cloudflare account](https://dash.cloudflare.com/sign-up). [Wrangler](https://developers.cloudflare.com/workers/wrangler/), Cloudflare's command-line tool, is installed by `npm install` below. There is nothing to fork: you clone this repository and deploy the relay from your computer to your own Cloudflare account.

```bash
git clone https://github.com/lyfra-ai/lyfra && cd lyfra/relay
npm install
npx wrangler login                          # free Cloudflare account, opens your browser
npx wrangler kv namespace create UPDATES    # prints an id: see the note below
npx wrangler deploy                         # prints https://lyfra-relay.<you>.workers.dev
```

After the fourth command, open `relay/wrangler.toml`, find the line `id = "..."` under `[[kv_namespaces]]`, and replace what is between the quotes with the id that was printed. Then run the last command. `<you>` in the address is the workers.dev name Cloudflare gives your account.

- **Phone, straight away:** Lyfra → Settings → Your AI → AI connection (the setup walkthrough has the same step): type the relay address, tap **Generate token**, then **Save & sync** and wait for **● Connected**.
- **Claude:** open [claude.ai/customize/connectors](https://claude.ai/customize/connectors) (Settings → Connectors) → **+ Add** → **Add custom connector** → `https://lyfra-relay.<you>.workers.dev/mcp`, sign in with OAuth, and paste the key from **Copy key** in the app on the page that opens. Assistants without OAuth can use the whole **Copy link** instead. Any MCP-capable assistant works the same way. Custom connectors work on every Claude plan, Free included (Free allows one custom connector); see [Claude's guide](https://support.claude.com/en/articles/11175166-getting-started-with-custom-connectors-using-remote-mcp).

Every step with pictures, the first message to send your AI and troubleshooting: [install and connect guide (PDF)](docs/Lyfra-Install.pdf). Everything Lyfra can do on five pages: [capabilities (PDF)](docs/Lyfra-Capabilities.pdf). Limited keys and local development: [relay/README.md](relay/README.md).

## How it works

```
 Android phone                                     Cloudflare (your account)          Your assistant
┌─────────────────────────────┐                  ┌───────────────────────────┐       ┌──────────────┐
│ Collectors → encrypted DB   │  live WebSocket  │ Worker + Durable Object   │  MCP  │ Claude,      │
│ Dashboard, widgets, nudges  │◀────────────────▶│ (no database, no logs)    │◀─────▶│ ChatGPT, …   │
│ Anonymised copy for the AI  │  queries in,     │ forwards each tool call   │       └──────────────┘
└─────────────────────────────┘  answers out     └───────────────────────────┘
```

More in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Project status

**Public beta.** It runs daily on a Samsung phone with Android 16 and Indian banks (HDFC, Axis, SBI, ICICI, YES, Kotak, Amex, SBI Card). Expect rough edges on other phones, banks and health sources. That's exactly where help is most welcome.

## Help wanted

- **Does your bank's SMS get read correctly?** Open a *Bank SMS format* issue with one sample (mask the numbers).
- **Does it keep running on your phone?** Xiaomi, OnePlus, Vivo, Oppo and others stop background apps aggressively; tell us what happens.
- **Parsers** for more banks, food and ride apps, and more health sources.

See [CONTRIBUTING.md](CONTRIBUTING.md). Issues labelled *good first issue* are small and self-contained.

## Support

Lyfra is free and open source. If it is useful to you, you can [buy me a coffee](https://buymeacoffee.com/shubhang).

## License

Copyright © 2026 Shubhang Borkar. [GNU AGPL v3](LICENSE). You can use, study, change and share Lyfra. If you distribute a modified version or run it as a service, you must publish your changes under the same license.
