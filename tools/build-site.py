#!/usr/bin/env python3
"""Builds the feature pages in website/features/ from the FEATURES list below.

Run from the repo root:  python3 tools/build-site.py
Every screenshot used here lives in website/img/. Screenshots must never show anything real
about the owner: names, places, amounts, meetings, tasks and health details are made up.
"""
import html, json, pathlib, re

ROOT = pathlib.Path(__file__).resolve().parent.parent / "website"
OUT = ROOT / "features"
CFG = json.loads((ROOT / "site.json").read_text())  # public repo + site URL, in one place

# Each feature: slug, tag, title, short (for cards), lead, where (in the app), shots [(img, kind, caption)],
# sections [(heading, [paragraphs or ("ul", [items])])], ask [example requests]
FEATURES = [
 dict(slug="today", tag="Today & widget", title="Your whole day on one page",
  short="Rings for sleep, steps, spend and screen time, every card for today, and a home-screen widget.",
  lead="Today is the first thing you see: how you slept, how much you've moved, what you've spent and how long you've been on your phone, then a card for everything else that happened today.",
  where="Today tab · home-screen widget · Quick Settings tile",
  shots=[("today.jpg","phone","Today: four rings, then recovery, goals, training, food, money, places and more"),
         ("widget.png","wide","The widget: today's rings, one reminder and notes from your AI")],
  sections=[
   ("What's on Today", ["The four rings at the top are sleep, steps, screen time and spend. Below them are cards for recovery, goals, today's training, mood, food and water, money, places and drives, meetings, phone use, notifications and calls. Tap a card to open its tab.",
     "Pull the <b>Sync</b> button if something looks old."]),
   ("Go back to any day", ["Every card follows the day bar at the top. Tap ‹ to go back a day, › to go forward, the date to pick any day, and <b>Today</b> to come back. You see that day's notifications, meetings, spend, food, workouts, mood, screen time and places."]),
   ("The home-screen widget", ["The widget shows today's rings, the next reminder that's due, notes your AI has written for you, deliveries arriving and your next flight or train. <b>+ Note</b> sends a note, voice note or photo to your AI's inbox from the home screen.",
     ("ul", ["Add it: long-press the home screen → Widgets → Lyfra.",
             "Quick Settings tile: pull down Quick Settings → edit (pencil) → drag in <b>Note for your AI</b>."])]),
   ("A weekly report card", ["Every Sunday Lyfra puts together your week: sleep, steps, spending and goals against the week before, with a note from your AI and one thing to focus on next week."]),
  ],
  ask=["Give me a quick check-in on today","What did I do last Tuesday?","Compare yesterday with today"]),

 dict(slug="money", tag="Money", title="Spending, straight from your bank SMS",
  short="Every bank SMS and UPI payment, sorted by category and place, with subscriptions and odd charges flagged.",
  lead="Lyfra reads the payment SMS your bank already sends you, and payment-app notifications, and turns them into a clear picture of where your money goes. No bank login, no spreadsheet.",
  where="Money tab",
  shots=[("money.jpg","phone","Money: today's spends, then subscriptions and bills"),
         ("charge.jpg","wide","A card charge at 4 am, while you were asleep, gets flagged"),
         ("renewal.jpg","wide","A reminder before a subscription renews")],
  sections=[
   ("What it understands", [("ul", ["Card, UPI, NEFT/IMPS and ATM messages from the common Indian banks, and payment-app notifications",
     "Card-bill payments, transfers between your own accounts and investments are kept apart from spending, so nothing is counted twice",
     "Refunds and reversals are matched to the purchase",
     "Each spend gets a category and a place; tap one to change its category"])]),
   ("Label spends by chatting", ["Tell your AI <i>\"payments to Fresh Catch are fish\"</i> and that payee is labelled from then on, including past payments. Labels are applied on the phone."]),
   ("Subscriptions and bills", ["Repeat payments show up as subscriptions with their next renewal date. You get a reminder two days before each one, and a warning when you haven't opened that app in 30 days. Bill reminders from notifications become tasks that close themselves when you pay."]),
   ("Budgets and odd charges", ["Set a monthly budget overall or per category and get a warning early, not after you've gone over. A charge at a strange hour, or one that doesn't look like you, is flagged."]),
   ("Privacy", ["The raw SMS text never leaves the phone. Your AI sees amounts, categories and places, and other people's names are shortened to initials."]),
  ],
  ask=["What did I spend on food delivery this month?","Payments to Fresh Catch are fish","Which subscriptions am I not using?","Set a ₹8,000 budget for eating out"]),

 dict(slug="food", tag="Food & water", title="Log meals by just telling your AI",
  short="Send a photo or a line of text; calories, protein and 13 more nutrients are logged for you.",
  lead="No barcode scanning, no searching a food database. Tell your AI what you ate, or send a photo, and it logs calories, macros, vitamins and minerals for you.",
  where="Today → Food & water card · Chat tab",
  shots=[("food.jpg","phone","Food & water: calories eaten and burned, water, and every nutrient against your target"),
         ("lunch.jpg","wide","A lunch nudge before back-to-back meetings")],
  sections=[
   ("How to log", [("ul", ["Tell your AI: <i>\"I had 2 dosas and a filter coffee\"</i>",
     "Send a meal photo in the Chat tab, or with <b>+ Note</b> on the widget",
     "After a food delivery, a notification asks what you ate; reply right there"])]),
   ("What's tracked", ["Calories, protein, carbs, fat, fibre, sugar and sodium, plus vitamins and minerals (vitamin C, D, B12, iron, calcium, potassium, magnesium, zinc). Targets in bold are yours; the others are standard daily values. Photo entries are estimates and say so."]),
   ("Water", ["Log water by telling your AI or from the reminder. Water reminders stop once you've had enough for the day."]),
   ("Fits your health file", ["If your health file says you're vegetarian, watching cholesterol or low on vitamin D, your AI's food suggestions take that into account."]),
   ("Synced", ["Meals and water are also written to Health Connect, so other health apps see them too."]),
  ],
  ask=["I had 2 dosas and a filter coffee","How's my protein today?","What should I eat for dinner to hit my protein?"]),

 dict(slug="gym", tag="Gym & activity", title="A coach that knows yesterday's workout",
  short="Sessions planned from your actual week, sets logged from a quick chat, personal bests tracked.",
  lead="Your AI plans each session from what you actually trained this week, how recovered you are and which muscles you've skipped. You log sets in a few words.",
  where="Today → Training card · your AI chat",
  shots=[("gymchat.jpg","phone","Today's plan from your AI, with sets and reps"),
         ("gymsets.jpg","phone","Sets logged from a quick message, with what to do next"),
         ("incline.jpg","phone","Coaching that knows yesterday's load")],
  sections=[
   ("Plan", ["Ask <i>\"What should I train today?\"</i>. Your AI looks at the week's sessions, recovery and steps, and builds a plan with exercises, sets and reps. It shows on Today, where you tick exercises off."]),
   ("Log", ["Send sets the way you'd write them down: <i>\"Did chest: bench 50×10, 55×8, 55×7\"</i>. Weights, reps and sets are saved, and new personal bests show on Today. Tap <b>Finish session</b> if you skip the rest."]),
   ("Activity", [("ul", ["Steps, active minutes and recorded workouts from Health Connect",
     "A nudge when you've been sitting too long, with the walk that worked on past days",
     "Step pace through the day, so you know at 3 pm whether 10k is still realistic"])]),
  ],
  ask=["What should I train today?","Did chest: bench 50×10, 55×8, 55×7","What are my personal bests?"]),

 dict(slug="sleep", tag="Sleep & recovery", title="Know when to push and when to rest",
  short="Sleep stages, regularity, HRV and a morning recovery score against your own baseline.",
  lead="Lyfra reads sleep, heart rate and HRV from your watch or band through Health Connect, and turns them into a simple morning answer: how ready you are today.",
  where="Health tab · Today → Recovery card",
  shots=[("sleep.jpg","phone","Sleep: last night, bed and wake times, and the week's stages"),
         ("health.jpg","phone","Health: averages over 7, 30 or 90 days"),
         ("phonedown.jpg","wide","A nudge to put the phone down, based on your day")],
  sections=[
   ("What you see", [("ul", ["Last night's sleep, bed and wake times and efficiency",
     "Deep, light, REM and awake time for every night of the week",
     "Regularity: how alike your sleep timing is from day to day",
     "Heart rate, HRV and steps over 7, 30 or 90 days"])]),
   ("Recovery", ["Each morning you get a recovery score from 0 to 100, comparing last night's HRV and sleep with your own 30-day baseline, not a population average. Your AI uses it to decide whether today is a push day or an easy one."]),
   ("Better nights", ["A bedtime based on the sleep you're owed, and a nudge to put the phone down that uses what you actually did today. See <a href=\"screen-time.html\">Screen time & wind-down</a>."]),
   ("Works with", ["Fitbit, Samsung Health, Google Fit and anything else that writes to Health Connect. Weigh-ins from a smart scale come in the same way."]),
  ],
  ask=["How did I sleep this week, and why?","How's my recovery this week?","Should I train hard today?"]),

 dict(slug="health-file", tag="Health file", title="Advice that fits your body",
  short="Conditions, medicines, family history and lab reports, read by your AI from the first message.",
  lead="Keep your conditions, allergies, medicines and reports in one place on your phone. Any AI you connect reads it from the first message, so its food, training and sleep advice respects it.",
  where="Health → My health file",
  shots=[("healthfile.jpg","phone","A health file (made-up example)")],
  sections=[
   ("What goes in it", [("ul", ["Profile: year of birth, sex, height, diet",
     "Conditions and allergies",
     "Medicines with dose and timing",
     "Family history",
     "Anything your doctor said",
     "Targets, such as a daily protein or sodium limit"])]),
   ("Reports", ["Upload a blood report or other lab result (a PDF or a photo). Your AI reads it and pulls out the values, so you can ask how your vitamin D has changed since the last test."]),
   ("Private", ["The health file is encrypted on your phone, like everything else, and included in your encrypted backups."]),
  ],
  ask=["Read my latest blood report","What did my doctor say about vitamin D?","Is this meal OK with my conditions?"]),

 dict(slug="insights", tag="Insights", title="What your own numbers say about you",
  short="Patterns found in your own data with plain statistics, never estimates dressed up as facts.",
  lead="Lyfra looks for patterns in your own data and only tells you what the numbers support: how long you take to fall asleep after putting the phone down, how workouts change your sleep, your most active day.",
  where="Insights tab",
  shots=[("insights.jpg","phone","What Lyfra has learned: rhythm and health"),
         ("goals.jpg","phone","Goals and the weekly report card")],
  sections=[
   ("Examples", [("ul", ["Phone down → asleep, and wake → first phone pickup",
     "Usual bedtime and wake time, and how much they shift at weekends",
     "Sleep after workout days vs rest days",
     "Most active day of the week, average recovery and sleep",
     "Typical spending day and typical screen time",
     "Late coffee, late meals and sleep"])]),
   ("Honest by design", ["Every insight is plain statistics on your own days. When there isn't enough data yet, it says so instead of guessing. Tap a tile for the details behind it."]),
   ("Weekly report card", ["Every Sunday: the week against the one before, goals hit, and a note from your AI with one thing to focus on next week. Swipe back through past weeks."]),
  ],
  ask=["Does late coffee hurt my sleep?","What's my most active day?","Write a note on my week"]),

 dict(slug="ai", tag="Talk to your AI", title="Your AI, with your whole day in view",
  short="Claude, ChatGPT or any MCP assistant gets 80+ tools to read your day and act on what you tell it.",
  lead="Connect Claude, ChatGPT or any assistant that supports MCP. It can read everything Lyfra knows, live from your phone, and write only what you ask it to.",
  where="Settings → Your AI · Chat tab",
  shots=[("incline.jpg","phone","Chatting with Claude about today's workout"),
         ("settings.jpg","phone","Settings: your AI, data and privacy, reminders")],
  sections=[
   ("What it can read", ["Sleep, recovery, steps, workouts, food, water, spending, subscriptions, meetings, places and drives, phone use, notifications (counts, never the text), mood, tasks, goals, your health file and the insights above."]),
   ("What it can write, when you ask", [("ul", ["Meals, water, workouts and body measurements",
     "Tasks, reminders, goals and budgets",
     "Spend labels and cash spends",
     "Journal notes and mood",
     "A notification to you, or a note on your widget",
     "Phone automations (see below)"])]),
   ("Chat inbox", ["When you're busy, leave notes and photos for your AI in the Chat tab (or with + Note on the widget): a meal, a gym note, a scale screenshot. Your AI handles them at the time you sent them, the next time you talk, and replies there."]),
   ("Automations", ["Rules your phone runs by itself, even offline: at a time, when you unlock, open an app, arrive or leave a place, a meeting starts, the battery is low, steps are behind, or a notification arrives. They can notify you or turn on do-not-disturb. Ask your AI to set one up: <i>\"If I'm under 5,000 steps at 6 pm, nudge me\"</i>."]),
   ("Check-ins", ["Pair Lyfra with a scheduled task in your AI app for a check-in every half hour or once a day. Give it a read-only key: it can talk to you but can't change your data."]),
  ],
  ask=["How's my day looking?","Turn on do-not-disturb when a meeting starts","Remind me to call the bank tomorrow at 11 and keep nagging"]),

 dict(slug="coach-tone", tag="Coach tone", title="Gentle, brutal, or somewhere in between",
  short="Choose how strict your AI is with you, overall and per area, with optional humour.",
  lead="Some people want a gentle nudge, some want to be told to get off the sofa. You choose how your AI talks to you, in chat, check-ins, the widget and notifications.",
  where="Settings → Your AI → Coach tone",
  shots=[("tone.jpg","phone","Coach tone and humour settings")],
  sections=[
   ("Four tones", [("ul", ["<b>Gentle</b>: encouraging, never pushy",
     "<b>Default</b>: friendly and direct",
     "<b>Aggressive</b>: firm, holds you to your plan",
     "<b>Brutal</b>: very strict and direct (\"no, go to the gym now\"); holds you to every target. Never insulting, and health limits still win."])]),
   ("Humour", ["Turn humour on and pick <b>Light</b>, <b>Cheeky</b> or <b>Roast me</b>. Cheeky means gentle teasing when you slip (a skipped walk, over budget) and warm praise for wins. Humour is only ever about your Lyfra numbers, never about your body or health, and never when something is serious."]),
   ("Different tone per area", ["Turn on <b>Different tone for some areas</b> to be strict about the gym but gentle about money, for example. Areas: gym, food, money, phone and sleep."]),
   ("Change it by asking", ["You can also just tell your AI: <i>\"Be brutal about my steps this week.\"</i>"]),
  ],
  ask=["Be brutal about my steps this week","Go easy on me about money","Turn off the jokes"]),

 dict(slug="tasks", tag="Tasks & habits", title="Tasks you share with your AI",
  short="Due dates, checklists, reminders that nag until done, and habits with streaks.",
  lead="A task list that you and your AI both work from. Add a task by typing or by asking; your AI can see what's overdue and bring it up at the right moment.",
  where="Tasks tab",
  shots=[("tasks.jpg","phone","Tasks with tags, dates and reminders (made-up tasks)")],
  sections=[
   ("Tasks", [("ul", ["Due dates, times and checklists",
     "Tags (#home, #money, #travel…) to filter by",
     "A reminder that can keep nagging until it's done",
     "Today, Upcoming, All and Done views, and search"])]),
   ("Habits", ["Mark a task daily or weekly and it becomes a habit with a streak (🔥)."]),
   ("From your notifications", ["Bill reminders that arrive as notifications become tasks, and close themselves when the payment SMS comes in."]),
  ],
  ask=["Remind me to call the bank tomorrow at 11 and keep nagging","Make 'drink 2.5 L water' a daily habit","What's overdue?"]),

 dict(slug="day", tag="Calendar, trips & battery", title="Your day's logistics, handled",
  short="Meeting clashes, time to leave, charge before a flight or a long call.",
  lead="Lyfra knows your meetings, how long your drives usually take and how fast your battery drains, so it can warn you before something goes wrong.",
  where="Today → Meetings, Places & drives · notifications",
  shots=[("meetings.jpg","wide","Two meetings overlap"),
         ("flight.jpg","wide","Charge before a flight"),
         ("midcall.jpg","wide","The battery would die mid-call"),
         ("train.jpg","wide","Charge before a train")],
  sections=[
   ("Meetings", ["Clashes are flagged, and a lunch nudge comes before back-to-back meetings. Do-not-disturb can switch on by itself when a meeting starts."]),
   ("Places and drives", ["Time at home, office and elsewhere, and your drives, learned on the phone. Name a place by asking your AI while you're there (<i>\"this is my gym\"</i>). A \"time to leave\" nudge uses how long that drive usually takes you. Exact coordinates never leave the phone."]),
   ("Trips and battery", ["Flights, trains and deliveries are picked up from notifications and shown on the widget. If your battery won't last until a flight, a train or the end of a long call, you're told while there's still time to charge."]),
   ("Keep in touch", ["Add people you want to call every so often. Lyfra reads your call log and nudges you when someone is overdue."]),
  ],
  ask=["Am I free before my 3 pm call?","How long did I spend driving this week?","This is my gym, remember it"]),

 dict(slug="screen-time", tag="Screen time & wind-down", title="Gentle limits you set yourself",
  short="A breathing pause before chosen apps, a daily limit, and a bedtime nudge.",
  lead="No hard blocks. Lyfra puts a short pause between you and the apps you choose, and tells you plainly what scrolling now will cost you in sleep.",
  where="Settings → Wind-down · Today → Phone",
  shots=[("instagram.jpg","wide","A limit check-in, with the battery in mind"),
         ("winddown.jpg","wide","Wind down: what you'd get if you stopped now"),
         ("phonedown.jpg","wide","Phone down: a near-perfect day, don't ruin it")],
  sections=[
   ("Wind-down", ["During your wind-down hours, or once a day's budget for an app is used, opening that app shows a short breathing pause first. You can still go in; most of the time you won't."]),
   ("Bedtime", ["A bedtime reminder tells you how much sleep you'd get if you stopped now, based on your usual wake time."]),
   ("What's tracked", ["Screen time by hour and by app, pickups, late-night use and notifications. Your AI can see how much you're interrupted, never what the notifications say."]),
  ],
  ask=["How much time did I spend on Instagram this week?","Give me a 1 hour daily limit on Instagram","How many notifications did I get while asleep?"]),

 dict(slug="tv", tag="TV dashboard", title="Your day on the big screen",
  short="Show your day on a TV or laptop over home Wi-Fi, rotating through every area.",
  lead="Your day, week and year on a TV or laptop at home. The page is served by your phone over your own Wi-Fi; nothing goes through the internet.",
  where="Settings → TV dashboard",
  shots=[],
  sections=[
   ("What it shows", ["A top row that stays put (rings and a <b>Heads up</b> strip for what needs attention now), and five screens that rotate every 20 seconds: body and food, training, your day (meetings, trips, drive time, places, calls), phone use, and money and nudges."]),
   ("How to open it", [("ul", ["Settings → TV dashboard → turn on <b>Show my dashboard on home Wi-Fi</b>. Lyfra shows a private link",
     "Open the link in the TV's browser, or any computer on the same Wi-Fi (<b>Share link</b> sends it over)",
     "Today, Week and Year tabs. With a remote or keyboard, up and down switch Today's screens, left and right switch tabs"])]),
   ("Private", ["The phone serves the page itself, so nothing goes through the internet. Only devices on your Wi-Fi can open it, and only with the link. <b>New link</b> makes the old one stop working, and turning the switch off stops it completely."]),
  ],
  ask=[]),

 dict(slug="backup", tag="Backups & updates", title="Your data, safe and up to date",
  short="Weekly encrypted backups you control, and updates that install themselves.",
  lead="Because your data lives only on your phone, Lyfra backs it up for you, encrypted with a passphrase only you know.",
  where="Settings → Backup · Settings → App version",
  shots=[],
  sections=[
   ("Backups", ["Every week Lyfra writes an encrypted backup, including photos and your health file, to Downloads/Lyfra or a folder you choose, and keeps the last four. Restore on a new phone from the same screen with your passphrase."]),
   ("Updates", ["New versions arrive by themselves from the official releases page, and each file is checked against its published checksum before it installs. When one is waiting, a banner on Today says so with an <b>Update now</b> button."]),
   ("Pause anything", ["Pause all collection in Settings → Collection, choose what's stored for each app's notifications, and turn any source off in Data sources."]),
  ],
  ask=[]),
]

HEAD = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>{title} · Lyfra</title>
<meta name="description" content="{desc}">
<link rel="icon" type="image/svg+xml" href="../logo.svg">
<meta name="theme-color" content="#1e1b4b">
<link rel="stylesheet" href="../style.css">
</head>
<body>
<nav><div class="wrap">
  <a class="brand" href="../index.html"><img src="../logo.svg" alt="">LYFRA</a>
  <div class="links"><a href="index.html">All features</a><a href="../index.html#privacy">Privacy</a><a href="../index.html#install">Install</a><a href="../index.html#connect">Connect your AI</a><a class="gh" data-repo="" href="#"><svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true"><path fill="currentColor" d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27.68 0 1.36.09 2 .27 1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.013 8.013 0 0016 8c0-4.42-3.58-8-8-8z"/></svg>Star<span class="count" hidden></span></a></div>
</div></nav>
"""
FOOT = """<footer><div class="wrap">
  <img src="../logo.svg" alt="" width="28" height="28" style="vertical-align:middle;border-radius:7px"> Lyfra · free and open source under AGPL-3.0.<br>
  <span class="gh-only"><a data-repo="" href="#">Source code</a> · <a data-repo="/issues" href="#">Report a problem</a> · </span><a href="../downloads/lyfra-latest.apk">Download</a> · <a href="../downloads/Lyfra-Quick-Start.pdf">Quick start guide (PDF)</a><br>
  Lyfra is free. If it helps you, you can <a href="https://buymeacoffee.com/shubhang">buy me a coffee</a> ☕<br>
  App screenshots are from the real app, chats and notifications are drawn examples; every name, place, amount, task, meeting and health detail in them is made up.
</div></footer>
<script src="../gh.js" defer></script>
</body>
</html>
"""

def body(parts):
    out = []
    for p in parts:
        if isinstance(p, tuple) and p[0] == "ul":
            out.append("<ul>" + "".join(f"<li>{i}</li>" for i in p[1]) + "</ul>")
        else:
            out.append(f"<p>{p}</p>")
    return "\n".join(out)

def gallery(shots):
    if not shots: return ""
    figs = "".join(f'<figure><img class="{k}" src="../img/{f}" alt="{html.escape(c)}" loading="lazy"><figcaption>{html.escape(c)}</figcaption></figure>' for f, k, c in shots)
    return f'<div class="gallery">{figs}</div>'

def page(i, f):
    prev = FEATURES[i - 1] if i > 0 else None
    nxt = FEATURES[i + 1] if i + 1 < len(FEATURES) else None
    secs = "\n".join(f"<h2>{h}</h2>\n{body(ps)}" for h, ps in f["sections"])
    ask = ("<h2>Ask your AI</h2><ul class=\"ask\">" + "".join(f"<li>“{html.escape(a)}”</li>" for a in f["ask"]) + "</ul>") if f["ask"] else ""
    pager = '<div class="pager">' + (f'<a href="{prev["slug"]}.html">← {prev["tag"]}</a>' if prev else '<span></span>') + \
            (f'<a href="{nxt["slug"]}.html">{nxt["tag"]} →</a>' if nxt else '<a href="../index.html#install">Install Lyfra →</a>') + "</div>"
    return HEAD.format(title=html.escape(f["title"]), desc=html.escape(f["short"])) + f"""
<main class="wrap page">
  <p class="crumbs"><a href="../index.html">Lyfra</a> › <a href="index.html">Features</a> › {f["tag"]}</p>
  <span class="tag">{f["tag"]}</span>
  <h1>{f["title"]}</h1>
  <p class="lead">{f["lead"]}</p>
  <p class="where">Where: {f["where"]}</p>
  {gallery(f["shots"])}
  {secs}
  {ask}
  {pager}
</main>
""" + FOOT

def cards(prefix=""):
    return '<div class="cards">' + "".join(f'<a href="{prefix}{f["slug"]}.html"><b>{f["tag"]}</b>{f["short"]}</a>' for f in FEATURES) + "</div>"

def apply_repo(text):
    """Points every data-repo link (and data-repo-text span) at the public repo from site.json."""
    # Private repo: links stay hidden and empty, so the owner's username isn't even in the page source.
    base = "https://github.com/" + CFG["repo"] if CFG.get("repo_public") else "#"
    text = re.sub(r'data-repo="([^"]*)" href="[^"]*"', lambda m: f'data-repo="{m[1]}" href="{base}{m[1] if base != "#" else ""}"', text)
    text = re.sub(r"(<span data-repo-text>)[^<]*(</span>)", lambda m: m[1] + (base if base != "#" else "https://github.com/&lt;owner&gt;/lyfra") + m[2], text)
    # While the repo is private, GitHub links would 404 for visitors: hide them (style.css, body.repo-private).
    cls = "" if CFG.get("repo_public") else ' class="repo-private"'
    return re.sub(r"<body[^>]*>", "<body" + cls + ">", text, count=1)

def extras():
    """sitemap.xml, robots.txt, 404.html and .nojekyll for GitHub Pages (or any static host)."""
    url = CFG["url"].rstrip("/") + "/"
    pages = ["", "features/index.html"] + [f"features/{f['slug']}.html" for f in FEATURES]
    (ROOT / "sitemap.xml").write_text('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n'
        + "".join(f"  <url><loc>{url}{p}</loc></url>\n" for p in pages) + "</urlset>\n")
    (ROOT / "robots.txt").write_text(f"User-agent: *\nAllow: /\nSitemap: {url}sitemap.xml\n")
    (ROOT / ".nojekyll").write_text("")
    (ROOT / "404.html").write_text(HEAD.replace('href="../', f'href="{url}').replace('src="../', f'src="{url}').format(title="Page not found", desc="Page not found")
        + f'<section><div class="wrap"><h2>That page isn\'t here</h2><p class="sub">It may have moved. <a href="{url}">Go to the Lyfra home page</a> or <a href="{url}features/index.html">see every feature</a>.</p></div></section>\n'
        + FOOT.replace('href="../', f'href="{url}').replace('src="../', f'src="{url}'))

def main():
    OUT.mkdir(exist_ok=True)
    for i, f in enumerate(FEATURES):
        (OUT / f"{f['slug']}.html").write_text(page(i, f))
    (OUT / "index.html").write_text(HEAD.format(title="All features", desc="Everything Lyfra does, explained in detail.") + f"""
<main class="wrap page">
  <p class="crumbs"><a href="../index.html">Lyfra</a> › Features</p>
  <h1>Everything Lyfra does</h1>
  <p class="lead">Every source is optional: Lyfra works with whatever you allow. Pick a feature to read how it works, where to find it and what to ask your AI.</p>
  {cards()}
</main>
""" + FOOT)
    # keep the landing page's feature cards in sync
    idx = ROOT / "index.html"; s = idx.read_text()
    a, b = "<!-- FEATURE-CARDS -->", "<!-- /FEATURE-CARDS -->"
    if a in s:
        s = s[:s.index(a) + len(a)] + "\n" + cards("features/") + "\n" + s[s.index(b):]
        idx.write_text(s)
    # social preview tags on the landing page, from site.json
    s = idx.read_text(); url = CFG["url"].rstrip("/") + "/"
    og = (f'<!-- OG -->\n<meta property="og:type" content="website">\n<meta property="og:title" content="Lyfra: your life, seen by your AI">\n'
          f'<meta property="og:description" content="Free, open-source Android app that lets Claude or any AI assistant see your health, money, calendar and habits. Everything stays encrypted on your phone.">\n'
          f'<meta property="og:url" content="{url}">\n<meta property="og:image" content="{url}img/today.jpg">\n<meta name="twitter:card" content="summary_large_image">\n'
          f'<link rel="canonical" href="{url}">\n<!-- /OG -->')
    s = re.sub(r"<!-- OG -->.*?<!-- /OG -->", lambda m: og, s, flags=re.S) if "<!-- OG -->" in s else s.replace("</head>", og + "\n</head>", 1)
    idx.write_text(s)
    extras()
    for f in [idx, ROOT / "404.html", *OUT.glob("*.html")]:
        f.write_text(apply_repo(f.read_text()))
    print(f"{len(FEATURES)} feature pages written to {OUT}; links point at github.com/{CFG['repo']}")

if __name__ == "__main__":
    main()
