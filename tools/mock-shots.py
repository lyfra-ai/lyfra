#!/usr/bin/env python3
"""Made-up chat and notification images for the README and the website. Nothing here comes from a real phone."""
import os, subprocess, sys, html
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
LOGO = open(sys.argv[2]).read()

BASE = """<!doctype html><meta charset=utf-8><style>
*{box-sizing:border-box;margin:0;padding:0}
body{width:1080px;font-family:'DejaVu Sans',sans-serif;color:#f2f2f2;overflow:hidden}
b{font-weight:700}
</style>"""

def shot(name, body, h):
    p = os.path.join(out, name + ".html")
    open(p, "w").write(BASE + body)
    png = os.path.join(out, name + ".png")
    subprocess.run(["google-chrome", "--headless=new", "--no-sandbox", "--disable-gpu", "--hide-scrollbars",
                    "--force-device-scale-factor=1", f"--window-size=1080,{h}", f"--screenshot={png}", "file://" + p],
                   check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    os.remove(p)
    return png

CHAT = """<style>
body{background:#171717;height:%(h)dpx}
.top{height:150px;background:#0c0c0c;display:flex;align-items:center;padding:0 44px;font-size:36px;font-weight:700}
.top .m{width:64px;height:64px;border-radius:32px;background:#262626;margin-right:30px;position:relative}
.top .m:before,.top .m:after{content:"";position:absolute;left:18px;height:4px;background:#eee;border-radius:2px}
.top .m:before{top:24px;width:28px}.top .m:after{top:38px;width:18px}
.wrap{padding:60px 54px}
.me{margin:30px 0 44px auto;background:#1c2b40;border-radius:44px;padding:34px 42px;font-size:40px;width:fit-content;max-width:820px}
.ai{font-size:40px;line-height:57px}
.ai p{margin-bottom:30px}.ai ul{margin:0 0 30px 48px}.ai li{margin-bottom:12px}
.note{color:#8a8a8a;font-size:29px;margin-top:70px}
.bar{position:absolute;left:44px;right:44px;bottom:170px;height:140px;border-radius:44px;background:#1f1f1f;border:2px solid #333;
 display:flex;align-items:center;padding:0 54px;font-size:40px;color:#8a8a8a}
table{border-collapse:collapse;width:100%%;font-size:40px;line-height:57px}
td,th{border:2px solid #3a3a3a;padding:20px 20px;text-align:left;vertical-align:top}
</style>"""

def chat(name, me, ai, h=2211):
    body = CHAT % {"h": h} + f"""<div class=top><div class=m></div>Workout coach</div>
<div class=wrap><div class=me>{me}</div><div class=ai>{ai}</div><div class=note>AI can make mistakes.</div></div>
<div class=bar>Ask your AI</div>"""
    return shot(name, body, h)

chat("c01-incline", "Can I do incline 10 today?",
     """<p>Yes. <b>10 it is</b>, on conditions:</p><ul>
<li><b>No rails.</b> At incline 10, holding on cancels most of the benefit.</li>
<li><b>Any knee ache or tight calves → drop to 6</b> right away. Your legs did 70 minutes yesterday.</li>
<li><b>15 minutes</b> at 4.5 km/h. Not 25 today.</li></ul><p>Send the minutes when you're done.</p>""")

chat("c02-gym-sets", "30 12, 35 10x2. Row 25 12",
     """<p>Chest press done: a 30 kg warm-up set of 12, then 35 kg × 10 for both sets. That's clean. Next time you'll move up to 37.5 kg for your working sets.</p>
<p><b>Seated row set 1: 25 kg × 12</b>, which is above the 10-rep target. <b>Go to 30 kg for sets 2 and 3</b> and aim for 10 reps, lowering slowly over 2 seconds.</p>""")

rows = [("Chest press", "(machine, slow on the way back)", "3 × 10–12"),
        ("Shoulder press", "(dumbbells, seated)", "3 × 10"),
        ("Incline dumbbell press", "(bench at 30°)", "3 × 10"),
        ("Lateral raise", "(light, no swing)", "2 × 12–15"),
        ("Triceps pushdown", "(rope)", "3 × 12")]
tr = "".join(f"<tr><td>{i+1}</td><td><b>{a}</b> {b}</td><td>{c}</td></tr>" for i, (a, b, c) in enumerate(rows))
plan = CHAT % {"h": 1055} + f"""<div class=wrap style="padding:26px 54px"><div class=ai>
<p style="margin-bottom:22px"><b>Push day: 5 exercises, about 40 min. Recovery is 79, so you can push a bit.</b></p>
<table><tr><th>#</th><th>Exercise</th><th style="width:340px;white-space:nowrap">Sets × reps</th></tr>{tr}</table></div></div>"""
shot("c05-back-day-plan", plan, 1055)

NOTE = """<style>
body{height:%(h)dpx;background:radial-gradient(900px 500px at 20%% 10%%,#3a3a44,transparent),radial-gradient(800px 500px at 90%% 100%%,%(tint)s,transparent),#121214}
.ghost{height:170px;margin:0 36px;border-radius:70px;background:rgba(255,255,255,.05);filter:blur(14px)}
.card{margin:44px 36px;border-radius:70px;background:rgba(34,34,36,.96);padding:34px 110px 38px 44px;display:flex;position:relative;
 box-shadow:0 0 0 2px rgba(255,255,255,.06)}
.ic{width:112px;height:112px;flex:none;margin-right:34px;margin-top:6px}.ic svg{width:112px;height:112px}
.t{font-size:25px;color:#a9a9ad;margin-bottom:8px}
.h{font-size:32px;font-weight:700;line-height:42px}.h span{font-weight:400;font-size:25px;color:#a9a9ad;margin-left:18px}
.x{font-size:31px;line-height:40px;color:#e6e6e8;margin-top:4px}
.ch{position:absolute;right:56px;top:%(chev)dpx;width:22px;height:22px;border-right:4px solid #bbb;border-bottom:4px solid #bbb;transform:rotate(%(rot)ddeg)}
</style>"""

def note(name, h, title, text, time, big=True, tint="#2a2350"):
    head = (f"<div class=t>{time}</div><div class=h>{title}</div>" if big else f"<div class=h>{title}<span>{time}</span></div>")
    body = NOTE % {"h": h, "tint": tint, "chev": 44 if big else 62, "rot": 225 if big else 45} + \
        f"""<div style="height:{36 if big else 10}px"></div><div class=ghost></div>
<div class=card><div class=ic>{LOGO}</div><div>{head}<div class=x>{text}</div></div><div class=ch></div></div><div class=ghost></div>"""
    return shot(name, body, h)

note("battery-and-instagram", 652, "Claude · Battery 18%. Charge it now.",
     "Phone dies ~2:10 pm, mid-meetings. Plug in now. And Instagram is at 35/45 min before lunch: 10 min left for the whole day. Budget them.", "12:14 pm")
note("battery-mid-call", 665, "Claude · Battery 24%. Dies ~11:40 mid-call",
     "Plug in now, before the 11:00 call. Walk skipped this morning: it moves to 17:30, right after your last call. Not optional.", "10:32 am", tint="#1f3a44")
note("lunch-nudge", 478, "Lunch?", "Meetings till 14:30. Order lunch now or block 20 min?", "12:05 pm", big=False, tint="#3a2a2a")
note("phone-down", 647, "🌙 Claude · 23:10. Phone down. Now.",
     "11,240 steps, 2.8 L, workout done: a near-perfect day. Don't ruin it scrolling. Sleep now = ~8h before 7 am. Instagram already at its 45 min.", "11:10 pm", tint="#16161c")
note("quick-walk", 481, "Quick walk?", "Only 180 steps since 12:15. A 10-minute walk?", "2:15 pm", big=False, tint="#1f3044")
note("steps-at-3pm", 647, "🚶 Claude · 2,140 steps at 3 pm",
     "You need 7,860 more to reach 10k. Both days you hit 10k this week had a walk around 3 pm, so an easy 30 min now gets you to ~5,000.", "3:02 pm", tint="#33333a")
note("wind-down", 481, "🌙 Claude · Wind down. Now.",
     "6h 05m sleep last night and Instagram already at 1h 20m (limit 45m). Phone away by 22:30.", "10:05 pm", big=False, tint="#2a2a20")
print("ok")
