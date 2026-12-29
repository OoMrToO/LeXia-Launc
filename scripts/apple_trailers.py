"""The day's films whose trailer speaks Turkish on Apple TV: the picture is 1080p or 4K and the sound often 5.1 there,
where YouTube opens slowly and small on the TV (kullanıcı, 28 Aralık: "Türkçeyi Apple TV'den al, yabancıları YouTube'dan").

The film gets a field of its own, `apple` ({"u": the list's address, "w": its width}); `trailer` and `trailers` stay
YouTube's, for the versions of LeXia that know nothing else and for the day Apple does not answer. Only one that is no
step down is written: Turkish is spoken in it (its label was right for all of the 43 listened to that day), the picture
is 1080p at least, it is a whole trailer (Apple also has 30-second spots: Dolunay Katilleri), and the page is this film's.

One in its own language, of a film or a series, is kept in the memory alone, with "s" and "t" (Apple's own Turkish subtitles,
"" without them): trailer_words.py gives it its words and puts it in the list (kullanıcı,
29 Aralık: "platform dizileri ve filmleri", "mümkün olduğunca biz oynatmamız lazım"): Apple's own series have them all in 4K.
A page shows a half-minute spot first and the whole trailers after it, so each of them is looked at.
"""
import concurrent.futures
import datetime
import html
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402
import film_trailers as ft  # noqa: E402

PICK = ft.PICK
MEMORY = os.path.join(os.path.dirname(PICK), "apple_trailers.json")
# Turkey's shop, then America's: some are 4K only there. Days an answer holds ([FRESH] days after its release a title without
# a Turkish one is asked about daily: its trailers are still coming); the least width and seconds.
# A page's videos: this many are looked at. A subtitled one may be shorter (a cartoon's: 62 seconds).
SHOPS, AGAIN, FRESH, WIDE, LONG = ("tr", "us"), 7, 60, 1800, 90
SHORTER, LONGEST, LOOKED = 60, 300, 4
# What else a page shows under its trailers.
OTHER = re.compile(r"behind|inside|interview|featurette|sneak|recap|first look|making|clip", re.I)
# Goes up when more is looked for than the kept answers say.
VERSION = 2
ADDRESS = re.compile(r"https://play-edge\.itunes\.apple\.com/WebObjects/MZPlayLocal\.woa/hls/(?:subscription/)?playlist\.m3u8\?[\w=&.%-]+")
BROWSER = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"


def fetch(url, body=None, headers=None):
    req = urllib.request.Request(url, body, {"User-Agent": BROWSER, **(headers or {})})
    with urllib.request.urlopen(req, timeout=25) as r:
        return r.read().decode("utf-8", "replace")


def apple_ids(wanted):
    """{IMDb id: Apple's id of the film or series}, from Wikidata, in one question."""
    names = " ".join(f'"{i}"' for i in wanted)
    q = f"SELECT ?i (SAMPLE(?a) AS ?apple) WHERE {{ VALUES ?i {{ {names} }} ?f wdt:P345 ?i; wdt:P9586|wdt:P9751 ?a }} GROUP BY ?i"
    answer = fetch("https://query.wikidata.org/sparql", urllib.parse.urlencode({"query": q, "format": "json"}).encode(),
                   {"User-Agent": "LeXia", "Accept": "application/sparql-results+json"})
    return {b["i"]["value"]: b["apple"]["value"] for b in json.loads(answer)["results"]["bindings"]
            if re.fullmatch(r"umc\.cmc\.\w+", b["apple"]["value"])}


def addresses(page):
    """The videos of the title's own page, its trailers alone: an episode, an interview and a look behind stand there too."""
    out, told = [], []

    def walk(o, inside):
        if isinstance(o, list):
            for v in o:
                walk(v, inside)
        elif isinstance(o, dict):
            inside = inside or o.get("type") in ("Episode", "Bonus") or o.get("$kind") == "playWithSubscriptionOfferAction" or \
                bool(OTHER.search(str(o.get("title") or ""))) and "playable" in o
            for v in o.values():
                if isinstance(v, str) and ADDRESS.fullmatch(v):
                    (told if inside else out).append(v)
                else:
                    walk(v, inside)
    for m in re.finditer(r'<script[^>]*type="application/json"[^>]*>(.*?)</script>', page, re.S):
        try:
            walk(json.loads(m.group(1)), False)
        except ValueError:
            continue
    out = out or ADDRESS.findall(html.unescape(page))
    return [u for u in dict.fromkeys(out) if u not in told][:LOOKED]


def same(film, page):
    """The page is this very title's: its name, or its director within a year."""
    for block in re.findall(r"<script[^>]*ld\+json[^>]*>(.*?)</script>", page, re.S):
        try:
            o = json.loads(block)
        except ValueError:
            continue
        if not isinstance(o, dict) or o.get("@type") != ("TVSeries" if film.get("type") == "tv" else "Movie"):
            continue
        names = {et.plain(film.get("title") or ""), et.plain(film.get("original_title") or "")} - {""}
        if et.plain(o.get("name") or "") in names:
            return True
        made = o.get("director") or []
        by = {et.plain(p.get("name") or "") for p in (made if isinstance(made, list) else [made]) if isinstance(p, dict)}
        year, theirs = film.get("year") or "", str(o.get("datePublished") or "")[:4]
        return et.plain(film.get("director") or "-") in by and year.isdigit() and theirs.isdigit() and abs(int(year) - int(theirs)) <= 1
    return False


def read(listing):
    """{"w": the widest picture, "dub": Turkish is spoken, "sub": Apple's Turkish subtitles (each carrier's), "v": a small picture's lists (each
    carrier's), for its length}."""
    pictures = re.findall(r"#EXT-X-STREAM-INF:[^\n]*?RESOLUTION=(\d+)x[^\n]*\n([^\n#]+)", listing)
    sounds = [s for s in re.findall(r"#EXT-X-MEDIA:TYPE=AUDIO[^\n]*", listing) if "describes-video" not in s]
    return {"w": max((int(w) for w, _ in pictures), default=0), "dub": any(re.search(r'LANGUAGE="tr\b', s) for s in sounds),
            "sub": [re.search(r'URI="([^"]+)"', s).group(1) for s in re.findall(r"#EXT-X-MEDIA:TYPE=SUBTITLES[^\n]*", listing)
                    if re.search(r'LANGUAGE="tr\b', s) and "FORCED=YES" not in s and 'URI="' in s],
            "v": [u.strip() for w, u in pictures if int(w) == min(int(w) for w, _ in pictures)]}


def seconds(listing):
    return sum(float(s) for s in re.findall(r"#EXTINF:([\d.]+)", listing))


def words(lists, get):
    """The list of the Turkish subtitles' parts, of a carrier that answers; "" without any."""
    for u in {urllib.parse.urlparse(u).netloc: u for u in lists}.values():
        try:
            if "#EXTINF" in get(u):
                return u
        except OSError:
            continue
    return ""


def lasts(u, lists, get):
    """Its length in seconds, asked of one carrier after another."""
    broke = None
    for v in list({urllib.parse.urlparse(v).netloc: v for v in lists}.values()):
        try:
            return seconds(get(urllib.parse.urljoin(u, v)))
        except OSError as e:
            broke = e
    raise broke or OSError("süre yok")


def find(film, apple, get):
    """The title's best trailer on Apple: {"u", "w"} for one that speaks Turkish, with "s": 1 and "t" (its Turkish subtitles, or
    "") for one in its own language, {} without any; raises when Apple did not answer."""
    best, answered, broke = {}, False, None
    rank = lambda t: ("s" not in t, bool(t.get("t")), t.get("w", 0)) if t else (False, False, 0)
    for shop in SHOPS:
        try:
            page = get(f"https://tv.apple.com/{shop}/{'show' if film.get('type') == 'tv' else 'movie'}/x/{apple}")
            answered = True
            for u in addresses(page) if same(film, page) else []:
                try:
                    r = read(get(u))
                except urllib.error.HTTPError as e:
                    # A subscriber's own.
                    if e.code == 403:
                        continue
                    raise
                if r["w"] < WIDE or best and rank(best) >= (r["dub"], bool(r["sub"]), r["w"]) \
                        or not (LONG if r["dub"] else SHORTER) <= lasts(u, r["v"], get) <= LONGEST:
                    continue
                it = {"u": u, "w": r["w"], **({} if r["dub"] else {"s": 1, "t": words(r["sub"], get)})}
                if rank(it) > rank(best):
                    best = it
        except OSError as e:
            # Not sold in that country: that shop's answer. Anything else is asked again tomorrow.
            if getattr(e, "code", 0) == 404:
                answered = True
            else:
                broke = e
    if broke and not best or not answered:
        raise broke or OSError("yanıt yok")
    return best


def due(film, kept, today):
    """The title is to be asked about today; [kept]: what was answered last. (kullanıcı, 29 Aralık: a new film's sharp trailer
    is to come by itself once it is out.)"""
    new = bool(film.get("season_new")) or (film.get("release") or "") > (today - datetime.timedelta(days=FRESH)).isoformat()
    turkish = "u" in kept and ("s" not in kept or bool(kept.get("t")))
    days = 1 if new and not turkish else AGAIN
    return kept.get("v") != VERSION or kept.get("day", "") <= (today - datetime.timedelta(days=days)).isoformat()


def fill(d, today, memory, ids=apple_ids, get=fetch):
    """Writes `apple` beside the trailers of the titles in [d]; {title: width}. [memory] (apple_trailers.json) keeps each
    film's answer for a while ([due]); a kept address is looked at once more every day, and one that went is not handed out."""
    films = {}
    for x in ft.titles(d):
        x.pop("apple", None)
        if x.get("type") in ("movie", "tv") and re.fullmatch(r"tt\d{7,10}", x.get("imdb_id") or ""):
            films.setdefault(x["imdb_id"], []).append(x)
    for i in [i for i in memory if i not in films]:
        del memory[i]
    asked = [i for i in films if due(films[i][0], memory.get(i, {}), today)]
    try:
        known = ids(sorted(asked)) if asked else {}
    except (OSError, ValueError) as e:
        # Wikidata has no time now (429, 29 Aralık): what is kept plays on, and the rest is asked the next day.
        print("  Wikidata'ya sorulamadı, eldekiler kalır:", str(e)[:60])
        films, asked, known = {i: x for i, x in films.items() if i in memory}, [], {}

    def one(i):
        kept = {k: memory[i][k] for k in ("u", "w", "s", "t") if k in memory.get(i, {})}
        if i in asked:
            if i not in known:
                return i, {}
            try:
                return i, find(films[i][0], known[i], get)
            except Exception as e:
                print("  bakılamadı:", films[i][0]["title"], str(e)[:60])
                if not kept:
                    return i, None
                # Asked again tomorrow; what is known of it plays on.
                again.add(i)
        if not kept:
            return i, {}
        try:
            r = read(get(kept["u"]))
            return i, kept if (r["dub"] if "s" not in kept else r["sub"] or not kept.get("t")) else None
        except Exception:
            return i, None

    done, subs, again = {}, [], set()
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for i, got in pool.map(one, list(films)):
            if got is None:
                memory.pop(i, None)
                continue
            if i in asked and i not in again:
                memory[i] = {"day": today.isoformat(), "v": VERSION, **got}
            for x in films[i] if got else []:
                if "s" not in got:
                    x["apple"] = dict(got)
                done[x["title"]] = got["w"]
                subs += [x["title"]] if "s" in got and x["title"] not in subs else []
    print(f"{len(films)} yapımın {len(done) - len(subs)} tanesi Apple'da Türkçe konuşuyor, {len(subs)} tanesi kendi dilinde",
          *(f"  {t}: {w}{' kendi dilinde' if t in subs else ''}" for t, w in done.items()), sep="\n")
    return done


def main():
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    try:
        with open(MEMORY, encoding="utf-8") as f:
            memory = json.load(f)
    except (OSError, ValueError):
        memory = {}
    fill(d, datetime.date.today(), memory)
    with open(MEMORY, "w", encoding="utf-8") as f:
        json.dump(memory, f, ensure_ascii=False, separators=(",", ":"))
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
