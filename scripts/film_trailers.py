"""The day's list, last look at the films' and series' own trailers: the main one plays on the TV and fills its screen.

TMDB lists what was put on YouTube, not whether it still plays: some are closed to other apps or deleted, and some are
upright telephone videos (28 Aralık: 4 of the day's 291 films opened with one that does not play, 2 with an upright
one, though each had others). Such a one goes behind the film's others; none is taken away. YouTube's `oembed` answers
both, without a key: refused = does not play, its shape = the picture's.
"""
import concurrent.futures
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pick  # noqa: E402

PICK = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "pick.json")
GOOD, UPRIGHT, CLOSED = 0, 1, 2


def look(video):
    """GOOD, UPRIGHT or CLOSED; not answered: taken as good. (Asked as a "short": only so is the true shape told.)"""
    page = urllib.parse.quote(f"https://www.youtube.com/shorts/{video}", safe="")
    req = urllib.request.Request(f"https://www.youtube.com/oembed?format=json&url={page}", headers={"User-Agent": "LeXia"})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            o = json.loads(r.read())
            return UPRIGHT if 0 < (o.get("width") or 0) < (o.get("height") or 0) else GOOD
    except urllib.error.HTTPError as e:
        return CLOSED if e.code in (401, 403, 404) else GOOD
    except Exception:
        return GOOD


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


def order(d, look=look):
    """Puts the main trailers right in [d]; the names of those it changed."""
    all_of = list(titles(d))
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        mains = sorted({x["trailer"] for x in all_of})
        known = dict(zip(mains, pool.map(look, mains)))
        rest = sorted({t["k"] for x in all_of if known[x["trailer"]] != GOOD for t in x["trailers"]} - known.keys())
        known.update(zip(rest, pool.map(look, rest)))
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


def main():
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    changed = order(d)
    print(f"{len(changed)} yapımın ana fragmanı değişti", *(f"  {t}: {k}" for t, k in changed.items()), sep="\n")
    if changed:
        with open(PICK, "w", encoding="utf-8") as f:
            json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
