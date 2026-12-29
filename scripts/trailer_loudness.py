"""How loud each trailer LeXia's own player opens is (kullanıcı, 29 Aralık: "Eşit ses"): Apple's came some 7 dB quieter than
the others, so the remote was needed between two trailers. YouTube tells it itself; the others are listened to here, once each,
their first two minutes. pick.json gets "loud": {video: LUFS}; trailer_loudness.json remembers. The TV does the rest
(TrailerLoudness): it is only told a number.
"""
import concurrent.futures
import json
import os
import re
import subprocess
import sys
import time
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import apple_trailers as at  # noqa: E402
import film_trailers as ft  # noqa: E402

FILE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "trailer_loudness.json")
LISTENED = 120
UA = {"User-Agent": "LeXia"}


def titles(d):
    """Every title in the list with a trailer of LeXia's own, YouTube has one or not."""
    if isinstance(d, dict):
        if isinstance(d.get("apple") or d.get("apple_sub"), dict) or isinstance(d.get("dm"), list) or isinstance(d.get("own"), list):
            yield d
        for v in d.values():
            yield from titles(v)
    elif isinstance(d, list):
        for v in d:
            yield from titles(v)


def wanted(d):
    """{video: (where, address or id, Turkish is spoken)} of every trailer of LeXia's own in the list."""
    out = {}
    for x in titles(d):
        for field in ("apple", "apple_sub"):
            m = re.search(r"[?&]a=(\d+)", (x.get(field) or {}).get("u", ""))
            if m:
                out[m.group(1)] = ("apple", x[field]["u"], field == "apple")
        for t in x.get("dm") or []:
            out[t["k"]] = ("dm", t["k"], True)
        for t in x.get("own") or []:
            out[t["u"]] = ("own", t["u"], True)
    for e in d.get("episode_trailers") or []:
        if e.get("dm"):
            out[e["dm"]] = ("dm", e["dm"], True)
        if e.get("own"):
            out[e["own"]] = ("own", e["own"], True)
    return out


def apple_sound(listing, turkish):
    """The two-channel sound the TV plays."""
    tracks = [s for s in re.findall(r"#EXT-X-MEDIA:TYPE=AUDIO[^\n]*", listing) if 'CHANNELS="2"' in s and "describes-video" not in s
              and re.search(r'URI="https://vod-fa-[a-z]+\.tv\.apple\.com/', s) and (re.search(r'LANGUAGE="tr\b', s) if turkish else "DEFAULT=YES" in s)]
    tracks.sort(key=lambda s: "audio-stereo" not in s)
    return re.search(r'URI="([^"]+)"', tracks[0]).group(1) if tracks else None


def smallest(address, listing):
    """The smallest picture's list: its sound is the same."""
    lines = listing.splitlines()
    sizes = [(int(re.search(r"BANDWIDTH=(\d+)", a)[1]), b) for a, b in zip(lines, lines[1:]) if a.startswith("#EXT-X-STREAM-INF")]
    return urllib.parse.urljoin(address, min(sizes)[1]) if sizes else address


def said(report):
    """ffmpeg's own measure; None when it heard nothing."""
    m = re.findall(r"^\s*I:\s+(-?[\d.]+) LUFS", report, re.M)
    return float(m[-1]) if m and -60 < float(m[-1]) < 0 else None


def measure(where, what, turkish, get=at.fetch):
    if where == "apple":
        url = apple_sound(get(what), turkish)
    elif where == "dm":
        url = json.loads(get("https://www.dailymotion.com/player/metadata/video/" + what, headers=UA))["qualities"]["auto"][0]["url"]
        url = smallest(url, get(url, headers=UA))
    else:
        url = smallest(what, get(what, headers=UA)) if what.split("?")[0].endswith(".m3u8") else what
    if not url:
        return None
    return said(subprocess.run(["ffmpeg", "-hide_banner", "-nostats", "-user_agent", "LeXia", "-t", str(LISTENED), "-i", url, "-map", "0:a:0", "-af", "ebur128",
                                "-f", "null", "-"], capture_output=True, text=True, errors="replace", timeout=90).stderr)


def fill(d, memory, minutes=10, measure=measure):
    """Writes "loud"; one that would not open is tried another day."""
    all_ = wanted(d)
    for k in [k for k in memory if k not in all_]:
        del memory[k]
    end = time.time() + minutes * 60

    def one(k):
        if time.time() > end:
            return k, None
        try:
            return k, measure(*all_[k])
        except Exception as e:
            print("  ölçülemedi:", k[-40:], type(e).__name__)
            return k, None
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        new = {k: v for k, v in pool.map(one, [k for k in all_ if k not in memory]) if v is not None}
    memory.update(new)
    d["loud"] = dict(memory)
    print(f"{len(new)} fragmanın sesi ölçüldü; {len(all_)} fragmanın {len(memory)} tanesi biliniyor")


def main():
    with open(ft.PICK, encoding="utf-8") as f:
        d = json.load(f)
    try:
        with open(FILE, encoding="utf-8") as f:
            memory = json.load(f)
    except (OSError, ValueError):
        memory = {}
    fill(d, memory, *map(float, sys.argv[1:2]))
    for path, o in ((FILE, memory), (ft.PICK, d)):
        with open(path, "w", encoding="utf-8") as f:
            json.dump(o, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
