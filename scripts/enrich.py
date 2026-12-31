"""Fills what TMDB leaves empty in pick.json, after pick.py, once a day on GitHub.

1. Free (TMDB only, no AI): an age rating from another country, a trailer or title logo in another
   language, a readable name for a title written in another alphabet, doubled spaces.
2. Gemini (free key, GEMINI_KEY), each title once and kept in ai_cache.json: a Turkish summary and
   slogan where TMDB has none (translated from English), the name it is known by in Turkey, its
   real genres, mood, topics and a short family note. Fifteen titles a request, at most MAX_CALLS
   requests a day; without a key or once Gemini says "enough", the step just stops.
3. Gemini looks (same key): for the main lists' titles, a few textless TMDB backdrops and which of the
   title's own genres each one shows ("looks"); the TV shows the one nearest the owner's taste, as
   Netflix's per-member artwork. Once per title, kept in ai_cache.json, at most MAX_LOOK_CALLS a day.

Writes pick.json back (the filled fields) and ai.json (what the TV reads next to pick.json).
"""
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import pick  # noqa: E402  (its TMDB helpers)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PICK = os.path.join(ROOT, "pick.json")
CACHE = os.path.join(ROOT, "ai_cache.json")
OUT = os.path.join(ROOT, "ai.json")

KEY = os.environ.get("GEMINI_KEY", "").strip()
# The small, free Flash-Lite; the "latest" name only if that one is gone.
MODELS = ("gemini-3.1-flash-lite", "gemini-flash-lite-latest")
MAX_CALLS = int(os.environ.get("GEMINI_MAX_CALLS", "40"))
BATCH = 15
KEEP_DAYS = 90

GENRES = ["Aksiyon", "Macera", "Animasyon", "Anime", "Komedi", "Suç", "Belgesel", "Dram", "Aile",
          "Fantastik", "Tarih", "Korku", "Müzik", "Gizem", "Romantik", "Bilim Kurgu", "Gerilim",
          "Savaş", "Western", "Biyografi", "Spor", "Yarışma", "Gerçeklik"]
MOODS = ["karanlık", "hafif", "gerilimli", "duygusal", "eğlenceli", "düşündürücü", "romantik",
         "yavaş tempolu", "hızlı tempolu", "umut verici", "ürkütücü", "aileyle izlenir"]
TOPICS = ["soygun", "zaman yolculuğu", "gerçek hikâye", "uzay", "hayatta kalma", "mahkeme", "intikam",
          "aile", "savaş", "dedektif", "distopya", "yapay zekâ", "süper kahraman", "büyüme hikâyesi",
          "seri katil", "casusluk", "spor", "müzik", "yol hikâyesi", "okul", "hapishane", "doğaüstü",
          "zombi", "felaket", "siyaset", "mafya", "dönem", "aşk", "dostluk", "macera", "mizah", "doğa"]
FAMILY = ["uygun", "dikkat", "uygun değil"]

# Lists whose titles are worth a question, in order (similar films inside them are not asked).
LISTS = ("picks", "top10", "top10tv", "platforms", "local", "cinema", "digital", "soon", "platform_soon", "netflix")


def items(d):
    """Every title dict in pick.json, the main lists first, then the genre shelves; no similars."""
    for name in LISTS:
        for x in d.get(name) or []:
            if isinstance(x, dict) and x.get("id"):
                yield x
    for g in d.get("genres") or []:
        for x in (g.get("films") or []) if isinstance(g, dict) else []:
            if isinstance(x, dict) and x.get("id"):
                yield x


def kid(x):
    return f'{"tv" if x.get("type") == "tv" else "movie"}:{x["id"]}'


# ---------- 1. Free fixes from TMDB ----------

LATIN = re.compile(r"[A-Za-zÇĞİÖŞÜçğıöşüÂâÎîÛû]")


def readable(title):
    """Written mostly in Latin letters (Turkish included): "เพลิงพระนาง" is not."""
    letters = [ch for ch in title if ch.isalpha()]
    return bool(letters) and sum(1 for ch in letters if LATIN.match(ch)) >= len(letters) * 0.6


def other_cert(d, kind):
    """Another country's age rating when Turkey and the US have none."""
    rows = []
    if kind == "movie":
        for r in (d.get("release_dates") or {}).get("results") or []:
            for x in r.get("release_dates") or []:
                if x.get("certification"):
                    rows.append((r.get("iso_3166_1"), x["certification"]))
    else:
        rows = [(r.get("iso_3166_1"), r.get("rating")) for r in (d.get("content_ratings") or {}).get("results") or []
                if r.get("rating")]
    for country in ("GB", "DE", "FR", "NL", "ES", "IT", "BR", "KR", "AU", "CA"):
        for c, v in rows:
            if c != country:
                continue
            v = str(v).strip().upper()
            if country == "GB" and v in ("U", "UC"):
                return "Genel"
            if country == "GB" and v == "PG":
                return "7+"
            band = pick.age_band(v.replace("A", ""))
            if band:
                return band
    return ""


def any_trailer(x, kind, own=""):
    """A YouTube trailer in the film's own language, [own] (pick.py looked only at Turkish and English)."""
    try:
        # Not only English: an Italian or Korean film often has only its own (17 Aralık).
        res = pick.tmdb(f'{kind}/{x["id"]}/videos',
                        include_video_language="en,null,it,ko,es,ja,fr,de,hi,pt,zh,da,sv,no,pl")["results"]
    except Exception:
        return []
    out = []
    # Another country's is not the film's own (29 Aralık: an Italian page's one of a Turkish series).
    if own:
        res = [v for v in res if (v.get("iso_639_1") or "en") in ("en", "tr", own, "xx")]
    res = [v for v in res if not pick.other_tongue(v, own, (x.get("title"), x.get("original_title")))]
    res = [v for v in res if v.get("official")] or res
    for t in ("Trailer", "Teaser"):
        for v in res:
            if v.get("site") == "YouTube" and v.get("type") == t and v.get("key"):
                out.append({"k": v["key"], "n": pick.video_label(v, "tr" if v.get("iso_639_1") == "tr" else "en")})
    return pick.numbered(out[:2])


def free_fixes(d):
    fixed = 0
    seen = set()
    for x in items(d):
        k = kid(x)
        kind = k.split(":")[0]
        title = re.sub(r"\s{2,}", " ", (x.get("title") or "").strip())
        if title != x.get("title"):
            x["title"] = title
            fixed += 1
        need = (not x.get("cert") or not x.get("trailer") or not x.get("logo") or not readable(title))
        if not need or k in seen:
            continue
        seen.add(k)
        try:
            extra = "release_dates" if kind == "movie" else "content_ratings"
            dd = pick.tmdb(f'{kind}/{x["id"]}', language="en-US", append_to_response=extra)
        except Exception:
            continue
        if not x.get("cert"):
            c = other_cert(dd, kind)
            if c:
                x["cert"] = c
                fixed += 1
        if not x.get("trailer"):
            t = any_trailer(x, kind, dd.get("original_language") or "")
            if t:
                x["trailer"], x["trailers"] = t[0]["k"], t
                fixed += 1
        if (x.get("logo") or "").rsplit(".", 1)[0] in pick.WRONG_LOGOS:
            x["logo"] = ""
        if not x.get("logo"):
            try:
                logos = pick.tmdb(f'{kind}/{x["id"]}/images').get("logos", [])
            except Exception:
                logos = []
            turkish = (dd.get("original_language") or "") == "tr"
            path = pick.choose_logo(logos, turkish, dd.get("original_language") or "", pick.in_english(x, dd))
            if path:
                x["logo"] = path
                pick.tell_width(x)
                fixed += 1
        if not readable(title):
            en = (dd.get("name") if kind == "tv" else dd.get("title")) or ""
            orig = x.get("original_title") or ""
            better = next((t for t in (en, orig) if t and readable(t)), "")
            if better:
                x["title"] = better
                fixed += 1
    # Similar films carry the same names: a fixed title is fixed there too.
    names = {kid(x): x["title"] for x in items(d)}
    for x in items(d):
        for s in x.get("similar") or []:
            if isinstance(s, dict) and s.get("id") and kid(s) in names:
                s["title"] = names[kid(s)]
    return fixed


# ---------- 2. Gemini ----------

PROMPT = """Sen bir Türk film ve dizi editörüsün. Sana JSON listesi halinde yapımlar veriliyor.
Her yapım için şunları döndür (aynı sırayla, aynı "id" ile):
- "tr_title": Yapım Türkiye'de başka bir Türkçe adla biliniyorsa o ad; emin değilsen ya da verilen ad zaten doğruysa boş bırak. Verilen adda yazım hatası varsa ("Dı$ı" gibi) düzeltilmiş adı yaz.
- "overview": Yalnızca "need_overview" true ise: İngilizce özetin akıcı, doğal Türkçe çevirisi (en çok 3 cümle, sürprizi bozma). Değilse boş.
- "tagline": Yalnızca "need_tagline" true ise: İngilizce sloganın kısa, etkileyici Türkçe karşılığı. Değilse boş.
- "genres": En fazla 3 tür, yalnızca şu listeden: {genres}. "Anime" yalnızca Japon çizgi dizileri/filmleri için.
- "moods": En fazla 3, yalnızca şu listeden: {moods}.
- "topics": En fazla 3, yalnızca şu listeden: {topics}.
- "family": Aile ile izlenebilirlik: "uygun", "dikkat" ya da "uygun değil".
- "family_note": "family" uygun değilse kısa neden (en çok 4 kelime, ör. "Korkutucu sahneler var", "Şiddet yoğun", "Cinsellik içerir"); uygunsa boş.
Bilmediğin bir yapımda uydurma: listelerden yalnızca özete göre emin olduklarını seç."""

SCHEMA = {
    "type": "ARRAY",
    "items": {
        "type": "OBJECT",
        "properties": {
            "id": {"type": "STRING"},
            "tr_title": {"type": "STRING"},
            "overview": {"type": "STRING"},
            "tagline": {"type": "STRING"},
            "genres": {"type": "ARRAY", "items": {"type": "STRING"}},
            "moods": {"type": "ARRAY", "items": {"type": "STRING"}},
            "topics": {"type": "ARRAY", "items": {"type": "STRING"}},
            "family": {"type": "STRING"},
            "family_note": {"type": "STRING"},
        },
        "required": ["id", "tr_title", "overview", "tagline", "genres", "moods", "topics", "family", "family_note"],
    },
}


class Enough(Exception):
    """Gemini said no more today (limit) or cannot be used (key, model)."""


calls = 0


def gemini(rows, prompt=None, schema=None):
    global calls
    if calls >= MAX_CALLS:
        raise Enough("günlük tavan")
    body = json.dumps({
        "systemInstruction": {"parts": [{"text": prompt or PROMPT.format(
            genres=", ".join(GENRES), moods=", ".join(MOODS), topics=", ".join(TOPICS))}]},
        "contents": [{"role": "user", "parts": [{"text": json.dumps(rows, ensure_ascii=False)}]}],
        "generationConfig": {
            "temperature": 0.2,
            "responseMimeType": "application/json",
            "responseSchema": schema or SCHEMA,
            "thinkingConfig": {"thinkingLevel": "minimal"},
        },
    }).encode("utf-8")
    for model in MODELS:
        req = urllib.request.Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            data=body, headers={"Content-Type": "application/json", "x-goog-api-key": KEY})
        calls += 1
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                answer = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code == 404:
                continue
            if e.code in (400, 401, 403, 429):
                try:
                    why = e.read().decode("utf-8", "replace")[:300]
                except Exception:
                    why = ""
                raise Enough(f"Gemini {e.code} {why}")
            raise
        text = "".join(p.get("text", "") for c in answer.get("candidates") or []
                       for p in (c.get("content") or {}).get("parts") or [])
        return json.loads(text) if text else []
    raise Enough("model yok")


# ---------- 3. Looks: which backdrop shows which genre ----------

LOOK_LISTS = ("picks", "top10", "top10tv", "cinema", "local", "digital")
MAX_LOOK_CALLS = int(os.environ.get("GEMINI_LOOK_CALLS", "24"))
# The free key also has a limit per minute: questions go LOOK_GAP seconds apart, and a passing refusal
# (429 per minute, 5xx) is waited out LOOK_WAIT seconds, at most LOOK_WAITS times a day.
LOOK_GAP = 6
LOOK_WAIT = 65
LOOK_WAITS = 3
LOOK_IMAGES = 4
LOOK_PROMPT = (
    "Sana bir filmin ya da dizinin birkaç sahne görseli (sırayla 0, 1, 2…) ve türleri veriliyor. "
    "Her görsel için, bu türlerden hangisini en açık gösterdiğini yaz (örneğin patlama, kovalamaca: "
    "Aksiyon; iki kişinin yakın, sıcak anı: Romantik; korkutucu, karanlık an: Korku). Yalnızca "
    "verilen türlerden birini, birebir yazılışıyla seç. Görsel hiçbir türü belirgin göstermiyorsa, "
    "üzerinde yazı, logo ya da filigran varsa veya bulanıksa g boş olsun. Emin değilsen boş bırak."
)
LOOK_SCHEMA = {
    "type": "ARRAY",
    "items": {
        "type": "OBJECT",
        "properties": {"i": {"type": "INTEGER"}, "g": {"type": "STRING"}},
        "required": ["i", "g"],
    },
}
look_calls = 0
look_waits = 0
nap = time.sleep


def look_key(x):
    return "look:" + kid(x)


def look_items(d):
    """The main rows' titles once each (their backdrops are the big home pictures)."""
    seen = set()
    for name in LOOK_LISTS:
        for x in d.get(name) or []:
            if isinstance(x, dict) and x.get("id") and x.get("backdrop") and len(x.get("genres") or []) >= 2:
                k = kid(x)
                if k not in seen:
                    seen.add(k)
                    yield x


def look_paths(x):
    """The title's own backdrop first, then TMDB's best rated textless wide ones, LOOK_IMAGES at most."""
    kind = "tv" if x.get("type") == "tv" else "movie"
    shots = pick.tmdb(f'{kind}/{x["id"]}/images', include_image_language="null").get("backdrops") or []
    good = [b for b in shots if b.get("file_path") and (b.get("width") or 0) >= 1280
            and 1.6 <= (b.get("aspect_ratio") or 0) <= 1.9]
    good.sort(key=lambda b: (-(b.get("vote_average") or 0), -(b.get("vote_count") or 0)))
    paths = [x["backdrop"]] + [b["file_path"] for b in good]
    return list(dict.fromkeys(paths))[:LOOK_IMAGES]


def image_bytes(path):
    """A small copy is enough to tell what a picture shows."""
    return pick.fetch(f"https://image.tmdb.org/t/p/w300{path}")


def passing(code, why):
    """A refusal worth waiting out: too many a minute or a busy server, not the day's allowance."""
    return code >= 500 or (code == 429 and "PerDay" not in why)


def gemini_looks(parts):
    """One question with pictures; a passing refusal is waited out and asked again."""
    global look_waits
    while True:
        if look_calls:
            nap(LOOK_GAP)
        try:
            return ask_pictures(parts)
        except urllib.error.HTTPError as e:
            try:
                why = e.read().decode("utf-8", "replace")
            except Exception:
                why = ""
            if passing(e.code, why) and look_waits < LOOK_WAITS:
                look_waits += 1
                nap(LOOK_WAIT)
                continue
            if e.code in (400, 401, 403, 429):
                raise Enough(f"Gemini {e.code} {why[:300]}")
            raise


def ask_pictures(parts):
    """The request itself, with the same models as [gemini]."""
    global look_calls
    if look_calls >= MAX_LOOK_CALLS:
        raise Enough("görsel tavanı")
    body = json.dumps({
        "systemInstruction": {"parts": [{"text": LOOK_PROMPT}]},
        "contents": [{"role": "user", "parts": parts}],
        "generationConfig": {
            "temperature": 0.1,
            "responseMimeType": "application/json",
            "responseSchema": LOOK_SCHEMA,
            "thinkingConfig": {"thinkingLevel": "minimal"},
        },
    }).encode("utf-8")
    for model in MODELS:
        req = urllib.request.Request(
            f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
            data=body, headers={"Content-Type": "application/json", "x-goog-api-key": KEY})
        look_calls += 1
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                answer = json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            if e.code == 404:
                continue
            raise
        text = "".join(p.get("text", "") for c in answer.get("candidates") or []
                       for p in (c.get("content") or {}).get("parts") or [])
        return json.loads(text) if text else []
    raise Enough("model yok")


def looks_of(answers, paths, genres):
    """[path, genre] pairs, one picture per genre, only the title's own genres; none if all show one."""
    out, used = [], set()
    for a in answers if isinstance(answers, list) else []:
        if not isinstance(a, dict):
            continue
        i, g = a.get("i"), str(a.get("g") or "").strip()
        if not isinstance(i, int) or isinstance(i, bool) or not 0 <= i < len(paths) or g not in genres or g in used:
            continue
        used.add(g)
        out.append([paths[i], g])
    # One genre alone gives nothing to choose between.
    return out if len(out) >= 2 else []


def ask_looks(d, cache, today):
    """Asks about the titles whose pictures were not looked at yet, a picture question each."""
    import base64
    asked = 0
    for x in look_items(d):
        k = look_key(x)
        c = cache.get(k)
        if c is not None:
            c["seen"] = today
            continue
        try:
            paths = look_paths(x)
            if len(paths) < 2:
                cache[k] = {"lk": [], "seen": today}
                continue
            parts = [{"text": json.dumps({"title": x.get("title", ""), "genres": x["genres"]}, ensure_ascii=False)}]
            for i, p in enumerate(paths):
                parts.append({"text": f"Görsel {i}"})
                parts.append({"inlineData": {"mimeType": "image/jpeg",
                                             "data": base64.b64encode(image_bytes(p)).decode("ascii")}})
            answers = gemini_looks(parts)
        except Enough as e:
            print("Görsel soruları durdu:", e)
            break
        except Exception as e:
            print("Görsel sorusu atlandı:", kid(x), e)
            continue
        cache[k] = {"lk": looks_of(answers, paths, x["genres"]), "seen": today}
        asked += 1
    return asked


def apply_looks(d, cache):
    """Puts each title's looks into pick.json ("looks": [{"b": path, "g": genre}])."""
    n = 0
    for name in LOOK_LISTS:
        for x in d.get(name) or []:
            if not isinstance(x, dict) or not x.get("id"):
                continue
            lk = (cache.get(look_key(x)) or {}).get("lk") or []
            if len(lk) >= 2:
                x["looks"] = [{"b": p, "g": g} for p, g in lk]
                n += 1
    return n


def clean(v, allowed, n=3):
    return [t for t in dict.fromkeys(v or []) if t in allowed][:n]


def short(s, n):
    s = re.sub(r"\s+", " ", (s or "").strip())
    return s if len(s) <= n else ""


def ask_all(d, cache, today):
    """Asks Gemini about the titles it has not seen yet, the main lists first."""
    want, order = {}, []
    for x in items(d):
        k = kid(x)
        if k in cache:
            c = cache[k]
            # A title Gemini left out is asked again only a week later, not every day.
            if not c.get("tried") or c["tried"] > (datetime.date.fromisoformat(today) - datetime.timedelta(days=7)).isoformat():
                c["seen"] = today
                continue
        if k not in want:
            want[k] = x
            order.append(k)
    if not order:
        return 0
    asked = 0
    for i in range(0, len(order), BATCH):
        rows, en = [], {}
        for k in order[i:i + BATCH]:
            x = want[k]
            kind = k.split(":")[0]
            need_o, need_t = not x.get("overview"), not x.get("tagline")
            row = {"id": k, "kind": "dizi" if kind == "tv" else "film", "title": x.get("title", ""),
                   "original_title": x.get("original_title", ""), "year": x.get("year", ""),
                   "overview_tr": (x.get("overview") or "")[:500]}
            if need_o or need_t:
                try:
                    dd = pick.tmdb(f'{kind}/{x["id"]}', language="en-US")
                except Exception:
                    dd = {}
                en[k] = dd
                if need_o and dd.get("overview"):
                    row["overview_en"] = dd["overview"][:700]
                if need_t and dd.get("tagline"):
                    row["tagline_en"] = dd["tagline"]
            row["need_overview"] = bool(row.get("overview_en"))
            row["need_tagline"] = bool(row.get("tagline_en"))
            rows.append(row)
        try:
            answers = gemini(rows)
        except Enough as e:
            print("Gemini durdu:", e)
            break
        except Exception as e:
            print("Gemini cevabı okunamadı:", e)
            continue
        sent = {r["id"]: r for r in rows}
        for a in answers if isinstance(answers, list) else []:
            k = a.get("id")
            if k not in sent:
                continue
            row = sent[k]
            tr_title = short(a.get("tr_title"), 80)
            if tr_title and tr_title.casefold() == (row["title"] or "").casefold():
                tr_title = ""
            cache[k] = {
                "t": tr_title,
                "o": short(a.get("overview"), 900) if row["need_overview"] else "",
                "s": short(a.get("tagline"), 120) if row["need_tagline"] else "",
                "g": clean(a.get("genres"), GENRES),
                "m": clean(a.get("moods"), MOODS),
                "k": clean(a.get("topics"), TOPICS),
                "f": a.get("family") if a.get("family") in FAMILY else "",
                "n": short(a.get("family_note"), 40) if a.get("family") in ("dikkat", "uygun değil") else "",
                "seen": today,
            }
            asked += 1
        # Sent but not answered: kept aside for a week so it does not use the allowance every day.
        for k in sent:
            if k not in cache or cache[k].get("tried"):
                cache[k] = {"tried": today, "seen": today}
    return asked


# ---------- 3. Morning check: does every title belong on its row? ----------

ROWS = {
    "top10": "Bu haftanın en çok izlenen filmleri (hepsi çoktan çıkmış, izlenebilir filmler olmalı; dizi olmamalı)",
    "top10tv": "Bu haftanın en çok izlenen dizileri (yayında olan diziler; film olmamalı)",
    "picks": "Günün önerileri (çıkmış, izlenebilir, beğenilen filmler ve diziler)",
    "cinema": "Şu an Türkiye'de sinemada gösterimde olan filmler",
    "local": "Yerli yapımlar (Türkiye yapımı film ve diziler)",
    "digital": "Dijital platformlara yeni gelen filmler",
    "soon": "Yakında vizyona girecek filmler (henüz çıkmamış)",
    "platform_soon": "Platformlara yakında gelecek yapımlar",
}
TOP_ROWS = ("top10", "top10tv")
TOP_SIZE = 10
OUT_ROWS = ("top10", "top10tv", "picks")  # pick.py lets nothing unreleased in; checked again here
BANDS = ["Genel", "7+", "13+", "16+", "18+"]
DOUBT_DAYS = 7  # a title taken off is asked about again after this long: a wrong answer is not for good
CHECK_BATCH = 40
CHECK_PROMPT = """Sen bir Türk film ve dizi editörüsün; bir TV ana ekranının satırlarını her sabah denetliyorsun.
Sana JSON listesi halinde yapımlar veriliyor; her birinde bulunduğu satırın anlamı ("row") var. Bugün: {today}.
Her yapım için (aynı "id" ile) şunları döndür:
- "fits": Yapım bu satıra uyuyor mu (true/false). Satırın anlamına aykırıysa false: ör. en çok izlenenlerde henüz çıkmamış film, dizi satırında film, yerli satırında yabancı yapım, yakında satırında yıllar önce çıkmış yapım.
  "kind" (film ya da dizi) kesindir: türü yüzünden false deme. "coming" varsa yapımın o sezonu ya da kendisi o gün gelecek; eski bir dizinin yeni sezonu da yakında satırına uyar.
- "sure": "fits" false ise bundan gerçekten emin misin (true/false). Bilmediğin, yeni ya da az tanınan yapımlarda false.
- "reason": "fits" false ise en çok 6 kelimelik neden; değilse boş.
- "cert": Verilen yaş sınırı açıkça düşükse (ör. korku ya da yoğun şiddet filmine "Genel") doğru bant: {bands}. Doğruysa ya da emin değilsen boş.
Uydurma: emin olmadığın her şeyde "fits" true, "cert" boş bırak."""
CHECK_SCHEMA = {
    "type": "ARRAY",
    "items": {
        "type": "OBJECT",
        "properties": {
            "id": {"type": "STRING"},
            "fits": {"type": "BOOLEAN"},
            "sure": {"type": "BOOLEAN"},
            "reason": {"type": "STRING"},
            "cert": {"type": "STRING"},
        },
        "required": ["id", "fits", "sure", "reason", "cert"],
    },
}


def turkish_day(at=None):
    """Today in Turkey: the night run is still on yesterday in UTC."""
    return ((at or datetime.datetime.now(datetime.timezone.utc)) + datetime.timedelta(hours=3)).date()


def doubted(v, today):
    """A title said not to belong, a week ago or more (or before the day was written down)."""
    cut = (datetime.date.fromisoformat(today) - datetime.timedelta(days=DOUBT_DAYS)).isoformat()
    return v.get("ok") is False and v.get("on", "") <= cut


def mistaken(row, x, why, today):
    """What Gemini said against [x] is not so: its kind and its day in "Yakında" are known from TMDB."""
    other = r"\bfilm" if kid(x).startswith("tv:") else r"\bdizi"
    return bool(re.search(other, why.casefold())) or (row == "platform_soon" and (x.get("added") or "") > today)


def coming(x):
    """"9. sezon, 2027-01-06" for a title on its way to a platform."""
    return ", ".join(([f'{x["season"]}. sezon'] if x.get("season") else []) + [x["added"]])


def check(d, cache, today, ask=True):
    """Asks Gemini whether each title belongs on its row; a yes is kept for 90 days, a no asked again after a week."""
    want = []
    for row in ROWS:
        for x in d.get(row) or []:
            if isinstance(x, dict) and x.get("id"):
                k = f"chk:{row}:{kid(x)}"
                if k in cache:
                    cache[k]["seen"] = today
                if k not in cache or doubted(cache[k], today):
                    want.append((k, row, x))
    asked = 0
    for i in range(0, len(want) if ask else 0, CHECK_BATCH):
        part = want[i:i + CHECK_BATCH]
        rows = [{**({"coming": coming(x)} if row == "platform_soon" and x.get("added") else {}),
                 "id": k, "row": ROWS[row], "kind": "dizi" if kid(x).startswith("tv:") else "film",
                 "title": x.get("title", ""), "original_title": x.get("original_title", ""),
                 "release": x.get("release", "") or x.get("year", ""), "genres": x.get("genres") or [],
                 "countries": x.get("countries") or [], "cert": x.get("cert", ""),
                 "overview": (x.get("overview") or "")[:200]} for k, row, x in part]
        try:
            answers = gemini(rows, CHECK_PROMPT.format(today=today, bands=", ".join(BANDS)), CHECK_SCHEMA)
        except Enough as e:
            print("Denetim durdu:", e)
            break
        except Exception as e:
            print("Denetim cevabı okunamadı:", e)
            continue
        sent = {k for k, _, _ in part}
        for a in answers if isinstance(answers, list) else []:
            k = a.get("id")
            if k not in sent:
                continue
            out = a.get("fits") is False and a.get("sure") is True
            cache[k] = {"ok": not out, "why": short(a.get("reason"), 60) if out else "",
                        "c": a.get("cert") if a.get("cert") in BANDS else "", "seen": today, "on": today}
            asked += 1
    return asked


def take_reserves(d):
    """Puts pick.py's spare titles behind their Top 10, so they are fixed and checked like the rest."""
    for row in TOP_ROWS:
        more = d.pop(row + "_more", None) or []
        have = {kid(x) for x in d.get(row) or []}
        d[row] = (d.get(row) or []) + [x for x in more if kid(x) not in have]


def cut_tops(d, today):
    """Back to ten each; a series that came in from the spares gets its line in the new-episode dates."""
    for row in TOP_ROWS:
        d[row] = (d.get(row) or [])[:TOP_SIZE]
    eps = d.setdefault("episodes", [])
    have = {e.get("id") for e in eps}
    for x in d["top10tv"]:
        if x.get("id") not in have:
            eps.append({"id": x["id"], "title": x.get("title", ""), "backdrop": x.get("backdrop", ""), "seen": today,
                        "next": x.get("next_ep") or {}, "last": x.get("last_ep") or {}})


def apply_check(d, cache, today):
    """Takes off rows what plainly does not belong there; raises a too-low age badge. Never empties a row."""
    gone, certs = [], 0
    for row in ROWS:
        films = [x for x in d.get(row) or [] if isinstance(x, dict)]
        keep = []
        drops = 0
        for x in films:
            if row in TOP_ROWS and len(keep) == TOP_SIZE:
                break  # full: the spares left over are not needed
            v = cache.get(f"chk:{row}:{kid(x)}") or {}
            late = row in OUT_ROWS and (x.get("release") or "") > today
            wrong_kind = (row == "top10" and kid(x).startswith("tv:")) or (row == "top10tv" and kid(x).startswith("movie:"))
            # At most 2 per row on Gemini's word alone, and a row keeps at least 6 titles.
            no = v.get("ok") is False and not mistaken(row, x, v.get("why", ""), today)
            if late or wrong_kind or (no and drops < 2 and len(films) - drops > 6):
                drops += 0 if (late or wrong_kind) else 1
                gone.append(f'{row}: {x.get("title", "")} ({"çıkmamış" if late else "tür yanlış" if wrong_kind else v.get("why", "")})')
                continue
            c = v.get("c")
            if c and (x.get("cert") or "Genel") in BANDS and BANDS.index(c) > BANDS.index(x.get("cert") or "Genel"):
                x["cert"] = c
                certs += 1
            # A family title for adults only cannot be: the rating is another cut's or a slip (Elif, 26 Aralık).
            elif c in BANDS[:3] and x.get("cert") == "18+" and {"Aile", "Çocuklar", "Çocuk"} & set(x.get("genres") or []):
                x["cert"] = c
                certs += 1
            keep.append(x)
        if len(keep) != len(films) and keep:
            d[row] = keep
    for g in gone:
        print("Satırdan çıkarıldı:", g)
    return len(gone), certs


def apply(d, cache):
    """Puts the Turkish summary, slogan and fixed name into pick.json itself (every TV version reads them)."""
    n = 0
    for x in items(d):
        c = cache.get(kid(x))
        if not c:
            continue
        if c.get("o") and not x.get("overview"):
            x["overview"] = c["o"]
            n += 1
        if c.get("s") and not x.get("tagline"):
            x["tagline"] = c["s"]
            n += 1
        if c.get("t") and "$" in (x.get("title") or ""):
            x["title"] = c["t"]
            n += 1
    return n


def save(path, data):
    """Written whole or not at all: a half file would empty the TV's lists."""
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"), sort_keys=path == CACHE)
    os.replace(tmp, path)


def main():
    today = turkish_day().isoformat()
    with open(PICK, encoding="utf-8") as f:
        d = json.load(f)
    take_reserves(d)
    fixed = free_fixes(d) if pick.TMDB else 0
    try:
        with open(CACHE, encoding="utf-8") as f:
            cache = json.load(f)
    except Exception:
        cache = {}
    asked = looked = 0
    checked = check(d, cache, today, ask=bool(KEY))
    # Before the other questions: none is spent on a title that leaves its row or on an unused spare.
    dropped, certs = apply_check(d, cache, today)
    cut_tops(d, today)
    if KEY:
        asked = ask_all(d, cache, today)
        if pick.TMDB:
            looked = ask_looks(d, cache, today)
    else:
        print("GEMINI_KEY yok: yalnızca TMDB düzeltmeleri.")
    applied = apply(d, cache)
    looks = apply_looks(d, cache)
    cut = (turkish_day() - datetime.timedelta(days=KEEP_DAYS)).isoformat()
    cache = {k: v for k, v in cache.items() if v.get("seen", "") >= cut}
    save(CACHE, cache)
    # The TV's copy: today's titles only, without the bookkeeping.
    now = {kid(x) for x in items(d)}  # "look:" entries never match: they stay in pick.json only
    tv = {k: {f: v[f] for f in ("t", "o", "s", "g", "m", "k", "f", "n") if v.get(f)}
          for k, v in cache.items() if k in now and not v.get("tried")}
    save(OUT, {"v": 1, "date": today, "m": tv})
    save(PICK, d)
    print(f"Düzeltme: {fixed} TMDB, {asked} yapım Gemini'ye soruldu ({calls} istek), {applied} alan dolduruldu, "
          f"ai.json {len(tv)} yapım; görsel: {looked} soruldu, {looks} yapımda; denetim: {checked} yeni bakış, {dropped} çıkarıldı, {certs} yaş sınırı.")


if __name__ == "__main__":
    main()
