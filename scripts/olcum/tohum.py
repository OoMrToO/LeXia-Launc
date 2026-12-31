#!/usr/bin/env python3
"""Geçici: yedi haftalık kullanım kadar kayıt (Listem, izlenenler, kaldığı yerler) uydurur; kişisel veri yok."""
import hashlib, json, os, random, sys, time
from xml.sax.saxutils import escape
random.seed(7)
d = json.load(open("pick.json", encoding="utf-8"))
seen, films = set(), []
def walk(o):
    if isinstance(o, dict):
        if o.get("similar") and o.get("backdrop") and o.get("title") and o["backdrop"] not in seen:
            seen.add(o["backdrop"]); films.append(o)
        for v in o.values(): walk(v)
    elif isinstance(o, list):
        for v in o: walk(v)
walk(d)
random.shuffle(films)
now = int(time.time() * 1000); DAY = 86400000
def small(p, i):
    p = json.loads(json.dumps(p, ensure_ascii=False))
    if i >= 40: p.pop("similar", None)
    for s in p.get("similar", []): s.pop("overview", None)
    return p
def xml(name, m):
    os.makedirs("tohum", exist_ok=True)
    with open(f"tohum/{name}.xml", "w", encoding="utf-8") as f:
        f.write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n")
        for k, v in m.items():
            if isinstance(v, bool): f.write(f'    <boolean name="{k}" value="{str(v).lower()}" />\n')
            elif isinstance(v, tuple): f.write(f'    <int name="{k}" value="{v[0]}" />\n')
            elif isinstance(v, int): f.write(f'    <long name="{k}" value="{v}" />\n')
            else: f.write(f'    <string name="{k}">{escape(v, {chr(34): "&quot;"})}</string>\n')
        f.write("</map>\n")
    print(name, os.path.getsize(f"tohum/{name}.xml"))
j = lambda o: json.dumps(o, ensure_ascii=False, separators=(",", ":"))
hist, lst = films[:70], films[50:95]
xml("launcher", {
    "setupStarted": True, "setupDone": True, "defaultsDone": True, "homeNudgeOff": True, "liteAsked": True,
    "watch": j(lst), "listAdded": j({p["backdrop"]: now - i * DAY for i, p in enumerate(lst)}),
    "recentFilms": j(hist[:12]), "remind": j(films[95:101]),
    "liked": j({p["backdrop"]: p.get("genres", []) for p in hist[:25]}),
})
xml("watch_history", {
    "titles": j([{"pick": small(p, i), "played": now - i * DAY // 2 - 3600000, "finished": (now - i * DAY // 2) if i % 3 == 0 else 0} for i, p in enumerate(hist)]),
    "finishes": j([{"key": p["backdrop"], "media": p.get("imdb_id") or str(i), "at": now - i * DAY // 2} for i, p in enumerate(hist) if i % 3 == 0]),
})
pb = {}
for i, p in enumerate(hist):
    n = 12 if p.get("type") == "tv" else 1
    for e in range(n):
        key = f'{p.get("imdb_id") or p["backdrop"]}' + (f":1:{e+1}" if n > 1 else "")
        h = "item_" + hashlib.sha256(key.encode()).digest()[:12].hex()
        pb |= {f"{h}_position": 1500000, f"{h}_duration": 3600000 if n > 1 else 7200000, f"{h}_updated": now - i * DAY // 2}
xml("media_playback", pb)
xml("taste", {"tastePlays": j([{"key": p["backdrop"], "series": p.get("type") == "tv", "g": p.get("genres", []), "dow": 1 + i % 7, "h": 19 + i % 5, "at": now - i * DAY // 4} for i, p in enumerate(hist * 2)])})
kept = {}
for p in hist + lst + films[95:101]:
    n = p.get("id")
    if n and p["backdrop"].startswith("/"): kept[("tv:" if p.get("type") == "tv" else "movie:") + str(n)] = p["backdrop"]
    if str(p.get("imdb_id", "")).startswith("tt"): kept[p["imdb_id"]] = p["backdrop"]
xml("title_ids", {"titleSeed": (1,), "ids": j(kept)})
