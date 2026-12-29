"""The Turkish subtitles Apple itself wrote for its trailers in their own language: copied here as one small file, which the TV
reads only when such a trailer plays. Nothing is listened to and nothing is translated here (kullanıcı, 29 Aralık: "O an
çevirsin, yük istemiyorum GitHub'a"); what was written down before that day stays while its title is in the list, and the TV
puts it into Turkish as it plays, as it does YouTube's own texts.

trailer_words.json: {Apple's number of the video: {"l": language, "s": the text (srt)}}. Writes `apple_sub` beside the trailers
of a title: {"u", "w", "s": 1, "l": the text's language}, only of one with a text: without it the title's YouTube trailer plays,
where there is something to read. Run after apple_trailers.py.
"""
import json
import os
import re
import sys
import urllib.parse

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import apple_trailers as at  # noqa: E402
import film_trailers as ft  # noqa: E402

WORDS = os.path.join(os.path.dirname(ft.PICK), "trailer_words.json")
TIME = re.compile(r"(\d+):(\d+):(\d+)[.,](\d{3})\s*-->\s*(\d+):(\d+):(\d+)[.,](\d{3})")


def number(address):
    """Apple's number of the video: the text belongs to that very one."""
    m = re.search(r"[?&]a=(\d+)", address or "")
    return m.group(1) if m else ""


def srt(lines):
    def clock(ms):
        return f"{ms // 3600000:02}:{ms // 60000 % 60:02}:{ms // 1000 % 60:02},{ms % 1000:03}"
    return "\n\n".join(f"{clock(a)} --> {clock(b)}\n{t}" for a, b, t in lines)


def cues(vtt):
    out = []
    for block in re.split(r"\n\s*\n", vtt.replace("\r\n", "\n").replace("\r", "\n")):
        m = TIME.search(block)
        if not m:
            continue
        h1, m1, s1, f1, h2, m2, s2, f2 = map(int, m.groups())
        said = re.sub(r"<[^>\n]*>", "", block[m.end():].partition("\n")[2]).strip()
        if said:
            out.append((((h1 * 60 + m1) * 60 + s1) * 1000 + f1, ((h2 * 60 + m2) * 60 + s2) * 1000 + f2, said))
    return out


def written(playlist, get):
    """Apple's subtitles whole: long ones come in parts, a line at a border in both of them."""
    parts = [p.strip() for p in get(playlist).splitlines() if p.strip() and p[0] != "#"]
    out = {c for p in dict.fromkeys(parts) for c in cues(get(urllib.parse.urljoin(playlist, p)))}
    return srt(sorted(out)) if len(out) >= 4 else ""


def settle(d, apple, words):
    """`apple_sub` in the list [d], from Apple's answers and the texts there are; {number: (title, the subtitles' address)} of
    those Apple wrote Turkish for that is not here yet."""
    due = {}
    for x in ft.titles(d):
        x.pop("apple_sub", None)
        a = apple.get(x.get("imdb_id") or "") or {}
        if x.get("type") not in ("movie", "tv") or "s" not in a or (x.get("countries") or []) == ["TR"]:
            continue
        w = words.get(number(a["u"])) or {}
        if a.get("t") and w.get("l") != "tr":
            due.setdefault(number(a["u"]), (x["title"], a["t"]))
        if w.get("l") and w.get("s"):
            x["apple_sub"] = {"u": a["u"], "w": a["w"], "s": 1, "l": w["l"]}
    return due


def read(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def main(get=at.fetch):
    d, apple, words = read(ft.PICK), read(at.MEMORY), read(WORDS)
    alive = {number(a.get("u")) for a in apple.values()}
    words = {k: v for k, v in words.items() if k in alive and v.get("s")}
    new = 0
    for k, (title, address) in settle(d, apple, words).items():
        try:
            said = written(address, get)
        except Exception as e:
            print("  alınamadı:", title, str(e)[:80])
            continue
        if said:
            words[k] = {"l": "tr", "s": said}
            new += 1
            print(f'  {title}: {said.count("-->")} satır')
    settle(d, apple, words)
    save(WORDS, words)
    save(ft.PICK, d)
    print(f"{new} fragmanın Türkçe altyazısı alındı; {len(words)} fragmanın yazısı var")


def save(path, o):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(o, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main()
