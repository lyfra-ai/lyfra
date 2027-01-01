#!/usr/bin/env python3
"""Builds docs/Lyfra.pdf, a shareable overview of Lyfra, from the same feature text as the site.

Run from the repo root:  python3 tools/build-pdf.py
Needs Google Chrome (headless). Screenshots come from website/img/ and must never show anything
real about the owner.
"""
import html, importlib.util, pathlib, subprocess, shutil

ROOT = pathlib.Path(__file__).resolve().parent.parent
spec = importlib.util.spec_from_file_location("site", ROOT / "tools" / "build-site.py")
site = importlib.util.module_from_spec(spec); spec.loader.exec_module(site)
IMG = (ROOT / "website" / "img").as_uri()
LOGO = (ROOT / "website" / "logo.svg").as_uri()

CSS = """
@page { size: A4; margin: 0 }
body { zoom: .9 }
section.page, section.feat { padding: 17mm 17mm; -webkit-box-decoration-break: clone; box-decoration-break: clone }
* { box-sizing: border-box }
body { font: 10.6pt/1.5 "Inter","Segoe UI",Roboto,system-ui,sans-serif; color:#1f2937; margin:0 }
h1,h2,h3 { color:#1e1b4b; letter-spacing:-.01em }
.page { break-after: page }
.cover { height: calc(296.4mm / .9); overflow:hidden; display:flex; flex-direction:column; background:linear-gradient(160deg,#1e1b4b 0%,#4338ca 55%,#7c3aed 100%); color:#fff; margin:0; padding:24mm 20mm 16mm !important; -webkit-print-color-adjust:exact; print-color-adjust:exact }
.cover .brand { display:flex; align-items:center; gap:12px; font-weight:800; letter-spacing:.12em; font-size:15pt }
.cover .brand img { width:40px; height:40px; border-radius:10px; background:#fff }
.cover h1 { color:#fff; font-size:31pt; line-height:1.05; margin:16mm 0 5mm }
.cover p.lead { font-size:13pt; color:#e0e7ff; max-width:150mm; margin:0 }
.cover .phones { display:flex; gap:7mm; justify-content:center; align-items:flex-start; margin-top:auto }
.cover .phones img { width:56mm; border-radius:6mm; border:2.2mm solid #0b0b10; box-shadow:0 8mm 18mm rgba(0,0,0,.35) }
.cover .phones img:nth-child(2) { margin-top:10mm }
.cover .foot { margin-top:8mm; font-size:9pt; color:#c7d2fe; display:flex; justify-content:space-between }
h2.sec { font-size:20pt; margin:0 0 2mm }
.sub { color:#4b5563; margin:0 0 6mm }
.quotes { display:grid; grid-template-columns:1fr 1fr; gap:3.5mm }
.q { border:1px solid #e5e7eb; border-radius:4mm; padding:3.5mm 4.5mm; background:#fafaff }
.q b { display:block; color:#1e1b4b; margin-bottom:1mm }
.q span { color:#4b5563; font-size:9.6pt }
.helps { display:grid; grid-template-columns:1fr 1fr; gap:3.5mm }
.help { border-radius:4mm; padding:4mm 5mm; background:#eef2ff }
.help h3 { margin:0 0 1mm; font-size:11.5pt }
.help p { margin:0; color:#4b5563; font-size:9.8pt }
.hl { display:grid; grid-template-columns:repeat(3,44mm); justify-content:center; gap:8mm; margin-top:3mm }
.hl figure { margin:0; text-align:center }
.hl img { width:100%; border-radius:4mm; border:1.4mm solid #0b0b10 }
.hl figcaption { font-size:8.8pt; color:#6b7280; margin-top:2mm }
.feat { break-before: page }
.feat .tag { font-size:8.5pt; font-weight:700; letter-spacing:.08em; text-transform:uppercase; color:#4f46e5 }
.feat h2 { font-size:19pt; margin:1mm 0 2mm }
.feat .lead { font-size:11.2pt; color:#374151; margin:0 0 3mm }
.feat .where { display:inline-block; background:#eef2ff; color:#3730a3; border-radius:3mm; padding:1.5mm 3.5mm; font-size:9.2pt; margin-bottom:4mm }
.feat .body { display:grid; grid-template-columns: 1fr auto; gap:7mm; align-items:start }
.feat .body.noimg { grid-template-columns: 1fr }
.feat h3 { font-size:12pt; margin:4mm 0 1mm }
.feat p { margin:0 0 2mm }
.feat ul { margin:1mm 0 2mm; padding-left:5mm } .feat li { margin:.8mm 0 }
.shots { display:flex; flex-direction:column; gap:4mm; width:62mm }
.shots figure { margin:0 }
.shots img.phone { width:62mm; border-radius:4mm; border:1.4mm solid #0b0b10 }
.shots img.wide { width:62mm; border-radius:3mm }
.shots figcaption { font-size:8.4pt; color:#6b7280; margin-top:1mm }
.shots.two { flex-direction:row; width:auto } .shots.two figure { width:52mm } .shots.two img.phone { width:52mm }
.ask { margin-top:4mm; border-top:1px solid #e5e7eb; padding-top:3mm }
.ask b { color:#1e1b4b; font-size:9.6pt }
.ask span { display:inline-block; background:#f3f4f6; border-radius:3mm; padding:1mm 3mm; margin:1.5mm 1.5mm 0 0; font-size:9.2pt; color:#1e1b4b }
.priv { display:grid; grid-template-columns:1fr 1fr; gap:3.5mm }
.priv div { border:1px solid #e5e7eb; border-radius:4mm; padding:3.5mm 4.5mm; font-size:9.8pt; color:#4b5563 }
.priv b { display:block; color:#1e1b4b; margin-bottom:1mm }
ol.steps { padding-left:5mm } ol.steps li { margin:1.6mm 0 }
.note { background:#fffbeb; border:1px solid #fde68a; border-radius:3mm; padding:3mm 4mm; color:#78350f; font-size:9.4pt; margin:3mm 0 }
.small { font-size:8.6pt; color:#6b7280 }
.shotrow { display:flex; gap:5mm; justify-content:center; align-items:flex-start; margin:1mm 0 3mm }
.shotrow figure { margin:0; width:39mm } .shotrow figure:has(img.wide) { width:62mm }
.shotrow img { width:100%; border-radius:3mm } .shotrow img.phone { border:1.2mm solid #0b0b10; border-radius:4mm }
.shotrow figcaption { font-size:8.2pt; color:#6b7280; margin-top:1mm }
.glance ul { font-size:9.4pt; margin:1mm 0 } .glance li { margin:.5mm 0 }
"""

def body(parts):
    out = []
    for p in parts:
        if isinstance(p, tuple) and p[0] == "ul":
            out.append("<ul>" + "".join(f"<li>{i}</li>" for i in p[1]) + "</ul>")
        else:
            out.append(f"<p>{p}</p>")
    return "".join(out)

def feature(f):
    shots = f["shots"]
    if f["slug"] == "ai": shots = shots[:1]  # long text: one shot beside it keeps it on one page
    phones = [x for x in shots if x[1] == "phone"]
    row = len(phones) >= 2  # two or more phone shots: a row above the text instead of a side column
    figs = "".join(f'<figure><img class="{k}" src="{IMG}/{n}"><figcaption>{html.escape(c)}</figcaption></figure>' for n, k, c in shots)
    secs = "".join(f"<h3>{h}</h3>{body(ps)}" for h, ps in f["sections"])
    secs = secs.replace('href="screen-time.html"', 'href="#"')
    ask = ('<div class="ask"><b>Ask your AI</b><br>' + "".join(f"<span>“{html.escape(a)}”</span>" for a in f["ask"]) + "</div>") if f["ask"] else ""
    head = f"""<section class="feat"><span class="tag">{f["tag"]}</span><h2>{f["title"]}</h2>
<p class="lead">{f["lead"]}</p><span class="where">Where: {f["where"]}</span>"""
    if row:
        return head + f'<div class="shotrow">{figs}</div><div class="body noimg"><div>{secs}{ask}</div></div></section>'
    cls = "body" if shots else "body noimg"
    return head + f"""<div class="{cls}"><div>{secs}{ask}</div>{f'<div class="shots">{figs}</div>' if shots else ''}</div></section>"""

def main():
    F = site.FEATURES
    doc = f"""<!doctype html><html><head><meta charset="utf-8"><title>Lyfra</title><style>{CSS}</style></head><body>
<section class="page cover">
  <div class="brand"><img src="{LOGO}">LYFRA</div>
  <h1>Your life, seen by your AI.<br>Kept on your phone.</h1>
  <p class="lead">Lyfra lets Claude, ChatGPT or any AI assistant see your sleep, steps, food, money, meetings and habits from your Android phone, so it can actually help with your day. Nothing about you is stored in the cloud.</p>
  <div class="phones"><img src="{IMG}/today.jpg"><img src="{IMG}/insights.jpg"><img src="{IMG}/money.jpg"></div>
  <div class="foot"><span>Free and open source · Android 10+ · Works with any MCP assistant</span><span>Screenshots: real app, made-up data</span></div>
</section>

<section class="page">
  <h2 class="sec">Ask your AI about your actual life</h2>
  <p class="sub">Fitness, money and calendar apps each know a slice of your life, and none of them talk to your AI. Lyfra gives it the whole picture, read live from your phone.</p>
  <div class="quotes">
    <div class="q"><b>"How did I sleep this week, and why?"</b><span>Sleep stages, bedtime regularity and what you did the evening before.</span></div>
    <div class="q"><b>"Log this lunch." (photo)</b><span>Calories, protein, carbs, fat, fibre and vitamins, added to today's log.</span></div>
    <div class="q"><b>"Where did my money go this month?"</b><span>Every bank SMS and UPI payment, by category, against your budget.</span></div>
    <div class="q"><b>"Plan today's gym session."</b><span>Based on what you trained this week and how recovered you are.</span></div>
    <div class="q"><b>"Am I free before my 3 pm call?"</b><span>Your meetings, your drive time and how long you usually take to get there.</span></div>
    <div class="q"><b>"Remind me to call Mum on Sunday."</b><span>A task on your phone that keeps nudging until it's done.</span></div>
  </div>
  <h2 class="sec" style="margin-top:9mm">How it helps, day to day</h2>
  <p class="sub">Not more charts: an assistant that notices things and nudges you at the right moment, in the tone you choose.</p>
  <div class="helps">
    <div class="help"><h3>Mornings start with a plan</h3><p>Recovery, today's meetings, the gym plan and what to eat, on your home screen with a note from your AI.</p></div>
    <div class="help"><h3>Nudges that know your day</h3><p>A walk when you've been sitting, lunch before back-to-back meetings, charge before a flight. Reminders skip themselves if you've already done it.</p></div>
    <div class="help"><h3>Money without spreadsheets</h3><p>Spending read from bank SMS. Odd charges flagged, subscriptions reminded before they renew, budgets that warn you early.</p></div>
    <div class="help"><h3>Advice that fits your body</h3><p>Conditions, medicines and lab reports in a health file, so food and training tips respect them.</p></div>
    <div class="help"><h3>Better nights</h3><p>A bedtime based on the sleep you're owed, and a breathing pause before the apps you choose.</p></div>
    <div class="help"><h3>Honest, not made up</h3><p>Insights come from your own numbers, never estimates dressed up as facts.</p></div>
  </div>
</section>

<section class="page glance">
  <h2 class="sec">At a glance</h2>
  <p class="sub">Three of the screens you'll use most. Every feature is explained in detail on the pages that follow.</p>
  <div class="hl">
    <figure><img src="{IMG}/food.jpg"><figcaption>Food & water: every nutrient against your target</figcaption></figure>
    <figure><img src="{IMG}/sleep.jpg"><figcaption>Sleep: stages, bed and wake times</figcaption></figure>
    <figure><img src="{IMG}/tone.jpg"><figcaption>Coach tone: from gentle to brutal, with humour</figcaption></figure>
  </div>
  <h3 style="margin-top:7mm">Everything Lyfra does</h3>
  <ul>{''.join(f'<li><b>{f["tag"]}</b>: {f["short"]}</li>' for f in F)}</ul>
</section>

{''.join(feature(f) for f in F)}

<section class="feat">
  <span class="tag">Privacy</span><h2>Private by design</h2>
  <p class="lead">Lyfra was built so that your life stays on your phone. There's no Lyfra server, no account and no analytics.</p>
  <div class="priv">
    <div><b>Stored on your phone, encrypted</b>An encrypted database, with the key in the Android Keystore.</div>
    <div><b>A relay you run yourself</b>Your AI's questions reach the phone through a small relay on your own free Cloudflare account. It passes messages through and stores nothing.</div>
    <div><b>Phone offline = AI sees nothing</b>Nothing is cached in the cloud. If the phone is off, your AI is told so.</div>
    <div><b>Anonymised for the AI</b>Your name and email never leave the phone, other people's names become initials, and raw SMS text and coordinates stay on the phone.</div>
    <div><b>Keys you control</b>Give a scheduled check-in a read-only key that can talk to you but can't change your data.</div>
    <div><b>Open source</b>Every line is public under AGPL-3.0, so anyone can check what it does.</div>
  </div>
  <h2 class="sec" style="margin-top:9mm">Getting started</h2>
  <p>Lyfra isn't on the Play Store and won't be: Google doesn't allow apps that read SMS for this kind of use. You install the APK yourself; it takes about five minutes.</p>
  <ol class="steps">
    <li><b>Download</b> <code>lyfra-&lt;version&gt;.apk</code> on your phone from Lyfra's website or its GitHub releases page.</li>
    <li><b>If Play Protect blocks it</b>, turn it off just for the install (Play Store → profile → Play Protect → ⚙ → Scan apps with Play Protect), install, and <b>turn it straight back on</b>.</li>
    <li><b>Install</b>: allow installing from your browser or file manager when Android asks.</li>
    <li><b>Android 13+</b>: if a permission is greyed out, Settings → Apps → Lyfra → ⋮ → Allow restricted settings.</li>
    <li><b>Open Lyfra</b> and follow the walkthrough. Every permission is optional. Set battery use to Unrestricted.</li>
    <li><b>Connect your AI</b>: enter a relay address in Lyfra (your own free relay, or one shared with you), then add Lyfra as a connector in Claude or any MCP assistant. The install guide shows every step.</li>
  </ol>
  <div class="note">Only turn off Play Protect for the genuine Lyfra APK, only for the minute it takes to install, and turn it back on straight away.</div>
  <p class="small">Every screenshot in this document is from the real app, with made-up data: no name, place, amount, task, meeting or health detail in them belongs to a real person.</p>
</section>
</body></html>"""
    out_html = ROOT / "docs" / "brochure.html"
    out_html.write_text(doc)
    chrome = shutil.which("google-chrome") or shutil.which("chromium")
    pdf = ROOT / "docs" / "Lyfra.pdf"
    subprocess.run([chrome, "--headless=new", "--disable-gpu", "--no-pdf-header-footer", "--allow-file-access-from-files",
                    f"--print-to-pdf={pdf}", out_html.as_uri()], check=True, capture_output=True)
    out_html.unlink()
    (ROOT / "website" / "downloads").mkdir(exist_ok=True)
    shutil.copyfile(pdf, ROOT / "website" / "downloads" / "Lyfra.pdf")  # linked from the website
    print("wrote", pdf, "and website/downloads/Lyfra.pdf")

if __name__ == "__main__":
    main()
