import json
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import enrich  # noqa: E402


class EnrichTest(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
