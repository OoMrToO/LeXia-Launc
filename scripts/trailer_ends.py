"""Where a Dailymotion trailer is really over (kullanıcı, 29 Aralık: the "ABONE OL" card at the end of Netflix's).

YouTube says itself where a page's own card starts (TrailerTrim); Dailymotion does not, so the last seconds are looked at
here, small, once for each video: Netflix's red card is left out whole; any other last picture that stands still for long
(a service's logo, a page's own card) stands five seconds and it is over. A film's own last words are never cut before
that: "şu tarihte sinemalarda" is read there. What was found is kept in trailer_ends.json ({id: seconds}, 0: plays whole).
"""
import json
import os
import re
import subprocess
import urllib.parse
import urllib.request

FILE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "trailer_ends.json")
# The frames looked at: how many a second, their size, how many seconds of the end.
RATE, WIDE, HIGH, LOOK = 4, 32, 18, 32
SIZE = WIDE * HIGH * 3
# Seconds: a still picture shorter than this is the trailer's own; how long a longer one is shown.
STANDS, SHOWN = 8, 5
# Netflix's card at 8x4, as it stands on every one of them.
CARD = "2102013300004602011d04028b00018001011406030b06031703013a01014603012204018f0000b001002c03020e0603120804480f0f4603012303018f0000af00006801011306031306012f00004503011f04028e0000a40000a20101190402"


def small(f):
    """[f] at 8x4, as [CARD]."""
    out = []
    for y in range(4):
        for x in range(8):
            rows, cols = range(y * HIGH // 4, (y + 1) * HIGH // 4), range(x * 4, x * 4 + 4)
            for c in range(3):
                out.append(sum(f[(r * WIDE + k) * 3 + c] for r in rows for k in cols) // (len(rows) * 4))
    return bytes(out)


def apart(a, b):
    return sum(abs(x - y) for x, y in zip(a, b)) / len(a)


def same(a, b):
    """Nothing in [a] changed from [b], thin words on a dark ground neither: those hardly move the whole picture's mean."""
    return max(abs(x - y) for x, y in zip(a, b)) < 14


def black(f):
    return sum(f) / len(f) < 6


def over(frames):
    """Which of the last [frames] (RATE a second) the trailer is over at; None: it plays whole."""
    n = len(frames)
    while n and black(frames[n - 1]):
        n -= 1
    if n < RATE * 4:
        return None
    card = bytes.fromhex(CARD)
    if apart(small(frames[n - RATE]), card) < 12:
        i = n - RATE
        while i and apart(small(frames[i - 1]), card) < 12:
            i -= 1
        # It opens out of the dark after Netflix's own sign: over as that dark comes.
        dark = next((j for j in range(i - 1, max(-1, i - 1 - RATE * 2), -1) if black(frames[j])), None)
        if dark is None:
            return max(0, i - 1)
        while dark and black(frames[dark - 1]):
            dark -= 1
        return dark
    last = frames[n - RATE]
    i = n - RATE
    while i and same(frames[i - 1], last):
        i -= 1
    return i + SHOWN * RATE if n - i >= STANDS * RATE else None


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "LeXia"}), timeout=20) as r:
        return r.read()


def measure(id, get=get):
    """The second the video [id] is over at; 0: plays whole."""
    about = json.loads(get("https://www.dailymotion.com/player/metadata/video/" + id))
    lines = get(about["qualities"]["auto"][0]["url"]).decode().splitlines()
    sizes = [(int(re.search(r"BANDWIDTH=(\d+)", a)[1]), b) for a, b in zip(lines, lines[1:]) if a.startswith("#EXT-X-STREAM-INF")]
    url = min(sizes)[1]
    at, first, pieces = 0.0, b"", []
    length = 0.0
    for l in get(url).decode().splitlines():
        if l.startswith("#EXT-X-MAP"):
            first = get(urllib.parse.urljoin(url, re.search(r'URI="([^"]+)"', l)[1]))
        elif l.startswith("#EXTINF"):
            length = float(l[8:].split(",")[0])
        elif l and l[0] != "#":
            pieces.append((at, l))
            at += length
    last = [p for i, p in enumerate(pieces) if (pieces[i + 1][0] if i + 1 < len(pieces) else at) > at - LOOK]
    video = first + b"".join(get(urllib.parse.urljoin(url, p[1])) for p in last)
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", "pipe:0", "-an", "-vf", f"setpts=PTS-STARTPTS,fps={RATE},scale={WIDE}:{HIGH}",
                          "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1"], input=video, capture_output=True, timeout=60, check=True).stdout
    end = over([raw[i:i + SIZE] for i in range(0, len(raw) - SIZE + 1, SIZE)])
    return 0 if end is None else round(last[0][0] + end / RATE, 2)


def ends(ids, measure=measure):
    """{id: second} for [ids]; those looked at before are not looked at again, one that would not open is tried another day."""
    import concurrent.futures
    try:
        with open(FILE, encoding="utf-8") as f:
            have = json.load(f)
    except (OSError, ValueError):
        have = {}

    def one(id):
        try:
            return id, measure(id)
        except Exception as e:
            print("  sonuna bakılamadı:", id, type(e).__name__)
            return id, None
    ids = list(dict.fromkeys(ids))
    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        new = {k: v for k, v in pool.map(one, [i for i in ids if i not in have]) if v is not None}
    have.update(new)
    have = {i: have[i] for i in ids if i in have}
    with open(FILE, "w", encoding="utf-8") as f:
        json.dump(have, f, indent=0, sort_keys=True)
        f.write("\n")
    print(f"{len(new)} fragmanın sonuna bakıldı; {sum(1 for v in have.values() if v)} tanesi karttan önce biter")
    return have
