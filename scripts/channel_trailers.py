"""Turkish series' trailers from their own channels' pages (kullanıcı, 29 Aralık: "yerli dizilerin fragmanlarını da bizim
oynatıcıda açtır"): Kanal D, Show TV and atv put each one up in 1080p and write its address openly on the page
(schema.org VideoObject, "contentUrl"), so it plays in LeXia's own player, where YouTube's heavy page made the TV stutter.
Left out: TRT 1 shows YouTube's on its own page too, NOW hands its address only to its own page, Star TV lets no app in.

An episode trailer in "episode_trailers" gets `own`, the address of the very same one (the same episode's, the same one of
that episode's: another is never put in its place); YouTube's stays beside it, for the bell and for the day the channel does
not answer. A Turkish series with nothing else of LeXia's gets `own` too ([{"u": address, "n": "1. bölüm fragmanı"}]): its
first episode's, which tells nothing of what comes. Nothing is written that was not seen to open in 1080p.
"""
import concurrent.futures
import json
import os
import re
import sys
import time
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402
import film_trailers as ft  # noqa: E402

PICK = ft.PICK
KANAL_D, SHOW, ATV = "https://www.kanald.com.tr", "https://www.showtv.com.tr", "https://www.atv.com.tr"
# The app takes these alone (ChannelTrailers.ADDRESS).
ADDRESS = re.compile(r"https://(?:kanaldvod\.duhnet\.tv/hls/[\w./=-]+/playlist\.m3u8|vmcdn\.ciner\.com\.tr/ht/[\w/]+_1920x1080\.mp4"
                     r"|\w+\.erbvr\.com/vms/[\w/-]+_1080p_\w+\.mp4)")
# What a page's address says: "uzak-sehir-79-bolum-3-fragman", "…-79-bolum-fragmani-2", "28-bolum-1-fragman",
# "arda-ile-omuz-omuza-274-bolum-fragmani-baris-baktas". A preview ("on-izleme") and a "teaser" are neither.
NAME = re.compile(r"(\d{1,4})-bolum-(?:(\d)-)?fragmani?(?:-(\d))?(?![a-z0-9])")
# Through the day only what came lately is looked for again.
LATELY = 12 * 3_600_000


def get(url, first=0):
    """The page at [url]; of a video only its [first] bytes."""
    headers = {"User-Agent": "LeXia", **({"Range": f"bytes=0-{first - 1}"} if first else {})}
    with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=20) as r:
        if first:
            return r.headers.get("Content-Type") or ""
        return r.read(3_000_000).decode("utf-8", "replace")


def slug(title):
    return re.sub(r"[^a-z0-9]+", "-", et.lower(title).translate(str.maketrans("üışğçöâîû", "uisgcoaiu"))).strip("-")


def told(address):
    """(episode, which one of that episode's), or None."""
    m = NAME.search(address)
    return (int(m.group(1)), int(m.group(2) or m.group(3) or 1)) if m else None


def links(title, get=get):
    """{(episode, part): the page of that trailer} of the series [title], on whichever channel has it."""
    names = [slug(title)] + [slug(title)[:-5]] * slug(title).endswith("-show")
    out = {}

    def take(base, found):
        for path, name in found:
            at = told(name)
            if at:
                out.setdefault(at, base + path)

    def page(url):
        try:
            return get(url)
        except OSError as e:
            if getattr(e, "code", 0) == 404:
                return ""
            raise
    for s in names[:1]:
        take(KANAL_D, re.findall(rf'"(/{s}/fragmanlar/{s}-([\w-]+))"', page(f"{KANAL_D}/{s}/fragmanlar")))
        if not out:
            take(ATV, re.findall(rf'(/{s}/([\w-]+)/izle)"', page(f"{ATV}/{s}/fragman")))
    if not out:
        front = page(f"{SHOW}/dizi-fragmanlari")
        for s in names:
            home = re.search(rf'"(/(?:dizi|programlar)/tanitim/{s}/\d+)"', front)
            its = front + (page(SHOW + home.group(1)) if home else "")
            take(SHOW, re.findall(rf'"(/(?:dizi|programlar)/fragman/{s}-(\d[\w-]+)/\d+)"', its))
    return out


def opens(address, get=get):
    """It is there, in 1080p."""
    try:
        if address.endswith(".m3u8"):
            return "RESOLUTION=1920x1080" in get(address)
        return get(address, first=1000).startswith("video/")
    except OSError:
        return False


def video(page, get=get):
    """The address a trailer's [page] gives, when it is one the app takes and it opens."""
    m = re.search(r'"contentUrl"\s*:\s*"([^"]+)"', get(page))
    u = m.group(1).replace("\\/", "/") if m else ""
    return u if ADDRESS.fullmatch(u) and opens(u, get) else None


def first(title, there, get=get):
    """The first episode's trailer; Kanal D's list goes back a few months only, so its page is asked for by name."""
    s = slug(title)
    page = there.get((1, 1))
    if not page and any(p.startswith(KANAL_D) for p in there.values()):
        page = f"{KANAL_D}/{s}/fragmanlar/{s}-1-bolum-fragmani"
    try:
        return video(page, get) if page else None
    except OSError:
        return None


def fill(d, now, get=get, only_new=False):
    """Writes `own` in the list [d]; how many episode trailers have one that had none. [only_new]: those alone."""
    eps = {t["id"]: t for t in d.get("episode_trailers") or []
           if not t.get("season") and not (only_new and (t.get("own") or now - t.get("at", 0) > LATELY))}
    same = {}
    for x in [] if only_new else ft.titles(d):
        x.pop("own", None)
        if x.get("type") == "tv" and x.get("id") and "TR" in (x.get("countries") or []) and not x.get("dm"):
            same.setdefault(x["id"], []).append(x)
    names = {**{i: xs[0]["title"] for i, xs in same.items()}, **{i: t["title"] for i, t in eps.items()}}

    def one(i):
        try:
            there = links(names[i], get)
            t = eps.get(i)
            page = there.get((t["episode"], t.get("part", 1))) if t else None
            return i, video(page, get) if page else None, first(names[i], there, get) if i in same else None
        except Exception as e:
            print("  bakılamadı:", names[i], str(e)[:60])
            return i, "?", None

    new, whole, seen = 0, 0, {}
    ask, front = get, f"{SHOW}/dizi-fragmanlari"

    def get(url, **more):
        """Show TV's front page is asked for once."""
        if url != front:
            return ask(url, **more)
        if url not in seen:
            seen[url] = ask(url)
        return seen[url]
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for i, own, begins in pool.map(one, list(names)):
            t = eps.get(i)
            if t and own != "?":
                new += bool(own and own != t.get("own"))
                t.pop("own", None)
                if own:
                    t["own"] = own
            for x in same.get(i, []) if begins else []:
                x["own"] = [{"u": begins, "n": "1. bölüm fragmanı"}]
            whole += bool(begins)
    for t in eps.values():
        print(f'  {t["title"]}: {t["episode"]}. bölüm, {t.get("part", 1)}. fragman', "kanalında" if t.get("own") else "-")
    print(f"{len(eps)} bölüm fragmanının {sum(bool(t.get('own')) for t in eps.values())} tanesi kanalının sayfasında, {new} yeni; {whole} dizinin ilk fragmanı")
    return new


def main(only_new=False):
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    new = fill(d, int(time.time() * 1000), only_new=only_new)
    if only_new and not new:
        return
    with open(PICK, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))
    if only_new and os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write("new=true\n")


if __name__ == "__main__":
    main("--yeni" in sys.argv[1:])
