"""Bölüm fragmanları: the newest episode trailer of each Turkish series in pick.json ("episode_trailers").

Turkish channels put a trailer of every coming episode on YouTube; TMDB does not carry them (TV, 22 Aralık:
"bölüm bölüm fragman veriyorlar, göremiyorum"). Looked for here once a day, so the TV itself asks nothing.
Only from official pages: the series' own, its channel's or its maker's (fans upload made-up "2. fragman"s).
"""
import concurrent.futures
import json
import os
import re
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PICK = os.path.join(HERE, "..", "pick.json")
# The app's own list of official pages (officialChannel): one list for both.
APP_LIST = os.path.join(HERE, "..", "app/src/main/java/tv/lexia/launcher/StreailerTrailers.kt")

# Only these fields are asked for: 5 KB an answer instead of 600.
VIDEO = "contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents.itemSectionRenderer.contents.videoRenderer."
FIELDS = ",".join(VIDEO + f for f in ("videoId", "title.runs.text", "ownerText.runs.text", "publishedTimeText.simpleText"))

MAX_DAYS = 8
AGE_MS = {"saniye": 1000, "dakika": 60_000, "saat": 3_600_000, "gün": 86_400_000}
AGE = re.compile(r"(\d+)\s*(saniye|dakika|saat|gün)\s+önce")
# "79. Bölüm Fragmanı", "28. Bölüm 2. Fragmanı", "79. Bölüm 1. Tanıtım", "47. Bölüm Final Fragmanı"
EPISODE = re.compile(r"(\d{1,4})\s*\.\s*bölüm\s+(?:(\d)\s*\.\s*)?(?:final\s+)?(?:fragman|tanıtım)")
SEASON = re.compile(r"\d+\s*\.\s*sezon\s*$")
ID = re.compile(r"^[A-Za-z0-9_-]{11}$")


def lower(s):
    return s.replace("I", "ı").replace("İ", "i").lower()


def plain(s):
    """As StreailerTrailers.plain: small letters and digits only, Turkish letters as plain ones."""
    return "".join(c for c in lower(s).translate(str.maketrans("üışğçö", "uisgco")) if c.isalnum())


def app_list(name):
    with open(APP_LIST, encoding="utf-8") as f:
        block = re.search(r"private val " + name + r" = (?:listOf|setOf)\((.*?)\n    \)", f.read(), re.S).group(1)
    return set(re.findall(r'"([^"]+)"', re.sub(r"//.*", "", block)))


CHANNELS, DISTRIBUTORS, BRANDS = (app_list(n) for n in ("CHANNELS", "DISTRIBUTORS", "BRANDS"))


def official(title, channel):
    """[channel] is the series' own page, or one of the app's official ones."""
    n = plain(channel)
    if not n:
        return False
    return n == plain(title) or n in CHANNELS or any(d in n for d in DISTRIBUTORS) or \
        ("turkiye" in n and any(b in n for b in BRANDS))


def all_official(title, channel):
    """A video of two pages is shown as "Menekşe ve Show TV": official when both are."""
    if official(title, channel):
        return True
    return any(official(title, channel[:m.start()]) and official(title, channel[m.end():]) for m in re.finditer(" ve ", channel))


def videos(o):
    if isinstance(o, dict):
        for k, v in o.items():
            if k == "videoRenderer" and isinstance(v, dict):
                yield v
            else:
                yield from videos(v)
    elif isinstance(o, list):
        for v in o:
            yield from videos(v)


def text(v, key):
    return "".join(r.get("text", "") for r in (v.get(key) or {}).get("runs") or [])


def newest(title, answer, now):
    """The trailer of [title]'s latest episode (its last one when it has several), or None."""
    best = None
    for v in videos(answer):
        name = lower(text(v, "title"))
        m = EPISODE.search(name)
        age = AGE.search((v.get("publishedTimeText") or {}).get("simpleText") or "")
        if not m or not age or not ID.match(v.get("videoId") or ""):
            continue
        ago = int(age.group(1)) * AGE_MS[age.group(2)]
        # The channel's other series come up too: the name must stand right before the episode.
        if ago > MAX_DAYS * AGE_MS["gün"] or not plain(SEASON.sub("", name[:m.start()].rstrip())).endswith(plain(title)):
            continue
        if not all_official(title, text(v, "ownerText")):
            continue
        t = {"video": v["videoId"], "episode": int(m.group(1)), "part": int(m.group(2) or 1), "at": now - ago}
        if best is None or (t["episode"], t["part"], t["at"]) > (best["episode"], best["part"], best["at"]):
            best = t
    return best


def series(d):
    """The Turkish series anywhere in the day's list: {TMDB id: title}."""
    out = {}

    def walk(o):
        if isinstance(o, dict):
            if o.get("type") == "tv" and o.get("id") and o.get("title") and "TR" in (o.get("countries") or []):
                out.setdefault(o["id"], o["title"])
            for v in o.values():
                walk(v)
        elif isinstance(o, list):
            for v in o:
                walk(v)
    walk(d)
    return out


def search(title):
    body = {"context": {"client": {"clientName": "WEB", "clientVersion": "2.20261215.01.00", "hl": "tr", "gl": "TR"}},
            "query": title + " yeni bölüm fragmanı"}
    req = urllib.request.Request("https://www.youtube.com/youtubei/v1/search?prettyPrint=false", json.dumps(body).encode(),
                                 {"Content-Type": "application/json", "User-Agent": "LeXia", "X-Goog-FieldMask": FIELDS})
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read())


def fill(d, now, search=search):
    """Puts "episode_trailers" in the list [d]; (found, series answered)."""
    def one(item):
        try:
            answer = search(item[1])
        except Exception as e:
            print("  yanıt yok:", item[1], str(e)[:80])
            return None
        t = newest(item[1], answer, now)
        return {"id": item[0], "title": item[1], **t} if t else {}

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        got = list(pool.map(one, series(d).items()))
    d["episode_trailers"] = [g for g in got if g]
    return len(d["episode_trailers"]), sum(g is not None for g in got)


def main():
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    found, answered = fill(d, int(time.time() * 1000))
    print(f"Bölüm fragmanı: {found} dizi ({answered} dizi yanıt aldı)")
    for t in d["episode_trailers"]:
        print(f'  {t["title"]}: {t["episode"]}. bölüm, {t["part"]}. fragman')
    if not answered:
        print("::warning::Bölüm fragmanları alınamadı; YouTube yanıt vermedi.")
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
