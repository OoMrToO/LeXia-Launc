import io
import json
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import enrich  # noqa: E402

GEMINI = enrich.gemini


class EnrichTest(unittest.TestCase):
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
        self.assertEqual("12+", enrich.other_cert(gb, "movie"))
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


if __name__ == "__main__":
    unittest.main()
