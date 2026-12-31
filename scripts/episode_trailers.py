"""Bölüm fragmanları: the newest episode trailer of each Turkish series in pick.json ("episode_trailers").

Turkish channels put a trailer of every coming episode on YouTube; TMDB does not carry them (TV, 22 Aralık:
"bölüm bölüm fragman veriyorlar, göremiyorum"). Looked for here, so the TV itself asks nothing: with the day's list, and
through the day for the new ones alone (--yeni, trailers.yml).
Only from official pages: the series' own, its channel's or its maker's (fans upload made-up "2. fragman"s). First
from what the pages themselves put out (their feeds: YouTube's own list of a page's last 15 videos, with the minute
each came); a search only for the series they say nothing of (kullanıcı, 28 Aralık: "daha sağlam alabileceğimiz yer").

Foreign series (kullanıcı, 22 Aralık: "yabancı dizi için de yap", Türkçe altyazıyla): American networks do not put
episode promos on their own pages; "TV Promos" gathers the networks' own. Only that one page, by its id. LeXia's
trailer player shows their English captions in Turkish (HeroWeb.SUBS_JS).
"""
import concurrent.futures
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
PICK = os.path.join(HERE, "..", "pick.json")
# The app's own list of official pages (officialChannel): one list for both.
APP_LIST = os.path.join(HERE, "..", "app/src/main/java/tv/lexia/launcher/StreailerTrailers.kt")

# Only these fields are asked for: 5 KB an answer instead of 600.
VIDEO = "contents.twoColumnSearchResultsRenderer.primaryContents.sectionListRenderer.contents.itemSectionRenderer.contents.videoRenderer."
FIELDS = ",".join(VIDEO + f for f in ("videoId", "title.runs.text", "ownerText.runs.text", "publishedTimeText.simpleText",
                                         "ownerText.runs.navigationEndpoint.browseEndpoint.browseId"))

# The pages most episode trailers come out on, by their ids (28 Aralık). The series' own pages are remembered from the
# trailers found on them ("page").
PAGES = {
    "KanalD": "UCFoe1tg8MuHjRzmqXtV816A", "Show TV": "UC9JMe_We017gYrRc7kZHgmg", "STAR TV": "UCsFINj3y7SjBaeUxiSdRjlA",
    "NOW": "UCJe13zu6MyE6Oueac41KAqg", "atv": "UCUVZ7T_kwkxDOGFcDlFI-hg", "TRT 1": "UCvFudBDDILdDljN4VIZ4Msw",
    "Prime Video Türkiye": "UCC2WX81SKnhj7utVypKTzyQ", "Netflix Türkiye": "UCeZOywU-zg9j3SxYG0FdLtw",
    "Disney+ Türkiye": "UCFQ3Joj8PuZD5gWU-mgbEoQ", "HBO Max Türkiye": "UCgwVmujVzvH8jjCf2e1-W7g",
    "GAİN": "UCCKvXsPR5nbm13qfkvT8d3g", "EXXEN": "UC19iH75xP9I4Iw9AYPr6RGQ",
}
FEED = "https://www.youtube.com/feeds/videos.xml?channel_id="
ATOM, YT = "{http://www.w3.org/2005/Atom}", "{http://www.youtube.com/xml/schemas/2015}"

MAX_DAYS = 8
AGE_MS = {"saniye": 1000, "dakika": 60_000, "saat": 3_600_000, "gün": 86_400_000}
AGE = re.compile(r"(\d+)\s*(saniye|dakika|saat|gün)\s+önce")
# "79. Bölüm Fragmanı", "28. Bölüm 2. Fragmanı", "79. Bölüm 1. Tanıtım", "47. Bölüm Final Fragmanı"
EPISODE = re.compile(r"(\d{1,4})\s*\.\s*bölüm\s+(?:(\d)\s*\.\s*)?(?:final\s+)?(?:fragman|tanıtım)")
SEASON = re.compile(r"\d+\s*\.\s*sezon\s*$")
ID = re.compile(r"^[A-Za-z0-9_-]{11}$")


# "TV Promos" (youtube.com/channel/…), its "Videolar" tab; "9-1-1 10x07 Promo (HD)".
PROMOS = "UCDR8cvjALazMm2j9hOar8_g"
PROMO_PAGES = 4
PROMO = re.compile(r"^(.+?)\s+(\d{1,2})x(\d{1,3})\b.*?\bpromo\b", re.I)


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


def every(o, key):
    """Every [key] object anywhere in an answer."""
    if isinstance(o, dict):
        for k, v in o.items():
            if k == key and isinstance(v, dict):
                yield v
            else:
                yield from every(v, key)
    elif isinstance(o, list):
        for v in o:
            yield from every(v, key)


def age_ms(s):
    """How long ago "22 saat önce" is; None when it is not said, or longer than [MAX_DAYS] ago."""
    m = AGE.search(s or "")
    ago = int(m.group(1)) * AGE_MS[m.group(2)] if m else None
    return ago if ago is not None and ago <= MAX_DAYS * AGE_MS["gün"] else None


def text(v, key):
    return "".join(r.get("text", "") for r in (v.get(key) or {}).get("runs") or [])


def opens(video):
    """Whether [video] plays outside YouTube (LeXia's embedded player): makers bar it on some of their uploads, while
    the platform's own copy of the same trailer plays (Eşref Tek, 28 Aralık). Not answered: taken as playing."""
    page = urllib.parse.quote(f"https://www.youtube.com/watch?v={video}", safe="")
    req = urllib.request.Request(f"https://www.youtube.com/oembed?format=json&url={page}", headers={"User-Agent": "LeXia"})
    try:
        with urllib.request.urlopen(req, timeout=15):
            return True
    except urllib.error.HTTPError as e:
        return e.code not in (401, 403, 404)
    except Exception:
        return True


def feed(page):
    """The last videos of a page as it tells them itself: [(id, title, page's name, came at)]. Asked twice."""
    for again in (True, False):
        try:
            req = urllib.request.Request(FEED + page, headers={"User-Agent": "LeXia"})
            with urllib.request.urlopen(req, timeout=15) as r:
                return entries(r.read())
        except Exception:
            if not again:
                raise
            time.sleep(1)


def entries(xml):
    out = []
    for e in ET.fromstring(xml).iter(ATOM + "entry"):
        came = datetime.datetime.fromisoformat(e.findtext(ATOM + "published"))
        out.append((e.findtext(YT + "videoId") or "", e.findtext(ATOM + "title") or "",
                    e.findtext(f"{ATOM}author/{ATOM}name") or "", int(came.timestamp() * 1000)))
    return out


def feeds(pages, feed=feed):
    """({page: its last videos}); one that does not answer is left out."""
    def one(page):
        try:
            return page, feed(page)
        except Exception as e:
            print("  sayfa yanıt vermedi:", page, str(e)[:60])
            return page, None
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        return {p: v for p, v in pool.map(one, pages) if v is not None}


def named(title, name):
    """The match in [name] (small letters) when it is an episode trailer of [title]. The name stands right before the
    episode ("Uzak Şehir 79. Bölüm 2. Fragman"; the channel's other series come up too), or the title begins with the
    episode and gives the name after it ("3. Bölüm Fragmanı | Eşref Tek | Prime Video Türkiye")."""
    m = EPISODE.search(name)
    if not m:
        return None
    before = name[:m.start()].strip()
    if not before:
        return m if any(plain(part) == plain(title) for part in name[m.end():].split("|")[1:]) else None
    return m if plain(SEASON.sub("", before)).endswith(plain(title)) else None


def trailer(title, video, name, channel, at, page=""):
    """[video] as an episode trailer of [title] from an official page, or None."""
    m = named(title, lower(name))
    if not m or not ID.match(video) or not all_official(title, channel):
        return None
    t = {"video": video, "episode": int(m.group(1)), "part": int(m.group(2) or 1), "at": at}
    return {**t, "page": page} if page and page not in PAGES.values() else t


def newest(title, answer, now, opens=lambda video: True, said=()):
    """The trailer of [title]'s latest episode (its last one when it has several), or None: from a search [answer] and
    from what the pages [said] themselves ({page: feed}). Of that episode's, the first that [opens]; when none does,
    the last one all the same (the TV hands it to the YouTube app)."""
    found = {}
    for v in every(answer, "videoRenderer"):
        ago = age_ms((v.get("publishedTimeText") or {}).get("simpleText"))
        if ago is not None:
            page = next((b["browseId"] for b in every(v.get("ownerText"), "browseEndpoint") if b.get("browseId")), "")
            t = trailer(title, v.get("videoId") or "", text(v, "title"), text(v, "ownerText"), now - ago, page)
            if t:
                found[t["video"]] = t
    for page, videos in dict(said).items():
        for video, name, channel, at in videos:
            t = trailer(title, video, name, channel, at, page) if now - at <= MAX_DAYS * AGE_MS["gün"] else None
            if t:
                found[video] = t
    found = sorted(found.values(), key=lambda t: (t["episode"], t["part"], t["at"]), reverse=True)
    same = [t for t in found if t["episode"] == found[0]["episode"]]
    return next((t for t in same if opens(t["video"])), same[0] if same else None)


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


def youtube(what, body, fields=None):
    body["context"] = {"client": {"clientName": "WEB", "clientVersion": "2.20261215.01.00", "hl": "tr", "gl": "TR"}}
    headers = {"Content-Type": "application/json", "User-Agent": "LeXia"}
    if fields:
        headers["X-Goog-FieldMask"] = fields
    req = urllib.request.Request(f"https://www.youtube.com/youtubei/v1/{what}?prettyPrint=false", json.dumps(body).encode(), headers)
    with urllib.request.urlopen(req, timeout=20) as r:
        return json.loads(r.read())


def search(title):
    return youtube("search", {"query": title + " yeni bölüm fragmanı"}, FIELDS)


def tmdb(path, **q):
    q["api_key"] = os.environ["TMDB_KEY"]
    with urllib.request.urlopen(f"https://api.themoviedb.org/3/{path}?{urllib.parse.urlencode(q)}", timeout=20) as r:
        return json.loads(r.read())


def fill(d, now, search=search, opens=None, feed=None, all_searched=True):
    """Puts "episode_trailers" in the list [d]; (found, series answered). The pages' own feeds first; searched for:
    every series, or only those the feeds say nothing of."""
    known = {t["page"] for t in d.get("episode_trailers") or [] if t.get("page")}
    said = feeds(list(PAGES.values()) + sorted(known), feed or globals()["feed"])
    print(f"  {len(said)} sayfa kendisi söyledi")

    def one(item):
        ok = opens or globals()["opens"]
        t = None if all_searched else newest(item[1], {}, now, ok, said)
        if not t:
            try:
                answer = search(item[1])
            except Exception as e:
                print("  yanıt yok:", item[1], str(e)[:80])
                answer = None
            t = newest(item[1], answer or {}, now, ok, said)
            if answer is None and not t:
                return None
        return {"id": item[0], "title": item[1], **t} if t else {}

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        got = list(pool.map(one, series(d).items()))
    d["episode_trailers"] = [g for g in got if g]
    return len(d["episode_trailers"]), sum(g is not None for g in got)


def more(answer):
    """The next page of a video list (an answer carries other lists' keys too)."""
    for c in every(answer, "continuationItemRenderer"):
        for t in every(c, "continuationCommand"):
            if t.get("token"):
                return t["token"]
    return None


def promo_pages():
    """The latest videos of "TV Promos", page by page."""
    answer = youtube("browse", {"browseId": PROMOS, "params": "EgZ2aWRlb3PyBgQKAjoA"})
    for i in range(PROMO_PAGES):
        yield answer
        key = more(answer)
        if not key or i == PROMO_PAGES - 1:
            return
        answer = youtube("browse", {"continuation": key})


def promos(pages, now):
    """{series, as the page writes it: its newest episode's promo}."""
    out = {}
    for answer in pages:
        for v in every(answer, "lockupViewModel"):
            meta = (v.get("metadata") or {}).get("lockupMetadataViewModel") or {}
            m = PROMO.search((meta.get("title") or {}).get("content") or "")
            ago = next((a for t in every(meta, "text") for a in [age_ms(t.get("content"))] if a is not None), None)
            if not m or ago is None or not ID.match(v.get("contentId") or ""):
                continue
            t = {"video": v["contentId"], "season": int(m.group(2)), "episode": int(m.group(3)), "part": 1, "at": now - ago}
            old = out.get(m.group(1))
            if old is None or (t["season"], t["episode"], t["at"]) > (old["season"], old["episode"], old["at"]):
                out[m.group(1)] = t
    return out


def identify(name, season, tmdb=tmdb):
    """(TMDB id, Turkish title) of the series called exactly [name] that is in its [season]. season now, or None."""
    found = tmdb("search/tv", query=name, language="tr-TR").get("results") or []
    same = [r for r in found if plain(name) in (plain(r.get("name") or ""), plain(r.get("original_name") or ""))]
    for r in same[:3]:
        last = (tmdb(f'tv/{r["id"]}', language="tr-TR").get("last_episode_to_air") or {}).get("season_number") or 0
        if last <= season <= last + 1:
            return r["id"], r.get("name") or name
    return None


def fill_foreign(d, now, pages=promo_pages, tmdb=tmdb):
    """Adds the foreign series' promos to "episode_trailers"; how many."""
    have = {t["id"] for t in d["episode_trailers"]}
    added = 0
    for name, t in promos(pages(), now).items():
        try:
            who = identify(name, t["season"], tmdb)
        except Exception as e:
            # The address carries the key: only what kind of failure it was.
            print("  TMDB yanıtı yok:", name, type(e).__name__)
            continue
        if who and who[0] not in have:
            have.add(who[0])
            d["episode_trailers"].append({"id": who[0], "title": who[1], **t})
            added += 1
    return added


def placed(t, show):
    """Which episode the trailer [t] is for, as TMDB counts it ([show]: its answer), with its day when known:
    {"season", "episode", "date"}, or None when the numbers do not fit. Channels mostly count from the first
    season on ("79. bölüm" is the third season's 16th), some from each season's start."""
    last = show.get("last_episode_to_air") or {}
    coming = show.get("next_episode_to_air") or {}
    season, number = last.get("season_number") or 0, last.get("episode_number") or 0
    following = (coming.get("season_number") or 0, coming.get("episode_number") or 0)
    if t.get("season"):
        at = (t["season"], t["episode"])
    elif not number:
        at = (1, t["episode"]) if following == (1, t["episode"]) else None
    else:
        before = sum(x.get("episode_count") or 0 for x in show.get("seasons") or [] if 0 < (x.get("season_number") or 0) < season)
        # A trailer is for an episode about to come: a few ahead at most, or just out.
        ahead = next((n for n in (t["episode"] - before - number, t["episode"] - number) if -3 <= n <= 4), None)
        if ahead is None or number + ahead < 1:
            at = None
        elif ahead > 0 and following[0] == season + 1:
            at = (following[0], following[1] + ahead - 1)
        else:
            at = (season, number + ahead)
    if not at:
        return None
    day = coming.get("air_date") if at == following else last.get("air_date") if at == (season, number) else ""
    return {"season": at[0], "episode": at[1], "date": day or ""}


def place(d, tmdb=tmdb):
    """Says of each trailer in the list which episode it is for ("of"); how many are known."""
    def one(t):
        try:
            return placed(t, tmdb(f'tv/{t["id"]}'))
        except Exception as e:
            print("  TMDB yanıtı yok:", t.get("title"), type(e).__name__)
            return None

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        got = list(pool.map(one, d["episode_trailers"]))
    for t, of in zip(d["episode_trailers"], got):
        if of:
            t["of"] = of
    return sum(1 for of in got if of)


DAY_MS = 86_400_000


def later(new, old):
    """[new] came out after [old] for the same series: a later trailer of the episode, or a later episode. A channel
    that starts counting anew ("1. bölüm" of a new season) is told by the day; a day or two is how well that is known."""
    if new["video"] == old["video"]:
        return False
    mark = lambda t: (t.get("season") or 0, t["episode"], t["part"])
    return mark(new) > mark(old) or new["at"] > old["at"] + 2 * DAY_MS


def merge(old, new, opens=lambda video: True):
    """(the trailers of the day with the ones that came since, the ones that came). One not found this time stays: a
    search that does not answer, or answers with less, takes nothing away (the day's list looks at all of them anew).
    One that does not play ([opens]) gives way to another of the same episode."""
    have = {t["id"]: t for t in old}

    def instead(t, o):
        return t["video"] != o["video"] and t["episode"] == o["episode"] and (t.get("season") or 0) == (o.get("season") or 0) \
            and not opens(o["video"]) and opens(t["video"])
    came = [t for t in new if t["id"] not in have or later(t, have[t["id"]]) or instead(t, have[t["id"]])]
    for t in came:
        have[t["id"]] = t
    return list(have.values()), came


EACH = "episode_videos"
KEEP = 8


def remember(d, before=None):
    """{"337372:1:3": the trailer's video}: which video belongs to which episode, also of the episodes before the newest one.
    The TV takes a frame out of it for an episode nobody has put up a picture of (31 Aralık: Eşref Tek's third). [before]:
    yesterday's list; the day's one is made anew and knows nothing of it. The last [KEEP] of each series."""
    out = {**((before or {}).get(EACH) or {}), **(d.get(EACH) or {})}
    for t in ((before or {}).get("episode_trailers") or []) + (d.get("episode_trailers") or []):
        of = t.get("of") or ({"season": t["season"], "episode": t["episode"]} if t.get("season") else None)
        if of and ID.match(t["video"]):
            out[f'{t["id"]}:{of["season"]}:{of["episode"]}'] = t["video"]
    # The last ones of each series: what is older has its picture, or never will.
    per = {}
    for k in sorted(out, key=lambda k: [int(x) for x in k.split(":")], reverse=True):
        if len(per.setdefault(k.split(":")[0], [])) < KEEP:
            per[k.split(":")[0]].append(k)
    d[EACH] = {k: out[k] for ks in per.values() for k in sorted(ks)}
    return len(d[EACH])


def refresh(now, tmdb=tmdb, search=search, pages=promo_pages, opens=None, feed=None):
    """Through the day (kullanıcı, 28 Aralık: Eşref Tek's trailer came in the morning, the list was made in the night
    before): only the trailers are looked for, and pick.json is written only when there is a new one. How many."""
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    look = dict(d)
    _, answered = fill(look, now, search, opens, feed, all_searched=False)
    try:
        fill_foreign(look, now, pages, tmdb)
    except Exception as e:
        print("::warning::Yabancı bölüm tanıtımları alınamadı:", type(e).__name__)
    if not answered:
        print("::warning::Bölüm fragmanları alınamadı; YouTube yanıt vermedi.")
    all_now, came = merge(d.get("episode_trailers") or [], look["episode_trailers"], opens or globals()["opens"])
    place({"episode_trailers": came}, tmdb)
    print(f"{answered} dizi yanıt aldı, {len(came)} yeni fragman")
    for t in came:
        print(f'  {t["title"]}: {t["episode"]}. bölüm, {t["part"]}. fragman, {t["video"]}')
    if came:
        d["episode_trailers"] = all_now
        remember(d)
        with open(PICK, "w", encoding="utf-8") as f:
            json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
    return len(came)


def main():
    if "--yeni" in sys.argv[1:]:
        came = refresh(int(time.time() * 1000))
        if os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
                f.write(f"new={'true' if came else 'false'}\n")
        return
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    found, answered = fill(d, int(time.time() * 1000))
    foreign = 0
    if os.environ.get("TMDB_KEY"):
        try:
            foreign = fill_foreign(d, int(time.time() * 1000))
        except Exception as e:
            print("::warning::Yabancı bölüm tanıtımları alınamadı:", type(e).__name__)
    known = place(d) if os.environ.get("TMDB_KEY") else 0
    print(f"Bölüm fragmanı: {found} Türk dizisi ({answered} dizi yanıt aldı), {foreign} yabancı dizi; {known} tanesinin bölümü belli")
    for t in d["episode_trailers"]:
        of = t.get("of")
        print(f'  {t["title"]}: {t["episode"]}. bölüm, {t["part"]}. fragman', f'= {of["season"]}x{of["episode"]} {of["date"]}' if of else "= ?")
    if not answered:
        print("::warning::Bölüm fragmanları alınamadı; YouTube yanıt vermedi.")
    before = None
    if len(sys.argv) > 1:
        try:
            with open(sys.argv[1], encoding="utf-8") as f:
                before = json.load(f)
        except (OSError, ValueError) as e:
            print("::warning::Dünkü liste okunamadı:", type(e).__name__)
    print(remember(d, before), "bölümün fragmanı biliniyor")
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
