"""The look over the day's list before the TV gets it (kullanıcı, 26 Aralık: "bir daha yanlış olmaması için").

Two things. pick.py asks the second source: what IMDb's public titles file says of each title's kind and year
([imdb_facts], [compare]). And after every other step the daily job runs this file on pick.json: what cannot be
so leaves its row or is put right ([mend]); a list with too much missing or wrong does not go out at all, the
day before's stays ([broken]).

  python3 scripts/facts.py <folder with yesterday's pick.json and platform_seen.json>
"""
import datetime
import gzip
import json
import os
import re
import shutil
import sys
import urllib.request

IMDB_TITLES = "https://datasets.imdbws.com/title.basics.tsv.gz"
FILMS = {"movie", "tvMovie", "short", "video", "tvShort", "tvSpecial"}
SERIES = {"tvSeries", "tvMiniSeries", "tvShort", "tvSpecial"}
PLATFORMS = {"Netflix", "Disney+", "Prime Video", "HBO Max", "Apple TV+", "TV+", "TOD", "MUBI", "Tabii", "Exxen", "Gain", "puhutv"}


# ---------- The second source ----------

def imdb_facts(ids):
    """{IMDb id: (kind, year or "", (name, original name))} for [ids]; empty when IMDb cannot be reached."""
    wanted = {i for i in ids if i}
    found = {}
    if not wanted:
        return found
    try:
        req = urllib.request.Request(IMDB_TITLES, headers={"User-Agent": "LeXia"})
        # Read as it comes: the whole file is over 200 MB.
        with urllib.request.urlopen(req, timeout=120) as r, gzip.open(r, "rt", encoding="utf-8") as f:
            cols = next(f).rstrip("\n").split("\t")
            kind, name, original, year = (cols.index(c) for c in ("titleType", "primaryTitle", "originalTitle", "startYear"))
            for line in f:
                tid = line[:line.find("\t")]
                if tid in wanted:
                    v = line.rstrip("\n").split("\t")
                    found[tid] = (v[kind], v[year] if v[year].isdigit() else "", (v[name], v[original]))
    except Exception as e:
        print("IMDb yapım bilgisi alınamadı:", e)
    return found


def plain(t):
    return re.sub(r"[\W_]+", "", (t or "").casefold())


def set_year(x, year):
    """The year where it is shown: by itself and in the line of facts."""
    parts = (x.get("meta") or "").split("  ·  ")
    x["meta"] = "  ·  ".join(year if p == x.get("year") else p for p in parts)
    x["year"] = year


def compare(rows, known):
    """Holds [rows] against IMDb. A year two or more off under the same name is IMDb's (TMDB took a return for the
    release); another name with another year, or another kind, means TMDB points at a wrong IMDb page: its score
    and number are not this title's. Returns what was found, a line each."""
    told = {}
    for x in rows:
        fact = known.get(x.get("imdb_id") or "")
        if not fact:
            continue
        kind, year, names = fact
        same = {plain(x.get("title")), plain(x.get("original_title"))} & {plain(n) for n in names} - {""}
        far = bool(year and (x.get("year") or "").isdigit() and abs(int(year) - int(x["year"])) >= 2)
        who = f'{x.get("title")} ({x.get("type")} {x.get("year")}, {x.get("imdb_id")})'
        if kind == "tvEpisode" and x.get("type") != "tv" and any(len(plain(n)) >= 6 and plain(n) in plain(x.get("title")) for n in names):
            continue  # A film told in parts is a series' episode for IMDb (Recep İvedik 8, 26 Aralık).
        if kind not in (SERIES if x.get("type") == "tv" else FILMS) or (far and not same):
            told[(x.get("type"), x.get("id"))] = f"{who}: IMDb'de başka yapım: {names[0]} ({kind} {year}); puanı yazılmadı"
            x["imdb"], x["imdb_id"] = 0, ""
            x["meta"] = "  ·  ".join(p for p in (x.get("meta") or "").split("  ·  ") if not p.startswith("IMDb"))
            if "puan" in (x.get("reason") or ""):
                x["reason"] = ""
        elif far:
            told[(x.get("type"), x.get("id"))] = f"{who}: IMDb'de {year}"
            set_year(x, year)
    return list(told.values())


# ---------- How it is written ----------

SMALL = {"a", "an", "and", "at", "for", "in", "of", "on", "or", "the", "to", "with"}


def own_letters(title, original="", countries=()):
    """A name TMDB has all in capitals ("MAJESTELERİ", "BLUE EYE SAMURAI") as names are written. Short ones are left:
    they may be so ("FROM", "DOC", "U-571")."""
    if sum(ch.isalpha() for ch in title or "") <= 5 or not title.isupper():
        return title
    if all(len(w) <= 3 for w in re.findall(r"[^\W\d_]+", title)):
        return title  # letters, not words ("WWE ECW")
    turkish = "TR" in (countries or []) or bool(re.search("[İĞŞ]", title)) or bool(original) and original.casefold() != title.casefold()
    words = title.replace("I", "ı").replace("İ", "i").lower() if turkish else title.lower()
    words = re.sub(r"(^|[^\w'’])(\w)", lambda m: m[1] + {"i": "İ"}.get(m[2], m[2].upper()) if turkish else m[0].upper(), words)
    if not turkish:
        first, *rest = words.split(" ")
        words = " ".join([first] + [w.lower() if w.lower() in SMALL else w for w in rest])
    return words


def tidy(text, story=False):
    """[text] with one space between its words; a [story] ends with its full stop."""
    text = re.sub(r"\s+", " ", text or "").strip()
    return text + "." if story and text and text[-1].isalnum() else text


# Slips in TMDB's Turkish stories, found by a dictionary over the whole list (31 Aralık). Only words that are never right.
def _capital(word):
    return {"i": "İ", "ı": "I"}.get(word[0], word[0].upper()) + word[1:]


# (At a sentence's beginning too: "Herşey bir gecede değişir", 31 Aralık.)
SLIPS = [(re.compile(rf"(?<!\w)[{wrong[0]}{_capital(wrong)[0]}]{wrong[1:]}"), right) for wrong, right in (
    (r"arağmen\b", "rağmen"), (r"itirafte\b", "itirafta"), (r"istibarat", "istihbarat"), (r"hoşgeldin", "hoş geldin"),
    (r"canayakın", "cana yakın"), (r"birgün\b", "bir gün"), (r"birşey", "bir şey"), (r"herşey", "her şey"), (r"hiçbirşey", "hiçbir şey"),
    (r"yanısıra\b", "yanı sıra"), (r"farkede", "fark ede"), (r"farketti", "fark etti"), (r"farketm", "fark etm"),
    (r"adadadır", "adadır"), (r"şavaş", "savaş"), (r"yükseliğinde", "yüksekliğinde"), (r"yüreyece", "yürüyece"),
    (r"gelitirir\b", "getirir"), (r"yahudi", "Yahudi"), (r"herkez", "herkes"), (r"yanlız", "yalnız"), (r"süpriz", "sürpriz"),
    (r"orjinal", "orijinal"), (r"ünvan", "unvan"))]
# "Bayramı’ na": the ending stands by its word.
APART = re.compile(r"(?<=\w[’']) (?=(?:na|nın|nin|nun|nün|nda|nde|ndan|nden)\b)")


def prose(text, story=False):
    """[tidy], and the spaces between sentences: "yapar.Bu virüsün" and "yolcuların , müziği" (29 Aralık) are not so
    written. A word of three small letters stands before the full stop: "Ph.D" and "S.W.A.T" are left."""
    text = re.sub(r"\s+([,;!?.])(?=\s|$)", r"\1", tidy(text, story))
    for wrong, right in SLIPS:
        text = wrong.sub(lambda m: _capital(right) if m[0][0].isupper() else right, text)
    text = APART.sub("", text)
    return re.sub(r"(?<=[a-zçğıöşü]{3})([.!?])(?=[A-ZÇĞİÖŞÜ](?:[a-zçğıöşü]|\.\s))", r"\1 ", text)


def polish(d, today):
    """How the day's list is written: names, stories, one name for a series everywhere, and the platform it came to
    among the places to watch it. None of it is a fault ([broken] does not count it)."""
    titles = [x for _, films, _ in rows_of(d) for x in films if isinstance(x, dict)]
    titles += [e["info"] for e in d.get("episodes") or [] if isinstance(e.get("info"), dict)]
    titles += [s["pick"] for s in (d.get("yerli_tv") or {}).get("shows") or [] if isinstance(s.get("pick"), dict)]
    for x in titles:
        x["title"] = own_letters(tidy(x.get("title")), x.get("original_title") or "", x.get("countries"))
        if x.get("original_title"):
            # In the same letters as the name: the TV writes it beside the name only when it is another one.
            x["original_title"] = own_letters(x["original_title"], "", x.get("countries"))
        for key, story in (("overview", True), ("tagline", False)):
            if x.get(key):
                x[key] = prose(x[key], story)
        for s in x.get("similar") or []:
            s["title"] = own_letters(tidy(s.get("title")))
        here = [o["p"] for o in x.get("on") or [] if (o.get("d") or "") <= today and not x.get("season_new")]
        more = [p for p in here if p not in (x.get("where") or [])]
        if more:
            x["where"] = ((x.get("where") or []) + more)[:4]
    names = {x["id"]: x["title"] for x in titles if x.get("type") == "tv" and x.get("id")}
    for e in (d.get("episodes") or []) + (d.get("episode_trailers") or []):
        if e.get("id") in names:
            e["title"] = names[e["id"]]


# ---------- The look before it goes out ----------

def days_from(day, today):
    try:
        return (datetime.date.fromisoformat(day[:10]) - datetime.date.fromisoformat(today)).days
    except (TypeError, ValueError):
        return None


def rows_of(d):
    """(name, its titles, how to put them back) for every row of titles."""
    for name, v in d.items():
        if name == "genres":
            for g in v or []:
                yield "tür " + (g.get("name") or ""), g.get("films") or [], (lambda films, g=g: g.__setitem__("films", films))
        elif isinstance(v, list) and any(isinstance(x, dict) and x.get("type") and x.get("title") for x in v):
            yield name, v, (lambda films, name=name: d.__setitem__(name, films))


def wrong(row, x, today):
    """Why [x] cannot stand in [row], or ""."""
    out = days_from(x.get("release") or "", today)
    came = days_from(x.get("added") or "", today)
    if row in ("picks", "top10", "top10tv", "local", "platforms") or row.startswith(("tür ", "yerli_")):
        if out is not None and out > 0:
            return f'henüz çıkmamış ({x["release"]})'
    if row in ("platforms", "platform_soon"):
        if x.get("provider") not in PLATFORMS:
            return f'platform değil ({x.get("provider")})'
        if "on" in x and x["provider"] not in [o.get("p") for o in x["on"]]:
            return f'{x["provider"]} kataloğunda yok'
    if row == "platforms" and x.get("added"):
        if came is None or not -31 <= came <= 0:
            return f'geliş günü olamaz ({x["added"]})'
        if not x.get("season_new") and out is not None and came < out:
            return f'çıkmadan gelmiş ({x["added"]} < {x["release"]})'
    if row == "platform_soon" and (came is None or came <= 0):
        return f'yakında değil ({x.get("added")})'
    if row == "soon" and (out is None or out <= 0):
        return f'yakında değil ({x.get("release")})'
    if row == "history":
        if (x.get("release") or "")[5:10] != today[5:] or int(today[:4]) - int((x.get("release") or "0")[:4] or 0) != x.get("years"):
            return f'bugün değil ({x.get("release")}, {x.get("years")} yıl)'
    return ""


def mend(d, today):
    """Takes off [d]'s rows what cannot be so and puts right what is known; a line for each."""
    told = []
    for row, films, put in list(rows_of(d)):
        keep = []
        for x in films:
            why = wrong(row, x, today) if isinstance(x, dict) else "yapım değil"
            if why:
                told.append(f'{row}: {x.get("title") if isinstance(x, dict) else x}: {why}')
                continue
            if x.get("ended") and days_from((x.get("next_ep") or {}).get("date") or "", today) is not None and x["next_ep"]["date"] >= today:
                del x["ended"]
                told.append(f'{row}: {x.get("title")}: bitmemiş, sıradaki bölümü {x["next_ep"]["date"]}')
            year, release = x.get("year") or "", (x.get("release") or "")[:4]
            if year.isdigit() and release.isdigit() and int(year) > int(release):
                told.append(f'{row}: {x.get("title")}: yılı {year} değil {release}')
                set_year(x, release)
            keep.append(x)
        if len(keep) != len(films):
            put(keep)
    return told


def broken(new, old, told):
    """Why the day's list is not fit to go out, or "": a main row lost half of itself against [old] (a source did
    not answer), or one title in ten was wrong (something changed under the rules)."""
    size = lambda d, row: sum(len(g.get("films") or []) for g in d.get("genres") or []) if row == "genres" else len(d.get(row) or [])
    if old:
        for row in ("picks", "top10", "top10tv", "platforms", "genres"):
            if size(old, row) >= 8 and size(new, row) * 2 < size(old, row):
                return f"{row}: {size(old, row)} yapımdan {size(new, row)} kaldı"
    total = sum(len(films) for _, films, _ in rows_of(new))
    if len(told) >= 10 and len(told) * 10 > total:
        return f"{len(told)} yanlış ({total} yapımda)"
    return ""


def load(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return None


def main(before):
    new = load("pick.json")
    old = load(os.path.join(before, "pick.json"))
    told = []
    if new:
        polish(new, new["date"])
        told = mend(new, new["date"])
    for line in told:
        print("Düzeltildi:", line)
    why = broken(new, old, told) if new else "liste okunamadı"
    if why and old:
        print(f"::warning::Günün listesi yayınlanmadı, önceki kaldı: {why}")
        # Its memory of the catalogs too: a day read badly is as if it had not been read.
        for name in ("pick.json", "platform_seen.json"):
            if os.path.exists(os.path.join(before, name)):
                shutil.copyfile(os.path.join(before, name), name)
        return
    if not new:
        return
    with open("pick.json.tmp", "w", encoding="utf-8") as f:
        json.dump(new, f, ensure_ascii=False, separators=(",", ":"))
    os.replace("pick.json.tmp", "pick.json")
    print(f"Son denetim: {len(told)} yanlış düzeltildi.")


if __name__ == "__main__":
    main(sys.argv[1])
