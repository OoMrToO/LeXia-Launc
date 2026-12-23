"""names.json: the best-known films and series, for "Rakamla arama" on the TV (DigitSearch.kt).

Once a week: {"date": "2026-12-23", "m": [[id, title, original title or "", year, poster, backdrop], …], "t": […]},
the most voted first; Turkish productions, which TMDB's votes put far down, are woven in.
"""
import datetime
import json
import os
import time
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "names.json")
DAYS = 7
PAGES = {"movie": 100, "tv": 50}
LOCAL_PAGES = 15


def fresh(old, today):
    """Whether [old] (the file as read) was made less than a week before [today]."""
    try:
        age = (today - datetime.date.fromisoformat(old["date"])).days
        return 0 <= age < DAYS and bool(old["m"]) and bool(old["t"])
    except Exception:
        return False


def line(r, kind):
    title = (r.get("name") if kind == "tv" else r.get("title")) or ""
    original = (r.get("original_name") if kind == "tv" else r.get("original_title")) or ""
    date = (r.get("first_air_date") if kind == "tv" else r.get("release_date")) or ""
    return [r["id"], title, "" if original == title else original, date[:4], r.get("poster_path") or "", r.get("backdrop_path") or ""]


def weave(world, local):
    """One of [local] after every four of [world]; each title once, and only with a name and a poster."""
    out, seen, rest = [], set(), iter(local)

    def add(x):
        if x and x[1] and x[4] and x[0] not in seen:
            seen.add(x[0])
            out.append(x)

    for i, x in enumerate(world):
        add(x)
        if i % 4 == 3:
            add(next(rest, None))
    for x in rest:
        add(x)
    return out


def page(kind, n, **more):
    q = dict(api_key=os.environ["TMDB_KEY"], language="tr-TR", include_adult="false", sort_by="vote_count.desc", page=n, **more)
    url = f"https://api.themoviedb.org/3/discover/{kind}?" + "&".join(f"{k}={v}" for k, v in q.items())
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                return json.load(r).get("results") or []
        except Exception:
            time.sleep(2 * (attempt + 1))
    return []


def titles(kind, pages, **more):
    return [line(r, kind) for n in range(1, pages + 1) for r in page(kind, n, **more)]


def main():
    today = (datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=3)).date()
    try:
        with open(OUT, encoding="utf-8") as f:
            old = json.load(f)
    except Exception:
        old = {}
    if fresh(old, today):
        print("Ad listesi yeni, bu hafta yeniden yapılmadı.")
        return
    out = {"date": today.isoformat()}
    for key, kind in (("m", "movie"), ("t", "tv")):
        out[key] = weave(titles(kind, PAGES[kind]), titles(kind, LOCAL_PAGES, with_original_language="tr"))
    # TMDB answered little: the last list stays.
    if len(out["m"]) < 1000 or len(out["t"]) < 500:
        print("Ad listesi eksik geldi, eskisi kaldı:", len(out["m"]), len(out["t"]))
        return
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
    print("Ad listesi:", len(out["m"]), "film,", len(out["t"]), "dizi")


if __name__ == "__main__":
    main()
