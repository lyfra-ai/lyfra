#!/usr/bin/env python3
"""Builds docs/Lyfra-Install.pdf, a step-by-step install guide to share with people.

Run from the repo root:  python3 tools/build-install-pdf.py   (needs Google Chrome, headless)
Keep it in step with docs/INSTALL.md and the Install section of website/index.html.
"""
import os, pathlib, subprocess, shutil

ROOT = pathlib.Path(__file__).resolve().parent.parent
LOGO = (ROOT / "website" / "logo.svg").as_uri()
# A relay address to print in the guide (a shared relay you run for friends). Unset = the public guide, which says
# "your relay's address". With it set, the PDF goes to LYFRA_GUIDE_OUT (never into docs/ or the website).
RELAY = os.environ.get("LYFRA_GUIDE_RELAY", "").rstrip("/")
OUT = os.environ.get("LYFRA_GUIDE_OUT", "")
ADDR = RELAY or "https://&lt;your-relay&gt;"

FIRST_MESSAGE = """I've just connected Lyfra, my phone app. Please set it up with me:
1. Call get_data_status and tell me which of my data is coming through and what's missing.
2. Call get_overview and give me a short summary of today.
3. Read my health file (get_health_profile). If it's empty, ask me for my age, height, weight, diet, conditions, injuries, allergies and medicines, and save them.
4. Ask me my main goals (steps, sleep, a monthly budget, gym days) and save them with set_goal.
5. Ask how strict you should be with me (gentle, default, aggressive or brutal) and whether I want humour (light, cheeky or roast me), then save it with set_coach_tone.
6. Offer to set up a regular check-in as a scheduled task.
My name is ____. Keep your answers short."""
CHECKIN = "Every hour from 08:00 to 22:00, check Lyfra: get_inbox, then get_overview. If something needs me now (steps behind, a meeting soon, battery low, over a budget, late-night scrolling), send one short notification; otherwise put one useful line on my widget. Match my coach tone and don't repeat a nudge within 3 hours."

CSS = """
@page { size: A4; margin: 0 }
* { box-sizing: border-box }
body { zoom: .9; font: 10.8pt/1.55 "Inter","Segoe UI",Roboto,system-ui,sans-serif; color:#1f2937; margin:0 }
section { padding: 18mm 18mm; break-after: page; -webkit-box-decoration-break: clone; box-decoration-break: clone }
section:last-child { break-after: auto }
h1,h2,h3 { color:#1e1b4b; letter-spacing:-.01em }
h2 { font-size:19pt; margin:0 0 3mm } h3 { font-size:12.5pt; margin:5mm 0 1.5mm }
p { margin:0 0 2.5mm } ul, ol { margin:1mm 0 3mm; padding-left:6mm } li { margin:1mm 0 }
.cover { height: calc(296.4mm / .9); display:flex; flex-direction:column; background:linear-gradient(160deg,#1e1b4b 0%,#4338ca 55%,#7c3aed 100%); color:#e0e7ff; padding:26mm 22mm 18mm; -webkit-print-color-adjust:exact; print-color-adjust:exact }
.cover .brand { display:flex; align-items:center; gap:12px; font-weight:800; letter-spacing:.12em; font-size:15pt; color:#fff }
.cover .brand img { width:40px; height:40px; border-radius:10px; background:#fff }
.cover h1 { color:#fff; font-size:34pt; line-height:1.05; margin:18mm 0 5mm }
.cover .lead { font-size:13pt; max-width:150mm }
.cover .glance { margin-top:12mm; display:grid; gap:3.2mm }
.cover .glance div { display:flex; gap:4mm; align-items:center; background:rgba(255,255,255,.1); border:1px solid rgba(255,255,255,.18); border-radius:4mm; padding:3mm 4.5mm; font-size:11.2pt; color:#fff }
.cover .glance span { flex:0 0 8mm; height:8mm; border-radius:50%; background:#fff; color:#4338ca; display:grid; place-items:center; font-weight:800 }
.cover .meta { margin-top:auto; font-size:9.6pt; color:#c7d2fe }
.step { display:grid; grid-template-columns: 11mm 1fr; gap:4mm; margin:0 0 5mm }
.num { width:10mm; height:10mm; border-radius:50%; background:#4f46e5; color:#fff; display:grid; place-items:center; font-weight:800; font-size:12pt; margin-top:1mm }
.step h3 { margin-top:1.5mm }
.path { display:inline-block; background:#eef2ff; color:#3730a3; border-radius:2.5mm; padding:.6mm 2.6mm; font-weight:600; font-size:9.8pt; white-space:nowrap }
.good { background:#ecfdf5; border:1px solid #a7f3d0; color:#065f46; border-radius:3.5mm; padding:3.5mm 4.5mm; margin:3mm 0 }
.good b, .warn b, .info b { display:block; margin-bottom:1mm }
.warn { background:#fffbeb; border:1px solid #fde68a; color:#78350f; border-radius:3.5mm; padding:3.5mm 4.5mm; margin:3mm 0 }
.info { background:#eef2ff; border:1px solid #e0e7ff; color:#3730a3; border-radius:3.5mm; padding:3.5mm 4.5mm; margin:3mm 0 }
.mocks { display:flex; gap:3mm; margin:2.5mm 0 1mm; flex-wrap:nowrap; align-items:stretch }
.mock { width:46mm; border:1.4mm solid #0b0b10; border-radius:5mm; background:#fff; padding:3mm 3.5mm; font-size:8.6pt; color:#111827 }
.mock .t { font-weight:700; font-size:9.6pt; margin-bottom:2mm }
.mock .row { display:flex; justify-content:space-between; align-items:center; gap:3mm; padding:2mm 0; border-top:1px solid #f1f5f9 }
.mock .cap { text-align:center; font-size:8.4pt; color:#6b7280; margin-top:1.5mm }
.sw { flex:0 0 9mm; height:5mm; border-radius:3mm; background:#cbd5e1; position:relative }
.sw::after { content:""; position:absolute; top:.6mm; left:.7mm; width:3.8mm; height:3.8mm; border-radius:50%; background:#fff }
.sw.on { background:#16a34a } .sw.on::after { left:auto; right:.7mm }
.mock .btn { display:inline-block; margin-top:2mm; padding:1.2mm 3mm; border-radius:2mm; border:1px solid #c7d2fe; color:#3730a3; font-weight:600 }
.mock .btn.fill { background:#4f46e5; color:#fff; border-color:#4f46e5 }
.arrow { align-self:center; font-size:18pt; color:#6366f1 }
code { background:#f3f4f6; border-radius:1.5mm; padding:.2mm 1.5mm; font-size:9.4pt }
pre { background:#111827; color:#e5e7eb; border-radius:3mm; padding:3mm 4mm; font-size:8.8pt; white-space:pre-wrap }
.faq h3 { font-size:11.2pt; margin:4mm 0 1mm }
.small { font-size:8.8pt; color:#6b7280 }
.part { font-size:9.5pt; letter-spacing:.12em; text-transform:uppercase; color:#6366f1; font-weight:700; margin:0 0 1.5mm }
.copy { background:#f8fafc; border:1px solid #e2e8f0; border-left:1.2mm solid #6366f1; border-radius:2.5mm; padding:3mm 4mm; font:8.9pt/1.5 "Inter","Segoe UI",Roboto,sans-serif; white-space:pre-wrap; color:#111827; margin:2mm 0 3mm }
.addr { display:block; background:#111827; color:#e5e7eb; border-radius:2.5mm; padding:2.2mm 3.5mm; font:9.6pt ui-monospace,Menlo,Consolas,monospace; margin:1.5mm 0 2.5mm; word-break:break-all }
.mock .field { border:1px solid #cbd5e1; border-radius:1.8mm; padding:1.4mm 2mm; margin:1.2mm 0; color:#475569; font-size:8pt }
.mock .field b { display:block; font-size:6.8pt; color:#94a3b8; font-weight:600 }
.mock .ok { color:#16a34a; font-weight:700; margin-top:1.5mm }
table.two { width:100%; border-collapse:collapse; margin:2mm 0 3mm; font-size:9.6pt }
table.two td, table.two th { border:1px solid #e5e7eb; padding:2mm 2.6mm; text-align:left; vertical-align:top }
table.two th { background:#f8fafc; color:#1e1b4b }
"""

def mock(title, rows, cap, btn=None):
    r = ""
    for t, on in rows:
        sw = "" if on is None else '<span class="sw%s"></span>' % (" on" if on else "")
        r += '<div class="row"><span>%s</span>%s</div>' % (t, sw)
    b = "".join('<span class="btn%s">%s</span> ' % (" fill" if f else "", t) for t, f in (btn or []))
    return '<div class="mock"><div class="t">%s</div>%s%s<div class="cap">%s</div></div>' % (title, r, b, cap)

def screen(title, fields, btns, ok=None, cap=""):
    f = "".join('<div class="field"><b>%s</b>%s</div>' % (k, v) for k, v in fields)
    b = "".join('<span class="btn%s">%s</span> ' % (" fill" if fill else "", t) for t, fill in btns)
    return '<div class="mock" style="width:62mm"><div class="t">%s</div>%s%s%s<div class="cap">%s</div></div>' % (title, f, b, ('<div class="ok">%s</div>' % ok) if ok else "", cap)

def main():
    doc = f"""<!doctype html><html><head><meta charset="utf-8"><title>Installing Lyfra</title><style>{CSS}</style></head><body>

<section class="cover">
  <div class="brand"><img src="{LOGO}">LYFRA</div>
  <h1>Installing Lyfra<br>and connecting your AI</h1>
  <p class="lead">Part 1: install the app (about five minutes). Part 2: connect Claude, ChatGPT or another AI assistant (about five more). You need Android 10 or newer.</p>
  <div class="glance">
    <div><span>1</span>Download the Lyfra APK</div>
    <div><span>2</span>If Play Protect blocks it: allow this one install, then turn protection straight back on</div>
    <div><span>3</span>Allow your browser or Files app to install it</div>
    <div><span>4</span>Android 13+: allow restricted settings for Lyfra</div>
    <div><span>5</span>Open Lyfra, follow the walkthrough, set battery to Unrestricted</div>
    <div><span>6</span>In Lyfra: enter your relay address, tap Generate token, save</div>
    <div><span>7</span>In your AI app: add Lyfra as a connector and sign in with your key</div>
    <div><span>8</span>Send the first message so your AI sets itself up</div>
  </div>
  <p class="meta">Free and open source (AGPL-3.0). The code is public to read, and every release lists a checksum you can verify.</p>
</section>

<section>
  <h2>Before you start</h2>
  <h3>Why isn't Lyfra on the Play Store?</h3>
  <p>Lyfra reads your bank SMS to track spending. Google only lets a few kinds of apps (like your default SMS app) read SMS through the Play Store, so Lyfra is installed directly from its APK file instead. This is called sideloading; it's a normal Android feature.</p>
  <h3>Why might Play Protect block it?</h3>
  <p>Google Play Protect checks apps installed from outside the Play Store. Any sideloaded app that asks for SMS and notification access can be blocked, not just Lyfra. In some countries, India included, the message is <b>"App blocked to protect your device"</b>, sometimes with no button to continue.</p>
  <div class="good"><b>Our advice: keep Play Protect on.</b>Play Protect is a good safety feature and you should keep it switched on. If you do need to turn it off to install Lyfra, do it only for the minute the install takes, and switch it back on straight away (step 2 shows exactly how). Lyfra keeps working, and its updates aren't affected.</div>
  <h3>A quick safety checklist</h3>
  <ul>
    <li>Only install an APK from <b>Lyfra's own website</b>, or one sent to you directly by someone you trust who uses Lyfra. Never from a random website or forwarded group message.</li>
    <li>The file is named <code>lyfra-&lt;version&gt;.apk</code>, for example <code>lyfra-v0.5.15.apk</code>.</li>
    <li>If you're comfortable with a computer, check the file first (step 1).</li>
    <li>Everything Lyfra collects stays encrypted on your phone. Each permission it asks for is optional and explained on screen.</li>
  </ul>
</section>

<section>
  <div class="step"><div class="num">1</div><div>
    <h3>Download the APK</h3>
    <p>On your phone, open Lyfra's website and tap <b>Download the latest APK</b> (or open the <code>lyfra-&lt;version&gt;.apk</code> file you were sent). Chrome may say the file "can be harmful": tap <b>Download anyway</b>. That message appears for every APK.</p>
    <p class="small">Optional, on a computer: put the APK and the <code>SHA256SUMS.txt</code> published next to it in one folder and run <code>sha256sum -c SHA256SUMS.txt</code>. It should say <b>OK</b>.</p>
  </div></div>

  <div class="step"><div class="num">2</div><div>
    <h3>If Play Protect blocks it: allow this one install</h3>
    <p><b>First, try the safe way.</b> Open the downloaded file. If Play Protect shows a warning with <b>More details → Install anyway</b>, use that. Play Protect stays on and you can skip the rest of this step.</p>
    <div class="mocks">
      {mock("Play Protect warning", [("A warning about this app", None)], "If you see Install anyway, use it", [("More details", False), ("Install anyway", True)])}
    </div>
    <p><b>Only if there's no Install anyway button</b> (common in India: "App blocked to protect your device"), pause Play Protect for this one install:</p>
    <ol>
      <li>Open the <b>Play Store</b> → tap your <b>profile picture</b> (top right) → <b>Play Protect</b>.</li>
      <li>Tap the <b>⚙ settings</b> icon (top right) → turn off <b>Scan apps with Play Protect</b> → confirm.</li>
      <li>Install Lyfra (step 3 below).</li>
      <li><b>Go straight back</b> to the same screen and turn <b>Scan apps with Play Protect</b> on again.</li>
    </ol>
    <div class="mocks">
      {mock("Play Protect settings", [("Scan apps with Play Protect", False), ("Other Play Protect options", None)], "a) Off, only while you install")}
      <span class="arrow">→</span>
      {mock("Install Lyfra", [("Do you want to install this app?", None)], "b) Install (step 3)", [("Install", True)])}
      <span class="arrow">→</span>
      {mock("Play Protect settings", [("Scan apps with Play Protect", True), ("Other Play Protect options", None)], "c) Back on right away")}
    </div>
    <div class="warn"><b>Please don't leave Play Protect off.</b>It protects you from harmful apps from anywhere. Turning it off is your choice and only needed for this one install. Turn it back on as soon as Lyfra is installed, and only ever do this for the genuine Lyfra APK.</div>
  </div></div>
</section>

<section>
  <div class="step"><div class="num">3</div><div>
    <h3>Install</h3>
    <p>Open the downloaded file (from the Chrome download bar, or <span class="path">Files → Downloads</span>). Android asks to allow installing unknown apps from that app:</p>
    <ol><li>Tap <b>Settings</b> → turn on <b>Allow from this source</b>.</li><li>Go back → tap <b>Install</b> → <b>Open</b>.</li></ol>
    <div class="info"><b>Tidy up afterwards (optional)</b>You can turn "Allow from this source" back off. Lyfra updates itself, and each update file is checked against its published checksum before it installs.</div>
  </div></div>

  <div class="step"><div class="num">4</div><div>
    <h3>Android 13 and newer: allow restricted settings</h3>
    <p>Android keeps sideloaded apps from getting notification access until you allow it. If Lyfra's walkthrough says a permission is greyed out or "restricted":</p>
    <ol>
      <li><span class="path">Settings → Apps → Lyfra</span></li>
      <li>Tap <b>⋮</b> (top right) → <b>Allow restricted settings</b> → confirm with your PIN or fingerprint.</li>
      <li>Go back to Lyfra and grant the permission again.</li>
    </ol>
  </div></div>

  <div class="step"><div class="num">5</div><div>
    <h3>Open Lyfra and follow the walkthrough</h3>
    <p>Each screen explains what a permission is for and what is kept: Health Connect, SMS, notifications, usage access, calendar, location and more. <b>All are optional</b>: Lyfra works with whatever you allow, and you can change your mind any time in Settings.</p>
    <div class="info"><b>Samsung, Xiaomi, OnePlus, Vivo, Oppo and similar phones</b>Set battery use to Unrestricted so the phone doesn't stop Lyfra in the background: <span class="path">Settings → Apps → Lyfra → Battery → Unrestricted</span>.</div>
    <p>Then add the Lyfra widget (long-press the home screen → <b>Widgets</b> → Lyfra) and, if you like, the <b>Note for your AI</b> tile in Quick Settings.</p>
  </div></div>

</section>

<section>
  <p class="part">Part 2 · Connect your AI</p>
  <h2>How the connection works</h2>
  <p>Lyfra works on its own. Connecting an AI assistant lets it read your day and help: answer questions, log meals from a photo, plan the gym, nudge you. Three things are involved:</p>
  <table class="two">
    <tr><th style="width:28%">Relay address</th><td>A small server that only passes messages between your AI and your phone. It stores nothing about you. __RELAYLINE__</td></tr>
    <tr><th>Device token</th><td>Your phone's own password for the relay. You make it in the app with <b>Generate token</b>. Never share it.</td></tr>
    <tr><th>Connector key</th><td>The password your AI uses. The app works it out from your device token and shows it as <b>Copy key</b>. A new device token means a new key.</td></tr>
  </table>

  <div class="step"><div class="num">6</div><div>
    <h3>In Lyfra: relay address, token, save</h3>
    <ol>
      <li>In the setup walkthrough this is the <b>Your relay</b> step. Have a relay address? Fill it in now. No relay yet? Tap <b>Try free for 2 weeks</b> to use a trial relay for 14 days (it fills in the address and token for you; continue at <b>● Connected</b>), or tap <b>Skip for now</b> and come back later in <span class="path">Lyfra → Settings → Your AI → AI connection</span>.</li>
      <li>In <b>Relay URL</b>, type the relay address exactly (the one you were given, or your own):<span class="addr">__ADDR__</span></li>
      <li>Tap <b>Generate token</b>. A long random token appears in <b>Device token</b>: this phone's own password for the relay.</li>
      <li>Tap <b>Save &amp; sync</b> (in the walkthrough: <b>Save &amp; connect</b>).</li>
      <li>Wait until the screen says <b>● Connected</b>. That means your phone and the relay can talk.</li>
    </ol>
    <div class="mocks">
      __SCREEN_A__
      <span class="arrow">→</span>
      __SCREEN_B__
    </div>
    <div class="warn"><b>Generate the token once.</b>Every new token disconnects your AI and needs step 7 again. If Lyfra asks "Make a new token?", choose "Keep current" unless you really want to start over.</div>
  </div></div>
</section>

<section>
  <div class="step"><div class="num">7</div><div>
    <h3>In your AI app: add Lyfra as a connector</h3>
    <p><b>Claude</b> (claude.ai in a browser, or the Claude desktop app; the connector then also works in the Claude phone app):</p>
    <ol>
      <li><span class="path">Settings → Connectors → Add custom connector</span></li>
      <li><b>Name:</b> Lyfra. <b>URL:</b> the relay address with <code>/mcp</code> on the end:<span class="addr">__ADDR__/mcp</span></li>
      <li>If it asks how to sign in, choose <b>OAuth</b> (leave any client ID or secret boxes empty). Tap <b>Add</b>, then <b>Connect</b>.</li>
      <li>A Lyfra sign-in page opens. In the Lyfra app, tap <b>Copy key</b> (under "Add to your AI"), paste it into the page and tap <b>Connect</b>.</li>
      <li>Claude asks which Lyfra tools it may use. Allow them (you can choose "always allow" for reading tools).</li>
    </ol>
    <div class="mocks">
      __SCREEN_C__
      <span class="arrow">→</span>
      __SCREEN_D__
    </div>
    <p><b>The quick way instead:</b> in Lyfra tap <b>Copy link</b> and paste that whole link as the connector URL, with no sign-in. The link contains your key, so treat it like a password and never post it.</p>
    <p><b>ChatGPT and other assistants:</b> any app that supports custom MCP connectors works the same way: find <b>Connectors</b> (sometimes under Apps, Developer mode or MCP servers) in its settings, add a connector with the same URL, and sign in with your key. Menu names differ between apps and plans.</p>
  </div></div>
</section>

<section>
  <div class="step"><div class="num">8</div><div>
    <h3>Send the first message</h3>
    <p>Start a <b>new chat</b>, make sure Lyfra is switched on for it, and paste this (with your name):</p>
    <div class="copy">__FIRST__</div>
    <p><b>Recommended: a regular check-in.</b> Your AI can't message you on its own, so the coaching works best as a scheduled task in your AI app. Say yes when it offers, or create a scheduled task yourself with this text:</p>
    <div class="copy">__CHECKIN__</div>
    <h3>Good things to ask afterwards</h3>
    <ul>
      <li>"How did I sleep this week compared with last week?"</li>
      <li>"Where did my money go this month?"</li>
      <li>(with a photo of your plate) "Log this meal."</li>
      <li>"Plan my gym session for today."</li>
      <li>"Remind me to drink water every two hours until 6 pm."</li>
      <li>"Be brutal about the gym, gentle about money, and roast me when I slip."</li>
    </ul>
    <div class="info"><b>Where your data is</b>Everything your AI reads comes live from your phone. The relay passes messages along and stores nothing about you. If your phone is off or offline, your AI can't see anything until it's back.</div>
  </div></div>
</section>

<section class="faq">
  <h2>If the AI connection doesn't work</h2>
  <h3>The AI says your phone is offline or not connected</h3>
  <p>Open Lyfra → Settings → AI connection. It should say <b>● Connected</b>. If it does and the AI still can't reach the phone, the AI is signed in with an old key: this happens after generating a new token. In your AI app, disconnect Lyfra, connect again, and paste the key from <b>Copy key</b> as it is now.</p>
  <h3>"That key isn't right" on the sign-in page</h3>
  <p>Wait until Lyfra says ● Connected, then copy the key again and paste it without extra spaces. Don't generate a new token in between.</p>
  <h3>"Not found" or "couldn't start sign-in" when adding the connector</h3>
  <p>The URL must be the relay address followed by <code>/mcp</code> and nothing else when you sign in with OAuth. If you pasted the whole link from Copy link, choose no sign-in instead.</p>
  <h3>Lyfra stays on "Connecting…" or says the token wasn't accepted</h3>
  <p>Check the relay address for typos. If Lyfra says the relay didn't accept the token, another phone connected to that relay first (or a token was set on it by hand): see "Changing phones later" in the appendix.</p>
  <h3>The connection drops during the day</h3>
  <p>Set battery to Unrestricted (step 5) and tap <b>Allow in background</b> if Lyfra shows it. The phone needs internet for your AI to read anything: nothing is stored on the relay.</p>
  <h3>Some data is missing</h3>
  <p>Ask your AI to "call get_data_status". It lists what's coming through and which permission to grant in Lyfra for the rest.</p>
  <h3>You changed phones or reinstalled</h3>
  <p>Do step 6 again on the new phone (a new token), then step 7 (sign your AI in again with the new key).</p>
</section>

<section>
  <p class="part">Appendix</p>
  <h2>Setting up your own relay</h2>
  <p>Skip this page if someone gave you a relay address. Otherwise this is how you get one. It runs on Cloudflare's free plan, under your own account, so nobody else is in the middle. You need a computer with <b>Node.js</b> and about five minutes, once.</p>
  <div class="step"><div class="num">A</div><div>
    <h3>Create a free Cloudflare account</h3>
    <p>Sign up at cloudflare.com. The free plan is enough; no card is needed for a Worker.</p>
  </div></div>
  <div class="step"><div class="num">B</div><div>
    <h3>Get the relay code and deploy it</h3>
    <p>In a terminal, from a copy of Lyfra's source code:</p>
    <div class="copy" style="font-family:ui-monospace,Menlo,Consolas,monospace;font-size:8.6pt">cd lyfra/relay
npm install
npx wrangler login                         # opens Cloudflare in your browser
npx wrangler kv namespace create UPDATES   # put the id it prints into wrangler.toml
npx wrangler deploy</div>
    <p>The last command prints your relay address, like <code>https://lyfra-relay.&lt;your-name&gt;.workers.dev</code>. Open that address with <code>/health</code> on the end in a browser: it should answer <code>{{"ok":true}}</code>.</p>
  </div></div>
  <div class="step"><div class="num">C</div><div>
    <h3>Connect your phone straight away (step 6)</h3>
    <p>In Lyfra, type that address as the relay address, tap <b>Generate token</b>, then Save. There are no passwords to create: <b>a new relay belongs to the first phone that connects to it</b>, and after that it accepts only that phone. So do this right after deploying, then carry on with step 7.</p>
    <div class="info"><b>Changing phones later</b>The relay remembers your phone's token (as a hash, never the token itself). To connect a different phone, remove that record first: the relay's README shows the one command. People who prefer to set the token themselves can do that too; the README explains how.</div>
  </div></div>
</section>

<section class="faq">
  <h2>If the install goes wrong</h2>
  <h3>"App not installed" or "conflicts with an existing package"</h3>
  <p>An older Lyfra built by someone else (with a different signature) is already on the phone. Back up from that app first if you need its data, uninstall it, then install again.</p>
  <h3>Play Protect still blocks it after turning scanning off</h3>
  <p>Close the Play Store, open the APK again from Files → Downloads. If it still fails, restart the phone and try once more. Remember to turn scanning back on afterwards.</p>
  <h3>Play Protect later shows a warning about Lyfra</h3>
  <p>Play Protect may mention apps that weren't installed from the Play Store. You decide what to do; Lyfra's code is public, so anyone can check what it does.</p>
  <h3>A permission is greyed out</h3>
  <p>See step 4 (Allow restricted settings).</p>
  <h3>Data stops updating in the background</h3>
  <p>Set battery to Unrestricted (step 5), and open Lyfra once after a phone restart.</p>
  <h3>Removing Lyfra</h3>
  <p><span class="path">Settings → Apps → Lyfra → Uninstall</span>. Everything Lyfra stored is on the phone, so it's removed with the app (encrypted backups you made stay in your backup folder until you delete them).</p>
  <div class="good" style="margin-top:7mm"><b>One last check</b>If you paused Play Protect during the install, make sure it's on again: <span class="path">Play Store → profile picture → Play Protect → ⚙ → Scan apps with Play Protect</span> should be on.</div>
</section>
</body></html>"""
    doc = (doc.replace("__ADDR__", ADDR).replace("__FIRST__", FIRST_MESSAGE).replace("__CHECKIN__", CHECKIN)
        .replace("__RELAYLINE__", "The person who gave you this guide runs one for you; its address is in step 6." if RELAY else "If the person who shared Lyfra with you gave you a relay address, use that one. Otherwise you create your own for free in about ten minutes: see <b>Setting up your own relay</b> at the end of this guide.")
        .replace("__SCREEN_A__", screen("AI connection", [("Relay URL", ADDR), ("Device token", "••••••••••••••••")], [("Generate token", False), ("Save & sync", True)], cap="a) Address, Generate token, Save"))
        .replace("__SCREEN_B__", screen("AI connection", [("Answer your AI live from this phone", "on")], [("Copy link", False), ("Copy key", True)], ok="● Connected", cap="b) Connected: now Copy key"))
        .replace("__SCREEN_C__", screen("Add custom connector", [("Name", "Lyfra"), ("URL", ADDR + "/mcp"), ("Authentication", "OAuth")], [("Add", True)], cap="c) In Claude"))
        .replace("__SCREEN_D__", screen("Connect Claude to Lyfra", [("Connector key", "paste the key from Copy key")], [("Connect", True)], cap="d) The Lyfra sign-in page")))
    out_html = ROOT / "docs" / "install-guide.html"
    out_html.write_text(doc)
    chrome = shutil.which("google-chrome") or shutil.which("chromium")
    pdf = pathlib.Path(OUT) if RELAY else ROOT / "docs" / "Lyfra-Install.pdf"
    if RELAY and not OUT: raise SystemExit("Set LYFRA_GUIDE_OUT to where the shared-relay guide should go (outside docs/ and website/).")
    subprocess.run([chrome, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", "--allow-file-access-from-files",
                    f"--print-to-pdf={pdf}", out_html.as_uri()], check=True, capture_output=True)
    out_html.unlink()
    if RELAY: print("wrote", pdf, "(names a relay: share it privately, it is not part of the repo or website)"); return
    print("wrote", pdf)  # the website links the shorter quick start instead (tools/build-quickstart-pdf.py)

if __name__ == "__main__":
    main()
