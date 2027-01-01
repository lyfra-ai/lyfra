#!/usr/bin/env python3
"""Builds docs/Lyfra-Capabilities.pdf: one shareable reference of everything Lyfra can do.

The feature rows come from the site's feature list and the tool count from the relay's code, so this
stays in step with both. Run from the repo root:  python3 tools/build-capabilities-pdf.py
Needs Google Chrome (headless). Nothing in it may be real data about anyone.
"""
import glob, html, importlib.util, pathlib, re, subprocess, shutil

ROOT = pathlib.Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location("site", ROOT / "tools" / "build-site.py")
site = importlib.util.module_from_spec(spec); spec.loader.exec_module(site)
LOGO = (ROOT / "website" / "logo.svg").as_uri()
IMG = (ROOT / "website" / "img").as_uri()
TOOLS = sum(len(re.findall(r'registerTool\(\s*"', open(f).read())) for f in glob.glob(str(ROOT / "relay/src/mcp/tools/*.ts")))

CSS = """
@page { size: A4; margin: 0 }
* { box-sizing: border-box }
body { font: 9.6pt/1.42 "Inter","Segoe UI",Roboto,system-ui,sans-serif; color:#1f2937; margin:0 }
section { padding: 10mm 16mm; break-after: page }
section:last-child { break-after: auto }
h1,h2,h3 { color:#1e1b4b; letter-spacing:-.01em; margin:0 }
h2 { font-size:17pt; margin-bottom:1.5mm }
h3 { font-size:11pt; margin:4mm 0 1.2mm }
p { margin:0 0 2.5mm }
.sub { color:#4b5563; margin-bottom:3.5mm }
.part { font-size:9pt; letter-spacing:.12em; text-transform:uppercase; color:#6366f1; font-weight:700; margin:0 0 1.5mm }
.cover { height:297mm; display:flex; flex-direction:column; background:linear-gradient(160deg,#1e1b4b 0%,#4338ca 55%,#7c3aed 100%); color:#fff; padding:24mm 20mm 16mm }
.cover .brand { display:flex; align-items:center; gap:12px; font-weight:800; letter-spacing:.12em; font-size:15pt }
.cover .brand img { width:40px; height:40px; border-radius:10px; background:#fff }
.cover h1 { color:#fff; font-size:32pt; line-height:1.08; margin:18mm 0 5mm }
.cover p.lead { font-size:12.5pt; color:#e0e7ff; max-width:150mm }
.nums { display:grid; grid-template-columns:repeat(4,1fr); gap:4mm; margin-top:10mm }
.nums div { background:rgba(255,255,255,.12); border:1px solid rgba(255,255,255,.22); border-radius:4mm; padding:4mm; font-size:9.2pt; color:#e0e7ff }
.nums b { display:block; font-size:21pt; color:#fff; line-height:1.1 }
.cover .phones { display:flex; gap:7mm; justify-content:center; margin-top:auto }
.cover .phones img { width:50mm; border-radius:5mm; border:2mm solid #0b0b10; box-shadow:0 8mm 18mm rgba(0,0,0,.35) }
.cover .foot { font-size:8.6pt; color:#c7d2fe; margin-top:7mm; display:flex; justify-content:space-between }
table { width:100%; border-collapse:collapse; font-size:9pt }
td, th { border-bottom:1px solid #e5e7eb; padding:1.05mm 2.4mm; text-align:left; vertical-align:top }
th { color:#6366f1; font-size:8pt; letter-spacing:.08em; text-transform:uppercase; border-bottom:1.5px solid #c7d2fe }
td:first-child { font-weight:700; color:#1e1b4b; width:27%; white-space:nowrap }
td.where { color:#6b7280; font-size:8.4pt; width:28% }
.grid { display:grid; grid-template-columns:1fr 1fr; gap:3mm }
.card { border:1px solid #e5e7eb; border-radius:3.5mm; padding:2.6mm 4mm; break-inside:avoid }
.card h3 { margin:0 0 1.2mm; font-size:10.5pt }
.card ul { margin:0; padding-left:4.2mm }
.card li { margin:.2mm 0; font-size:8.9pt }
.say { color:#4338ca; font-style:italic; font-size:8.9pt; margin-top:1.5mm; display:block }
.good { background:#f0fdf4; border:1px solid #bbf7d0; border-radius:3mm; padding:3.2mm 4.2mm; margin:3mm 0; break-inside:avoid }
.note { background:#fffbeb; border:1px solid #fde68a; border-radius:3mm; padding:3.2mm 4.2mm; margin:3mm 0; break-inside:avoid }
.good > b, .note > b { display:block; color:#1e1b4b }
.small { font-size:8.6pt; color:#6b7280 }
ul.plain { margin:0 0 2mm; padding-left:4.6mm } ul.plain li { margin:.7mm 0 }
"""

def card(title, items, say=None):
    return ('<div class="card"><h3>%s</h3><ul>%s</ul>%s</div>'
            % (title, "".join("<li>%s</li>" % i for i in items), ('<span class="say">%s</span>' % say) if say else ""))

def main():
    F = site.FEATURES
    rows = "".join(f'<tr><td>{html.escape(f["tag"])}</td><td>{html.escape(f["short"])}</td><td class="where">{html.escape(f["where"])}</td></tr>' for f in F)
    doc = f"""<!doctype html><html><head><meta charset="utf-8"><title>Lyfra: everything it can do</title><style>{CSS}</style></head><body>

<section class="cover">
  <div class="brand"><img src="{LOGO}">LYFRA</div>
  <h1>Everything<br>Lyfra can do</h1>
  <p class="lead">Lyfra is an Android app that keeps a private record of your day (sleep, steps, food, money, meetings, phone habits) and lets Claude, ChatGPT or any AI assistant that supports MCP connectors read it and act on it. This is the complete list.</p>
  <div class="nums">
    <div><b>{len(F)}</b>feature areas in the app</div>
    <div><b>{TOOLS}</b>things your AI can read or do</div>
    <div><b>0</b>accounts, ads or trackers</div>
    <div><b>100%</b>of your data kept on your phone</div>
  </div>
  <div class="phones"><img src="{IMG}/today.jpg"><img src="{IMG}/money.jpg"><img src="{IMG}/tone.jpg"></div>
  <div class="foot"><span>Free and open source (AGPL-3.0) · Android 10+</span><span>Screenshots: real app, made-up data</span></div>
</section>

<section>
  <p class="part">Part 1</p>
  <h2>What Lyfra notices by itself</h2>
  <p class="sub">Once you allow a source, Lyfra collects from it in the background. Every source is optional and can be paused; nothing is typed in by hand unless you want to.</p>
  <table>
    <tr><th>Source</th><th>What it gives</th><th>Comes from</th></tr>
    <tr><td>Sleep</td><td>Duration, stages, efficiency, bed and wake times, regularity, sleep owed</td><td class="where">Your watch or band, through Health Connect</td></tr>
    <tr><td>Activity</td><td>Steps, active minutes, calories burned, workouts</td><td class="where">Health Connect</td></tr>
    <tr><td>Heart</td><td>Resting heart rate, daily range, HRV, blood oxygen</td><td class="where">Health Connect</td></tr>
    <tr><td>Money</td><td>Purchases, refunds, income and transfers, by category and merchant; subscriptions; odd charges</td><td class="where">Bank, card and UPI SMS; payment-app notifications</td></tr>
    <tr><td>Food orders &amp; places</td><td>Restaurants and shops you use, groceries bought to cook at home</td><td class="where">Order and payment notifications</td></tr>
    <tr><td>Calendar</td><td>Meetings, hours in meetings, back-to-back runs, clashes, trips</td><td class="where">Your phone's calendars</td></tr>
    <tr><td>Screen time</td><td>Time per app and per day, unlocks, late-night use</td><td class="where">Android usage access</td></tr>
    <tr><td>Notifications</td><td>How many per app and when; parsed details such as an order or a delivery</td><td class="where">Notification access</td></tr>
    <tr><td>Places</td><td>Time at home, office, gym or out, and drives between them (labels, not coordinates)</td><td class="where">Location, learned on the phone</td></tr>
    <tr><td>Calls</td><td>Daily counts: answered, missed, rejected, blocked. People you want to keep in touch with</td><td class="where">Call log (counts only)</td></tr>
    <tr><td>Phone</td><td>Battery level, time-to-empty forecast, data used, photos taken (count), listening minutes</td><td class="where">The phone itself</td></tr>
  </table>
  <h3>What you add yourself, by tapping or by telling your AI</h3>
  <ul class="plain">
    <li><b>Food and water</b>: a photo or a line of text becomes calories, protein, carbs, fat, fibre and vitamins. Photo estimates are approximate (about ±20–30%).</li>
    <li><b>Workouts and body readings</b>: exercises, sets, reps and weight; body weight, body fat and tape measurements.</li>
    <li><b>Mood and journal notes</b>: an end-of-day rating and short notes in your own words.</li>
    <li><b>Health file</b>: age, height, diet, conditions, allergies, medicines, family history, and uploaded lab reports or prescriptions.</li>
    <li><b>Goals and budgets</b>: sleep, steps, water, screen time, gym days, monthly or per-category spending.</li>
    <li><b>Cash spends</b> that no bank SMS would show.</li>
  </ul>
</section>

<section>
  <p class="part">Part 2</p>
  <h2>What the app does, with or without an AI</h2>
  <p class="sub">Lyfra is useful on its own. These are its {len(F)} feature areas and where to find each one.</p>
  <table>
    <tr><th>Area</th><th>What it does</th><th>Where</th></tr>
    {rows}
  </table>
  <h3>On your home screen and around the phone</h3>
  <ul class="plain">
    <li><b>Widgets</b>: your day at a glance, and a message widget showing your top task plus notes from your AI.</li>
    <li><b>Quick Settings tile</b> to leave a note for your AI, and <b>reminders</b> that fire even offline and can nag until done.</li>
    <li><b>Automations</b>: rules the phone runs by itself the moment something happens (arrive at the gym, battery low before a flight, bedtime).</li>
    <li><b>Weekly report card</b> every Sunday, and a morning recovery score.</li>
  </ul>
</section>

<section>
  <p class="part">Part 3</p>
  <h2>What your AI can do through Lyfra</h2>
  <p class="sub">Connect an assistant once and it gets {TOOLS} tools. It reads live from your phone and only changes things when you ask. Under each group is the kind of thing you can say.</p>
  <div class="grid">
    {card("Read your day", ["One-shot overview of any day", "Sleep, recovery, training load, heart, activity", "Screen time, notifications digest, calls, battery", "Where you were (home / office / gym / out)", "What Lyfra has learned: patterns and correlations"], "“How was my week? What should I change?”")}
    {card("Money", ["Transactions, spend by category or merchant, compared with last period", "Subscriptions and upcoming renewals", "Log cash spends, fix a category, exclude a payment", "Teach it rules: “payments to X are groceries”"], "“Where did my money go this month?”")}
    {card("Food &amp; water", ["Log a meal from a photo or a description", "Log water from “had 2 glasses”", "Daily totals against your targets; caffeine vs sleep", "Meal ideas from what you bought to cook at home"], "“Log this lunch.” (with a photo)")}
    {card("Gym &amp; body", ["Save your training split; plan today's session", "Tick off exercises and log sets from a quick chat", "Personal bests per exercise", "Body weight, body fat and measurements over time"], "“Plan today's session. I did legs on Monday.”")}
    {card("Health file", ["Read your profile before giving advice", "Update it when you tell it something new", "Read uploaded lab reports and summarise them in plain language"], "“Read my latest blood report and tell me what to ask my doctor.”")}
    {card("Tasks, reminders &amp; automations", ["Add, change, complete and list tasks with due dates and checklists", "Reminders the phone fires on its own", "Automations with triggers, conditions and actions", "Goals and budgets with progress"], "“Remind me to renew the insurance by Friday, and keep nagging.”")}
    {card("Reach you on the phone", ["Send a notification now", "Put a message on your home-screen widget", "Reply in the app's Chat tab; read what you left there", "Leave a note on your weekly report card"], "“Check on me every hour and nudge me if I'm behind.”")}
    {card("Coach tone, mood &amp; notes", ["Gentle, default, aggressive or brutal: overall or per area", "Optional humour: light, cheeky or roast", "Save journal notes; read mood next to sleep and activity"], "“Be brutal about the gym, gentle about money.”")}
    {card("Places &amp; logistics", ["Name places (“this is my gym”) and fix labels", "Calendar load, clashes and time to leave", "People you want to keep in touch with (initials only)"], "“Am I free before my 3 pm call?”")}
    {card("Housekeeping", ["Check which data is coming through and what's missing", "Ask the phone to refresh now", "Send a bug report or idea to Lyfra's developer for you"], "“Is everything syncing?”")}
  </div>
</section>

<section>
  <p class="part">Part 4</p>
  <h2>Privacy, and what Lyfra doesn't do</h2>
  <p class="sub">The short version: your life stays on your phone, and your AI only sees it while your phone is on and you have connected it.</p>
  <div class="good"><b>How your data is kept</b>
    <ul class="plain">
      <li>Stored in an encrypted database on your phone, with the key in the Android Keystore.</li>
      <li>No Lyfra account, no analytics, no ads. There is no Lyfra server holding your data.</li>
      <li>Your AI reaches the phone through a small relay that passes messages along and stores nothing about you. You can run your own for free.</li>
      <li>Your name and email never leave the phone. Other people's names become initials. Raw SMS text and exact coordinates stay on the phone.</li>
      <li>You can give a scheduled check-in a read-only key that can talk to you but can't change your data.</li>
      <li>The code is open source, so anyone can check all of this.</li>
    </ul>
  </div>
  <div class="note"><b>Good to know before you start</b>
    <ul class="plain">
      <li><b>Android only</b> (Android 10 or newer). There is no iPhone version.</li>
      <li><b>Not on the Play Store</b>: Google doesn't allow this kind of app to read SMS there, so you install the APK yourself. The install guide shows how, including Play Protect.</li>
      <li><b>Your phone must be on and online</b> for your AI to read anything, because nothing is kept in the cloud.</li>
      <li><b>Sleep, heart and steps need a watch or band</b> that writes to Health Connect.</li>
      <li><b>Your AI can't message you on its own.</b> Regular nudges need a scheduled task in your AI app (the install guide has the text to paste).</li>
      <li><b>It isn't medical or financial advice.</b> Insights come from your own numbers; food estimates from photos are approximate.</li>
      <li><b>Money tracking reads bank and payment alerts</b>, so it's only as complete as the SMS and notifications your bank sends.</li>
    </ul>
  </div>
  <h3>What you need</h3>
  <ul class="plain">
    <li>An Android phone (10+). A watch or band is optional but adds sleep, heart and steps.</li>
    <li>For the AI part: Claude, ChatGPT or another assistant that supports custom MCP connectors, and a relay address (your own, or one shared with you).</li>
    <li>About ten minutes: see the guide <i>Installing Lyfra and connecting your AI</i>.</li>
  </ul>
  <p class="small" style="margin-top:6mm">Every screenshot in this document is from the real app with made-up data: no name, place, amount, task, meeting or health detail in it belongs to a real person.</p>
</section>
</body></html>"""
    out_html = ROOT / "docs" / "capabilities.html"
    out_html.write_text(doc)
    chrome = shutil.which("google-chrome") or shutil.which("chromium")
    pdf = ROOT / "docs" / "Lyfra-Capabilities.pdf"
    subprocess.run([chrome, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", "--allow-file-access-from-files",
                    f"--print-to-pdf={pdf}", out_html.as_uri()], check=True, capture_output=True)
    out_html.unlink()
    (ROOT / "website" / "downloads").mkdir(exist_ok=True)
    shutil.copyfile(pdf, ROOT / "website" / "downloads" / "Lyfra-Capabilities.pdf")
    print("wrote", pdf, "and website/downloads/Lyfra-Capabilities.pdf;", TOOLS, "tools")

if __name__ == "__main__":
    main()
