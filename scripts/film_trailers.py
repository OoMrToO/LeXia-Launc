"""The day's list, last look at the films' and series' own trailers: the main one plays on the TV and fills its screen.

TMDB lists what was put on YouTube, not whether it still plays: some are closed to other apps or deleted, and some are
upright telephone videos (28 Aralık: 4 of the day's 291 films opened with one that does not play, 2 with an upright
one, though each had others). Such a one goes behind the film's others; one that is not there any more is taken off
their list ([sweep]). YouTube's `oembed` answers both, without a key: refused = does not play, its shape = the picture's.
It says nothing of a video that is closed to a country ("The Apothecary Diaries", 29 Aralık): its own page does ([here]).

Films with no Turkish trailer on TMDB (162 of those 291; kullanıcı, 28 Aralık: "olur, ekle") are searched for on YouTube:
only the distributors' and platforms' own Turkish pages, only when the video's name is this very film's.

Turkish films and series with no trailer at all (kullanıcı, 30 Aralık: "ekle") are searched for too ([fill_ours]): there the
title's own page and its director's count as well.
"""
import concurrent.futures
import datetime
import gzip
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pick  # noqa: E402
import episode_trailers as et  # noqa: E402

PICK = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pick.json")
MEMORY = os.path.join(os.path.dirname(PICK), "film_trailers.json")
GOOD, UPRIGHT, CLOSED, GONE = 0, 1, 2, 3
# Searches a day, seconds between them, and days until a film without one is asked about again; days it holds whether a video
# is open in Türkiye.
A_DAY, PAUSE, AGAIN, OPEN = 20, 3, 14, 30
# Trailers with nothing to read or small on YouTube, and the same film's in 1080p with words LeXia can put into Turkish, from
# an official page. Seen in YouTube's own player on 29 and 30 Aralık; it tells that to no server, so they stand here.
BETTER = {
    "iFN9DouWuYY": "lmojk6mH6yw", "nufP15iN4GE": "HVCAewLf6e8", "MXmGxRfC014": "ymTlXvI9AEU", "9KEDnfuXOVA": "FG0H1JJLBeo",
    "Wb9um_4j2tM": "jEDaVHmw7r4", "dzdpqRGA1qc": "jEDaVHmw7r4",  # Evde Tek Başına: a deleted one, one without words
    "i_vrlpWB4Vo": "_JIXxo8qUn0",  # Ida
    "oWJJGXvL7PM": "3F0XwZex1jQ",  # Bu Kız Beni Aşar
    "IuvjuVv30rI": "dVJxMUqCUxs",  # Just Mercy
    "WQkHA3fHk_0": "ndt_ggpwReE",  # Anomalisa
    "GJ1jrCnm-t8": "EPaoHkV0dYw",  # Chainsaw Man: Reze Arc
    "YWlCCVnZ4bo": "WvAy9C-bipY",  # Nürnberg
}

# Turkish titles without a trailer: searches a day, days until one is asked about again.
OURS_A_DAY, OURS_AGAIN = 10, 4
# Theirs that the search's rules cannot tell by the name; each from its own, its maker's or its channel's page, looked at on 30 Aralık.
SEEN = {
    "tv:49347": ("puhDN2H9rbc", "Türkçe kısa tanıtım"),      # Elif: "Elif Dizisi Tanıtım" (Elif Dizisi)
    "tv:337982": ("SZHOvqJxn2M", "Türkçe fragman"),          # Hamal: "Hamal 1 Ocak Cuma 20.00'de atv'de başlıyor!" (atv)
    "tv:86725": ("PqS4i00_dFA", "Türkçe kısa tanıtım"),      # Çok Güzel Hareketler 2: "9.Sezon Teaser" (Çok Güzel Hareketler)
    "movie:1320408": ("TYk_QJc0slg", "Türkçe fragman"),      # Gecenin Kıyısı: "14 Mart'ta Sinemalarda!" (Liman Film)
    "movie:1552317": ("JsVLY3GELNs", "Türkçe fragman"),      # İnziva: "İnziva Fragman | Biletinial"; MUBI's own is upright
    # Their only trailer was deleted or closed to other apps (30 Aralık gecesi).
    "tv:50666": ("Ds3WUraKaVA", "Türkçe kısa tanıtım"),      # Seksenler: "Seksenler yakında TRT1'de." (TRT 1)
    "tv:306118": ("4Z3EAQV5-HQ", "Türkçe fragman"),          # Arafta: "1. Bölüm 1. Fragmanı" (its own page; Kanal 7's are closed)
    "tv:309328": ("0_wGcmuP8yE", "Türkçe kısa tanıtım"),     # Yeraltı: "İlk Bölümüyle Çok Yakında NOW'da!" (NOW)
    "tv:292710": ("QMNMXbLWZ7k", "Türkçe fragman"),          # Arda ile Omuz Omuza: "Yeni Sezon Fragmanı" (Kanal D)
    "tv:116799": ("fmlFnI68h_4", "Türkçe fragman"),          # Güneşin Karanlığında: "4. Sezon | Resmi Fragman" (Netflix Türkiye)
    # Not Turkish, and whether they have words to read could not be seen from here: put in all the same (kullanıcı: "Koy").
    "movie:3536": ("aFdmp8ZIDGM", "Orijinal fragman"),       # U-571 (Rotten Tomatoes Classic Trailers)
    "movie:1620334": ("YE2uj75-3bs", "Orijinal fragman"),    # İntikam Planı: "Zemsta" (Netflix Polska)
    "movie:1619544": ("zswZM-P9oms", "Orijinal fragman"),    # Berbat Bir Doğum Günü: "Felicidades" (Netflix Latinoamérica)
    "tv:336108": ("kMaQ2kSb64s", "Orijinal fragman"),        # Dolandırıcılar: "Rauls" (Netflix Brasil)
    "tv:314006": ("fvBY77vJ6AA", "Orijinal fragman"),        # DOC (Netflix Latinoamérica)
}


# Another work's of the same name and time, found by the search and taken off by hand.
WRONG = {
    "K72h7PgLNeY",  # "Düşüş" of MUBI Türkiye is "The Fall" (2006), not "Fall" (2022)
    "hhJAglO2Z2k",  # "Sahil Güvenlik" of UIP is the 2017 film, not the series
}
# Pages of what is shown in cinemas: a series' trailer is not there, but a film's of the same name ("Nemlizade").
CINEMA = et.DISTRIBUTORS | {"biletinial", "boxoffice", "sinemalari"}
# What each video [look] was told of is called on YouTube.
CALLED = {}


def look(video):
    """GOOD, UPRIGHT, CLOSED (to other apps) or GONE (deleted, or its owner's alone); not answered: taken as good. (Asked as a "short": only so is the true shape told.)"""
    page = urllib.parse.quote(f"https://www.youtube.com/shorts/{video}", safe="")
    req = urllib.request.Request(f"https://www.youtube.com/oembed?format=json&url={page}", headers={"User-Agent": "LeXia"})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            o = json.loads(r.read())
            CALLED[video] = o.get("title") or ""
            return UPRIGHT if 0 < (o.get("width") or 0) < (o.get("height") or 0) else GOOD
    except urllib.error.HTTPError as e:
        return CLOSED if e.code == 401 else GONE if e.code in (403, 404) else GOOD
    except Exception:
        return GOOD


def page(url):
    req = urllib.request.Request(url, headers={"User-Agent": "LeXia", "Referer": "https://lexia-tv.pages.dev/", "Accept-Encoding": "gzip"})
    with urllib.request.urlopen(req, timeout=20) as r:
        raw = r.read()
        return (gzip.decompress(raw) if r.headers.get("Content-Encoding") == "gzip" else raw).decode("utf-8", "replace")


def here(video, get=page):
    """[video] is open in Türkiye. Looked at closer only when the player refuses it where this runs: open there alone (the
    distributors' own Turkish ones), it is good; closed to Türkiye too, it is not. None: not told this time."""
    try:
        if not re.search(r'previewPlayabilityStatus\\?":\{\\?"status\\?":\\?"UNPLAYABLE', get("https://www.youtube.com/embed/" + video)):
            return True
        m = re.search(r'itemprop="regionsAllowed" content="([^"]*)"', get("https://www.youtube.com/watch?v=" + video))
        return "TR" in m.group(1).split(",") if m else None
    except Exception:
        return None


def titles(d):
    """Every film and series in the list that has trailers, wherever it stands."""
    if isinstance(d, dict):
        if d.get("trailer") and d.get("trailers") and d.get("title"):
            yield d
        for v in d.values():
            yield from titles(v)
    elif isinstance(d, list):
        for v in d:
            yield from titles(v)


def order(d, look=look, here=here, memory=None, today=None):
    """Puts the main trailers right in [d]; the names of those it changed. [memory] ("open": {video: [day, open here]}) keeps
    for [OPEN] days whether a video is open in Türkiye: only the new ones are asked about."""
    all_of = list(titles(d))
    kept = (memory if memory is not None else {}).setdefault("open", {})
    day = today or datetime.date.today()
    old = (day - datetime.timedelta(days=OPEN)).isoformat()

    def seen(video):
        how = look(video)
        if how != GOOD:
            return how
        if kept.get(video, [""])[0] <= old:
            is_open = here(video)
            if is_open is None:
                return GOOD
            kept[video] = [day.isoformat(), int(is_open)]
        return GOOD if kept[video][1] else CLOSED
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        mains = sorted({x["trailer"] for x in all_of})
        known = dict(zip(mains, pool.map(seen, mains)))
        rest = sorted({t["k"] for x in all_of if known[x["trailer"]] != GOOD for t in x["trailers"]} - known.keys())
        known.update(zip(rest, pool.map(seen, rest)))
    for k in [k for k in kept if k not in known]:
        del kept[k]
    changed = {}
    for x in all_of:
        if known[x["trailer"]] == GOOD:
            continue
        best = sorted(x["trailers"], key=lambda t: known[t["k"]])
        if known[best[0]["k"]] < known[x["trailer"]]:
            x["trailers"] = pick.numbered([dict(t) for t in best])
            x["trailer"] = best[0]["k"]
            changed[x["title"]] = best[0]["k"]
    return changed


def better(d, look=look):
    """Puts the [BETTER] one first where the list opens with the other; {title: its video}. "better" tells the TV of all of
    them that still play: a film found by searching is in no list ("Evde Tek Başına")."""
    d["better"] = {k: v for k, v in BETTER.items() if look(v) == GOOD}
    changed = {}
    for x in titles(d):
        other = d["better"].get(x["trailer"])
        if other:
            own = next((dict(t) for t in x["trailers"] if t["k"] == other), {"k": other, "n": "Orijinal fragman"})
            x["trailers"] = pick.numbered([own] + [dict(t) for t in x["trailers"] if t["k"] != other][:3])
            x["trailer"] = changed[x["title"]] = other
    return changed


def dead(d, look=look):
    """Takes the trailers off the titles whose every one is deleted or closed to other apps; their names. They are looked
    for then like the ones that never had any ([fill_ours]), and the TV asks by itself for what is not found."""
    all_of = list(titles(d))
    keys = sorted({t["k"] for x in all_of for t in x["trailers"]} | {x["trailer"] for x in all_of})
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        shut = {k for k, how in zip(keys, pool.map(look, keys)) if how in (CLOSED, GONE)}
    if len(shut) * 10 > max(len(keys), 60):
        return []
    names = set()
    for x in all_of:
        if x["trailer"] in shut and all(t["k"] in shut for t in x["trailers"]):
            x["trailer"], x["trailers"] = "", []
            names.add(x["title"])
    return sorted(names)


def sweep(d, look=look):
    """Takes the videos that are not on YouTube any more off the titles' lists ("Fragmanlar" offered them, and ▶ stopped
    at each; 29 Aralık: 9 of 877); how many. A title keeps its last one. When more than one in twenty is refused, that
    is YouTube shutting this job out, not films' trailers going: all stay."""
    all_of = list(titles(d))
    keys = sorted({t["k"] for x in all_of for t in x["trailers"]})
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        gone = {k for k, how in zip(keys, pool.map(look, keys)) if how == GONE}
    if not gone or len(gone) * 20 > max(len(keys), 60):
        return 0
    for x in all_of:
        left = [dict(t) for t in x["trailers"] if t["k"] not in gone]
        if left and len(left) < len(x["trailers"]):
            x["trailers"] = pick.numbered(left)
            if x["trailer"] in gone:
                x["trailer"] = left[0]["k"]
    return len(gone)


def rename(d, called=None):
    """Calls the "Türkçe fragman"s that say "Altyazılı" or "Dublajlı" on YouTube ([called]) so: TMDB's names leave it out at times
    ("Dexter: Resurrection", 30 Aralık), and the TV offers a "Türkçe" one as dubbed. A Turkish film's stay. How many."""
    called, n = CALLED if called is None else called, 0
    for x in titles(d):
        if "TR" in (x.get("countries") or []):
            continue
        new = [dict(t) for t in x["trailers"]]
        for t in new:
            if re.match(r"Türkçe (?:fragman|kısa)", t["n"]):
                kind = pick.video_label({"name": called.get(t["k"], ""), "type": "Teaser" if "kısa" in t["n"] else "Trailer"}, "tr")
                if re.match("Türkçe (?:altyazılı|dublaj)", kind):
                    t["n"], n = kind, n + 1
        x["trailers"] = pick.numbered(new)
    return n


# "Türkçe Altyazılı Fragman", "Resmi Dublajlı Teaser", "2. Fragman", "18 Aralık'ta Sinemalarda": all but the film's name.
KIND = re.compile(r"\b(?:t[üu]rk[çc]e|dublaj(?:l[ıi])?|alt\s?yaz[ıi](?:l[ıi])?|resm[iî]|official|yeni|ilk|ana|final|son|k[ıi]sa|[1-9]\s*\."
                  r"|fragman[ıi]?|trailer|teaser|tan[ıi]t[ıi]m[ıi]?|hd|4k|tr|imax|filmi|[1-9]\d?\s*\.\s*sezon|sezon)(?!\w)|[\"“”.,!]")
YEARS = re.compile(r"(\d+)\s*(saniye|dakika|saat|gün|hafta|ay|yıl)\s+önce")
TURKISH = re.compile(r"fragman|dublaj|alt\s?yaz[ıi]")


def says(film, name):
    """What kind of trailer of [film] the video [name] is ("Türkçe dublaj fragman"), or None when it is not one. The
    film's whole name stands on its own between the bars: "Dune" is not "Dune: Bölüm İki", nor a scene of it."""
    n = et.lower(name)
    if not TURKISH.search(n) or not re.search(r"fragman|trailer|teaser", n):
        return None
    whole = {et.plain(film["title"]), et.plain(film.get("original") or film["title"])} - {""}
    parts = [et.plain(KIND.sub(" ", re.sub(r"\((?:19|20)\d\d\)", " ", x))) for x in re.split(r"[|()\[\]•]|\s[-–—]\s", n)]
    if not whole & set(parts):
        return None
    return pick.video_label({"name": n, "type": "Teaser" if "teaser" in n and "fragman" not in n else "Trailer"}, "tr")


def years_ago(s):
    m = YEARS.search(s or "")
    return None if not m else int(m.group(1)) if m.group(2) == "yıl" else 0


def turkish(film, answer, year_now):
    """The Turkish trailer of [film] in a search [answer], the dubbed one first; None without one. From an official
    page only, and put out in the film's own time (not another film of the same name)."""
    out = []
    for v in et.every(answer, "videoRenderer"):
        video, kind = v.get("videoId") or "", says(film, et.text(v, "title"))
        ago = years_ago((v.get("publishedTimeText") or {}).get("simpleText"))
        page = et.text(v, "ownerText")
        if not kind or not et.ID.match(video) or video in WRONG or ago is None or not et.all_official("", page):
            continue
        # A cinema's page shows the film of that name, unless it tells of a season ("From 4. Sezon").
        if film.get("type") == "tv" and any(c in et.plain(page) for c in CINEMA) and "sezon" not in et.text(v, "title").lower():
            continue
        year = int(film.get("year") or 0)
        # A series goes on: a later season's is its own too.
        if year and (year_now - ago < year - 2 or film.get("type") != "tv" and year_now - ago > year + 2):
            continue
        out.append({"k": video, "n": kind})
    rank = ("Türkçe dublaj fragman", "Türkçe altyazılı fragman", "Türkçe fragman")
    return sorted(out, key=lambda t: rank.index(t["n"]) if t["n"] in rank else len(rank))


def ask(q):
    time.sleep(PAUSE)
    return et.youtube("search", {"query": q}, et.FIELDS)


def fill(d, today, memory, search=ask, look=look):
    """Puts a Turkish trailer first for the films and series TMDB has none of; {title: its kind}. The others stay behind it.

    [memory] ({film id, or "tv:" and the series': {"day", "k", "n"}}, film_trailers.json) keeps what was found, and when nothing was: YouTube
    shuts out who asks a hundred at once (28 Aralık), so only [A_DAY] films a day, one by one, the never asked first,
    and none after a refusal."""
    films = {}
    for x in titles(d):
        if "TR" not in (x.get("countries") or []) and not any(t["n"].startswith("Türkçe") for t in x["trailers"]):
            films.setdefault(("tv:" if x.get("type") == "tv" else "") + str(x.get("id")), []).append(x)
    for i in [i for i, t in memory.items() if t.get("k") in WRONG]:
        del memory[i]
    old = (today - datetime.timedelta(days=AGAIN)).isoformat()
    due = sorted((i for i in films if not memory.get(i, {}).get("k") and memory.get(i, {}).get("day", "") < old),
                 key=lambda i: memory.get(i, {}).get("day", ""))
    asked = 0
    for i in due[:A_DAY]:
        x = films[i][0]
        try:
            when = "" if x.get("type") == "tv" else f'{x.get("year") or ""} '
            found = turkish(x, search(f'{x["title"]} {when}türkçe fragman'), today.year)
        except Exception as e:
            print("  arama durdu:", x["title"], str(e)[:60])
            break
        asked += 1
        memory[i] = {"day": today.isoformat(), **next((t for t in found if look(t["k"]) == GOOD), {})}
    done = {}
    for i, same in films.items():
        t = memory.get(i, {})
        # One found on another day may be gone by now.
        if not t.get("k") or look(t["k"]) != GOOD:
            continue
        for x in same:
            x["trailers"] = pick.numbered([{"k": t["k"], "n": t["n"]}] + [o for o in x["trailers"] if o["k"] != t["k"]][:3])
            x["trailer"] = t["k"]
            done[x["title"]] = f'{t["n"]} {t["k"]}'
    print(f"{len(films)} filmin Türkçe fragmanı yok; {asked} film arandı, {len(done)} filme Türkçe fragman kondu",
          *(f"  {a}: {b}" for a, b in done.items()), sep="\n")
    return done


def bare(d):
    """Every Turkish film and series in the list with no trailer from anywhere, and those in [SEEN]: {"movie:1": [it, wherever it stands]}."""
    out = {}

    def walk(o):
        if isinstance(o, dict):
            if o.get("title") and o.get("id") and o.get("type") in ("movie", "tv") and "trailer" in o:
                i = f'{o["type"]}:{o["id"]}'
                if ("TR" in (o.get("countries") or []) or i in SEEN) and not o["trailer"] and not o.get("own"):
                    out.setdefault(i, []).append(o)
            for v in o.values():
                walk(v)
        elif isinstance(o, list):
            for v in o:
                walk(v)
    walk(d)
    return out


def ours(film, answer, year_now):
    """The trailer of a Turkish [film] in a search [answer]: from an official page, the title's own or its director's."""
    of = {et.plain(n) + more for n in (film.get("director") or "").split(",") if et.plain(n) for more in ("", "official", "resmi")}
    out = []
    for v in et.every(answer, "videoRenderer"):
        video, page = v.get("videoId") or "", et.text(v, "ownerText")
        # "Devrim Arabaları I Fragman": a capital I for the bar.
        kind = says(film, re.sub(r"\s[Iı]\s", " | ", et.text(v, "title")))
        ago = years_ago((v.get("publishedTimeText") or {}).get("simpleText"))
        own = et.plain(page) in of | {et.plain(film["title"])}
        if film["type"] == "tv" and any(c in et.plain(page) for c in CINEMA):
            continue
        if not kind or not et.ID.match(video) or ago is None or not (own or et.all_official(film["title"], page)):
            continue
        # Before the film was made it is another of the name; long after it too, but on its own people's page.
        year = int(film.get("year") or 0)
        if year and (year_now - ago < year - 2 or not own and year_now - ago > year + 2):
            continue
        out.append({"k": video, "n": kind})
    return sorted(out, key=lambda t: "kısa" in t["n"])


def fill_ours(d, today, memory, search=ask, look=look):
    """A trailer for the Turkish titles that have none; {title: its video}. [memory] as in [fill], under "movie:1"."""
    films = bare(d)
    old = (today - datetime.timedelta(days=OURS_AGAIN)).isoformat()
    due = sorted((i for i in films if i not in SEEN and not memory.get(i, {}).get("k") and memory.get(i, {}).get("day", "") < old),
                 key=lambda i: memory.get(i, {}).get("day", ""))
    for i in due[:OURS_A_DAY]:
        x = films[i][0]
        by = (x.get("director") or "").split(",")[0] if x["type"] == "movie" else ""
        try:
            found = ours(x, search(re.sub(r"\s+", " ", f'{x["title"]} {by} fragman')), today.year)
        except Exception as e:
            print("  arama durdu:", x["title"], str(e)[:60])
            break
        memory[i] = {"day": today.isoformat(), **next((t for t in found if look(t["k"]) == GOOD), {})}
    done = {}
    for i, same in films.items():
        k, n = SEEN.get(i) or (memory.get(i, {}).get("k"), memory.get(i, {}).get("n"))
        if not k or look(k) != GOOD:
            continue
        for x in same:
            x["trailer"], x["trailers"] = k, [{"k": k, "n": n}]
            done[x["title"]] = k
    print(f"{len(films)} yapımın (yerli ya da elle bakılmış) fragmanı yok; {len(done)} tanesine kondu", *(f"  {a}: {b}" for a, b in done.items()), sep="\n")
    return done


def main():
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    try:
        with open(MEMORY, encoding="utf-8") as f:
            memory = json.load(f)
    except (OSError, ValueError):
        memory = {}
    print("Fragmanı ölü olan:", ", ".join(dead(d)) or "yok")
    filled = fill(d, datetime.date.today(), memory)
    filled = {**filled, **fill_ours(d, datetime.date.today(), memory)}
    changed = order(d, memory=memory)
    changed.update(better(d))
    with open(MEMORY, "w", encoding="utf-8") as f:
        json.dump(memory, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{len(changed)} yapımın ana fragmanı değişti", *(f"  {t}: {k}" for t, k in changed.items()), sep="\n")
    swept = sweep(d)
    print(f"{swept} fragman artık YouTube'da yok")
    renamed = rename(d)
    print(f"{renamed} Türkçe fragmanın altyazılı ya da dublajlı olduğu yazıldı")
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
