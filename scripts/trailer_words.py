"""What is said in the trailers that play in their own language (kullanıcı, 29 Aralık: "orijinal dil olanlar için kendi
altyazı sistemimi entegre etmek"), written down once, here; the TV puts it into Turkish as it does YouTube's own texts
and only reads a small file for it (28 Aralık: "TV'yi yormaz").

Apple's own Turkish subtitles, where it has them, joined into one text; else what a speech model hears, told the film's name
and its characters beforehand (without that it broke the names, 28 Aralık). One it did not hear well is left without lines.
The daily job takes only what is written; listening ran at night until 29 Aralık ("yük istemiyorum GitHub'a"), and what it wrote stays.
trailer_words.json: {Apple's number of the video: {"l": language, "s": the text (srt)}}, with "s" empty for one not to be asked again.

Writes `apple_sub` beside the trailers of a title: {"u", "w", "s": 1, "l": the text's language, "" without a text}. One
without a text only where nobody has it in Turkish. Run after apple_trailers.py and dailymotion_trailers.py.
"""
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

WORDS = os.path.join(os.path.dirname(ft.PICK), "trailer_words.json")
# Heard well enough to be read: the model's own doubt, on the whole and of one line.
SURE, UNSURE = -0.45, -1.0
TURKISH = ("Türkçe dublaj fragman", "Türkçe altyazılı fragman", "Fragman")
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


def sound(listing):
    """The address of the sound the trailer was made in, two channels if there are."""
    tracks = [s for s in re.findall(r"#EXT-X-MEDIA:TYPE=AUDIO[^\n]*", listing)
              if "DEFAULT=YES" in s and "describes-video" not in s and re.search(r'URI="https://vod-fa-[a-z]+\.tv\.apple\.com/', s)]
    tracks.sort(key=lambda s: 'CHANNELS="2"' not in s)
    return re.search(r'URI="([^"]+)"', tracks[0]).group(1) if tracks else None


def names(x):
    """What the model is told beforehand."""
    roles = [r for c in x.get("cast") or [] for r in [re.sub(r"\(.*?\)", "", c.get("role") or "").split("/")[0].strip()] if r]
    return f'{x.get("original_title") or x["title"]} ({x.get("year")}). {", ".join(roles[:10])}.'


def heard(model, x, address, get):
    """{"l", "s"} of what is said in the video at [address]."""
    import numpy
    track = sound(get(address))
    if not track:
        return {"l": "", "s": ""}
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", track, "-ac", "1", "-ar", "16000", "-f", "s16le", "-"], capture_output=True, check=True, timeout=120).stdout
    told, info = model.transcribe(numpy.frombuffer(raw, dtype=numpy.int16).astype(numpy.float32) / 32768, beam_size=5,
                                  vad_filter=True, word_timestamps=True, initial_prompt=names(x))
    return chosen(list(told), info.language)


def lines(t):
    """[(from, to, text)] of what was heard in one go, up to half a minute of it: a line for each sentence, and where the speaker
    waits (Babil: a whole page stood in one line)."""
    out, row = [], []

    def end():
        if row:
            out.append((round(row[0].start * 1000), round(row[-1].end * 1000), "".join(w.word for w in row).strip()))
            row.clear()
    for w in t.words or []:
        if row and (w.start - row[-1].end > 0.8 or len(row) >= 16):
            end()
        row.append(w)
        if re.search(r"(?<!\b[A-Z])(?<!Mr)(?<!Ms)(?<!Dr)(?<!Mrs)(?<!St)[.?!…。？！][\"'”’]?$", w.word.strip()):
            end()
    end()
    return out or [(round(t.start * 1000), round(t.end * 1000), t.text.strip())]


def chosen(told, language):
    good, last = [], ""
    for t in told:
        for a, b, said in lines(t) if t.avg_logprob > UNSURE and t.no_speech_prob < 0.6 else []:
            # The same words over and over: it heard music.
            if any(c.isalpha() for c in said) and said != last:
                good.append((a, max(b, a + 300), said, t.avg_logprob))
            last = said
    long = sum(b - a for a, b, _, _ in good)
    # Turkish heard in a trailer that is said to be in another language: a mistake of the model's.
    if len(good) < 4 or language == "tr" or sum((b - a) * p for a, b, _, p in good) / long < SURE:
        return {"l": "", "s": ""}
    return {"l": language, "s": srt([g[:3] for g in good])}


def settle(d, apple, words):
    """`apple_sub` in the list [d], from Apple's answers and the texts there are; {number: (title, answer)} of those still without one."""
    due = {}
    for x in ft.titles(d):
        x.pop("apple_sub", None)
        a = apple.get(x.get("imdb_id") or "") or {}
        if x.get("type") not in ("movie", "tv") or "s" not in a or (x.get("countries") or []) == ["TR"]:
            continue
        w = words.get(number(a["u"]))
        if w is None and (a.get("t") or not any(t["n"] in TURKISH for t in x.get("dm") or [])):
            due.setdefault(number(a["u"]), (x, a))
        lang = (w or {}).get("l", "")
        if lang or not any(t["n"].startswith("Türkçe") for t in (x.get("trailers") or []) + (x.get("dm") or [])):
            x["apple_sub"] = {"u": a["u"], "w": a["w"], "s": 1, "l": lang}
    return due


def read(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def main(minutes=0, folder=None, get=at.fetch):
    """[minutes]: how long the speech model in [folder] may listen; without it only what is written is taken."""
    d, apple, words = read(ft.PICK), read(at.MEMORY), read(WORDS)
    alive = {number(a.get("u")) for a in apple.values()}
    words = {k: v for k, v in words.items() if k in alive}
    due = settle(d, apple, words)
    end, model, new = time.time() + minutes * 60, None, 0
    for k, (x, a) in due.items():
        try:
            if a.get("t"):
                words[k] = {"l": "tr", "s": written(a["t"], get)}
                if not words[k]["s"]:
                    del words[k]
                    continue
            elif folder and time.time() < end:
                if model is None:
                    from faster_whisper import WhisperModel
                    model = WhisperModel(folder, device="cpu", compute_type="int8", cpu_threads=os.cpu_count() or 2)
                words[k] = heard(model, x, a["u"], get)
            else:
                continue
            new += 1
            print(f'  {x["title"]}: {words[k]["l"] or "iyi duyulmadı"}, {words[k]["s"].count("-->")} satır', flush=True)
        except Exception as e:
            print("  yazılamadı:", x["title"], str(e)[:80])
        if new % 5 == 0:
            save(WORDS, words)
    save(WORDS, words)
    left = [x["title"] for x, a in settle(d, apple, words).values() if not a.get("t")]
    save(ft.PICK, d)
    print(f"{new} fragmanın yazısı alındı; dinlenecek {len(left)} fragman var")
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"left={len(left)}\n")


def save(path, o):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(o, f, ensure_ascii=False, separators=(",", ":"))


if __name__ == "__main__":
    main(*([float(sys.argv[1]), sys.argv[2]] if len(sys.argv) > 2 else []))
