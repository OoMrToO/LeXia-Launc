"""The day's films and series whose trailer is on Apple TV in Turkish: 1080p or 4K, for LeXia's own player (kullanıcı, 30 Aralık).

A title gets a field of its own, `atv`: {"u": the list's address, "w": its width, "d": 1 when Turkish is spoken in it, "l": "tr"
when Apple's own Turkish subtitles of it are in trailer_words.json}. `trailer` and `trailers` stay YouTube's: they play when
Apple's does not. Written only when all of this is so:
- the page is this very title's (its IMDb id at Wikidata, then its name or its director and year: [same]);
- it is a whole trailer, not a half-minute spot, 1080p at least;
- it speaks Turkish, or its Turkish subtitles were read here whole;
- it was opened today, down to the first piece of its picture ([opens]). Yesterday's answer is not believed.

Nothing is listened to and nothing is translated: the subtitles are Apple's, copied. trailer_words.json: {Apple's number of the
video: {"events": [...]}}, in the shape of YouTube's texts, which the TV reads already (TrailerWords).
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
WORDS = os.path.join(os.path.dirname(PICK), "trailer_words.json")
TIME = re.compile(r"(\d+):(\d+):(\d+)[.,](\d{3})\s*-->\s*(\d+):(\d+):(\d+)[.,](\d{3})")
# Turkey's shop, then America's: some are 4K only there. Days an answer holds ([FRESH] days after its release a title without
# a Turkish one is asked about daily: its trailers are still coming); the least width and seconds.
# A page's videos: this many are looked at. A subtitled one may be shorter (a cartoon's: 62 seconds).
SHOPS, AGAIN, FRESH, WIDE, LONG = ("tr", "us"), 7, 60, 1800, 90
SHORTER, LONGEST, LOOKED = 60, 300, 4
# What else a page shows under its trailers.
OTHER = re.compile(r"behind|inside|interview|featurette|sneak|recap|first look|making|clip", re.I)
# Goes up when more is looked for than the kept answers say.
VERSION = 3
ADDRESS = re.compile(r"https://play-edge\.itunes\.apple\.com/WebObjects/MZPlayLocal\.woa/hls/(?:subscription/)?playlist\.m3u8\?[\w=&.%-]+")
BROWSER = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"


def fetch(url, body=None, headers=None):
    req = urllib.request.Request(url, body, {"User-Agent": BROWSER, **(headers or {})})
    with urllib.request.urlopen(req, timeout=25) as r:
        return r.read().decode("utf-8", "replace")


def touch(url):
    """The first of the file's bytes come."""
    req = urllib.request.Request(url, headers={"User-Agent": BROWSER, "Range": "bytes=0-1023"})
    with urllib.request.urlopen(req, timeout=25) as r:
        if not r.read(16):
            raise OSError("boş dosya")


def number(address):
    """Apple's number of the video: the words belong to that very one."""
    m = re.search(r"[?&]a=(\d+)", address or "")
    return m.group(1) if m else ""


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


def cues(vtt):
    out = []
    for block in re.split(r"\n\s*\n", vtt.replace("\r\n", "\n").replace("\r", "\n")):
        m = TIME.search(block)
        if not m:
            continue
        h1, m1, s1, f1, h2, m2, s2, f2 = map(int, m.groups())
        said = html.unescape(re.sub(r"<[^>\n]*>", "", block[m.end():].partition("\n")[2])).strip()
        a, b = ((h1 * 60 + m1) * 60 + s1) * 1000 + f1, ((h2 * 60 + m2) * 60 + s2) * 1000 + f2
        if said and b > a:
            out.append((a, b, said))
    return out


def written(playlist, get):
    """Apple's subtitles whole ({"events": ...}): long ones come in parts, a line at a border in both of them. {} when there are too few."""
    parts = [p.strip() for p in get(playlist).splitlines() if p.strip() and p[0] != "#"]
    out = sorted({c for p in dict.fromkeys(parts) for c in cues(get(urllib.parse.urljoin(playlist, p)))})
    return {"events": [{"tStartMs": a, "dDurationMs": b - a, "segs": [{"utf8": t}]} for a, b, t in out]} if len(out) >= 4 else {}


def opens(u, get, touch):
    """What its list says ([read]), once the first piece of its 1080p picture came; raises when anything on the way does not answer."""
    listing = get(u)
    pictures = [(int(w), a.strip()) for w, a in re.findall(r"#EXT-X-STREAM-INF:[^\n]*?RESOLUTION=(\d+)x[^\n]*\n([^\n#]+)", listing)]
    if not pictures:
        raise OSError("görüntü yok")
    size = max([w for w, _ in pictures if w <= 1930], default=min(w for w, _ in pictures))
    broke = None
    for v in {urllib.parse.urlparse(a).netloc: urllib.parse.urljoin(u, a) for w, a in pictures if w == size}.values():
        try:
            lines = get(v)
            first = re.search(r'#EXT-X-MAP:[^\n]*URI="([^"]+)"', lines) or re.search(r"^([^#\s][^\n]*)$", lines, re.M)
            if not first:
                raise OSError("parça yok")
            touch(urllib.parse.urljoin(v, first.group(1).strip()))
            return read(listing)
        except OSError as e:
            broke = e
    raise broke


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
    """The title's best trailer on Apple: {"u", "w", "t"} ("t": the list of its Turkish subtitles, or ""), with "s": 1 for one in its own language, {} without any; raises when Apple did not answer."""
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
                it = {"u": u, "w": r["w"], **({} if r["dub"] else {"s": 1}), "t": words(r["sub"], get)}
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


def fill(d, today, memory, texts, ids=apple_ids, get=fetch, touch=touch):
    """Writes `atv` beside the trailers of the titles in [d]; {title: it}. [memory] (apple_trailers.json) keeps each title's
    answer for a while ([due]), [texts] (trailer_words.json) the subtitles; every one is opened anew before it is handed out."""
    films = {}
    for x in ft.titles(d):
        x.pop("atv", None)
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
        """(title, what is to be remembered or None, what goes in the list or None, its words)."""
        title = films[i][0]["title"]
        kept = memory.get(i)
        if i in asked:
            try:
                got = find(films[i][0], known[i], get) if i in known else {}
                kept = {"day": today.isoformat(), "v": VERSION, **got}
            except Exception as e:
                # Asked again tomorrow; what is known of it plays on.
                print("  bakılamadı:", title, str(e)[:60])
        if not kept or "u" not in kept:
            return i, kept, None, {}
        if "s" in kept and not kept.get("t"):
            return i, kept, None, {}
        try:
            r = opens(kept["u"], get, touch)
            if "s" not in kept and not r["dub"]:
                raise OSError("Türkçe ses gitmiş")
        except Exception as e:
            print("  açılmadı:", title, str(e)[:60])
            return i, None, None, {}
        said = texts.get(number(kept["u"])) or {}
        if kept.get("t") and not said:
            try:
                said = written(kept["t"], get)
            except Exception as e:
                print("  altyazısı alınamadı:", title, str(e)[:60])
        if "s" in kept and not said:
            return i, kept, None, {}
        return i, kept, {"u": kept["u"], "w": kept["w"], **({} if "s" in kept else {"d": 1}), **({"l": "tr"} if said else {})}, said

    done, used = {}, {}
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for i, keep, it, said in pool.map(one, list(films)):
            if keep is None:
                memory.pop(i, None)
            else:
                memory[i] = keep
            if it:
                done[films[i][0]["title"]] = it
                if said:
                    used[number(it["u"])] = said
                for x in films[i]:
                    x["atv"] = dict(it)
    texts.clear()
    texts.update(used)
    print(f"{len(films)} yapımın {len(done)} tanesi Apple'da Türkçe: {sum('d' in t for t in done.values())} dublaj ya da Türk yapımı, "
          f"{sum('d' not in t for t in done.values())} altyazılı", *(f"  {n}: {t['w']}{' altyazılı' if 'd' not in t else ''}" for n, t in done.items()), sep="\n")
    return done


def load(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def main():
    d, memory, texts = load(PICK), load(MEMORY), load(WORDS)
    fill(d, datetime.date.today(), memory, texts)
    for path, o in ((MEMORY, memory), (WORDS, texts), (PICK, d)):
        with open(path, "w", encoding="utf-8") as f:
            json.dump(o, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
