"""The day's films whose trailer speaks Turkish on Apple TV: the picture is 1080p or 4K and the sound often 5.1 there,
where YouTube opens slowly and small on the TV (kullanıcı, 28 Aralık: "Türkçeyi Apple TV'den al, yabancıları YouTube'dan").

The film gets a field of its own, `apple` ({"u": the list's address, "w": its width}); `trailer` and `trailers` stay
YouTube's, for the versions of LeXia that know nothing else and for the day Apple does not answer. Only one that is no
step down is written: Turkish is spoken in it (its label was right for all of the 43 listened to that day), the picture
is 1080p at least, it is a whole trailer (Apple also has 30-second spots: Dolunay Katilleri), and the page is this film's.
"""
import concurrent.futures
import datetime
import html
import json
import os
import re
import sys
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402
import film_trailers as ft  # noqa: E402

PICK = ft.PICK
MEMORY = os.path.join(os.path.dirname(PICK), "apple_trailers.json")
# Turkey's shop, then America's: some are 4K only there. Days an answer holds; the least width and seconds.
SHOPS, AGAIN, WIDE, LONG = ("tr", "us"), 7, 1800, 90
ADDRESS = re.compile(r"https://play-edge\.itunes\.apple\.com/WebObjects/MZPlayLocal\.woa/hls/(?:subscription/)?playlist\.m3u8\?[\w=&.%-]+")
BROWSER = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"


def fetch(url, body=None, headers=None):
    req = urllib.request.Request(url, body, {"User-Agent": BROWSER, **(headers or {})})
    with urllib.request.urlopen(req, timeout=25) as r:
        return r.read().decode("utf-8", "replace")


def apple_ids(wanted):
    """{IMDb id: Apple's id of the film}, from Wikidata, in one question."""
    names = " ".join(f'"{i}"' for i in wanted)
    q = f"SELECT ?i (SAMPLE(?a) AS ?apple) WHERE {{ VALUES ?i {{ {names} }} ?f wdt:P345 ?i; wdt:P9586 ?a }} GROUP BY ?i"
    answer = fetch("https://query.wikidata.org/sparql", urllib.parse.urlencode({"query": q, "format": "json"}).encode(),
                   {"User-Agent": "LeXia", "Accept": "application/sparql-results+json"})
    return {b["i"]["value"]: b["apple"]["value"] for b in json.loads(answer)["results"]["bindings"]
            if re.fullmatch(r"umc\.cmc\.\w+", b["apple"]["value"])}


def address(page):
    m = ADDRESS.search(html.unescape(page))
    return m.group(0) if m else None


def same(film, page):
    """The page is this very film's: its name, or its director within a year."""
    for block in re.findall(r"<script[^>]*ld\+json[^>]*>(.*?)</script>", page, re.S):
        try:
            o = json.loads(block)
        except ValueError:
            continue
        if not isinstance(o, dict) or o.get("@type") != "Movie":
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
    """{"w": the widest picture, "dub": Turkish is spoken, "v": a small picture's list, for its length}."""
    pictures = re.findall(r"#EXT-X-STREAM-INF:[^\n]*?RESOLUTION=(\d+)x[^\n]*\n([^\n#]+)", listing)
    sounds = [s for s in re.findall(r"#EXT-X-MEDIA:TYPE=AUDIO[^\n]*", listing) if "describes-video" not in s]
    return {"w": max((int(w) for w, _ in pictures), default=0), "dub": any(re.search(r'LANGUAGE="tr\b', s) for s in sounds),
            "v": min(pictures, key=lambda p: int(p[0]))[1].strip() if pictures else ""}


def seconds(listing):
    return sum(float(s) for s in re.findall(r"#EXTINF:([\d.]+)", listing))


def find(film, apple, get):
    """The film's best Turkish-speaking trailer ({"u", "w"}), {} without one; raises when Apple did not answer."""
    best, answered, broke = {}, False, None
    for shop in SHOPS:
        try:
            page = get(f"https://tv.apple.com/{shop}/movie/x/{apple}")
            answered = True
            u = address(page)
            if not u or not same(film, page):
                continue
            r = read(get(u))
            if r["dub"] and r["w"] >= WIDE and r["w"] > best.get("w", 0) and seconds(get(urllib.parse.urljoin(u, r["v"]))) >= LONG:
                best = {"u": u, "w": r["w"]}
        except OSError as e:
            # Not sold in that country: that shop's answer. Anything else is asked again tomorrow.
            if getattr(e, "code", 0) == 404:
                answered = True
            else:
                broke = e
    if broke and not best or not answered:
        raise broke or OSError("yanıt yok")
    return best


def fill(d, today, memory, ids=apple_ids, get=fetch):
    """Writes `apple` beside the trailers of the films in [d]; {title: width}. [memory] (apple_trailers.json) keeps each
    film's answer a week; a kept address is looked at once more every day, and one that went is not handed out."""
    films = {}
    for x in ft.titles(d):
        x.pop("apple", None)
        if x.get("type") == "movie" and re.fullmatch(r"tt\d{7,10}", x.get("imdb_id") or ""):
            films.setdefault(x["imdb_id"], []).append(x)
    old = (today - datetime.timedelta(days=AGAIN)).isoformat()
    for i in [i for i in memory if i not in films]:
        del memory[i]
    due = [i for i in films if memory.get(i, {}).get("day", "") <= old]
    known = ids(sorted(due)) if due else {}

    def one(i):
        if i in due:
            if i not in known:
                return i, {}
            try:
                return i, find(films[i][0], known[i], get)
            except Exception as e:
                print("  bakılamadı:", films[i][0]["title"], str(e)[:60])
                return i, None
        kept = {k: memory[i][k] for k in ("u", "w") if k in memory[i]}
        if not kept:
            return i, {}
        try:
            return i, kept if read(get(kept["u"]))["dub"] else None
        except Exception:
            return i, None

    done = {}
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for i, got in pool.map(one, list(films)):
            if got is None:
                memory.pop(i, None)
                continue
            if i in due:
                memory[i] = {"day": today.isoformat(), **got}
            for x in films[i] if got else []:
                x["apple"] = dict(got)
                done[x["title"]] = got["w"]
    print(f"{len(films)} filmin {len(done)} tanesi Apple'da Türkçe konuşuyor", *(f"  {t}: {w}" for t, w in done.items()), sep="\n")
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
