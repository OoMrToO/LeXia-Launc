"""Builds pick.json: the day's film picks for the TV home screen.

Free sources only: this week's trending films from TMDB, scored with real IMDb
ratings from IMDb's public ratings file. Weak titles are dropped.
"""
import datetime
import gzip
import io
import json
import os
import time
import re
import urllib.parse
import urllib.request

import facts

TMDB = os.environ.get("TMDB_KEY", "")
IMDB_RATINGS = "https://datasets.imdbws.com/title.ratings.tsv.gz"
MIN_RATING = 6.5
MIN_VOTES = 1000
COUNT = 20


def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "LeXia"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


def get(url):
    return json.loads(fetch(url).decode("utf-8"))


def tmdb(path, **params):
    q = "&".join(f"{k}={v}" for k, v in params.items())
    return get(f"https://api.themoviedb.org/3/{path}?api_key={TMDB}&{q}")


def info(m, kind):
    is_tv = kind == "tv"
    date = (m.get("first_air_date") if is_tv else m.get("release_date")) or ""
    return {
        "id": m["id"],
        "type": kind,
        "title": " ".join(((m.get("name") if is_tv else m.get("title")) or "").split()),
        "year": date[:4],
        "kind": "Dizi" if is_tv else "Film",
        "rating": round(m.get("vote_average") or 0, 1),
        "overview": m.get("overview") or "",
        "backdrop": m.get("backdrop_path") or "",
        "poster": m.get("poster_path") or "",
        "release_date": date,
        "popularity": m.get("popularity") or 0,
        "genre_ids": m.get("genre_ids") or [],
        "lang": m.get("original_language") or "",
    }


def key_of(c):
    return f'{c["type"]}-{c["id"]}'


def turkish_today():
    return (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=3)).strftime("%Y-%m-%d")


def meta_of(c):
    parts = [c["kind"], c["year"]]
    if c.get("genres"):
        parts.append(", ".join(c["genres"][:2]))
    if c.get("imdb"):
        parts.append(("IMDb %.1f" % c["imdb"]).replace(".", ","))
    elif c.get("rating"):
        parts.append(("TMDB %.1f" % c["rating"]).replace(".", ","))
    return "  ·  ".join(p for p in parts if p)


IN_TURKISH = re.compile(r"fragman|t[üu]rk[çc]e|dublaj|alt\s?yaz[ıi]")
IN_ENGLISH = re.compile(r"\bofficial (?:teaser|trailer)|\bseason \d")
# The distributors write it in two words (30 Aralık).
SUBTITLED = re.compile(r"alt\s?yaz")


def video_label(v, lang):
    """What a trailer is, in the TV's words: dubbed or subtitled Turkish, the original, or a teaser. Its own name goes
    before the language TMDB files it under (29 Aralık: "The Pitt | Season 1 Official Trailer" stood as Turkish, "Labirent
    Fragman" as original)."""
    name = (v.get("name") or "").lower()
    short = v.get("type") == "Teaser"
    if IN_TURKISH.search(name):
        lang = "tr"
    elif IN_ENGLISH.search(name) and not re.search("[çğışöüı]", name):
        lang = "en"
    if lang == "tr":
        if "dubla" in name:
            kind = "Türkçe dublaj"
        elif SUBTITLED.search(name):
            kind = "Türkçe altyazılı"
        else:
            kind = "Türkçe"
    else:
        kind = "Orijinal"
    return kind + (" kısa tanıtım" if short else " fragman")


# A trailer dubbed or subtitled for another country, as its own name says ("Trailer italiano", "Tráiler español").
SPOKEN = {
    "it": r"italian[oa]?|ufficiale", "es": r"español[a]?|castellano|latino|doblad[oa]|subtitulad[oa]|tráiler",
    "pt": r"dublado|legendado|português", "de": r"deutsch(?:er)?|german", "fr": r"vf|vostfr|vost|français(?:e)?|bande[- ]annonce",
    "pl": r"zwiastun|napisy|lektor|polski", "ru": r"трейлер|русский", "hi": r"hindi",
}


def other_tongue(v, own="", names=()):
    """Whether the video [v] is for another country's viewers: not in the title's own language ([own]), Turkish or
    English. A word of the title's own [names] says nothing ("Latino"). 29 Aralık: a Turkish series opened with a
    film page's Italian trailer."""
    said = (v.get("name") or "").lower()
    for n in names:
        said = said.replace((n or "").lower() or "\0", " ")
    return any(lang != own and re.search(rf"(?<!\w)(?:{words})(?!\w)", said) for lang, words in SPOKEN.items())


def trailers_of(c):
    """Every YouTube trailer and teaser, Turkish first then English, at most four; the first is the main one."""
    out, seen = [], set()
    # Then the film's own language: an Italian or Korean film often has no English one (17 Aralık).
    orig = (c.get("lang") or "").lower()
    for lang in ("tr-TR", "en-US") + ((orig,) if orig and orig not in ("tr", "en") else ()):
        try:
            res = tmdb(f'{c["type"]}/{c["id"]}/videos', language=lang)["results"]
        except Exception:
            continue
        res = [v for v in res if not other_tongue(v, orig, (c.get("title"), c.get("original_title")))]
        # Official ones only when there are any (TV, 17 Aralık: fan uploads showed).
        official = [v for v in res if v.get("official")]
        # Of the same kind the full-size ones first (kullanıcı, 28 Aralık: some films' trailers opened small).
        res = sorted(official or res, key=lambda v: 0 < (v.get("size") or 0) < 1080)
        for kind in ("Trailer", "Teaser"):
            for v in res:
                key = v.get("key") or ""
                if v.get("site") != "YouTube" or v.get("type") != kind or key in seen:
                    continue
                seen.add(key)
                out.append({"k": key, "n": video_label(v, lang[:2])})
    # A Turkish-dubbed trailer, when there is one, is the main one (the user's wish, 23 Nov 2026).
    out.sort(key=lambda t: 0 if t["n"].startswith("Türkçe dublaj") else 1 if t["n"].startswith("Türkçe") else 2)
    return numbered(out[:4])


def numbered(out):
    """Two trailers of the same kind read the same; number them so the choice is clear, in the order they stand."""
    names = [re.sub(r" \(\d+\)$", "", t["n"]) for t in out]
    for i, (t, n) in enumerate(zip(out, names)):
        t["n"] = f"{n} ({names[:i + 1].count(n)})" if names.count(n) > 1 else n
    return out


def trailer_of(c):
    t = trailers_of(c)
    return t[0]["k"] if t else ""


# A mark narrower than this is small for the places it stands in on the TV: TMDB's larger copies of it are only
# stretched (26 Aralık: 29 of the day's 307 came out soft). The TV is told, and draws it no larger than it can bear.
SMALL_LOGO = 640
# Of two marks as good, one at least this wide.
ENOUGH_LOGO = 500
logo_widths = {}


def tell_width(x):
    """Writes how wide the mark of [x] is by itself ("lw") when that is small."""
    w = logo_widths.get(x.get("logo") or "", 0)
    if 0 < w < SMALL_LOGO:
        x["lw"] = w
    else:
        x.pop("lw", None)


# The screen's own width: a picture narrower than that is stretched over it.
WIDE = 1920


def wide_backdrop(own, shots):
    """The title's picture [own], or TMDB's best rated textless one as wide as the screen when its own is narrower."""
    mine = next((b for b in shots if b.get("file_path") == own), None)
    if not mine or not 0 < (mine.get("width") or 0) < WIDE:
        return own
    good = [b for b in shots if b.get("file_path") and not b.get("iso_639_1") and (b.get("width") or 0) >= WIDE
            and 1.7 <= (b.get("aspect_ratio") or 0) <= 1.85 and (b.get("vote_count") or 0) > 0]
    # One that viewers liked less than half as much is no better for being larger.
    good = [b for b in good if (b.get("vote_average") or 0) * 2 >= (mine.get("vote_average") or 0)]
    good.sort(key=lambda b: (-(b.get("vote_average") or 0), -(b.get("vote_count") or 0)))
    return good[0]["file_path"] if good else own


def logo_of(c):
    """Title artwork (PNG), Turkish first, like the Apple TV app; and in c["wide"] a larger picture, when its own is small."""
    try:
        orig = (c.get("lang") or "").lower()
        langs = ",".join(dict.fromkeys(x for x in ("tr", orig, "en", "null") if x))
        images = tmdb(f'{c["type"]}/{c["id"]}/images', include_image_language=langs)
        logos = images.get("logos", [])
    except Exception:
        return ""
    c["wide"] = wide_backdrop(c.get("backdrop") or "", images.get("backdrops") or [])
    english = False
    if orig not in ("", "en", "tr") and any((x.get("iso_639_1") or "").lower() == "en" for x in logos):
        try:
            english = in_english(c, tmdb(f'{c["type"]}/{c["id"]}', language="en-US"))
        except Exception:
            pass
    return choose_logo(logos, c.get("lang") == "tr", c.get("lang") or "", english)


def in_english(c, en):
    """The name on the card is the film's English one ([en]: its English page): "Godzilla Minus Zero"."""
    name = plain_title(c.get("title"))
    return bool(name) and name in (plain_title(en.get("title")), plain_title(en.get("name")))


# Languages written in letters a Turkish viewer does not read.
OTHER_LETTERS = set("am ar be bg bn cn el fa gu he hi hy ja ka kk km kn ko ky lo mk ml mn mr my ne pa ps ru si sr ta te tg th uk ur zh".split())


# TMDB's marks that do not say the title's name as it is here, by their file's name (31 Aralık, all 349 of the day's
# looked at): "YENİ DİZİ | 25 ARALIK | HBO max" for Harry Potter, and the Azerbaijani "Minyonlar və Canavarlar" kept as
# Turkish. The same list is in the app (Logos.kt, WRONG).
WRONG_LOGOS = {"/pxyhtqspBwOcq8LxAsxaB5QNQEr", "/zdPNBEnIFqePBJB7ndFZ5yam156"}


def choose_logo(logos, turkish=False, original="", english=False):
    """Choose a usable title mark; SVG and wrong-language wordmarks are not used.

    A film made in another language (Spanish, Korean…) does not get an English mark: it would
    show a name the viewer never sees on the card (TV, 16 Aralık: "Başkalarının Adına" under a
    "PROXIES" mark), unless that is its name here too ([english]). Turkish first, then the film's own
    language when its letters are read here (25 Aralık: "Olay" stood under its Tamil mark, "Signal"
    under its Korean one); else no mark (the name is written).
    """
    original = (original or "").lower()
    usable = []
    for x in logos:
        # TMDB's image names are case-sensitive: only the check is in lower case, the name is kept as it is.
        path = x.get("file_path") or ""
        lang = (x.get("iso_639_1") or "").lower()
        if not path.startswith("/") or not path.lower().endswith((".png", ".jpg", ".jpeg")):
            continue
        if path.rsplit(".", 1)[0] in WRONG_LOGOS:
            continue
        if turkish and lang not in ("", "tr"):
            continue
        if original and original not in ("en", "tr") and lang == "en" and not english:
            continue
        if lang and lang == original and lang in OTHER_LETTERS:
            continue
        # Only Turkish, English, the film's own language or a language-free mark (TV, 16 Aralık:
        # the Swedish "Permafrost" came with its Chinese mark when every language was fetched).
        if lang and lang not in ("tr", "en", original):
            continue
        aspect = float(x.get("aspect_ratio") or 0)
        if 0 < aspect < 1.2:
            continue
        score = float(x.get("vote_average") or 0)
        logo_widths[path] = int(x.get("width") or 0)
        small = 0 < logo_widths[path] < ENOUGH_LOGO
        rank = 0 if lang == "tr" else 1 if lang == "en" else 2 if original and lang == original else 3
        usable.append((rank, small, -score, aspect, path))
    if not usable:
        return ""
    usable.sort(key=lambda x: (x[0], x[1], x[2], -x[3]))
    return usable[0][-1]


def candidates():
    out = []
    for page in (1, 2, 3):
        # One page that fails does not cost the whole day's list.
        try:
            results = tmdb("trending/movie/week", language="tr-TR", page=page)["results"]
        except Exception:
            continue
        for m in results:
            if m.get("backdrop_path") and m.get("overview"):
                out.append(info(m, "movie"))
    seen = set()
    uniq = []
    for c in out:
        if key_of(c) not in seen:
            seen.add(key_of(c))
            uniq.append(c)
    return uniq


NETFLIX_TOP = "https://www.netflix.com/tudum/top10/data/all-weeks-countries.tsv"
NETFLIX_ID = 8  # TMDB's number for Netflix among a country's watch providers


def netflix_ranks(lines, country="TR"):
    """The country's newest week in Netflix's own file: (week, films, series), each [(title, weeks)] in order."""
    week, rows = "", {"Films": [], "TV": []}
    for line in lines:
        c = line.rstrip("\r\n").split("\t")
        if len(c) < 8 or c[1] != country or c[3] not in rows or not c[4].isdigit():
            continue
        if c[2] > week:
            week, rows = c[2], {"Films": [], "TV": []}
        if c[2] == week:
            rows[c[3]].append((int(c[4]), c[5].strip(), int(c[7]) if c[7].isdigit() else 0))
    out = []
    for kind in ("Films", "TV"):
        titles = {}
        # A series is there once per season: its best place counts, once.
        for _, title, weeks in sorted(rows[kind]):
            titles[title] = max(weeks, titles.get(title, 0))
        out.append(list(titles.items()))
    return week, out[0], out[1]


def plain_title(t):
    return re.sub(r"[^a-z0-9]+", " ", (t or "").lower().replace("&", "and").replace("'", "").replace("\u2019", "")).strip()


def on_netflix(kind, tid):
    """Netflix Turkey has it, as TMDB knows."""
    tr = (tmdb(f"{kind}/{tid}/watch/providers").get("results") or {}).get("TR") or {}
    return any(x.get("provider_id") == NETFLIX_ID or "netflix" in (x.get("provider_name") or "").lower()
               for g in ("flatrate", "ads", "free") for x in tr.get(g) or [])


def netflix_match(title, kind):
    """The TMDB title Netflix means: the same name, and Netflix Turkey has it. None rather than a wrong film."""
    found = tmdb(f"search/{kind}", language="en-US", query=urllib.parse.quote(title)).get("results") or []
    want = plain_title(title)
    same = [m for m in found if want and want in (plain_title(m.get("title") or m.get("name")),
                                                  plain_title(m.get("original_title") or m.get("original_name")))]
    same.sort(key=lambda m: -(m.get("popularity") or 0))
    for m in same[:4]:
        if on_netflix(kind, m["id"]):
            return m["id"]
    # TMDB may not know yet that Netflix has it: only when no other title goes by that name.
    if len(same) == 1:
        return same[0]["id"]
    # Netflix's name is not always TMDB's first one ("Special Ops: Lioness" is "Lioness" there): its other names.
    for m in [] if same else found[:5]:
        other = tmdb(f"{kind}/{m['id']}/alternative_titles")
        if want in [plain_title(x.get("title")) for x in other.get("titles") or other.get("results") or []] and on_netflix(kind, m["id"]):
            return m["id"]
    return None


def netflix_lines(country="TR"):
    """The file's lines for one country. 34 MB sorted by country: read as it comes, left once the country is over."""
    out = []
    req = urllib.request.Request(NETFLIX_TOP, headers={"User-Agent": "LeXia"})
    with urllib.request.urlopen(req, timeout=60) as r:
        for raw in r:
            mine = raw.split(b"\t", 2)[1:2] == [country.encode()]
            if mine:
                out.append(raw.decode("utf-8"))
            elif out:
                break
    return out


def netflix_turkey():
    """What Turkey watched most on Netflix last week: films then series, with their places."""
    week, films, series = netflix_ranks(netflix_lines())
    out = []
    for kind, titles in (("movie", films), ("tv", series)):
        place = 0
        for title, weeks in titles[:10]:
            place += 1
            try:
                tid = netflix_match(title, kind)
                m = tmdb(f"{kind}/{tid}", language="tr-TR") if tid else {}
            except Exception:
                continue
            if not m.get("poster_path") or not m.get("backdrop_path"):
                print("Netflix listesinde bulunamadı:", title)
                continue
            m["genre_ids"] = [g["id"] for g in m.get("genres") or []]
            out.append(dict(info(m, kind), place=place, weeks=weeks))
    return week, out


def genre_names():
    names = {}
    for kind in ("movie", "tv"):
        try:
            for g in tmdb(f"genre/{kind}/list", language="tr-TR")["genres"]:
                names.setdefault(g["id"], g["name"])
        except Exception:
            pass
    return names


def imdb_id_of(c):
    try:
        return tmdb(f'{c["type"]}/{c["id"]}/external_ids').get("imdb_id") or ""
    except Exception:
        return ""


def imdb_ratings(ids):
    """Look up (rating, votes) for the given IMDb ids in IMDb's public ratings file."""
    wanted = set(i for i in ids if i)
    found = {}
    if not wanted:
        return found
    try:
        data = fetch(IMDB_RATINGS)
    except Exception as e:
        print("IMDb puanları alınamadı:", e)
        return found
    with gzip.open(io.BytesIO(data), "rt", encoding="utf-8") as f:
        next(f, None)
        for line in f:
            tid = line[: line.find("\t")]
            if tid in wanted:
                _, rating, votes = line.rstrip("\n").split("\t")
                found[tid] = (float(rating), int(votes))
    return found


# TMDB's own words for where a story comes from; LeXia writes "Gerçek olaylardan" and "Kitaptan uyarlama".
BASED = {
    "true": {"based on true story", "based on true events", "based on memoir or autobiography"},
    "book": {"based on novel or book", "based on young adult novel", "based on children's book"},
}


def based_on(d):
    """["true", "book"], from the keywords of a TMDB record (films keep them under "keywords", series under "results")."""
    kw = d.get("keywords") or {}
    names = {(k.get("name") or "").strip().lower() for k in kw.get("keywords") or kw.get("results") or []}
    return [kind for kind, words in BASED.items() if names & words]


def back_again(world, turkey):
    """Turkey's day ([turkey]) is an old film's return to cinemas: it was out in the world over two years before."""
    try:
        return (datetime.date.fromisoformat(turkey) - datetime.date.fromisoformat(world)).days > 730
    except ValueError:
        return False


def whole_cast(show):
    """The players of all a series' seasons, the most seen first: TMDB's plain list is its newest season's alone, and
    often empty while that season runs (31 Aralık: Güller ve Günahlar)."""
    try:
        people = tmdb(f"tv/{show}/aggregate_credits", language="tr-TR").get("cast") or []
    except Exception:
        return []
    return [
        {"name": p["name"], "role": next((r["character"] for r in p.get("roles") or [] if r.get("character")), ""), "photo": p.get("profile_path") or ""}
        for p in people[:10] if p.get("name")
    ]


def details_of(c):
    """Runtime, tagline, director, cast and similar films for the detail page."""
    try:
        extra = "credits,recommendations,watch/providers,external_ids,keywords" + (",release_dates" if c["type"] == "movie" else ",content_ratings")
        d = tmdb(f'{c["type"]}/{c["id"]}', language="tr-TR", append_to_response=extra)
    except Exception:
        return {}
    credits = d.get("credits") or {}
    cast = [
        {"name": p.get("name", ""), "role": p.get("character", ""), "photo": p.get("profile_path") or ""}
        for p in (credits.get("cast") or [])[:10]
        if p.get("name")
    ]
    if c["type"] == "tv" and not cast:
        cast = whole_cast(c["id"])
    if c["type"] == "tv":
        director = ", ".join(p.get("name", "") for p in (d.get("created_by") or [])[:2] if p.get("name"))
    else:
        # Two at most: many films have two (26 Aralık: Avengers: Doomsday said Anthony Russo alone).
        directors = [p.get("name", "") for p in credits.get("crew") or [] if p.get("job") == "Director" and p.get("name")]
        director = ", ".join(list(dict.fromkeys(directors))[:2])
    similar = []
    for m in (d.get("recommendations") or {}).get("results") or []:
        if m.get("media_type", c["type"]) != c["type"] or not m.get("backdrop_path") or not m.get("overview"):
            continue
        similar.append(info(m, c["type"]))
        if len(similar) == 8:
            break
    release = ""
    for r in (d.get("release_dates") or {}).get("results") or []:
        if r.get("iso_3166_1") == "TR":
            dates = sorted(x.get("release_date", "")[:10] for x in r.get("release_dates") or [] if x.get("type") in (2, 3))
            if dates and not back_again(d.get("release_date") or "", dates[0]):
                release = dates[0]
    # Where it streams in Turkey with a subscription ("Nerede izlenir"); names as people know them.
    tr_watch = ((d.get("watch/providers") or {}).get("results") or {}).get("TR") or {}
    where = []
    for p in sorted(tr_watch.get("flatrate") or [], key=lambda p: p.get("display_priority", 99)):
        n = PLATFORM_NAMES.get((p.get("provider_name") or "").strip(), (p.get("provider_name") or "").strip())
        if n and n in TURKEY_PLATFORMS and n not in where:
            where.append(n)
    # What the catalogs know besides (JustWatch has no Apple TV+ and little of Tabii in Turkey); its maker's platform first.
    where += [n for n in ON.get(key_of(c), []) if n not in where]
    home = home_of(d.get("networks"))
    where.sort(key=lambda n: n != home)
    tv_countries = [
        str(code).upper()
        for code in (d.get("origin_country") or [])
        if isinstance(code, str) and len(code.strip()) == 2
    ] if c["type"] == "tv" else [
        str(x.get("iso_3166_1", "")).upper()
        for x in (d.get("production_countries") or [])
        if isinstance(x, dict) and len(str(x.get("iso_3166_1", "")).strip()) == 2
    ]
    return {
        "where": where[:4],
        "original_title": d.get("original_name") if c["type"] == "tv" else d.get("original_title", ""),
        "countries": tv_countries,
        "cert": cert_of(d, c["type"]),
        # Stremio add-ons find films by their IMDb id.
        "imdb_id": ((d.get("external_ids") or {}).get("imdb_id") or d.get("imdb_id") or ""),
        "next_ep": next_episode(d) if c["type"] == "tv" else {},
        "last_ep": last_episode(d) if c["type"] == "tv" else {},
        "release": release,
        "year": ((d.get("first_air_date") if c["type"] == "tv" else d.get("release_date")) or "")[:4],
        "runtime": (d.get("runtime") or 0) if c["type"] == "movie" else 0,
        "seasons": seasons_out(d, turkish_today()) if c["type"] == "tv" else 0,
        # A series that has finished (ended or cancelled): all of it can be watched now.
        "ended": c["type"] == "tv" and d.get("status") in ("Ended", "Canceled"),
        # Stopped, not finished: LeXia says so before it is started, and it is not among the finished ones.
        "canceled": c["type"] == "tv" and d.get("status") == "Canceled",
        "based": based_on(d),
        "tagline": d.get("tagline") or "",
        "director": director,
        "cast": cast,
        "similar": similar,
    }


# US ratings as the nearest Turkish age band, used only when TMDB has no Turkish one.
US_AGE = {"G": "Genel", "PG": "7+", "PG-13": "13+", "R": "18+", "NC-17": "18+",
          "TV-Y": "Genel", "TV-G": "Genel", "TV-Y7": "7+", "TV-PG": "7+", "TV-14": "13+", "TV-MA": "18+"}


def age_band(v):
    """Turkish rating text as a short badge: "7+", "13+", "18+" or "Genel"."""
    v = (v or "").strip().upper()
    if not v:
        return ""
    if v.startswith("GENEL") or v in ("G", "GA"):
        return "Genel"
    digits = "".join(ch for ch in v if ch.isdigit())
    if digits and 0 < int(digits) <= 21:
        # Turkey's own bands: there is no 12+, 14+ or 15+ here (26 Aralık), another country's is the nearest one.
        n = int(digits)
        return next(f"{band}+" for band, top in ((6, 6), (7, 7), (10, 10), (13, 14), (16, 16), (18, 21)) if n <= top)
    return ""


def cert_of(d, kind):
    """Age rating: Turkey's if TMDB has it, else the US one mapped to a Turkish band."""
    found = {}
    if kind == "movie":
        for r in (d.get("release_dates") or {}).get("results") or []:
            for x in r.get("release_dates") or []:
                if x.get("certification"):
                    found.setdefault(r.get("iso_3166_1"), x["certification"])
    else:
        for r in (d.get("content_ratings") or {}).get("results") or []:
            if r.get("rating"):
                found.setdefault(r.get("iso_3166_1"), r["rating"])
    return age_band(found.get("TR")) or US_AGE.get((found.get("US") or "").upper(), "")


def seasons_out(d, today):
    """How many seasons there are to watch: TMDB counts an announced one too (26 Aralık: "5 sezon" stood under FROM
    with the fifth not begun)."""
    n = d.get("number_of_seasons") or 0
    last = (d.get("last_episode_to_air") or {}).get("season_number") or 0
    if last:
        return min(n, last) or n
    return n if (d.get("first_air_date") or "9999") <= today else 0


def next_episode(d):
    """The next episode's air date, season and number, if one is announced."""
    n = d.get("next_episode_to_air") or {}
    if not n.get("air_date"):
        return {}
    out = {"date": n["air_date"][:10], "season": n.get("season_number") or 0, "episode": n.get("episode_number") or 0}
    # "finale": the last episode of the season; "premiere": a new season (not the very first) starts.
    if n.get("episode_type") == "finale":
        out["kind"] = "finale"
    elif out["episode"] == 1 and out["season"] > 1:
        out["kind"] = "premiere"
    return out


def last_episode(d):
    """The latest episode that has aired: its date, season and number (for "Yeni bölüm çıktı")."""
    n = d.get("last_episode_to_air") or {}
    if not n.get("air_date"):
        return {}
    return {"date": n["air_date"][:10], "season": n.get("season_number") or 0, "episode": n.get("episode_number") or 0}


def episodes(shows_now, today, names):
    """
    New-episode dates for this week's top series and for series seen in the top 10 within
    the last 120 days, so a show saved to "Listem" keeps its calendar after leaving the list.
    Series no longer in the top 10 carry their full record ("info": poster, story, cast, score),
    so the calendar and the weekend guide can open a full page for them.
    """
    old = []
    try:
        with open("pick.json", encoding="utf-8") as f:
            old = json.load(f).get("episodes") or []
    except Exception:
        pass
    limit = (datetime.datetime.strptime(today, "%Y-%m-%d") - datetime.timedelta(days=120)).strftime("%Y-%m-%d")
    out = {}
    for e in shows_now:
        out[e["id"]] = {"id": e["id"], "title": e["title"], "backdrop": e["backdrop"], "seen": today,
                        "next": e.get("next_ep") or {}, "last": e.get("last_ep") or {}}
    cands = {}
    for e in old:
        if e.get("id") in out or (e.get("seen") or "") < limit:
            continue
        try:
            d = tmdb(f'tv/{e["id"]}', language="tr-TR")
        except Exception:
            out[e["id"]] = e
            continue
        if d.get("status") in ("Ended", "Canceled"):
            continue
        # Under the name it has now ("Rauls" is "Dolandırıcılar" since its Turkish name came), if it can be read here.
        if re.search(r"[A-Za-zÀ-ɏ]", d.get("name") or ""):
            e["title"] = d["name"].strip()
        e["next"] = next_episode(d)
        e["last"] = last_episode(d)
        out[e["id"]] = e
        # Only shows with an episode ahead are shown anywhere, so only they need the full record.
        if e["next"] and d.get("backdrop_path"):
            m = dict(d, overview=d.get("overview") or "", genre_ids=[g["id"] for g in d.get("genres") or []])
            cands[e["id"]] = info(m, "tv")
        else:
            e.pop("info", None)
    for c in cands.values():
        c["imdb_id"] = imdb_id_of(c)
    try:
        scores = imdb_ratings(c["imdb_id"] for c in cands.values())
    except Exception:
        scores = {}
    for i, c in cands.items():
        c["imdb"], c["votes"] = scores.get(c["imdb_id"], (0, 0))
        c["genres"] = [names[g] for g in c["genre_ids"] if g in names]
        try:
            out[i]["info"] = entry(c, names, True)
        except Exception as x:
            print("Dizi bilgisi alınamadı:", c["title"], x)
    return list(out.values())


# The titles TMDB calls this week's most watched ("trending"), by key.
WEEKLY = set()


def reason_of(c, release, today):
    """The line under a title, only when it is so (26 Aralık: all 440 were "this week's", Şeytan of 1973
    and films not out yet too); "" when there is nothing to say."""
    if (release or "") > today:
        return ""
    tv = c.get("type") == "tv"
    r = (c.get("imdb") or 0) if (c.get("votes") or 0) >= MIN_VOTES else 0
    if r >= 8:
        return "IMDb'de 8 ve üstü puan alan " + ("dizilerden." if tv else "filmlerden.")
    if key_of(c) not in WEEKLY:
        return "İzleyicilerden yüksek puan alıyor." if r >= 7.3 else ""
    if tv:
        return "Bu hafta en çok izlenen dizilerden."
    g = set(c.get("genres") or [])
    if r >= 7.3:
        return "İzleyicilerden yüksek puan alıyor."
    # True of the film, not a mood it may not have ("Keyifli bir akşam için ideal" said nothing).
    for name in ("Korku", "Gerilim", "Animasyon", "Komedi", "Romantik", "Belgesel", "Aile"):
        if name in g:
            return f"Bu hafta en çok izlenen {name.lower()} filmlerinden." if name != "Belgesel" else "Bu hafta en çok izlenen belgesellerden."
    return "Bu hafta en çok izlenen filmlerden."


def choose(cands):
    """Best rated of the popular films."""
    good = [c for c in cands if c.get("imdb") and c["imdb"] >= MIN_RATING and c["votes"] >= MIN_VOTES]
    # New titles may not have enough IMDb votes yet; fall back to TMDB's own rating.
    rest = [c for c in cands if c not in good and not c.get("imdb") and c["rating"] >= MIN_RATING]
    pool = good + rest

    def score(c):
        return (c.get("imdb") or c["rating"]) * 10 + min(c["popularity"], 400) / 20

    # Twice as many as needed: films not out in Turkey yet are dropped once their dates are known.
    picks = sorted(pool, key=lambda c: -score(c))[:COUNT * 2]
    return picks or cands[:COUNT * 2]


def classify_cinema(candidates, now, past_start, soon_from, soon_to, resolver):
    """Resolve exact TR theatrical dates and split films into playing/coming."""
    playing, coming = [], []
    seen = set()
    for c in candidates:
        k = key_of(c)
        if k in seen:
            continue
        seen.add(k)
        exact_day = resolver(c)
        if not exact_day:
            continue
        c["release_date"] = exact_day
        if past_start <= exact_day <= now:
            playing.append(c)
        elif soon_from <= exact_day <= soon_to:
            coming.append(c)
    playing.sort(key=lambda c: c["release_date"], reverse=True)
    coming.sort(key=lambda c: c["release_date"])
    return playing[:10], coming[:12]


def cinema(today):
    """Films in Turkish cinemas now, and ones coming in the next two months (TR dates)."""
    def discover(**q):
        out = []
        try:
            for m in tmdb("discover/movie", language="tr-TR", region="TR", sort_by="popularity.desc", **q)["results"]:
                if m.get("poster_path") and m.get("overview"):
                    out.append(info(m, "movie"))
        except Exception as e:
            print("Vizyon listesi alınamadı:", e)
        return out

    def tr_release(c):
        """The exact TR theatrical date (limited or wide): no worldwide/TMDB guess."""
        cache = getattr(tr_release, "_cache", None)
        if cache is None:
            cache = {}
            tr_release._cache = cache
        key = c["id"]
        if key in cache:
            return cache[key]
        try:
            rows = tmdb(f'movie/{c["id"]}/release_dates')["results"]
            dates = []
            for r in rows:
                if r.get("iso_3166_1") != "TR":
                    continue
                for x in r.get("release_dates") or []:
                    if x.get("type") in (2, 3) and len(x.get("release_date", "")) >= 10:
                        dates.append(x["release_date"][:10])
            day = min(dates) if dates else ""
            cache[key] = day
            return day
        except Exception:
            cache[key] = ""
            return ""

    start = (today - datetime.timedelta(days=35)).strftime("%Y-%m-%d")
    now = today.strftime("%Y-%m-%d")
    soon_from = (today + datetime.timedelta(days=1)).strftime("%Y-%m-%d")
    soon_to = (today + datetime.timedelta(days=60)).strftime("%Y-%m-%d")
    # Release type 2 is limited theatrical and 3 is wide theatrical; both are cinemas in Turkey.
    broad_playing = discover(with_release_type="2%7C3", **{"release_date.gte": start, "release_date.lte": now})[:40]
    broad_coming = discover(with_release_type="2%7C3", **{"release_date.gte": soon_from, "release_date.lte": soon_to})[:40]
    return classify_cinema(
        broad_playing + broad_coming,
        now, start, soon_from, soon_to, tr_release
    )


# How platform names read on the TV ("YENİ · DISNEY+"); others keep TMDB's name.
PLATFORM_NAMES = {
    "Disney Plus": "Disney+", "Amazon Prime Video": "Prime Video",
    "Apple TV Plus": "Apple TV+", "TOD TV": "TOD", "HBO Max": "HBO Max", "Max": "HBO Max", "Netflix basic with Ads": "Netflix",
    "MUBI Amazon Channel": "MUBI", "Amazon Prime Video with Ads": "Prime Video", "BluTV": "HBO Max",
    "tabii": "Tabii", "Exxen": "Exxen", "Gain": "Gain", "puhutv": "puhutv",
    "Apple TV": "", "Google Play Movies": "", "YouTube": "",
}

# The complete Turkey subscription platform allowlist. Unknown providers and TMDB stores/aggregators
# are deliberately not passed to the app.
TURKEY_PLATFORMS = {
    "Netflix", "Disney+", "Prime Video", "HBO Max", "Apple TV+", "TV+", "TOD",
    "MUBI", "Tabii", "Exxen", "Gain", "puhutv",
}

LOCAL_NETWORK_NAMES = ("exxen", "gain", "tabii", "tod", "blutv", "hbo max", "max", "puhutv", "tv+", "tivibu")


def probe_sources():
    """Log only (the daily job's output): every Turkish platform name TMDB gives, the ones JustWatch
    itself lists, and TMDB's channel ids for the local platforms; to see which source can feed each."""
    for kind in ("movie", "tv"):
        try:
            res = tmdb_retry(f"watch/providers/{kind}", watch_region="TR", language="tr-TR")["results"]
            print(f"TMDB TR {kind} platformları:", "; ".join(f'{p.get("provider_name")}={p.get("provider_id")}' for p in res))
        except Exception as e:
            print("TMDB platform listesi alınamadı:", e)
    try:
        body = json.dumps({"query": "query{packages(country:TR,platform:WEB){clearName shortName packageId}}"}).encode()
        req = urllib.request.Request("https://apis.justwatch.com/graphql", data=body,
                                     headers={"Content-Type": "application/json", "User-Agent": "LeXia"})
        with urllib.request.urlopen(req, timeout=30) as resp:
            d = json.loads(resp.read())
        print("JustWatch TR:", "; ".join(f'{p["clearName"]}={p["shortName"]}' for p in d["data"]["packages"]))
    except Exception as e:
        print("JustWatch denenemedi:", e)
    try:
        day = datetime.datetime.utcnow() - datetime.timedelta(days=1)
        raw = fetch(f"https://files.tmdb.org/p/exports/tv_network_ids_{day:%m_%d_%Y}.json.gz")
        hits = []
        for line in gzip.decompress(raw).decode("utf-8").splitlines():
            n = json.loads(line)
            name = (n.get("name") or "").strip()
            if name.casefold() in LOCAL_NETWORK_NAMES or any(name.casefold().startswith(x + " ") for x in LOCAL_NETWORK_NAMES):
                hits.append(f'{name}={n.get("id")}')
        print("TMDB kanal kimlikleri:", "; ".join(hits))
    except Exception as e:
        print("TMDB kanal listesi alınamadı:", e)

def canonical_platform_name(raw):
    name = raw.strip()
    aliases = {key.casefold(): value for key, value in PLATFORM_NAMES.items()}
    if name.casefold() in aliases:
        return aliases[name.casefold()]
    return next((platform for platform in TURKEY_PLATFORMS if platform.casefold() == name.casefold()), "")


SEEN_FILE = "platform_seen.json"


def load_seen():
    try:
        with open(SEEN_FILE, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def season_now(tv_id, cache):
    """(day, number, networks) of the season now on air: the day of its first episode and the series'
    channels; ("", 0, []) when TMDB does not say."""
    if tv_id not in cache:
        cache[tv_id] = ("", 0, [])
        try:
            d = tmdb_retry(f"tv/{tv_id}", language="tr-TR")
            sn = (d.get("last_episode_to_air") or {}).get("season_number") or 0
            day = next((s.get("air_date") or "" for s in d.get("seasons") or [] if sn and s.get("season_number") == sn), "")
            cache[tv_id] = (day, sn, d.get("networks") or [])
        except Exception:
            pass
    return cache[tv_id]


def season_platforms(tv_id, number, cache):
    """The platforms that have this very season in Turkey, as far as TMDB (JustWatch) knows."""
    k = (tv_id, number)
    if k not in cache:
        cache[k] = set()
        try:
            r = tmdb_retry(f"tv/{tv_id}/season/{number}/watch/providers")
            tr = (r.get("results") or {}).get("TR") or {}
            cache[k] = {canonical_platform_name(p.get("provider_name") or "") for p in tr.get("flatrate") or []} - {""}
        except Exception:
            pass
    return cache[k]


# The channels whose series are a platform's own, by TMDB's name for them.
CHANNELS = {
    "netflix": "Netflix", "disney+": "Disney+", "prime video": "Prime Video", "amazon": "Prime Video",
    "hbo": "HBO Max", "hbo max": "HBO Max", "blutv": "HBO Max", "apple tv+": "Apple TV+", "apple tv": "Apple TV+",
    "tabii": "Tabii", "exxen": "Exxen", "gain": "Gain", "tod": "TOD", "tv+": "TV+", "puhutv": "puhutv", "mubi": "MUBI",
}


def home_of(networks):
    """The platform that makes a series, from its channels on TMDB: there it is out the day it airs. "" for
    a channel that is no platform in Turkey (ABC, BBC): where its next season will be is not known before."""
    for n in networks or []:
        name = (n.get("name") or "").strip().casefold()
        # "Max" is also a Norwegian and an Australian channel.
        found = CHANNELS.get(name) or ("HBO Max" if name == "max" and n.get("origin_country") in (None, "", "US") else "")
        if found:
            return found
    return ""


def makes(pname, networks, has):
    """Whether [pname] makes the series, so that a new season is there the day it airs. Hulu's are Disney+'s
    outside America: those Disney+ [has] in Turkey (Only Murders in the Building, 8 Aralık)."""
    return home_of(networks) == pname or (pname == "Disney+" and has and any((n.get("name") or "").casefold() == "hulu" for n in networks or []))


def apple_films():
    """({key: TMDB result}, whether all was read) of Apple's own films: JustWatch has no Apple TV+ in Turkey, and a
    film has no channel. Apple TV+ has its own ones in every country; what it rents is in America alone."""
    everywhere = None
    for land in ("US", "GB", "DE"):
        got, ok = crawl("movie", 20, watch_region=land, with_watch_providers="350", with_watch_monetization_types="flatrate")
        if not ok or not got:
            print(f"Apple filmleri okunamadı ({land}: {len(got)})")
            return {}, False
        everywhere = got if everywhere is None else {k: v for k, v in everywhere.items() if k in got}
        print(f"Apple filmleri, {land}: {len(got)}, hepsinde olan: {len(everywhere)}")
    return everywhere, True


# {title key: the platforms whose catalogs have it now}, filled by platforms().
ON = {}
SHAKY_DAYS = 3  # a title missing from a catalog's read this long is still taken to be there


def there(v, now):
    """The day a title came to a platform by its memory [v] ("": there before LeXia looked), None when it is gone."""
    if v.startswith("~"):
        gone, v = v[1:].split("|", 1)
        if gone < (datetime.date.fromisoformat(now) - datetime.timedelta(days=SHAKY_DAYS)).isoformat():
            return None
    return v.lstrip("?")


CRAWL_PAGES = 500  # TMDB's own limit (10,000 a kind); Netflix has more films than 250 pages.

# TMDB's channel ids of the platforms' own series ("network"). JustWatch knows few or none of these
# platforms' titles (Gain none, Tabii 9, puhutv 13 on 13 Aralık): their own series come from here. Each
# id is used only when TMDB still gives it this name (checked every run).
NETWORKS = {
    "Exxen": (("4405", "8865"), "exxen"),
    "Tabii": (("6854",), "tabii"),
    "TOD": (("6972",), "tod"),
    "Gain": (("8214",), "gain"),
    "puhutv": (("1925",), "puhutv"),
    "HBO Max": (("1747",), "blutv"),
    "TV+": (("7236",), "tv+"),
    "Apple TV+": (("2552",), "apple"),
}
NETWORK_PAGES = 50

# The other platforms' own channels: their catalogs come from JustWatch, which can be days late with a new
# series (Harry Potter, HBO, 25 Aralık: on no list the next day). Only for what began in the last FRESH_DAYS;
# after that JustWatch has the last word.
FRESH_NETWORKS = {
    "HBO Max": (("49", "3186"), "hbo"),
    "Netflix": (("213",), "netflix"),
    "Disney+": (("2739",), "disney"),
    "Prime Video": (("1024",), "prime"),
}
FRESH_DAYS = 14


# Each platform's channel logo on TMDB (a white-on-clear word mark), for the app's platform chips.
NETWORK_LOGOS = {}
# Channel ids found by looking at Turkish series when the fixed one no longer answers to its name
# (Gain: 0 titles on 13 Aralık), kept in platform_seen.json under "_nets".
FOUND_NETWORKS = {}


def find_networks(word):
    """Channel ids whose name holds [word], from the channels of Turkey's popular series."""
    found = set()
    for page in (1, 2, 3):
        try:
            res = tmdb_retry("discover/tv", language="tr-TR", with_origin_country="TR",
                             sort_by="popularity.desc", page=page)["results"]
        except Exception:
            break
        for m in res:
            try:
                d = tmdb_retry(f"tv/{m['id']}")
            except Exception:
                continue
            for n in d.get("networks") or []:
                if word in (n.get("name") or "").casefold().split() or (n.get("name") or "").casefold() == word:
                    found.add(str(n.get("id")))
        if found:
            break
    return sorted(found)


def networks_of(pname, channels=None):
    ids, word = (NETWORKS if channels is None else channels).get(pname, ((), ""))
    ok = []
    for i in list(ids) + [x for x in FOUND_NETWORKS.get(pname, []) if x not in ids]:
        try:
            d = tmdb_retry(f"network/{i}")
            if word in (d.get("name") or "").casefold():
                ok.append(i)
                if d.get("logo_path") and pname not in NETWORK_LOGOS:
                    NETWORK_LOGOS[pname] = d["logo_path"]
        except Exception:
            pass
    if ids and not ok and channels is None:
        found = find_networks(word)
        print(f"{pname}: kanal kimliği {'/'.join(ids)} artık bu adda değil; bulunan: {found or 'yok'}")
        FOUND_NETWORKS[pname] = found
        for i in found:
            try:
                d = tmdb_retry(f"network/{i}")
                ok.append(i)
                if d.get("logo_path") and pname not in NETWORK_LOGOS:
                    NETWORK_LOGOS[pname] = d["logo_path"]
            except Exception:
                pass
    return "|".join(ok)
SEEN_VERSION = 2


def tmdb_retry(path, **params):
    for attempt in range(3):
        try:
            return tmdb(path, **params)
        except Exception:
            if attempt == 2:
                raise
            time.sleep(2 * (attempt + 1))


def crawl(kind, limit=CRAWL_PAGES, **filters):
    """Every title of one platform ([filters]: its TMDB platform ids in Turkey, or its channel ids), as
    {key: TMDB result}, and whether the whole catalog was read. Ordered by original title: a
    popularity order moves while it is read, titles slipped between pages and looked "new" the next day."""
    sort = "original_name.asc" if kind == "tv" else "original_title.asc"
    found, page, pages = {}, 1, 1
    while page <= min(pages, limit):
        try:
            r = tmdb_retry(f"discover/{kind}", language="tr-TR", include_adult="false", sort_by=sort, page=page, **filters)
        except Exception:
            return found, False
        pages = r.get("total_pages") or 1
        for m in r.get("results") or []:
            found[f"{kind}-{m['id']}"] = (kind, m)
        page += 1
    return found, pages <= limit


LEARN_DAYS = 3  # a platform's catalog is read this many days before anything on it counts as "new"


def remember(seen, catalog, complete, now, first, old=lambda k: False):
    """Updates one platform's memory: key -> the day it was first in the catalog ("" = already there
    when LeXia started watching). A title missing from a complete read is kept 14 days as
    "~<gone day>|<added>" so one missing day does not make it "new" again.

    TMDB's catalog reads are not stable: a title can be missing from one read and back in the next
    (14 Aralık: Wolverine, Mad Max, a 1938 Mickey "came today"). So [first] (learning: the first
    LEARN_DAYS days) records quietly and forgets the days it gave before, and an [old] title (out
    over a year ago) is only "?<day>" until it is still there on a later day."""
    if first:
        for k, v in list(seen.items()):
            if k.startswith("_") or not v:
                continue
            if v.startswith("~"):
                seen[k] = v.split("|", 1)[0] + "|"
            else:
                seen[k] = ""
    for k in catalog:
        v = seen.get(k)
        if v is None:
            seen[k] = "" if first else (f"?{now}" if old(k) else now)
        elif v.startswith("~"):
            seen[k] = v.split("|", 1)[1]
        elif v.startswith("?") and v[1:] < now:
            seen[k] = v[1:]
    if complete:
        cut = (datetime.date.fromisoformat(now) - datetime.timedelta(days=14)).isoformat()
        for k, v in list(seen.items()):
            if k in catalog or k.startswith("_"):
                continue
            if v.startswith("?"):
                del seen[k]
            elif not v.startswith("~"):
                seen[k] = f"~{now}|{v}"
            elif v[1:11] < cut:
                del seen[k]


def upcoming_season(tv_id):
    """(day, season) of the next season's first episode when it is announced, else ("", 0)."""
    try:
        d = tmdb_retry(f"tv/{tv_id}", language="tr-TR")
    except Exception:
        return "", 0, None
    nxt = d.get("next_episode_to_air") or {}
    if nxt.get("episode_number") == 1 and nxt.get("air_date"):
        return nxt["air_date"], nxt.get("season_number") or 0, d
    return "", 0, d


def platforms(today):
    """What came to Turkey's subscription platforms in the last 30 days, and what is announced.

    TMDB gives no addition dates, so every platform's whole catalog is read each day and a title is
    "added" on the first day it is in it (JustWatch's data, usually a day late). Returns
    (arrived, coming): coming are series announced to start (a new series of the platform, or a new
    season of its own) in the next 60 days, "added" being that day. Each says in "on" every platform
    that has the title and since when: new to TV+ is not new to who has had it on Netflix for years."""
    provs = []
    for kind in ("movie", "tv"):
        try:
            provs.extend(tmdb_retry(f"watch/providers/{kind}", watch_region="TR", language="tr-TR")["results"])
        except Exception as e:
            print(f"{kind} platform listesi alınamadı:", e)
    providers = {}
    for p in provs:
        pid = p.get("provider_id")
        pname = canonical_platform_name((p.get("provider_name") or "").strip())
        if not pid or not pname:
            continue
        entry = providers.setdefault(pname, {"ids": set(), "priority": 99})
        entry["ids"].add(str(pid))
        priority = (p.get("display_priorities") or {}).get("TR", p.get("display_priority", 99))
        entry["priority"] = min(entry["priority"], priority)
    for pname in NETWORKS:
        # Gain is on no Turkish list: only its own series.
        providers.setdefault(pname, {"ids": set(), "priority": 90})
    day = lambda d: d.strftime("%Y-%m-%d")
    now = day(today)
    window = day(today - datetime.timedelta(days=30))
    ahead = day(today + datetime.timedelta(days=60))
    tomorrow = day(today + datetime.timedelta(days=1))
    seen_all = load_seen()
    if seen_all.get("_v") != SEEN_VERSION:
        # The old memory came from a small sample: started again from the whole catalogs.
        seen_all = {"_v": SEEN_VERSION}
    FOUND_NETWORKS.update(seen_all.get("_nets") or {})
    fresh_from = day(today - datetime.timedelta(days=FRESH_DAYS))
    shaky = day(today - datetime.timedelta(days=SHAKY_DAYS))
    seasons, season_on = {}, {}
    # When each season was first seen on a platform that does not make it; the first time, no day is known.
    season_days = seen_all.get("_seasons")
    seasons_known, season_days = season_days is not None, season_days or {}
    told, told_seasons = {}, {}
    out, coming = [], []
    # A Turkish title often has no wide picture (or summary) on TMDB yet: its poster is enough
    # (the app shows a poster card then); others still need all three.
    local = lambda m: m.get("original_language") == "tr" or "TR" in (m.get("origin_country") or [])
    usable = lambda m: m.get("poster_path") and (local(m) or (m.get("backdrop_path") and m.get("overview")))
    for pname, catalog in sorted(providers.items(), key=lambda item: (item[1]["priority"], item[0])):
        provider_ids = "|".join(sorted(catalog["ids"]))
        by_provider = {"watch_region": "TR", "with_watch_providers": provider_ids, "with_watch_monetization_types": "flatrate"}
        found, complete = {}, True
        if provider_ids:
            for kind in ("movie", "tv"):
                got, ok = crawl(kind, **by_provider)
                found.update(got)
                complete = complete and ok
        nets = networks_of(pname)
        own = set()
        if nets:
            got, ok = crawl("tv", NETWORK_PAGES, with_networks=nets)
            for k, v in got.items():
                # Not out yet: "Yakında", never "came today".
                if (v[1].get("first_air_date") or "9999") <= now:
                    found.setdefault(k, v)
                    own.add(k)
            complete = complete and ok
        mine = networks_of(pname, FRESH_NETWORKS)
        if mine:
            got, ok = crawl("tv", 5, with_networks=mine, **{"first_air_date.gte": fresh_from, "first_air_date.lte": now})
            for k, v in got.items():
                found.setdefault(k, v)
                own.add(k)
            complete = complete and ok
        films_own = {}
        if pname == "Apple TV+":
            films_own, ok = apple_films()
            for k, v in films_own.items():
                found.setdefault(k, v)
            complete = complete and ok
        channel = "|".join(x for x in (nets, mine) if x)
        print(f"{pname}: {len(found)} yapım{'' if complete else ' (eksik okundu)'}")
        if not found:
            continue
        # Learnt quietly the first time, and again once its own series are read too ("_net").
        first = pname not in seen_all or bool(nets and "_net" not in seen_all[pname])
        if first and not complete:
            # A half-read first catalog would make the rest look new tomorrow.
            seen = seen_all.get(pname, {})
        else:
            seen = seen_all.setdefault(pname, {})
            since = seen.get("_since") or now
            seen["_since"] = since
            learning = first or now < day(datetime.date.fromisoformat(since) + datetime.timedelta(days=LEARN_DAYS))
            year_ago = day(today - datetime.timedelta(days=365))
            released = lambda k: (found[k][1].get("release_date") or found[k][1].get("first_air_date") or "")
            fresh = {k for k in own if k not in seen}
            if films_own and "_films" not in seen:
                # Read for the first time: there already.
                for k in films_own:
                    seen.setdefault(k, "")
                seen["_films"] = "1"
            remember(seen, found, complete, now, learning, old=lambda k: released(k) < year_ago)
            for k in fresh:
                # Its own series: there since the day it began, whenever it is first read.
                seen[k] = released(k) if window <= released(k) and not learning else ""
            if nets:
                seen["_net"] = "1"
            # A title that slipped out of a read (Netflix's was 157 short on 26 Aralık) keeps its place meanwhile.
            for k, v in list(seen.items()):
                if v.startswith("~") and v[1:11] >= shaky and window <= v[12:] <= now and k not in found:
                    kind, i = k.split("-")
                    try:
                        m = tmdb_retry(f"{kind}/{i}", language="tr-TR")
                        found[k] = (kind, dict(m, genre_ids=[g["id"] for g in m.get("genres") or []]))
                    except Exception:
                        pass
        got, announced = [], []
        for k, (kind, m) in found.items():
            if not usable(m):
                continue
            added = seen.get(k, "")
            if added.startswith("~"):
                added = there(added, now) or ""
            c = dict(info(m, kind), own=k in own)
            if k in own and window <= c["release_date"] <= now:
                added = c["release_date"]
            if c["release_date"] > now:
                # In the catalog before its day (26 Aralık: a series of 6 Ocak "came yesterday").
                if kind == "tv" and c["release_date"] <= ahead:
                    announced.append(dict(c, added=c["release_date"]))
                continue
            if added and added[0] not in "~?":
                added = max(added, c["release_date"])
            if added and added[0] not in "~?" and window <= added <= now:
                c["added"] = told[(pname, k)] = added
                got.append(c)
            elif not added and window <= c["release_date"] <= now:
                # Already there when LeXia began reading this catalog, and out lately: no day shown.
                c["added"] = ""
                got.append(c)
        # Older series on the platform whose new season started lately, and is there: its own, or a season
        # TMDB says it has (26 Aralık: ABC's The Rookie was "Netflix'te" for its old seasons).
        res = []
        for where in ([by_provider] if provider_ids else []) + ([{"with_networks": channel}] if channel else []):
            try:
                res += tmdb_retry("discover/tv", language="tr-TR", sort_by="popularity.desc",
                                  **{"air_date.gte": window, "air_date.lte": now}, **where)["results"]
            except Exception:
                pass
        have = {(c["type"], c["id"]) for c in got}
        for m in res[:40]:
            if not usable(m) or ("tv", m["id"]) in have:
                continue
            have.add(("tv", m["id"]))
            c = dict(info(m, "tv"), season_new=True)
            start, number, nets_of = season_now(c["id"], seasons)
            if not (start and window <= start <= now and c["release_date"] < start):
                continue
            if makes(pname, nets_of, key_of(c) in found):
                c["added"], c["own"] = start, True
            elif pname in season_platforms(c["id"], number, season_on):
                c["added"] = season_days.setdefault(f"{pname}|{c['id']}|{number}", now if seasons_known else "")
                if c["added"] and c["added"] < window:
                    continue
            else:
                continue
            told_seasons.setdefault(c["id"], []).append({"p": pname, "d": c["added"]})
            got.append(c)
        got.sort(key=lambda c: (c["added"], c["release_date"], c["popularity"]), reverse=True)
        # Turkish titles past the cut are kept too (up to 6 more each): they sank under the dated ones.
        tr = lambda c: c.get("lang") == "tr" or "TR" in (c.get("countries") or [])
        def cut(items, n):
            return items[:n] + [c for c in items[n:] if tr(c)][:6]
        films = cut([c for c in got if c["type"] == "movie"], 20)
        shows = cut([c for c in got if c["type"] == "tv"], 15)
        out.extend(dict(c, provider=pname) for c in films + shows)

        # Announced: new seasons of its series, and new series of the platform's own channel.
        soon = list(announced)
        res = []
        for where in ([by_provider] if provider_ids else []) + ([{"with_networks": channel}] if channel else []):
            try:
                res += tmdb_retry("discover/tv", language="tr-TR", sort_by="popularity.desc",
                                  **{"air_date.gte": tomorrow, "air_date.lte": ahead}, **where)["results"][:15]
            except Exception:
                pass
        networks = set(channel.split("|")) if channel else set()
        done = set()
        for m in res:
            if m["id"] in done:
                continue
            done.add(m["id"])
            start, number, d = upcoming_season(m["id"])
            for n in (d or {}).get("networks") or []:
                if home_of([n]) == pname:
                    networks.add(str(n.get("id")))
            # Only its maker's: another channel's season comes to a platform on a day nobody has told yet.
            if start and tomorrow <= start <= ahead and usable(m) and number > 1 and makes(pname, (d or {}).get("networks"), f"tv-{m['id']}" in found):
                c = dict(info(m, "tv"), own=True)
                c["added"], c["season_new"], c["season"] = start, True, number
                soon.append(c)
        if networks:
            try:
                res = tmdb_retry("discover/tv", language="tr-TR", with_networks="|".join(sorted(networks)),
                                 sort_by="popularity.desc",
                                 **{"first_air_date.gte": tomorrow, "first_air_date.lte": ahead})["results"]
            except Exception:
                res = []
            for m in res[:10]:
                if usable(m) and m.get("first_air_date") and all(c["id"] != m["id"] for c in announced):
                    c = dict(info(m, "tv"), own=True)
                    c["added"] = m["first_air_date"]
                    soon.append(c)
        soon.sort(key=lambda c: (c["added"], -c["popularity"]))
        coming.extend(dict(c, provider=pname) for c in soon[:12])
    for pname in [p for p in seen_all if not p.startswith("_") and p not in TURKEY_PLATFORMS]:
        del seen_all[pname]
    order = [p for p, _ in sorted(providers.items(), key=lambda item: (item[1]["priority"], item[0])) if p in seen_all]
    ON.clear()
    since = {}
    for pname in order:
        for k, v in seen_all[pname].items():
            at = None if k.startswith("_") else there(v, now)
            if at is not None:
                ON.setdefault(k, []).append(pname)
                since[(pname, k)] = told.get((pname, k), at)
    for c in out:
        c["on"] = told_seasons[c["id"]] if c.get("season_new") else [{"p": p, "d": since[(p, key_of(c))]} for p in ON.get(key_of(c), [])]
    for c in coming:
        c["on"] = [{"p": x["provider"], "d": x["added"]} for x in coming if key_of(x) == key_of(c)]
    seen_all["_seasons"] = {k: v for k, v in season_days.items() if not v or v >= day(today - datetime.timedelta(days=400))}
    seen_all["_nets"] = {k: v for k, v in FOUND_NETWORKS.items() if v}
    if not seen_all["_nets"]:
        del seen_all["_nets"]
    with open(SEEN_FILE, "w", encoding="utf-8") as f:
        json.dump(seen_all, f, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    return out, coming


def local_titles(today):
    """Popular Turkish films (last three years) and series, for the "Yerli yapımlar" row."""
    out = []
    since = (today - datetime.timedelta(days=3 * 365)).strftime("%Y-%m-%d")
    # Series ask fewer votes: Turkish channel series are rated by few on TMDB (20 Aralık: with 40 the
    # films filled all 12 places and Keşfet › Diziler had no Turkish series at all).
    for kind, extra, n, votes in (("movie", {"primary_release_date.gte": since}, 8, "40"), ("tv", {}, 8, "10")):
        try:
            res = tmdb(f"discover/{kind}", language="tr-TR", with_origin_country="TR", sort_by="popularity.desc",
                       **{"vote_count.gte": votes}, **extra)["results"]
        except Exception as e:
            print("Yerli yapımlar alınamadı:", e)
            continue
        got = 0
        for m in res:
            if got >= n + 4:
                break
            if m.get("backdrop_path") and m.get("poster_path") and m.get("overview"):
                out.append(info(m, kind))
                got += 1
    return out


def yerli_questions(today):
    """Keşfet › Yerli Diziler's own rows, as the TV asks them (TmdbDiscover.yerliParams): not only what is on a channel
    this week (31 Aralık, owner: "orda sadece tvde dönen diziler oluyor")."""
    base = {"with_origin_country": "TR", "with_original_language": "tr", "sort_by": "popularity.desc",
            "first_air_date.lte": today.strftime("%Y-%m-%d"), "without_genres": "10763,10764,10767"}
    return {
        "yerli_platform": {**base, "sort_by": "first_air_date.desc", "vote_count.gte": "3", "watch_region": "TR",
                           "with_watch_monetization_types": "flatrate"},
        "yerli_loved": {**base, "vote_average.gte": "7.5", "vote_count.gte": "30"},
        "yerli_ended": {**base, "with_status": "3", "vote_count.gte": "15"},
        "yerli_classic": {**base, "first_air_date.lte": "2012-12-31", "vote_count.gte": "10"},
    }


def yerli_rows(today, most=14):
    """{row: its series}: ready in the day's list, so the TV waits for nothing. A row TMDB does not give is left out."""
    out = {}
    for name, q in yerli_questions(today).items():
        try:
            found = tmdb_retry("discover/tv", language="tr-TR", **q)["results"]
        except Exception as e:
            print("Yerli diziler alınamadı:", name, e)
            continue
        out[name] = [info(m, "tv") for m in found if m.get("poster_path") and m.get("overview")
                     and not {10763, 10764, 10767} & set(m.get("genre_ids") or [])][:most]
    return out


# TMDB network names (lower case, no spaces) to the channel's own name; as YerliTv.kt CHANNELS.
YERLI_CHANNELS = {
    "atv": "atv", "kanald": "Kanal D", "showtv": "Show TV", "startv": "Star TV",
    "now": "NOW", "nowtv": "NOW", "fox": "NOW", "foxtv": "NOW", "tv8": "TV8",
    "trt1": "TRT 1", "kanal7": "Kanal 7", "teve2": "teve2", "beyaztv": "Beyaz TV", "tv8.5": "TV8.5",
}


def yerli_episode(e):
    if not e:
        return None
    kind = "finale" if e.get("episode_type") == "finale" else ("premiere" if e.get("episode_number") == 1 else "")
    return {"date": e.get("air_date") or "", "season": e.get("season_number") or 0,
            "episode": e.get("episode_number") or 0, "kind": kind}


def channels_in(networks):
    """The Turkish channels among a TMDB record's networks, each once."""
    out = []
    for n in networks or []:
        if n.get("origin_country") and n.get("origin_country") != "TR":
            continue
        name = YERLI_CHANNELS.get((n.get("name") or "").lower().replace(" ", ""))
        if name and name not in out:
            out.append(name)
    return out


def channel_of(d):
    """The channel a Turkish series is on, or None. TMDB keeps every one it has been on: its season now says which
    (26 Aralık: Güldür Güldür Show began on FOX and is on Show TV; LeXia wrote NOW), else the last one added."""
    all_of = channels_in(d.get("networks"))
    if len(all_of) < 2:
        return all_of[0] if all_of else None
    season = (d.get("last_episode_to_air") or d.get("next_episode_to_air") or {}).get("season_number")
    now = []
    if season:
        try:
            now = [c for c in channels_in(tmdb_retry(f'tv/{d["id"]}/season/{season}').get("networks")) if c in all_of]
        except Exception:
            pass
    print("Kanal:", d.get("name"), all_of, "bu sezon", now or "yazmıyor")
    return now[0] if len(now) == 1 else all_of[-1]


def yerli_tv(today, full):
    """Keşfet › Yerli TV, as the TV asks it (YerliTv.refresh): Turkish series with an episode in the
    last or next eight days, each with its channel, last and next episode. The TV uses it when its own
    asking fails or is older (20 Aralık: the tab came empty)."""
    start = (today - datetime.timedelta(days=8)).strftime("%Y-%m-%d")
    end = (today + datetime.timedelta(days=8)).strftime("%Y-%m-%d")
    found = []
    for page in (1, 2, 3):
        try:
            o = tmdb_retry("discover/tv", language="tr-TR", with_origin_country="TR", with_original_language="tr",
                           sort_by="popularity.desc", page=page, **{"air_date.gte": start, "air_date.lte": end})
        except Exception as e:
            print("Yerli TV alınamadı:", e)
            break
        found += [m for m in o.get("results", []) if m.get("poster_path")]
        if page >= (o.get("total_pages") or 1):
            break
    shows = []
    seen = set()
    for m in found:
        if m["id"] in seen:
            continue
        seen.add(m["id"])
        try:
            d = tmdb_retry(f'tv/{m["id"]}', language="tr-TR")
        except Exception:
            continue
        channel = channel_of(d)
        if not channel:
            continue
        pick = dict(full(info(m, "tv")))
        pick["seasons"] = seasons_out(d, today.strftime("%Y-%m-%d"))
        pick["ended"] = not d.get("in_production", True)
        if d.get("status") == "Canceled":
            pick["canceled"] = True
        pick["provider"] = channel
        shows.append({"pick": pick, "channel": channel, "first": d.get("first_air_date") or "",
                      "last": yerli_episode(d.get("last_episode_to_air")),
                      "next": yerli_episode(d.get("next_episode_to_air"))})
    print("Yerli TV:", len(shows), "dizi (", len(found), "aday )")
    return {"at": int(time.time() * 1000), "shows": shows}


def digital(today):
    """Exact Turkish digital-release entries for the next 45 days, resolved with TMDB."""
    # From a month back: Keşfet's "Dijitalde yeni ve yakında" shows the last week of it, and the
    # platforms' "came lately" takes the films a platform's catalog does not list yet (digital_arrivals).
    now = (today - datetime.timedelta(days=30)).strftime("%Y-%m-%d")
    end = (today + datetime.timedelta(days=45)).strftime("%Y-%m-%d")
    out = []
    try:
        # No vote count: a film not out yet has few votes (with 20 asked, one film came on 13 Aralık).
        candidates = []
        for page in (1, 2, 3):
            candidates += tmdb(
                "discover/movie", language="tr-TR", region="TR", with_release_type="4",
                sort_by="popularity.desc", page=page,
                **{"release_date.gte": now, "release_date.lte": end}
            )["results"]
        seen = set()
        for m in candidates:
            if not (m.get("poster_path") and m.get("backdrop_path") and m.get("overview")):
                continue
            c = info(m, "movie")
            if key_of(c) in seen:
                continue
            seen.add(key_of(c))
            exact, where = digital_release(c)
            if exact and now <= exact <= end and real_film(m):
                c["digital"] = exact
                if where:
                    c["digital_platform"] = where
                out.append(c)
    except Exception as e:
        print("Dijital çıkışlar alınamadı:", e)
    out.sort(key=lambda c: c["digital"])
    # Not cut here: the app's list is cut after the last week is kept (see "digital" in main).
    return out


def real_film(m):
    """Not a home upload: anyone can add a film to TMDB with a Turkish digital date (14 Aralık: "Yol",
    a 6-minute short with no IMDb page, stood in "Dijitalde yeni"). A real film is 40 minutes or more
    (or not known yet) and has an IMDb page or a few TMDB votes."""
    try:
        d = tmdb_retry(f'movie/{m["id"]}', language="tr-TR")
    except Exception:
        return True
    runtime = d.get("runtime") or 0
    if 0 < runtime < 40:
        return False
    return bool(d.get("imdb_id")) or (d.get("vote_count") or 0) >= 5


def digital_date(c):
    """The Turkish digital (type 4) release date of one film, if TMDB has it."""
    return digital_release(c)[0]


def note_platform(note):
    """The platform a release note names ("Disney+", "Netflix'te"), one of TURKEY_PLATFORMS, or ""."""
    text = (note or "").strip()
    if not text:
        return ""
    exact = canonical_platform_name(text)
    if exact:
        return exact
    low = text.casefold()
    names = list(TURKEY_PLATFORMS) + [k for k, v in PLATFORM_NAMES.items() if v]
    # The longest name first: "Disney Plus" before "TV+", "Prime Video" before anything shorter.
    for name in sorted(names, key=len, reverse=True):
        if len(name) >= 3 and re.search(r"(?<!\w)" + re.escape(name.casefold()) + r"(?!\w)", low):
            return canonical_platform_name(name)
    return ""


def digital_release(c):
    """(day, platform) of one film's Turkish digital (type 4) release, as far as TMDB knows. The
    platform comes from the release's note, else from the film's own Turkish platform list."""
    day, where = "", ""
    try:
        for r in tmdb(f'movie/{c["id"]}/release_dates')["results"]:
            if r.get("iso_3166_1") == "TR":
                digital = sorted((x for x in r.get("release_dates") or [] if x.get("type") == 4),
                                 key=lambda x: x.get("release_date", ""))
                if digital:
                    day = digital[0].get("release_date", "")[:10]
                    where = next((p for p in (note_platform(x.get("note")) for x in digital) if p), "")
    except Exception:
        pass
    if day and not where:
        try:
            tr = (tmdb(f'movie/{c["id"]}/watch/providers').get("results") or {}).get("TR") or {}
            where = next((p for p in (canonical_platform_name(x.get("provider_name") or "") for x in tr.get("flatrate") or []) if p), "")
        except Exception:
            pass
    return day, where


def digital_arrivals(dig, streaming, today, window):
    """Films out on a Turkish platform lately (their digital release names it) that the platform's
    catalog on TMDB does not list yet (JustWatch is days late, most of all with Turkish films: Recep
    İvedik 8 on Disney+, 14 Aralık); "added" is the release day."""
    have = {(c["type"], c["id"]) for c in streaming}
    out = []
    for c in dig:
        where, day = c.get("digital_platform", ""), c.get("digital", "")
        if not where or not (window <= day <= today) or ("movie", c["id"]) in have:
            continue
        out.append(dict(c, provider=where, added=day))
    return out


LISTED_DAYS = 7  # a title that came longer ago than this is no news, whenever it is listed


def mark_listed(rows, old, today):
    """Beside the day a title came to a platform ("d"), the day it came onto this list when that is later ("l"):
    the bell tells a title for a few days, and one listed late was over before it was ever told."""
    was = {}
    for x in (old or {}).get("platforms") or []:
        for o in x.get("on") or [{"p": x.get("provider"), "d": x.get("added")}]:
            if o.get("d"):
                was[(x.get("type"), x.get("id"), o.get("p"))] = o.get("l") or o["d"]
    first = (datetime.date.fromisoformat(today) - datetime.timedelta(days=LISTED_DAYS)).isoformat()
    for e in rows:
        for o in e.get("on") or []:
            if not o["d"]:
                continue
            day = was.get((e["type"], e["id"], o["p"])) or (today if o["d"] >= first else "")
            if day > o["d"]:
                o["l"] = day


def best_streaming(items, full):
    """The platforms' new titles as the app reads them, each once: the platform it came to (its maker's,
    else the first it came to), the day ("added"), and every platform that has it ("on")."""
    same = {}
    for c in items:
        same.setdefault((c["type"], c["id"]), []).append(c)
    out = []
    for group in same.values():
        c = min(group, key=lambda x: (not x.get("own"), x["added"] or "9999"))
        e = dict(full(c), provider=c["provider"], added=c["added"], on=c.get("on") or [{"p": c["provider"], "d": c["added"]}])
        if c.get("season_new"):
            e["season_new"] = True
        if c.get("season"):
            e["season"] = c["season"]
        out.append(e)
    return sorted(out, key=lambda e: (
        e["added"] or "0000-00-00",
        e.get("release") or e["year"],
    ), reverse=True)


# Genre rows on the home screen: TMDB genre id and the Turkish name the app knows.
GENRE_ROWS = [
    (35, "Komedi"), (28, "Aksiyon"), (18, "Dram"), (53, "Gerilim"), (878, "Bilim-Kurgu"), (12, "Macera"),
    (80, "Suç"), (10749, "Romantik"), (16, "Animasyon"), (27, "Korku"), (14, "Fantastik"), (9648, "Gizem"),
    (10751, "Aile"), (99, "Belgesel"), (36, "Tarih"), (10402, "Müzik"), (10752, "Savaş"), (37, "Vahşi Batı"),
]
GENRE_COUNT = 10


def genre_candidates(today):
    """Well-liked, well-known films per genre; the page turns with the day so the rows change."""
    page = today.timetuple().tm_yday % 4 + 1
    now = today.strftime("%Y-%m-%d")
    recent = (today - datetime.timedelta(days=5 * 365)).strftime("%Y-%m-%d")
    out = {}
    for gid, name in GENRE_ROWS:
        films = []
        try:
            res = tmdb("discover/movie", language="tr-TR", sort_by="popularity.desc", with_genres=gid,
                       page=page, region="TR",
                       **{"primary_release_date.gte": recent, "primary_release_date.lte": now,
                          "vote_average.gte": "6.0", "vote_count.gte": "50"})["results"]
        except Exception as e:
            print("Tür listesi alınamadı:", name, e)
            continue
        # Smaller genres (war, westerns, music) run out of well-known films on later pages: start over.
        if len(res) < 6 and page > 1:
            try:
                res = tmdb("discover/movie", language="tr-TR", sort_by="popularity.desc", with_genres=gid,
                           page=1, region="TR",
                           **{"primary_release_date.gte": recent, "primary_release_date.lte": now,
                              "vote_average.gte": "6.0", "vote_count.gte": "50"})["results"]
            except Exception:
                pass
        for m in res:
            if m.get("backdrop_path") and m.get("poster_path") and m.get("overview"):
                films.append(info(m, "movie"))
        out[name] = films[:GENRE_COUNT]
    return out


def on_this_day(today):
    """
    Well-known films that came out on this day in earlier years (the screensaver's
    "Sinema tarihinde bugün"). Round anniversaries (5, 10, 25 years…) come first.
    """
    md = today.strftime("-%m-%d")
    found = []
    for year in range(today.year - 60, today.year - 4):
        day = f"{year}{md}"
        try:
            res = tmdb("discover/movie", language="tr-TR", sort_by="vote_count.desc",
                       **{"primary_release_date.gte": day, "primary_release_date.lte": day, "vote_count.gte": "1500"})["results"]
        except Exception:
            continue
        for m in res[:2]:
            if m.get("backdrop_path") and m.get("overview"):
                c = info(m, "movie")
                c["years"] = today.year - year
                c["votes_tmdb"] = m.get("vote_count") or 0
                found.append(c)
    # Round anniversaries first, then the best known.
    found.sort(key=lambda c: (0 if c["years"] % 5 == 0 else 1, -c["votes_tmdb"]))
    return found[:20]


def entry(c, names, full):
    """One film as the app reads it; [full] adds the detail page data."""
    e = {
        "type": c["type"],
        "id": c["id"],
        "imdb_id": c.get("imdb_id") or "",
        "title": c["title"],
        "meta": meta_of(c),
        "overview": c["overview"],
        "backdrop": c["backdrop"],
        "poster": c.get("poster") or "",
        "reason": reason_of(c, c.get("release_date", ""), turkish_today()),
        "imdb": c.get("imdb") or 0,
        "tmdb": round(c.get("rating") or 0, 1),
        "year": c["year"],
        "genres": c.get("genres") or [names[g] for g in c.get("genre_ids", []) if g in names],
        "runtime": 0,
        "trailer": "",
        "logo": "",
    }
    if not full:
        # A similar title: the film page asks for its story when it opens. (They were 1,6 of the list's 4 MB.)
        del e["overview"]
        return e
    d = details_of(c)
    if d.get("year"):
        # The film's own year: asked for Turkey's releases, TMDB may give the day it came here instead.
        e["year"] = d["year"]
        e["meta"] = meta_of(dict(c, year=d["year"]))
    e["original_title"] = d.get("original_title", "")
    e["countries"] = d.get("countries", [])
    e["imdb_id"] = e["imdb_id"] or d.get("imdb_id", "")
    e["runtime"] = d.get("runtime", 0)
    e["seasons"] = d.get("seasons", 0)
    if d.get("ended"):
        e["ended"] = True
    if d.get("canceled"):
        e["canceled"] = True
    # Written even when empty: the TV does not ask again. Left out when TMDB did not answer.
    if "based" in d:
        e["based"] = d["based"]
    e["release"] = d.get("release") or c.get("release_date", "")
    e["reason"] = reason_of(c, e["release"], turkish_today())
    e["tagline"] = d.get("tagline", "")
    e["cert"] = d.get("cert", "")
    if d.get("next_ep"):
        e["next_ep"] = d["next_ep"]
    if d.get("last_ep"):
        e["last_ep"] = d["last_ep"]
    if d.get("where"):
        e["where"] = d["where"]
    e["director"] = d.get("director", "")
    e["cast"] = d.get("cast", [])
    e["similar"] = [entry(s, names, False) for s in d.get("similar", [])]
    vids = trailers_of(c)
    e["trailer"] = vids[0]["k"] if vids else ""
    if vids:
        e["trailers"] = vids
    e["logo"] = logo_of(c)
    tell_width(e)
    e["backdrop"] = c.get("wide") or e["backdrop"]
    return e


# Spare titles behind each Top 10: enrich.py puts them in for the ones its check takes off, then drops the rest.
RESERVE = 5


def load_list():
    """The list as it went out last, or {}."""
    try:
        with open("pick.json", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def keep_netflix(out, today):
    """Yesterday's Netflix list again, unless its week ended more than 12 days ago."""
    try:
        with open("pick.json", encoding="utf-8") as f:
            old = json.load(f)
        week = old["netflix_week"]
        if (datetime.date.fromisoformat(today) - datetime.date.fromisoformat(week)).days <= 12:
            out["netflix"], out["netflix_week"] = old["netflix"], week
    except Exception:
        pass


def main():
    cands = candidates()
    shows = []
    try:
        for m in tmdb("trending/tv/week", language="tr-TR")["results"]:
            if m.get("poster_path") and m.get("backdrop_path") and m.get("overview"):
                shows.append(info(m, "tv"))
    except Exception as e:
        print("Diziler alınamadı:", e)
    shows = shows[:10 + RESERVE]
    for c in cands + shows:
        c["imdb_id"] = imdb_id_of(c)
    ratings = imdb_ratings(c["imdb_id"] for c in cands + shows)
    names = genre_names()
    for c in cands + shows:
        c["imdb"], c["votes"] = ratings.get(c["imdb_id"], (0, 0))
        c["genres"] = [names[g] for g in c["genre_ids"] if g in names]
    WEEKLY.update(key_of(c) for c in cands + shows)
    picks = choose(cands)
    # Top 10: this week's most watched, in TMDB's trending order.
    top = [c for c in cands if c.get("poster")][:20]

    cache = {}

    def full(c):
        if key_of(c) not in cache:
            cache[key_of(c)] = entry(c, names, True)
        return cache[key_of(c)]

    now = datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=3)
    playing, coming = cinema(now)
    by_genre = genre_candidates(now)
    history = on_this_day(now)
    probe_sources()
    streaming, platform_soon = platforms(now)
    local = local_titles(now)
    yerli = yerli_rows(now)
    dig = digital(now)
    streaming += digital_arrivals(dig, streaming, now.strftime("%Y-%m-%d"),
                                  (now - datetime.timedelta(days=30)).strftime("%Y-%m-%d"))
    try:
        netflix_week, netflix = netflix_turkey()
    except Exception as e:
        print("Netflix listesi alınamadı:", e)
        netflix_week, netflix = "", []
    extra = netflix + playing + coming + history + streaming + platform_soon + local + dig + [c for row in yerli.values() for c in row] + [c for films in by_genre.values() for c in films]
    for c in extra:
        c["imdb_id"] = imdb_id_of(c)
    more = imdb_ratings(c["imdb_id"] for c in extra)
    for c in extra:
        c["imdb"], c["votes"] = more.get(c["imdb_id"], (0, 0))
        c["genres"] = [names[g] for g in c["genre_ids"] if g in names]
    soon = [full(c) for c in coming]
    # Only keep films whose Turkish date is really ahead, soonest first.
    today = now.strftime("%Y-%m-%d")
    week_ago = (now - datetime.timedelta(days=7)).strftime("%Y-%m-%d")
    soon = sorted((e for e in soon if e.get("release", "") > today), key=lambda e: e["release"])
    # Most watched means out: a film still coming to Turkey (TMDB's trending lists the much-awaited
    # ones too) stays out of it; the next ones in TMDB's order fill its place.
    top_films = [e for e in (full(c) for c in top) if not e.get("release") or e["release"] <= today]
    top_shows = [e for e in (full(c) for c in shows) if not e.get("release") or e["release"] <= today]
    # The same for the rows of films to watch: TMDB's day may be the world's, Turkey's still ahead.
    ready = lambda films: [e for e in (full(c) for c in films) if not e.get("release") or e["release"] <= today]
    out = {
        "date": now.strftime("%Y-%m-%d"),
        # Today's films are suggestions to watch: none whose Turkish release is still ahead
        # (those are in "soon"); TMDB's worldwide date can come months before Turkey's.
        "picks": [e for e in (full(c) for c in picks) if not e.get("release") or e["release"] <= today][:COUNT],
        "top10": top_films[:10],
        "top10tv": top_shows[:10],
        "top10_more": top_films[10:10 + RESERVE],
        "top10tv_more": top_shows[10:10 + RESERVE],
        # (An old film back in cinemas: the day of its return here, its first day in the other lists.)
        "cinema": [dict(full(c), release=c["release_date"]) for c in playing],
        # New on streaming platforms in Turkey, with the platform's name.
        # Turkish films and series: IMDb 6.0 or more (local titles score lower abroad), at most 12.
        # Each kind cut on its own: films first had all the places, series none (20 Aralık).
        "local": ready(c for c in local if c.get("type") == "movie")[:12] + ready(c for c in local if c.get("type") == "tv")[:12],
        # Coming out digitally in Turkey, with that date (the calendar shows them).
        # From a week back (Keşfet's "Dijitalde yeni ve yakında"); digital() already found each date.
        "digital": [dict(full(c), digital=c["digital"]) for c in dig if c.get("digital", "") >= week_ago][:30],
        # What came to each platform in the last 30 days, newest first: at most 8 films and 6 series.
        "platforms": best_streaming(streaming, full),
        # Announced on the platforms in the next 60 days (new series, new seasons), soonest first.
        "platform_soon": sorted(best_streaming(platform_soon, full), key=lambda e: e["added"]),
        # Each platform's logo (TMDB channel word mark), for the platform chips.
        "platform_logos": dict(sorted(NETWORK_LOGOS.items())),
        "soon": soon,
        # Only films worth seeing again: IMDb 6.5 or more (TMDB's score if IMDb has none yet).
        # (The day is the world's: that is the one it was "today", Turkey's came weeks later.)
        "history": [dict(full(c), years=c["years"], release=c["release_date"]) for c in history][:12],
        # IMDb is used when it exists; TMDB remains the fallback and every category keeps its real kind.
        "genres": [
            {"name": name, "films": ready(sorted(
                films, key=lambda c: (c.get("release_date") or c["year"], c.get("imdb") or c["rating"]), reverse=True
            ))}
            for name, films in by_genre.items() if films
        ],
    }
    for name, row in yerli.items():
        out[name] = ready(row)
    # Netflix's own weekly list for Turkey. Not reached today: the last one stays while it is the newest.
    if netflix:
        out["netflix"] = [dict(full(c), place=c["place"], weeks=c["weeks"]) for c in netflix]
        out["netflix_week"] = netflix_week
    else:
        keep_netflix(out, today)
    out["episodes"] = episodes(out["top10tv"], out["date"], names)
    try:
        out["yerli_tv"] = yerli_tv(now, full)
    except Exception as e:
        print("Yerli TV hazırlanamadı:", e)
    mark_listed(out["platforms"], load_list(), today)
    listed = [x for _, films, _ in facts.rows_of(out) for x in films]
    for line in facts.compare(listed, facts.imdb_facts({x.get("imdb_id") for x in listed})):
        print("İkinci kaynak:", line)
    with open("pick.json", "w", encoding="utf-8") as f:
        # Compact: the TV downloads this file several times a day.
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("Tamam:", len(out["picks"]), "film,", len(out["top10"]), "top 10 film,",
          len(out["top10tv"]), "top 10 dizi,", len(out["cinema"]), "vizyonda,",
          len(out["soon"]), "yakında,", sum(len(g["films"]) for g in out["genres"]), "türlere göre,",
          len(out["history"]), "tarihte bugün,", len(out["platforms"]), "platformlarda yeni,", len(out["local"]), "yerli,", len(out["digital"]), "dijital çıkış,", len(out.get("netflix", [])), "Netflix Türkiye,",
          len(ratings), "IMDb puanı")


if __name__ == "__main__":
    main()
