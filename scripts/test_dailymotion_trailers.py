"""Run: python3 -m unittest scripts/test_dailymotion_trailers.py"""
import datetime
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dailymotion_trailers as dt  # noqa: E402


def video(id, title, year=2026, sizes=("sd", "hd720", "hd1080"), **more):
    at = int(datetime.datetime(year, 6, 1, tzinfo=datetime.timezone.utc).timestamp())
    return {"id": id, "title": title, "width": 1920, "height": 1080, "duration": 120, "created_time": at,
            "available_formats": list(sizes), "tags": ["Trailer", "English"], "detected_language": "en", **more}


def film(title="Saplantı", original="Obsession", year="2026", **more):
    return {"type": "movie", "id": 1, "title": title, "original_title": original, "year": year, "countries": ["US"],
            "trailer": "abcdefghijk", "trailers": [{"k": "abcdefghijk", "n": "Orijinal fragman"}], **more}


def series(seasons=1, year="2026", countries=("TR",), **more):
    return film("Yeraltı", "Yeraltı", year, type="tv", seasons=seasons, countries=list(countries), **more)


class DailymotionTrailersTest(unittest.TestCase):
    def keys(self, x, *videos):
        return [(t["k"], t["n"]) for t in dt.of(x, videos)]

    def test_dubbed_then_subtitled_then_original(self):
        self.assertEqual([("xaaaaa3", dt.DUB), ("xaaaaa2", dt.SUB)], self.keys(
            film(), video("xaaaaa1", "Obsession Fragman"), video("xaaaaa2", "Saplantı Altyazılı Fragman (2)"),
            video("xaaaaa3", "SAPLANTI Dublajlı Fragman")))
        self.assertEqual([("xaaaaa1", dt.ORIGINAL)], self.keys(film(), video("xaaaaa1", "Obsession Fragman")))

    def test_never_under_1080p(self):
        # kullanıcı, 29 Aralık: "720p yi istemiyorum".
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Saplantı Altyazılı Fragman", sizes=("sd", "hd720"))))
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Saplantı Altyazılı Fragman", width=1080, height=1920)))

    def test_another_film_of_the_same_name(self):
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Saplantı Altyazılı Fragman", 2014)))
        for name in ("Saplantı 2 Altyazılı Fragman", "Saplantılar Altyazılı Fragman", "Büyük Saplantı Altyazılı Fragman",
                     "Saplantı: Son Gece Altyazılı Fragman", "Saplantı Kamera Arkası", "Saplantı - Sezon 2 Fragman"):
            self.assertEqual([], self.keys(film(), video("xaaaaa1", name)), name)
        # A Turkish film's has no Turkish words or voices put on it.
        self.assertEqual([], self.keys(film("Gelin", "Gelin", countries=["TR"]), video("xaaaaa1", "Gelin! Altyazılı Fragman")))

    def test_marks_and_dashes_do_not_matter(self):
        x = film("Dune: Çöl Gezegeni – Bölüm Üç", "Dune: Part Three")
        self.assertEqual([("xaaaaa1", dt.DUB)], self.keys(x, video("xaaaaa1", "Dune: Çöl Gezegeni Bölüm Üç Dublajlı Fragman")))

    def test_an_original_only_when_it_can_be_put_into_turkish(self):
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Obsession Fragman", detected_language="und")))
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Obsession Fragman", tags=["Trailer", "French"])))
        # YouTube has a Turkish one: that one, not this.
        self.assertEqual([], self.keys(film(trailers=[{"k": "abcdefghijk", "n": "Türkçe altyazılı fragman"}]), video("xaaaaa1", "Obsession Fragman")))

    def test_a_series_season(self):
        now = video("xaaaaa2", "Yeraltı - Sezon 2 Fragman")
        self.assertEqual([("xaaaaa2", dt.OWN)], self.keys(series(2), video("xaaaaa1", "Yeraltı Fragman"), now))
        self.assertEqual([("xaaaaa2", dt.OWN)], self.keys(series(1), now))
        self.assertEqual([], self.keys(series(4), now))
        self.assertEqual([], self.keys(series(2), video("xaaaaa3", "Yeraltı 5.Bölüm - Yeraltı - Sezon 2 - Bölüm 5 - Fragman")))

    def test_written_beside_youtubes(self):
        d = {"picks": [film()], "cinema": [film()]}
        dt.fill(d, lambda **q: {"list": [video("xaaaaa1", "Saplantı Altyazılı Fragman")]})
        for x in (d["picks"][0], d["cinema"][0]):
            self.assertEqual([{"k": "xaaaaa1", "n": dt.SUB}], x["dm"])
            self.assertEqual("abcdefghijk", x["trailer"])
        dt.fill(d, lambda **q: {"list": []})
        self.assertEqual([], d["picks"][0]["dm"])

        def away(**q):
            raise OSError("no answer")
        dt.fill(d, away)
        self.assertNotIn("dm", d["picks"][0])

    def test_an_episodes_trailer(self):
        t = {"id": 5, "title": "Eşref Tek", "video": "Ty1l7N_ChpI", "episode": 3, "part": 1}
        its = video("xc9del6", "Eşref Tek - Sezon 1 - Bölüm 3 - Fragman")
        self.assertEqual(1, dt.episodes([t], [video("xc9del5", "Eşref Tek - Sezon 1 - Bölüm 2 - Fragman"), its]))
        self.assertEqual("xc9del6", t["dm"])
        self.assertEqual(0, dt.episodes([t], [its]))
        soft = video("xc9del7", "Uzak Şehir 79.Bölüm - Uzak Şehir - Sezon 3 - Bölüm 79 - Fragman VCRH", sizes=("hd720",))
        u = {"title": "Uzak Şehir", "episode": 79, "part": 1}
        self.assertEqual(0, dt.episodes([u], [soft]))
        self.assertEqual(79, dt.episode("Uzak Şehir", soft["title"]))
        # The day's trailer is the second one of that episode: the first is not it.
        t["part"] = 2
        dt.episodes([t], [its])
        self.assertNotIn("dm", t)


if __name__ == "__main__":
    unittest.main()
