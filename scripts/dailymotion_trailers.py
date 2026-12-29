"""The day's trailers from Dailymotion, before YouTube's (kullanıcı, 29 Aralık: "Dailymotion daha iyi seçenek", "YouTube'u en
sona atacağız"): Beyazperde's own page there has them in 1080p or more, most with the Turkish words in the picture, and
they play in LeXia's own player, where YouTube's heavy page made the TV stutter.

A title gets a field of its own, `dm` ([{"k": Dailymotion's id, "n": what it is}], the best first; empty: looked for, none
there); `trailer` and `trailers` stay YouTube's, for the titles without one and for the day Dailymotion does not answer.
Only that one page, only when the video's name is this very title's, from its own time (not another film of the same name),
and never under 1080p. An episode trailer in "episode_trailers" gets `dm`, its id, when it is there as sharp.
"""
import concurrent.futures
import datetime
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402
import film_trailers as ft  # noqa: E402

PICK = ft.PICK
API = "https://api.dailymotion.com/videos?"
OWNER = "beyazperde"
FIELDS = "id,title,width,height,duration,created_time,available_formats,tags,detected_language"
ID = re.compile(r"^x[a-z0-9]{4,7}$")
SHARP = {"hd1080", "uhd1440", "uhd2160"}
# Seconds: shorter is an announcement, longer no trailer. How many of a title's are kept.
SHORT, LONG, KEEP = 40, 300, 2

DUB, SUB, OWN, ORIGINAL = "Türkçe dublaj fragman", "Türkçe altyazılı fragman", "Fragman", "Orijinal fragman"
RANK = (DUB, SUB, OWN, ORIGINAL)

# What stands after the title's name: "- Sezon 2 Altyazılı Fragman (3)", "Final Fragman", "2. Sezon 2. Fragman".
SEASON = re.compile(r"\bsezon\s*(\d{1,2})\b|\b(\d{1,2})\s*\.\s*sezon\b")
REST = re.compile(r"\b(?:t[üu]rk[çc]e|dublaj(?:l[ıi])?|alt\s?yaz[ıi](?:l[ıi])?|orijinal|resm[iî]|yeni|ilk|ana|final|son|[1-9]\s*\."
                  r"|fragman[ıi]?|teaser|vcrh|stcrh)(?!\w)|\(\s*\d\s*\)|[\s–—-]")
EPISODE = re.compile(r"\b(\d{1,4})\s*\.\s*bölüm\b|\bbölüm\s*(\d{1,4})\b")


def ask(**q):
    url = API + urllib.parse.urlencode({"owners": OWNER, "fields": FIELDS, "limit": 30, **q})
    for again in (True, False):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "LeXia"}), timeout=20) as r:
                return json.loads(r.read())
        except Exception:
            if not again:
                raise
            time.sleep(1)


def sharp(v):
    """[v] plays and fills the screen: 1080p or more, not upright, a trailer's length."""
    return bool(ID.match(v.get("id") or "")) and bool(SHARP & set(v.get("available_formats") or [])) \
        and (v.get("width") or 0) > (v.get("height") or 0) and SHORT <= (v.get("duration") or 0) <= LONG


def after(name, title):
    """What the video's [name] says after the [title] (small letters), or None when it does not begin with it."""
    wanted = et.plain(title)
    n = et.lower(name)
    if not wanted:
        return None
    have = ""
    for i, c in enumerate(n):
        have += et.plain(c)
        if have == wanted:
            # Not half of a word, nor half of a name that goes on: that shows in what is left ([kind]).
            return n[i + 1:] if i + 1 == len(n) or not n[i + 1].isalnum() else None
        if not wanted.startswith(have):
            return None
    return None


def kind(x, v):
    """(what trailer of the title [x] the video [v] is, its season or 0), or None when it is not one of its own."""
    for title in dict.fromkeys((x.get("title") or "", x.get("original_title") or "")):
        rest = after(v.get("title") or "", title)
        if rest is None or not re.search(r"fragman|teaser", rest):
            continue
        m = SEASON.search(rest)
        if REST.sub("", SEASON.sub("", rest)).strip("!.:, "):
            continue
        return label(x, v, rest), int(m.group(1) or m.group(2)) if m else 0
    return None


def label(x, v, rest):
    countries = x.get("countries") or []
    dub, sub = "dubla" in rest, re.search(r"alt\s?yaz", rest)
    if "TR" in countries:
        # Another film of the same name, a foreign one ("Gelin!"), has Turkish words or voices put on it.
        return None if dub or sub else OWN
    if dub or sub:
        return DUB if dub else SUB
    # Nothing Turkish in it: LeXia writes what is said, when it was heard right.
    return ORIGINAL if "English" in (v.get("tags") or []) and v.get("detected_language") == "en" else None


def of(x, videos):
    """The title [x]'s trailers among the page's [videos], the best first."""
    year = int(x["year"]) if str(x.get("year") or "").isdigit() else 0
    seasons = x.get("seasons") or 0
    turkish = any(t["n"].startswith("Türkçe") for t in x.get("trailers") or [])
    out = {}
    for v in videos:
        k = kind(x, v) if sharp(v) else None
        if not k or not k[0] or k[0] == ORIGINAL and turkish or not year:
            continue
        came = datetime.datetime.fromtimestamp(v.get("created_time") or 0, datetime.timezone.utc).year
        if x.get("type") == "tv":
            # The season on now or the next one; a name without a season is the first one's, in its own time.
            if k[1] and not max(seasons, 1) <= k[1] <= seasons + 1 or not k[1] and (seasons > 1 or not year - 1 <= came <= year):
                continue
        elif k[1] or not year - 1 <= came <= year + 1:
            continue
        out[v["id"]] = (k[1], v, k[0])
    best = sorted(out.values(), key=lambda t: (-t[0], RANK.index(t[2]), "teaser" in et.lower(t[1]["title"]), -t[1]["created_time"]))
    return [{"k": v["id"], "n": n} for _, v, n in best[:KEEP]]


def look(x, ask=ask):
    videos = {}
    for name in dict.fromkeys(n for n in (x.get("title"), x.get("original_title")) if n):
        for v in ask(search=name + " fragman").get("list") or []:
            videos[v.get("id")] = v
    return of(x, videos.values())


def fill(d, ask=ask):
    """Writes `dm` beside the trailers of the titles in [d]; one that was not answered gets none (the TV asks itself)."""
    same = {}
    for x in ft.titles(d):
        x.pop("dm", None)
        if x.get("type") in ("movie", "tv") and x.get("id"):
            same.setdefault((x["type"], x["id"]), []).append(x)

    def one(key):
        try:
            return key, look(same[key][0], ask)
        except Exception as e:
            print("  bakılamadı:", same[key][0]["title"], str(e)[:60])
            return key, None

    done = {}
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        for key, got in pool.map(one, list(same)):
            for x in same[key] if got is not None else []:
                x["dm"] = [dict(t) for t in got]
                if got:
                    done[key] = f'{x["title"]}: {got[0]["n"]} {got[0]["k"]}'
    for t in ("movie", "tv"):
        print(f"{sum(k[0] == t for k in same)} {'film' if t == 'movie' else 'dizi'}: {sum(k[0] == t for k in done)} tanesi Dailymotion'da")
    print(*(f"  {v}" for v in done.values()), sep="\n")
    return done


# ---------- Episode trailers ----------

def recent(now, ask=ask):
    """The page's videos of the last days, newest first."""
    out = []
    for page in range(1, 4):
        got = ask(sort="recent", limit=100, page=page)
        out += got.get("list") or []
        if not got.get("has_more") or not out or out[-1]["created_time"] * 1000 < now - et.MAX_DAYS * et.AGE_MS["gün"]:
            break
    return out


def episodes(trailers, videos):
    """Gives each of the day's episode [trailers] its `dm` when the same episode's is among the [videos], sharp; how many are new."""
    new = 0
    for t in trailers:
        # A second trailer of the episode is not told apart there.
        found = None if t.get("part", 1) != 1 or t.get("season") else next(
            (v["id"] for v in videos if sharp(v) and episode(t["title"], v["title"]) == t["episode"]), None)
        new += bool(found and found != t.get("dm"))
        if found:
            t["dm"] = found
        elif t.get("part", 1) != 1:
            t.pop("dm", None)
    return new


def episode(title, name):
    """Which episode of [title] the video's [name] is of, as the channel counts; None when it is none."""
    rest = after(name, title)
    m = EPISODE.search(rest or "")
    if not m or "fragman" not in rest or REST.sub("", SEASON.sub("", rest[:m.start()])).strip():
        return None
    return int(m.group(1) or m.group(2))


def main(only_new=False):
    """[only_new] (`--yeni`, twice an hour): the episode trailers alone; the list is saved only when one came."""
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    n = 0
    if not only_new:
        fill(d)
    try:
        n = episodes(d.get("episode_trailers") or [], recent(int(time.time() * 1000)))
        print(f"{n} bölüm fragmanı Dailymotion'da da var")
    except Exception as e:
        print("::warning::Bölüm fragmanlarına bakılamadı:", str(e)[:60])
    if only_new and not n:
        return
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
    if only_new and os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write("new=true\n")


if __name__ == "__main__":
    main("--yeni" in sys.argv[1:])
