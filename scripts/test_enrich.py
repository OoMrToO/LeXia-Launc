import datetime
import io
import json
import os
import sys
import unittest
import unittest.mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import enrich  # noqa: E402

GEMINI = enrich.gemini


class EnrichTest(unittest.TestCase):
    def test_a_series_does_not_open_with_another_countrys_trailer(self):
        """29 Aralık: "Sonra Gözler Görür" stood with an Italian film page's trailer of it."""
        v = lambda k, lang, name, t="Trailer": {"key": k, "iso_639_1": lang, "name": name, "type": t, "site": "YouTube"}
        x = {"id": 320759, "title": "Sonra Gözler Görür"}

        def of(own, *res):
            with unittest.mock.patch.object(enrich.pick, "tmdb", return_value={"results": list(res)}):
                return [(t["k"], t["n"]) for t in enrich.any_trailer(x, "tv", own)]
        italian = v("ZmMReYyT66k", "it", "HIDE AND SEE! (2026) | Trailer italiano del crime drama turco | NETFLIX")
        self.assertEqual([], of("tr", italian))
        self.assertEqual([], of("tr", {**italian, "iso_639_1": "en"}))
        self.assertEqual([("a", "Orijinal fragman"), ("b", "Orijinal kısa tanıtım")], of("ko", v("b", "ko", "티저", "Teaser"), v("a", "en", "Official Trailer"), italian))
        self.assertEqual([("c", "Türkçe fragman")], of("tr", v("c", "tr", "Sonra Gözler Görür | Fragman")))

    def test_morning_check_takes_off_what_does_not_belong(self):
        films = [{"type": "movie", "id": i, "title": f"Film {i}", "release": "2026-01-01", "cert": "Genel"} for i in range(1, 10)]
        films.append({"type": "movie", "id": 99, "title": "Gelecek", "release": "2026-12-18"})
        films.append({"type": "tv", "id": 98, "title": "Dizi"})
        d = {"top10": films}
        enrich.calls = 0
        enrich.gemini = lambda rows, prompt=None, schema=None: [
            {"id": "chk:top10:movie:1", "fits": False, "sure": True, "reason": "Belgesel kısa", "cert": ""},
            {"id": "chk:top10:movie:2", "fits": False, "sure": False, "reason": "Emin değil", "cert": ""},
            {"id": "chk:top10:movie:3", "fits": True, "sure": False, "reason": "", "cert": "18+"},
            {"id": "chk:top10:movie:4", "fits": True, "sure": False, "reason": "", "cert": "Uydurma"},
        ]
        cache = {}
        self.assertEqual(4, enrich.check(d, cache, "2026-12-15"))
        dropped, certs = enrich.apply_check(d, cache, "2026-12-15")
        ids = [x["id"] for x in d["top10"]]
        self.assertEqual(3, dropped)
        self.assertNotIn(1, ids)
        self.assertIn(2, ids)
        self.assertNotIn(99, ids)
        self.assertNotIn(98, ids)
        self.assertEqual("18+", d["top10"][1]["cert"])
        self.assertEqual("Genel", d["top10"][2]["cert"])
        self.assertEqual(1, certs)
        # Asked once: the next morning uses the kept answer.
        enrich.gemini = lambda rows, prompt=None, schema=None: self.fail("sordu")
        self.assertEqual(0, enrich.check(d, cache, "2026-12-16"))

    def test_a_family_series_is_not_for_adults_only(self):
        # Elif, Kanal 7's daily family drama, said 18+ (26 Aralık). Lowered only when both say so.
        row = lambda **more: {"local": [dict({"type": "tv", "id": 1, "title": "Elif", "cert": "18+", "genres": ["Dram", "Aile"]}, **more)]}
        said = lambda c: {"chk:local:tv:1": {"ok": True, "why": "", "c": c}}
        for d, cache, want in ((row(), said("7+"), "7+"), (row(), said(""), "18+"), (row(genres=["Dram"]), said("7+"), "18+"),
                               (row(cert="13+"), said("7+"), "13+")):
            enrich.apply_check(d, cache, "2026-12-26")
            self.assertEqual(want, d["local"][0]["cert"])

    def test_morning_check_never_thins_a_short_row(self):
        d = {"cinema": [{"type": "movie", "id": i, "title": f"F{i}"} for i in range(1, 7)]}
        cache = {f"chk:cinema:movie:{i}": {"ok": False, "why": "x", "c": "", "seen": "2026-12-15"} for i in range(1, 7)}
        self.assertEqual((0, 0), enrich.apply_check(d, cache, "2026-12-15"))
        self.assertEqual(6, len(d["cinema"]))

    def test_readable_titles(self):
        self.assertFalse(enrich.readable("เพลิงพระนาง"))
        self.assertTrue(enrich.readable("Şeytanın Saati"))
        self.assertTrue(enrich.readable("Ōoku"))

    def test_other_country_rating(self):
        gb = {"release_dates": {"results": [{"iso_3166_1": "GB", "release_dates": [{"certification": "12A"}]}]}}
        # Turkey has no 12+, 14+ or 15+: the nearest band it has (26 Aralık).
        self.assertEqual("13+", enrich.other_cert(gb, "movie"))
        kr = {"content_ratings": {"results": [{"iso_3166_1": "KR", "rating": "15"}]}}
        self.assertEqual("16+", enrich.other_cert(kr, "tv"))
        de = {"content_ratings": {"results": [{"iso_3166_1": "DE", "rating": "16"}]}}
        self.assertEqual("16+", enrich.other_cert(de, "tv"))
        self.assertEqual("", enrich.other_cert({}, "tv"))

    def test_answers_are_kept_and_applied(self):
        d = {"picks": [{"type": "movie", "id": 1, "title": "Sıra Dı$ı Vaiz", "overview": "", "tagline": ""}],
             "platforms": [{"type": "tv", "id": 2, "title": "Dizi", "overview": "Var.", "tagline": "Var"}]}
        enrich.pick.tmdb = lambda path, **q: {"overview": "An overview.", "tagline": "A line."}
        enrich.calls = 0
        enrich.gemini = lambda rows: [
            {"id": "movie:1", "tr_title": "Sıra Dışı Vaiz", "overview": "Bir özet.", "tagline": "Bir slogan.",
             "genres": ["Dram", "Uydurma"], "moods": ["karanlık"], "topics": ["soygun"], "family": "dikkat",
             "family_note": "Şiddet yoğun"},
            {"id": "tv:2", "tr_title": "Dizi", "overview": "Yazmamalı", "tagline": "Yazmamalı", "genres": [],
             "moods": [], "topics": [], "family": "uygun", "family_note": "Bu da yazılmaz"},
        ]
        cache = {}
        self.assertEqual(2, enrich.ask_all(d, cache, "2026-12-13"))
        self.assertEqual(["Dram"], cache["movie:1"]["g"])
        self.assertEqual("", cache["tv:2"]["o"])
        self.assertEqual("", cache["tv:2"]["t"])
        self.assertEqual("", cache["tv:2"]["n"])
        enrich.apply(d, cache)
        self.assertEqual("Bir özet.", d["picks"][0]["overview"])
        self.assertEqual("Bir slogan.", d["picks"][0]["tagline"])
        self.assertEqual("Sıra Dışı Vaiz", d["picks"][0]["title"])
        self.assertEqual("Var.", d["platforms"][0]["overview"])
        # Asked once: the next day nothing is asked again.
        self.assertEqual(0, enrich.ask_all(d, cache, "2026-12-14"))
        json.dumps(cache, ensure_ascii=False)


class FakeResponse:
    def __init__(self, body):
        self.body = body

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def read(self):
        return self.body


def answer(obj):
    text = json.dumps(obj, ensure_ascii=False)
    return FakeResponse(json.dumps({"candidates": [{"content": {"parts": [{"text": text}]}}]}).encode("utf-8"))


def http_error(code):
    return enrich.urllib.error.HTTPError("u", code, "x", {}, io.BytesIO(b'{"error":"x"}'))


class GeminiFailureTest(unittest.TestCase):
    """What happens when Gemini is out of quota, unreachable or answers nonsense."""

    def setUp(self):
        self.real_urlopen = enrich.urllib.request.urlopen
        self.real_gemini = enrich.gemini
        enrich.gemini = GEMINI
        enrich.calls = 0
        enrich.pick.tmdb = lambda path, **q: {}
        self.seen = []

    def tearDown(self):
        enrich.urllib.request.urlopen = self.real_urlopen
        enrich.gemini = self.real_gemini

    def serve(self, *replies):
        replies = list(replies)

        def urlopen(req, timeout=0):
            self.seen.append(req.full_url)
            r = replies.pop(0)
            if isinstance(r, Exception):
                raise r
            return r
        enrich.urllib.request.urlopen = urlopen

    @staticmethod
    def doc(n):
        return {"picks": [{"type": "movie", "id": i, "title": f"Film {i}", "overview": "Var.", "tagline": "Var"}
                          for i in range(1, n + 1)]}

    def test_quota_stops_the_day_and_caches_nothing(self):
        self.serve(http_error(429))
        cache = {}
        self.assertEqual(0, enrich.ask_all(self.doc(30), cache, "2026-12-13"))
        self.assertEqual({}, cache)
        self.assertEqual(1, len(self.seen))  # the second batch is not tried after a 429

    def test_bad_key_stops_too(self):
        for code in (400, 401, 403):
            self.serve(http_error(code))
            enrich.calls = 0
            with self.assertRaises(enrich.Enough):
                enrich.gemini([{"id": "movie:1"}])

    def test_missing_model_falls_back_to_the_next(self):
        self.serve(http_error(404), answer([{"id": "movie:1", "genres": ["Dram"]}]))
        self.assertEqual([{"id": "movie:1", "genres": ["Dram"]}], enrich.gemini([{"id": "movie:1"}]))
        self.assertIn(enrich.MODELS[0], self.seen[0])
        self.assertIn(enrich.MODELS[1], self.seen[1])

    def test_no_model_left_stops(self):
        self.serve(*[http_error(404) for _ in enrich.MODELS])
        with self.assertRaises(enrich.Enough):
            enrich.gemini([{"id": "movie:1"}])

    def test_network_error_skips_the_batch_but_not_the_day(self):
        good = answer([{"id": f"movie:{i}", "genres": ["Dram"], "family": "uygun"} for i in range(16, 31)])
        self.serve(enrich.urllib.error.URLError("no route"), good)
        cache = {}
        self.assertEqual(15, enrich.ask_all(self.doc(30), cache, "2026-12-13"))
        self.assertNotIn("movie:1", cache)  # asked again tomorrow
        self.assertEqual(["Dram"], cache["movie:20"]["g"])

    def test_broken_json_is_not_kept(self):
        broken = FakeResponse(json.dumps({"candidates": [{"content": {"parts": [{"text": "{not json"}]}}]}).encode())
        self.serve(broken)
        cache = {}
        self.assertEqual(0, enrich.ask_all(self.doc(3), cache, "2026-12-13"))
        self.assertEqual({}, cache)

    def test_empty_or_odd_answers(self):
        self.serve(FakeResponse(b'{"candidates": []}'))
        self.assertEqual([], enrich.gemini([{"id": "movie:1"}]))
        self.serve(answer({"id": "movie:1"}))  # an object, not a list
        cache = {}
        self.assertEqual(0, enrich.ask_all(self.doc(1), cache, "2026-12-13"))

    def test_daily_call_cap(self):
        enrich.calls = enrich.MAX_CALLS
        with self.assertRaises(enrich.Enough):
            enrich.gemini([{"id": "movie:1"}])

    def test_unanswered_title_waits_a_week(self):
        self.serve(answer([{"id": "movie:1", "genres": ["Dram"]}]))
        cache = {}
        enrich.ask_all(self.doc(2), cache, "2026-12-13")
        self.assertEqual("2026-12-13", cache["movie:2"]["tried"])
        # The next days it costs nothing ...
        self.serve()
        self.assertEqual(0, enrich.ask_all(self.doc(2), cache, "2026-12-15"))
        self.assertEqual([], self.seen[1:])
        # ... a week later it is asked once more.
        self.serve(answer([{"id": "movie:2", "genres": ["Komedi"]}]))
        self.assertEqual(1, enrich.ask_all(self.doc(2), cache, "2026-12-21"))
        self.assertEqual(["Komedi"], cache["movie:2"]["g"])
        self.assertNotIn("tried", cache["movie:2"])

    def test_tried_titles_fill_nothing(self):
        cache = {"movie:1": {"tried": "2026-12-13", "seen": "2026-12-13"}, "movie:2": {"g": ["Dram"], "seen": "2026-12-13"}}
        self.assertEqual(0, enrich.apply(self.doc(2), cache))



class TopTenTest(unittest.TestCase):
    """What the morning check takes off a Top 10 is replaced from pick.py's spares."""
    def row(self, kind, n, start=1):
        return [{"type": kind, "id": i, "title": f"{kind} {i}", "next_ep": {"date": "2026-12-25"}} for i in range(start, start + n)]

    def day(self):
        return {"top10": self.row("movie", 10), "top10_more": self.row("movie", 5, 11),
                "top10tv": self.row("tv", 10), "top10tv_more": self.row("tv", 5, 11),
                "episodes": [{"id": i} for i in range(1, 11)]}

    def run_day(self, d, cache):
        enrich.take_reserves(d)
        out = enrich.apply_check(d, cache, "2026-12-22")
        enrich.cut_tops(d, "2026-12-22")
        return out

    def test_taken_off_titles_are_replaced_in_order(self):
        d = self.day()
        bad = {"ok": False, "why": "yeni"}
        dropped, _ = self.run_day(d, {"chk:top10:movie:2": bad, "chk:top10:movie:5": bad, "chk:top10tv:tv:1": bad,
                                      "chk:top10:movie:14": bad})
        self.assertEqual(3, dropped)
        self.assertEqual([1, 3, 4, 6, 7, 8, 9, 10, 11, 12], [x["id"] for x in d["top10"]])
        self.assertEqual(list(range(2, 12)), [x["id"] for x in d["top10tv"]])
        self.assertNotIn("top10_more", d)
        self.assertNotIn("top10tv_more", d)
        self.assertEqual({"date": "2026-12-25"}, d["episodes"][-1]["next"])
        self.assertEqual(list(range(1, 12)), [e["id"] for e in d["episodes"]])

    def test_a_good_day_stays_as_it_is(self):
        d = self.day()
        self.assertEqual((0, 0), self.run_day(d, {}))
        self.assertEqual(list(range(1, 11)), [x["id"] for x in d["top10"]])
        self.assertEqual(10, len(d["episodes"]))

    def test_an_older_list_without_spares(self):
        d = {"top10": self.row("movie", 8)}
        self.run_day(d, {})
        self.assertEqual(8, len(d["top10"]))


class WrongVerdictTest(unittest.TestCase):
    """What the check takes off by mistake (26 Aralık: Harry Potter dizisi "film" diye her gün Top 10'dan düştü)."""
    def tearDown(self):
        enrich.gemini = GEMINI

    def row(self, kind, n, **more):
        return [dict({"type": kind, "id": i, "title": f"{kind} {i}"}, **more) for i in range(1, n + 1)]

    def test_a_series_is_not_taken_off_for_being_a_film(self):
        cache = {"chk:top10tv:tv:1": {"ok": False, "why": "Dizi satırında film yer alamaz"},
                 "chk:top10tv:tv:2": {"ok": False, "why": "Çocuk programı"}}
        d = {"top10tv": self.row("tv", 10)}
        self.assertEqual(1, enrich.apply_check(d, cache, "2026-12-26")[0])
        self.assertEqual([1] + list(range(3, 11)), [x["id"] for x in d["top10tv"]])

    def test_a_film_is_not_taken_off_for_being_a_series(self):
        cache = {"chk:top10:movie:1": {"ok": False, "why": "Film satırında dizi olmaz"}}
        d = {"top10": self.row("movie", 10)}
        self.assertEqual(0, enrich.apply_check(d, cache, "2026-12-26")[0])

    def test_an_old_series_with_a_new_season_ahead_stays_in_coming(self):
        cache = {f"chk:platform_soon:tv:{i}": {"ok": False, "why": "Yıllar önce yayınlanmış dizi"} for i in (1, 2)}
        d = {"platform_soon": self.row("tv", 10, release="2018-10-16", added="2027-01-06", season=9)}
        # Its day has come: what was said of it counts again.
        d["platform_soon"][1]["added"] = "2026-12-26"
        self.assertEqual(1, enrich.apply_check(d, cache, "2026-12-26")[0])
        self.assertEqual([1] + list(range(3, 11)), [x["id"] for x in d["platform_soon"]])

    def test_gemini_is_told_of_the_season_that_is_coming(self):
        sent = []
        enrich.gemini = lambda rows, prompt=None, schema=None: sent.extend(rows) or []
        enrich.check({"platform_soon": self.row("tv", 1, added="2027-01-06", season=9), "top10": self.row("movie", 1)}, {}, "2026-12-26")
        self.assertEqual("9. sezon, 2027-01-06", next(r for r in sent if "platform_soon" in r["id"])["coming"])
        self.assertNotIn("coming", next(r for r in sent if "top10" in r["id"]))

    def test_a_title_taken_off_is_asked_about_again_after_a_week(self):
        d = {"top10tv": self.row("tv", 1)}
        say = lambda fits: lambda rows, prompt=None, schema=None: [
            {"id": r["id"], "fits": fits, "sure": True, "reason": "" if fits else "Çocuk programı", "cert": ""} for r in rows]
        cache = {}
        enrich.gemini = say(False)
        self.assertEqual(1, enrich.check(d, cache, "2026-12-26"))
        enrich.gemini = lambda rows, prompt=None, schema=None: self.fail("sordu")
        self.assertEqual(0, enrich.check(d, cache, "2027-01-01"))
        enrich.gemini = say(True)
        self.assertEqual(1, enrich.check(d, cache, "2027-01-02"))
        self.assertTrue(cache["chk:top10tv:tv:1"]["ok"])

    def test_a_verdict_from_before_is_asked_about_at_once_and_stands_until_answered(self):
        d = {"top10tv": self.row("tv", 1)}
        cache = {"chk:top10tv:tv:1": {"ok": False, "why": "x", "c": "", "seen": "2026-12-25"}}
        self.assertEqual(0, enrich.check(d, cache, "2026-12-26", ask=False))
        self.assertEqual((False, "2026-12-26"), (cache["chk:top10tv:tv:1"]["ok"], cache["chk:top10tv:tv:1"]["seen"]))
        enrich.gemini = lambda rows, prompt=None, schema=None: [{"id": r["id"], "fits": True, "sure": False, "reason": "", "cert": ""} for r in rows]
        self.assertEqual(1, enrich.check(d, cache, "2026-12-26"))
        self.assertTrue(cache["chk:top10tv:tv:1"]["ok"])

    def test_the_day_is_turkeys(self):
        # The night run (00:07 in Turkey) is still yesterday in UTC: what came out that day was "çıkmamış".
        at = datetime.datetime(2026, 12, 25, 21, 7, tzinfo=datetime.timezone.utc)
        self.assertEqual(datetime.date(2026, 12, 26), enrich.turkish_day(at))


class LooksWaitTest(unittest.TestCase):
    """A passing refusal is waited out; the day's allowance is not."""
    def setUp(self):
        self.saved = (enrich.ask_pictures, enrich.nap, enrich.look_waits, enrich.look_calls)
        self.naps = []
        enrich.nap = self.naps.append
        enrich.look_waits = enrich.look_calls = 0

    def tearDown(self):
        enrich.ask_pictures, enrich.nap, enrich.look_waits, enrich.look_calls = self.saved

    def refuse(self, times, code, body=b""):
        left = [times]

        def ask(parts):
            if left[0]:
                left[0] -= 1
                raise enrich.urllib.error.HTTPError("u", code, "x", {}, io.BytesIO(body))
            return ["tamam"]
        enrich.ask_pictures = ask

    def test_a_minute_limit_or_busy_server_is_asked_again(self):
        for code in (429, 503):
            self.refuse(1, code, b"PerMinute")
            self.assertEqual(["tamam"], enrich.gemini_looks([]))
        self.assertEqual([enrich.LOOK_WAIT] * 2, self.naps)

    def test_the_days_limit_stops_at_once(self):
        self.refuse(1, 429, b"GenerateRequestsPerDayPerProject")
        with self.assertRaises(enrich.Enough):
            enrich.gemini_looks([])
        self.assertEqual([], self.naps)

    def test_waiting_has_an_end(self):
        self.refuse(99, 429)
        with self.assertRaises(enrich.Enough):
            enrich.gemini_looks([])
        self.assertEqual(enrich.LOOK_WAITS, len(self.naps))


class LooksTest(unittest.TestCase):
    def setUp(self):
        self.saved = (enrich.look_paths, enrich.image_bytes, enrich.gemini_looks, enrich.look_calls)
        enrich.look_paths = lambda x: ["/a.jpg", "/b.jpg", "/c.jpg"]
        enrich.image_bytes = lambda p: b"jpeg"

    def tearDown(self):
        enrich.look_paths, enrich.image_bytes, enrich.gemini_looks, enrich.look_calls = self.saved

    def film(self, i=1):
        return {"type": "movie", "id": i, "title": f"Film {i}", "backdrop": "/a.jpg", "genres": ["Aksiyon", "Romantik", "Dram"]}

    def test_each_genre_once_and_only_the_titles_own(self):
        answers = [{"i": 0, "g": "Aksiyon"}, {"i": 1, "g": "Aksiyon"}, {"i": 2, "g": "Romantik"},
                   {"i": 1, "g": "Korku"}, {"i": 9, "g": "Dram"}, {"i": True, "g": "Dram"}, "x"]
        self.assertEqual([["/a.jpg", "Aksiyon"], ["/c.jpg", "Romantik"]],
                         enrich.looks_of(answers, ["/a.jpg", "/b.jpg", "/c.jpg"], ["Aksiyon", "Romantik", "Dram"]))

    def test_one_genre_alone_gives_no_choice(self):
        self.assertEqual([], enrich.looks_of([{"i": 0, "g": "Aksiyon"}, {"i": 1, "g": ""}], ["/a.jpg", "/b.jpg"], ["Aksiyon", "Dram"]))

    def test_asked_once_then_kept_and_put_in_the_list(self):
        d = {"picks": [self.film()], "top10": [self.film()]}
        asked = []
        enrich.gemini_looks = lambda parts: asked.append(parts) or [{"i": 0, "g": "Aksiyon"}, {"i": 2, "g": "Romantik"}]
        cache = {}
        self.assertEqual(1, enrich.ask_looks(d, cache, "2026-12-21"))
        # The pictures go as pictures, after the title and its genres.
        self.assertEqual(1 + 2 * 3, len(asked[0]))
        self.assertIn("inlineData", asked[0][2])
        self.assertEqual(2, enrich.apply_looks(d, cache))
        self.assertEqual([{"b": "/a.jpg", "g": "Aksiyon"}, {"b": "/c.jpg", "g": "Romantik"}], d["picks"][0]["looks"])
        enrich.gemini_looks = lambda parts: self.fail("yeniden sordu")
        self.assertEqual(0, enrich.ask_looks(d, cache, "2026-12-22"))
        self.assertEqual("2026-12-22", cache["look:movie:1"]["seen"])
        # The TV's ai.json takes "movie:1"-style keys only.
        self.assertNotIn("movie:1", cache)

    def test_a_limit_stops_the_questions_without_losing_the_list(self):
        d = {"picks": [self.film(1), self.film(2)]}

        def enough(parts):
            raise enrich.Enough("tavan")
        enrich.gemini_looks = enough
        cache = {}
        self.assertEqual(0, enrich.ask_looks(d, cache, "2026-12-21"))
        self.assertEqual({}, cache)
        self.assertEqual(0, enrich.apply_looks(d, cache))
        self.assertNotIn("looks", d["picks"][0])

    def test_a_title_with_one_genre_is_not_asked(self):
        x = self.film()
        x["genres"] = ["Dram"]
        enrich.gemini_looks = lambda parts: self.fail("sordu")
        self.assertEqual(0, enrich.ask_looks({"picks": [x]}, {}, "2026-12-21"))

    def test_the_daily_ceiling(self):
        enrich.look_calls = enrich.MAX_LOOK_CALLS
        with self.assertRaises(enrich.Enough):
            self.saved[2]([])  # the real one, before any request

if __name__ == "__main__":
    unittest.main()
