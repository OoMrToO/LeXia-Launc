"""The day's films and series whose trailer is an open 1080p file, for LeXia's own player, with its Turkish subtitles written
beforehand (kullanıcı, 30 Aralık: "ana kaynak", "tamamı kendi playerimizde oynasın", "altyazısız kaldı sorunu istemiyorum").

Trailerio (an open trailer add-on, the one Nuvio plays without YouTube) is asked by the title's IMDb number and answers with
the addresses of whole files. A title gets a field of its own, `net`: {"u": the address, "k": the video's own name, "d": 1 when
Turkish is spoken in it, "l": "tr" when its Turkish lines are in trailer_words.json, "lu": how loud it is}. Only when all is so:
- the file was opened today, it is 1080p and a whole trailer, not a half-minute spot;
- it speaks Turkish, or it was heard well here and every line of it was put into Turkish.
`trailer` and `trailers` stay YouTube's: they play when this one does not. A title with a trailer dubbed into Turkish gets
none: the dub goes first (29 Aralık).

Its steps, each writes the list anew:  (none) finds and opens;  hear MINUTES FOLDER [2/10]  listens with the speech model in FOLDER (the
third of ten that share it);  join FILES  puts together what those heard;  say [MINUTES]  has the new ones translated (Gemini, free key).
sharp_trailers.json: {IMDb id: what was chosen}; trailer_heard.json: {video: what is said in it, in its own language and in
Turkish}, once for each video; trailer_words.json (the TV reads it): {video: {"e": [[from, to, line]], "h": 1 when its picture
has English lines at its foot}}.
"""
import concurrent.futures
import datetime
import hashlib
import json
import multiprocessing
import os
import re
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import film_trailers as ft  # noqa: E402

PICK = ft.PICK
ROOT = os.path.dirname(PICK)
MEMORY, HEARD, WORDS = (os.path.join(ROOT, n) for n in ("sharp_trailers.json", "trailer_heard.json", "trailer_words.json"))
UA = {"User-Agent": "LeXia"}
ASK = "https://trailerio.cc/meta/{}/{}.json"
# The app takes these alone (SharpTrailers.ADDRESS). Rotten Tomatoes' are the sharpest (14 Mbit; IMDb's 5) and stay where they are.
SITES = (
    ("r", re.compile(r"https://video\.fandango\.com/MPX/[\w./%()'&,+-]+\.mp4")),
    ("i", re.compile(r"https://imdb-video\.media-imdb\.com/(?:mc/)?(vi\d{5,12})/[\w.-]+\.mp4\?[\w=&~.%-]+")),
    ("p", re.compile(r"https://video\.internetvideoarchive\.net/video\.mp4\?[\w=&.%-]+")),
    ("m", re.compile(r"https://trailers\.mubicdn\.net/[\w./-]+\.mp4")),
)
# Least width; the seconds of a whole trailer, and what is taken when there is no longer one; megabits a second at most.
WIDE, WHOLE, SHORTEST, LONGEST, HEAVY = 1800, 75, 45, 240, 26
# Days what was heard is kept when nobody has the video.
KEPT = 45
# Times a trailer that does not come back whole is sent to be translated, on different days.
TRIES = 3
# How sure the model must be: of the whole, of one line. Fewer lines than this are not a talk.
SURE, UNSURE, LEAST = 0.75, 0.5, 4
# Seconds one trailer may take to be listened to (a minute as a rule), and times it may take longer before it is given up.
LIMIT, LATE = 300, 2
# Goes up when what was heard, or translated, is to be done anew.
EAR, HAND = 1, 1
# What a speech model writes where there is only music.
MADE_UP = re.compile(r"thank(s| you)( so much| very much)? for watching|(sub|cap)tit?(les?|ion(s|ed)?) by|amara\.org|subscribe|transcri(bed|ption) by|please like"
                     r"|sous-titr|untertitel|sottotitol|subt[ií]tul|legendas? |napisy|undertekst|undertext|субтитр|titlovi|altyaz[ıi]|izledi[ğg]iniz i[çc]in"
                     r"|(gracias|obrigad[oa]) por (ver|assistir)|merci d'avoir regard|字幕|자막|시청해|ご視聴|谢谢观看|感謝觀看|订阅|訂閱|구독", re.I)
THANKS = re.compile(r"(thank you|thanks|bye|okay|you|oh)[.!]*", re.I)
MODELS = ("gemini-3.1-flash-lite", "gemini-flash-lite-latest")
MAX_CALLS, AT_ONCE = int(os.environ.get("GEMINI_TRAILER_CALLS", "60")), 4


def fetch(url, first=0):
    """The answer of [url]; of a file only its [first] bytes, with how long it is."""
    req = urllib.request.Request(url, headers={**UA, **({"Range": f"bytes=0-{first - 1}"} if first else {})})
    with urllib.request.urlopen(req, timeout=25) as r:
        if not first:
            return r.read()
        size = re.search(r"/(\d+)$", r.headers.get("Content-Range") or "")
        return r.read(first), int(size.group(1)) if size else 0


def named(address):
    """The video's own name, the same one tomorrow; "" when the app would not take the address."""
    for site, shape in SITES:
        m = shape.fullmatch(address or "")
        if not m:
            continue
        if site == "i":
            return m.group(1)
        if site == "p":
            o = re.search(r"[?&]publishedid=(\d+)", address)
            return "p" + o.group(1) if o else ""
        return site + hashlib.sha1(urllib.parse.urlsplit(address).path.encode()).hexdigest()[:12]
    return ""


def offered(film, get=fetch):
    """The addresses Trailerio has for the title, the sites in our order; [] when it has none. Raises when it does not answer."""
    try:
        o = json.loads(get(ASK.format("series" if film.get("type") == "tv" else "movie", film["imdb_id"])))
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return []
        raise
    links = [l for l in (o.get("meta") or {}).get("links") or [] if isinstance(l, dict)]
    all_ = list(dict.fromkeys(l["trailers"] for l in links if isinstance(l.get("trailers"), str) and "1080p" in str(l.get("provider"))
                              and named(l["trailers"])))
    place = {s: n for n, (s, _) in enumerate(SITES)}
    return sorted(all_, key=lambda u: next(place[s] for s, shape in SITES if shape.fullmatch(u)))


def read(head, size):
    """{"w", "s", "m"}: the width, the seconds and the megabits a second, of what stands at an MP4 file's start; None when it does not say."""
    i, v = head.find(b"mvhd"), head.find(b"avc1", max(0, head.find(b"stsd")))
    if i < 0 or v < 0 or len(head) < max(i + 36, v + 32):
        return None
    scale, long = struct.unpack(">IQ", head[i + 24:i + 36]) if head[i + 4] else struct.unpack(">II", head[i + 16:i + 24])
    if not scale or not long:
        return None
    return {"w": struct.unpack(">H", head[v + 28:v + 30])[0], "s": round(long / scale, 1), "m": round(size * 8 / (long / scale) / 1e6, 1)}


def fits(r):
    return bool(r) and r["w"] >= WIDE and SHORTEST <= r["s"] <= LONGEST and r["m"] <= HEAVY


def best(addresses, get=fetch):
    """The first whole one that opens, else the longest of the shorter ones; None without any."""
    short = None
    for u in addresses:
        try:
            r = read(*get(u, 300_000))
        except (OSError, ValueError, struct.error):
            continue
        if not fits(r):
            continue
        if r["s"] >= WHOLE:
            return {"u": u, "k": named(u), "s": r["s"]}
        if not short or r["s"] > short["s"]:
            short = {"u": u, "k": named(u), "s": r["s"]}
    return short


def dubbed(film):
    return any("dubla" in t["n"].lower() and "altyaz" not in t["n"].lower() for t in film.get("trailers") or [])


def titles(d):
    """Every film and series in the list with an IMDb number, wherever it stands, with a trailer or not."""
    if isinstance(d, dict):
        if d.get("type") in ("movie", "tv") and d.get("title") and re.fullmatch(r"tt\d{7,10}", str(d.get("imdb_id") or "")):
            yield d
        for v in d.values():
            yield from titles(v)
    elif isinstance(d, list):
        for v in d:
            yield from titles(v)


def films(d):
    out = {}
    for x in titles(d):
        out.setdefault(x["imdb_id"], []).append(x)
    return out


def useless(h, x):
    """It was listened to, and nothing said in it could be written down, or a title of ours speaks another language there: another of its trailers may do."""
    return bool(h) and (h.get("late", 0) >= LATE or h.get("v") == EAR and h["l"] != "tr" and (not h["t"] or turkish_made(x)))


def find(d, memory, heard, today, get=fetch):
    """What each title's trailer is, into [memory]; every one is opened anew before it is handed out."""
    all_ = films(d)
    for i in [i for i in memory if i not in all_]:
        del memory[i]

    def one(i):
        if any(dubbed(x) for x in all_[i]):
            return i, None
        kept = memory.get(i) or {}
        # IMDb's address is good for a day, the others' stay.
        stays = bool(kept.get("u")) and not kept["k"].startswith("vi") and not useless(heard.get(kept["k"]), all_[i][0])
        try:
            now = [u for u in offered(all_[i][0], get) if not useless(heard.get(named(u)), all_[i][0])]
        except Exception as e:
            print("  sorulamadı:", all_[i][0]["title"], str(e)[:60])
            return i, kept if stays and best([kept["u"]], get) else None
        # The one that was listened to stays, as long as it is offered: a title's newer trailer takes its place there.
        same = [u for u in now if named(u) == kept.get("k")]
        return i, {"day": today.isoformat(), **(best(same, get) or best(now, get) or {})}
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for i, it in pool.map(one, list(all_)):
            memory.pop(i, None)
            if it is not None:
                memory[i] = it
    # What was heard outlives a day on which nobody answered, and a title that comes back to the list.
    alive = {m.get("k") for m in memory.values()}
    old = (today - datetime.timedelta(days=KEPT)).isoformat()
    for k, h in list(heard.items()):
        if k in alive:
            h.pop("gone", None)
        elif h.setdefault("gone", today.isoformat()) < old:
            del heard[k]
    print(f"{len(all_)} yapımın {sum('u' in m for m in memory.values())} tanesinde net fragman var")


# ---------- What is said ----------

END = re.compile(r"(?<!\b[A-Z])(?<!\bMr)(?<!\bMs)(?<!\bDr)(?<!\bMrs)(?<!\bSt)[.?!…。？！][\"'”’]?$")


CJK = re.compile("[\u3040-\u30ff\u4e00-\u9fff]")


def sentences(words):
    """[[from, to, text, how sure]] in ms, of [words] [(from, to, text, how sure)] in seconds: a line for each sentence, and where the speaker waits."""
    out, row = [], []

    def end(n):
        """The first [n] words are a line."""
        some, row[:] = row[:n], row[n:]
        text = "".join(w[2] for w in some).strip()
        if any(c.isalpha() for c in text):
            a = round(some[0][0] * 1000)
            out.append([a, max(round(some[-1][1] * 1000), a + 300), text, sum(w[3] for w in some) / len(some)])

    for w in words:
        if row and w[0] - row[-1][1] > 0.9:
            # A word or two left hanging: the model puts a sentence's first word before the wait it comes after.
            if len(row) <= 2 and row[-1][2].strip()[-1:].isalpha():
                row[:] = [(w[0], w[0], *x[2:]) for x in row]
            else:
                end(len(row))
        row.append(w)
        text = "".join(x[2] for x in row)
        if END.search(w[2].strip()):
            end(len(row))
        elif len(text) > (40 if CJK.search(text) else 95) and len(row) > 8:
            # Too long to read: cut at its longest wait, a comma's first.
            end(max(range(4, len(row) - 2), key=lambda n: row[n][0] - row[n - 1][1] + (0.5 if row[n - 1][2].strip()[-1:] in ",;:、，" else 0)))
    if row:
        end(len(row))
    return out


def chosen(told, language):
    """{"l", "t"} of what the model heard; "t" is empty when it is not to be shown."""
    good, last = [], ""
    for a, b, said, sure in sentences([(w.start, w.end, w.word, w.probability) for t in told for w in t.words or []]):
        # The same words over and over, or thanks to those who watch: it heard music.
        if sure >= UNSURE and said != last and not MADE_UP.search(said) and not (sure < SURE and THANKS.fullmatch(said)):
            good.append((a, b, said, sure))
        last = said
    if len(good) < LEAST or sum(s * len(t) for _, _, t, s in good) / sum(len(t) for _, _, t, _ in good) < SURE:
        good = []
    return {"v": EAR, "l": language, "t": [[a, b, t] for a, b, t, _ in good]}


def names(x):
    """Told to the model beforehand: how the title and its people are written, and (by its full stops) that sentences end."""
    roles = [r for c in x.get("cast") or [] for r in [re.sub(r"\(.*?\)", "", c.get("role") or "").split("/")[0].strip()] if r]
    return f'{x.get("original_title") or x["title"]}. {", ".join(roles[:8])}.'


def loudness(report):
    m = re.findall(r"^\s*I:\s+(-?[\d.]+) LUFS", report, re.M)
    return float(m[-1]) if m and -60 < float(m[-1]) < 0 else None


def listen(model, x, address, get=fetch):
    import numpy
    done = subprocess.run(["ffmpeg", "-hide_banner", "-nostats", "-i", "pipe:0", "-map", "0:a:0", "-af", "ebur128", "-f", "null", "-",
                           "-map", "0:a:0", "-ac", "1", "-ar", "16000", "-f", "s16le", "pipe:1"], input=get(address), capture_output=True, timeout=180)
    sound = numpy.frombuffer(done.stdout, dtype=numpy.int16).astype(numpy.float32) / 32768
    if not len(sound):
        return {"v": EAR, "l": "", "t": []}
    # Never with its speech filter: that takes words over music for music (30 Aralık: 8 of "The Odyssey"s 26 lines were left).
    told, info = model.transcribe(sound, beam_size=5, word_timestamps=True, condition_on_previous_text=False, language_detection_segments=4,
                                  hallucination_silence_threshold=2, hotwords=names(x))
    out = chosen(list(told), info.language)
    lu = loudness(done.stderr.decode("utf-8", "replace"))
    return {**out, **({"lu": lu} if lu is not None else {})}


def turkish_made(x):
    return (x.get("countries") or []) == ["TR"]


def real(x, a, b, said):
    """Someone may have said this: not what is written under others' films, nor the names it was told ([names]) over and over, nor in no time."""
    roles = [r for r in re.split(r"[.,] ?", names(x).lower()) if r]
    parts = [p for p in re.split(r"[.,] ?", said.lower()) if p]
    told = len(parts) > 2 and len(set(parts)) > 1 and all(any(r.startswith(p) for r in roles) for p in parts)
    return not MADE_UP.search(said) and not told and len(said) * 1000 <= 45 * (b - a)


def shown(x, h):
    """The lines of [h] for the TV: [[from, to, Turkish]]."""
    return [[a, b, t] for (a, b, said), t in zip(h["t"], h["tr"]) if t and real(x, a, b, said)]


def ready(x, h):
    """"d": it speaks Turkish; "l": its lines are there in Turkish; "" for neither."""
    if not h or h.get("v") != EAR:
        return ""
    if h["l"] == "tr":
        return "d" if turkish_made(x) else ""
    # A title of ours dubbed for abroad (Hindi, on IMDb) is not what is watched here.
    return "l" if not turkish_made(x) and h.get("tr") and h.get("hv") == HAND and len(shown(x, h)) >= LEAST else ""


def settle(d, memory, heard, words):
    """Writes `net` into the list, and the lines the TV reads into [words]."""
    count = {"d": 0, "l": 0}
    used = {}
    all_ = films(d)
    for i, xs in all_.items():
        m = memory.get(i) or {}
        h = heard.get(m.get("k")) if "u" in m else None
        how = ready(xs[0], h)
        for x in xs:
            x.pop("net", None)
            if how:
                x["net"] = {"u": m["u"], "k": m["k"], **({"d": 1} if how == "d" else {"l": "tr"}), **({"lu": h["lu"]} if "lu" in h else {})}
        if how:
            count[how] += 1
        if how == "l":
            used[m["k"]] = {"e": shown(xs[0], h), **({} if h["l"] == "en" else {"h": 1})}
    words.clear()
    words.update(used)
    print(f"LeXia'nın oynatıcısında: {count['l']} altyazılı, {count['d']} Türkçe konuşan; {len(all_)} yapım")


def to_hear(d, memory, heard):
    """[(title, address, video)] nobody listened to yet, the list's own order; those that took too long once at the end."""
    out = {}
    for i, xs in films(d).items():
        m = memory.get(i) or {}
        h = heard.get(m.get("k")) or {}
        if "u" in m and h.get("v") != EAR and h.get("late", 0) < LATE:
            out.setdefault(m["k"], (xs[0], m["u"], m["k"]))
    return sorted(out.values(), key=lambda t: (heard.get(t[2]) or {}).get("late", 0))


def ear(folder, line):
    """The listener's own process: the model, and whatever [line] asks it."""
    from faster_whisper import WhisperModel
    model = WhisperModel(folder, device="cpu", compute_type="int8", cpu_threads=os.cpu_count() or 2)
    while True:
        x, u = line.recv()
        try:
            line.send(listen(model, x, u))
        except Exception as e:
            line.send(str(e)[:80] or type(e).__name__)


class Ear:
    """Listens in a process of its own: one trailer that never ends (30 Aralık: it kept nine others waiting) is cut off."""

    def __init__(self, folder, limit=LIMIT, work=ear):
        self.folder, self.limit, self.work, self.process = folder, limit, work, None

    def __call__(self, x, u):
        if not self.process:
            self.line, there = multiprocessing.Pipe()
            self.process = multiprocessing.Process(target=self.work, args=(self.folder, there), daemon=True)
            self.process.start()
        self.line.send((x, u))
        if not self.line.poll(self.limit):
            self.process.kill()
            self.process = None
            raise TimeoutError("çok uzun sürdü")
        out = self.line.recv()
        if isinstance(out, str):
            raise ValueError(out)
        return out


def hear(d, memory, heard, minutes, listen, part=(0, 1), save=lambda: None):
    """[part]: (2, 10): the third of ten that share the work."""
    end, n = time.time() + minutes * 60, 0
    for x, u, k in to_hear(d, memory, heard)[part[0]::part[1]]:
        if time.time() > end:
            break
        try:
            heard[k] = listen(x, u)
            n += 1
            print(f'  {x["title"]}: {heard[k]["l"]}, {len(heard[k]["t"])} satır', flush=True)
        except Exception as e:
            print("  dinlenemedi:", x["title"], str(e)[:80], flush=True)
            if isinstance(e, TimeoutError):
                heard[k] = {"late": (heard.get(k) or {}).get("late", 0) + 1}
        if n % 5 == 0:
            save()
    print(f"{n} fragman dinlendi, {len(to_hear(d, memory, heard))} kaldı")


# ---------- Into Turkish ----------

PROMPT = """Sen film ve dizi fragmanlarına Türkçe altyazı yazan usta bir çevirmensin. Sana JSON listesi halinde fragmanlar veriliyor: her birinin adı, konusu ve numaralı konuşma satırları ("lines": n numarası, t sözü).
Satırlar kulaktan yazıldı; birkaç sözcük yanlış duyulmuş olabilir.
Her fragman için aynı "id" ile "lines" döndür: her satır için aynı "n" ve "t" olarak Türkçesi. Hiçbir numarayı atlama.
Kurallar:
- Doğal, akıcı, sinemadaki gibi Türkçe; sözcük sözcük çeviri değil. Kısa tut: satır ekranda okunacak.
- Cümle birkaç satıra bölünmüşse her satıra kendi parçasını yaz, satırları birleştirme.
- Aynı kişilere aynı hitap: "sen" ya da "siz", fragman boyunca tutarlı.
- Kişi, yer ve film adlarını çevirme. Filmin adı geçerse Türkiye'deki adını ("title") yaz.
- Yanlış duyulduğu belli olan yeri konudan ve çevresindeki satırlardan düzelt. Hiç anlam çıkmıyorsa o satırın "t"si boş olsun; uydurma.
- Bütün satır BÜYÜK HARF olmasın. Tırnak, not, açıklama ekleme."""
SCHEMA = {"type": "ARRAY", "items": {"type": "OBJECT", "properties": {
    "id": {"type": "STRING"}, "lines": {"type": "ARRAY", "items": {"type": "OBJECT", "properties": {"n": {"type": "INTEGER"}, "t": {"type": "STRING"}},
                                                                   "required": ["n", "t"]}}}, "required": ["id", "lines"]}}


class Enough(Exception):
    """Gemini said no more today, or cannot be used."""


def gemini(rows):
    key = os.environ.get("GEMINI_KEY", "").strip()
    if not key:
        raise Enough("anahtar yok")
    body = json.dumps({
        "systemInstruction": {"parts": [{"text": PROMPT}]},
        "contents": [{"role": "user", "parts": [{"text": json.dumps(rows, ensure_ascii=False)}]}],
        "generationConfig": {"temperature": 0.3, "responseMimeType": "application/json", "responseSchema": SCHEMA},
    }).encode("utf-8")
    for model in MODELS:
        req = urllib.request.Request(f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
                                     data=body, headers={"Content-Type": "application/json", "x-goog-api-key": key})
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                answer = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code == 404:
                continue
            if e.code in (400, 401, 403, 429):
                raise Enough(f"Gemini {e.code}")
            raise
        text = "".join(p.get("text", "") for c in answer.get("candidates") or [] for p in (c.get("content") or {}).get("parts") or [])
        return json.loads(text) if text else []
    raise Enough("model yok")


def good(said, turkish):
    """[turkish] [{"n", "t"}] of [said], line for line, as it may stand on the screen; None when it is not."""
    if not isinstance(turkish, list):
        return None
    by = {o["n"]: o["t"] for o in turkish if isinstance(o, dict) and isinstance(o.get("n"), int) and isinstance(o.get("t"), str)}
    out = [re.sub(r"\s+", " ", by.get(n, "")).strip() for n in range(1, len(said) + 1)]
    for n, (a, t) in enumerate(zip(said, out)):
        if not any(c.isalpha() for c in t) or len(t) > 60 + 3 * len(a):
            out[n] = ""
    left = [(a, t) for a, t in zip(said, out) if t]
    # Too much was not understood, or it came back as it went.
    if len(left) < LEAST or len(left) * 10 < len(said) * 8:
        return None
    if sum(a.lower() == t.lower() for a, t in left if len(a.split()) > 2) * 4 > len(left):
        return None
    return out


def say(d, memory, heard, minutes=20, ask=gemini, pause=4.5, save=lambda: None):
    """The Turkish lines of what was heard; one that does not come back whole is asked once more, by itself."""
    due = {}
    for i, xs in films(d).items():
        m = memory.get(i) or {}
        h = heard.get(m.get("k")) if "u" in m else None
        if h and h.get("v") == EAR and h["t"] and h["l"] != "tr" and h.get("hv") != HAND and h.get("no", 0) < TRIES:
            due.setdefault(m["k"], (xs[0], h))
    row = lambda k: {"id": k, "title": due[k][0]["title"], "original_title": due[k][0].get("original_title") or "",
                     "story": (due[k][0].get("overview") or "")[:400], "language": due[k][1]["l"],
                     "lines": [{"n": n, "t": t} for n, (_, _, t) in enumerate(due[k][1]["t"], 1)]}
    end, calls, n, over = time.time() + minutes * 60, 0, 0, False

    def one(some):
        """What came for [some] and how long it took; None when nothing may be asked any more."""
        nonlocal over
        if over or time.time() > end:
            return some, None, 0
        t = time.time()
        try:
            return some, {o.get("id"): o.get("lines") for o in ask([row(k) for k in some]) if isinstance(o, dict)}, time.time() - t
        except Enough as e:
            over = True
            print("Çeviri durdu:", e, flush=True)
            return some, None, 0
        except Exception as e:
            print("Çeviri cevabı okunamadı:", str(e)[:80], flush=True)
            return some, {}, time.time() - t

    def paced(all_):
        # The free key's own pace: one question every few seconds, three on their way at most.
        with concurrent.futures.ThreadPoolExecutor(3) as pool:
            waiting = []
            for some in all_:
                waiting.append(pool.submit(one, some))
                time.sleep(pause)
                while waiting and (waiting[0].done() or len(waiting) >= 3):
                    yield waiting.pop(0).result()
            for w in waiting:
                yield w.result()
    left = list(due)
    for size in (AT_ONCE, 1):
        rows = [left[a:a + size] for a in range(0, len(left), size)][:MAX_CALLS - calls]
        for some, answer, took in paced(rows):
            if answer is None:
                continue
            calls += 1
            whole = 0
            for k in some:
                tr = good([t for _, _, t in due[k][1]["t"]], answer.get(k))
                if tr:
                    due[k][1].update(tr=tr, hv=HAND)
                    due[k][1].pop("no", None)
                    left.remove(k)
                    whole += 1
                elif size == 1 and k in answer:
                    due[k][1]["no"] = due[k][1].get("no", 0) + 1
            n += whole
            print(f"  {whole}/{len(some)} çevrildi, {took:.0f} sn", flush=True)
            save()
    print(f"{n} fragmanın Türkçesi yazıldı ({calls} soru), {len(due) - n} tanesi yazılamadı")


# ---------- The job ----------

def load(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def write(path, o):
    with open(path + ".tmp", "w", encoding="utf-8") as f:
        # The two memories have a row for each, so a day's change is small in the store.
        if path in (MEMORY, HEARD):
            f.write("{" + ",\n".join(json.dumps(k) + ":" + json.dumps(o[k], ensure_ascii=False, separators=(",", ":")) for k in sorted(o)) + "}\n")
        else:
            json.dump(o, f, ensure_ascii=False, separators=(",", ":"))
    os.replace(path + ".tmp", path)


def main(what="", *more):
    d, memory, heard, words = load(PICK), load(MEMORY), load(HEARD), load(WORDS)
    keep = lambda: write(HEARD, heard)
    if what == "":
        find(d, memory, heard, datetime.date.today())
    elif what == "hear":
        n, of = map(int, (more[2] if len(more) > 2 else "0/1").split("/"))
        hear(d, memory, heard, float(more[0]), Ear(more[1]), (n, of), save=keep)
    elif what == "join":
        for f in more:
            heard.update({k: h for k, h in load(f).items() if (heard.get(k) or {}).get("v") != EAR})
    elif what == "say":
        say(d, memory, heard, float(more[0]) if more else 20, save=keep)
    settle(d, memory, heard, words)
    for path, o in ((MEMORY, memory), (HEARD, heard), (WORDS, words), (PICK, d)):
        write(path, o)
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
            f.write(f"left={len(to_hear(d, memory, heard))}\n")


if __name__ == "__main__":
    main(*sys.argv[1:])
