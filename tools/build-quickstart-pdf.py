#!/usr/bin/env python3
"""Builds docs/Lyfra-Quick-Start.pdf: the shortest path for a new person, using the free 2-week trial.

Run from the repo root:  python3 tools/build-quickstart-pdf.py   (needs Google Chrome, headless)
Only true for builds made with TRIAL_URL (they show "Try free for 2 weeks"). Keep it in step with the
walkthrough's "Your relay" and "Connect your assistant" pages and with docs/INSTALL.md.
"""
import pathlib, shutil, subprocess

ROOT = pathlib.Path(__file__).resolve().parent.parent
LOGO = (ROOT / "website" / "logo.svg").as_uri()
SITE = "lyfra-ai.github.io"

FIRST = ("I've just connected Lyfra, my phone app. Call get_data_status and get_overview, tell me what's coming "
         "through, then ask me my goals and how strict you should be with me. Keep your answers short.")

CSS = """
@page { size: A4; margin: 0 }
* { box-sizing: border-box }
body { zoom: .86; font: 10.6pt/1.45 "Inter","Segoe UI",Roboto,system-ui,sans-serif; color:#1f2937; margin:0 }
section { padding: 12mm 17mm; break-after: page }
section:last-child { break-after: auto }
.top { display:flex; align-items:center; gap:12px; background:linear-gradient(135deg,#1e1b4b,#4338ca 60%,#7c3aed); color:#fff;
       margin:-12mm -17mm 6mm; padding:10mm 17mm; -webkit-print-color-adjust:exact; print-color-adjust:exact }
.top img { width:44px; height:44px; border-radius:11px; background:#fff }
.top h1 { font-size:23pt; margin:0; line-height:1.1 } .top p { margin:2px 0 0; color:#e0e7ff; font-size:12pt }
h2 { color:#1e1b4b; font-size:15pt; margin:0 0 3mm }
.need { background:#eef2ff; border-radius:10px; padding:3mm 5mm; margin-bottom:5mm; -webkit-print-color-adjust:exact; print-color-adjust:exact }
.need b { color:#312e81 }
.step { display:flex; gap:5mm; margin:0 0 4mm; break-inside:avoid }
.n { flex:none; width:11mm; height:11mm; border-radius:50%; background:#4338ca; color:#fff; font-weight:800; font-size:14pt;
     display:flex; align-items:center; justify-content:center; -webkit-print-color-adjust:exact; print-color-adjust:exact }
.step h3 { margin:1mm 0 1.2mm; font-size:13pt; color:#1e1b4b }
.step p { margin:0 0 1.5mm } .step ul { margin:1mm 0 0; padding-left:5mm } .step li { margin:.8mm 0 }
.tap { display:inline-block; border:1.4px solid #4338ca; color:#312e81; border-radius:999px; padding:0 8px; font-weight:700; white-space:nowrap }
.ok { color:#15803d; font-weight:700 }
.tip { background:#fffbeb; border-left:4px solid #f59e0b; padding:2.5mm 4mm; border-radius:0 8px 8px 0; margin-top:2mm; font-size:10.5pt;
       -webkit-print-color-adjust:exact; print-color-adjust:exact }
.copy { background:#f3f4f6; border-radius:8px; padding:3mm 4mm; font-size:10.5pt; margin-top:2mm; -webkit-print-color-adjust:exact; print-color-adjust:exact }
table { border-collapse:collapse; width:100%; font-size:10.5pt } td { border-top:1px solid #e5e7eb; padding:2.2mm 2mm; vertical-align:top }
td:first-child { font-weight:700; color:#1e1b4b; width:38% }
.foot { color:#6b7280; font-size:9.5pt; margin-top:5mm }
"""

def step(n, title, body):
    return f'<div class="step"><div class="n">{n}</div><div><h3>{title}</h3>{body}</div></div>'

def tap(s):
    return f'<span class="tap">{s}</span>'

def main():
    page1 = f"""
<section>
  <div class="top"><img src="{LOGO}"><div><h1>Lyfra quick start</h1><p>Try it free for 2 weeks. About 10 minutes. No server to set up.</p></div></div>
  <div class="need"><b>You need:</b> an Android phone (Android 10 or newer) and a Claude account. Any Claude plan works; the Free plan allows one custom connector.</div>
  {step(1, "Download and install", f'''<p>On your phone, open <b>{SITE}</b> and tap {tap("Download")}. Open the file, allow your browser to install apps if it asks, then tap {tap("Install")}.</p>
    <div class="tip"><b>Play Protect blocked it?</b> That happens because Lyfra reads SMS and notifications and is not on the Play Store. If the warning has <b>More details → Install anyway</b>, use that. If not: Play Store → your picture → Play Protect → ⚙ → turn off <b>Scan apps with Play Protect</b>, install Lyfra, then turn it back on straight away.</div>''')}
  {step(2, "Open Lyfra and go through the setup", f'''<p>Each screen asks for one thing and says why. Tap {tap("Allow")} for what you want and {tap("Skip")} for the rest. Everything is optional and stays on your phone.</p>
    <div class="tip"><b>A switch is greyed out or says "restricted"?</b> Phone Settings → Apps → Lyfra → ⋮ (top right) → <b>Allow restricted settings</b>. Then go back to Lyfra and try again.</div>''')}
  {step(3, "On the “Your relay” screen, start the free trial", f'''<p>Tap {tap("Try free for 2 weeks")}, read the short note, then tap {tap("Start trial")}.</p>
    <p>Wait until you see <span class="ok">● Connected</span>, then tap {tap("Next")}. You don't type anything on this screen.</p>''')}
  {step(4, "Copy your private link", f'''<p>The next screen is <b>Connect your assistant</b>. Tap {tap("Copy link")}.</p>
    <p>This link is like a password to your data. Don't post it or share it.</p>''')}
  {step(5, "Add Lyfra to Claude", f'''<p>Open <b>claude.ai/customize/connectors</b> (or Claude → Settings → Connectors).</p>
    <ul><li>Tap {tap("+ Add")} then {tap("Add custom connector")}.</li>
    <li>Name: <b>Lyfra</b>. URL: paste the link you copied.</li>
    <li>Tap {tap("Add")}.</li></ul>
    <div class="tip">If the link is on your phone and Claude is on your computer, send the link to yourself in a private note or message, then delete it.</div>''')}
</section>"""
    page2 = f"""
<section>
  {step(6, "Say hello", f'''<p>Start a new chat in Claude. Tap {tap("+")} → <b>Connectors</b> and switch <b>Lyfra</b> on. Then send this:</p>
    <div class="copy">{FIRST}</div>
    <p style="margin-top:2mm">Claude will tell you what it can see and ask about your goals. After that, just ask: “How did I sleep?”, “Where did my money go this week?”, “Log this lunch.”</p>''')}
  <h2 style="margin-top:7mm">What the free trial means</h2>
  <table>
    <tr><td>Where your data lives</td><td>On your phone, encrypted. The trial relay stores none of it.</td></tr>
    <tr><td>What passes through</td><td>Your AI's questions and your phone's answers pass through a relay run by Lyfra's developer, in readable form. For these two weeks you are trusting that person.</td></tr>
    <tr><td>How long</td><td>14 days from your first connection. The app shows the days left.</td></tr>
    <tr><td>What is switched off</td><td>Sending photos and health-record pages to your AI, and the Do Not Disturb and pause-app actions.</td></tr>
    <tr><td>After the trial</td><td>Set up your own relay: free, about ten minutes, and then nobody is in between. The steps are with the source code on GitHub.</td></tr>
  </table>
  <h2 style="margin-top:7mm">If something doesn't work</h2>
  <table>
    <tr><td>Claude says it can't reach Lyfra</td><td>Open Lyfra → Settings → AI connection and check it says ● Connected. If you added the link within a minute of starting the trial, wait a minute and try again.</td></tr>
    <tr><td>It worked, then stopped</td><td>Your phone is stopping Lyfra in the background. Phone Settings → Apps → Lyfra → Battery → <b>Unrestricted</b>. This matters most on Samsung, Xiaomi, OnePlus, Vivo and Oppo.</td></tr>
    <tr><td>Today looks empty</td><td>Normal on day one. Steps, sleep and spending fill in over a day or two. Fitness bands and watches show up once their app shares with Health Connect.</td></tr>
    <tr><td>Anything else</td><td>Lyfra → Settings → 💬 Feedback, or open an issue on GitHub (lyfra-ai/lyfra).</td></tr>
  </table>
  <p class="foot">Lyfra is free and open source (AGPL-3.0). Source code: github.com/lyfra-ai/lyfra</p>
</section>"""
    doc = f'<!doctype html><html lang="en"><meta charset="utf-8"><title>Lyfra quick start</title><style>{CSS}</style>{page1}{page2}</html>'
    build = ROOT / "dist" / "quickstart"
    build.mkdir(parents=True, exist_ok=True)
    out_html = build / "quickstart.html"
    out_html.write_text(doc, encoding="utf-8")
    pdf = ROOT / "docs" / "Lyfra-Quick-Start.pdf"
    chrome = shutil.which("google-chrome") or shutil.which("chromium")
    if not chrome:
        raise SystemExit("Google Chrome or Chromium is needed to build the PDF")
    subprocess.run([chrome, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", "--allow-file-access-from-files",
                    f"--print-to-pdf={pdf}", out_html.as_uri()], check=True, capture_output=True)
    (ROOT / "website" / "downloads").mkdir(exist_ok=True)
    shutil.copyfile(pdf, ROOT / "website" / "downloads" / "Lyfra-Quick-Start.pdf")  # linked from the website
    print(pdf)

if __name__ == "__main__":
    main()
