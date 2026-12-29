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
            "available_formats": list(sizes), **more}


def film(title="Saplantı", original="Obsession", year="2026", **more):
    return {"type": "movie", "id": 1, "title": title, "original_title": original, "year": year, "countries": ["US"],
            "trailer": "abcdefghijk", "trailers": [{"k": "abcdefghijk", "n": "Orijinal fragman"}], **more}


def series(seasons=1, year="2026", countries=("TR",), **more):
    return film("Yeraltı", "Yeraltı", year, type="tv", seasons=seasons, countries=list(countries), **more)


class DailymotionTrailersTest(unittest.TestCase):
    def keys(self, x, *videos, opens=lambda id: True):
        return [(t["k"], t["n"]) for t in dt.of(x, videos, opens)]

    def test_dubbed_then_subtitled(self):
        self.assertEqual([("xaaaaa3", dt.DUB), ("xaaaaa2", dt.SUB)], self.keys(
            film(), video("xaaaaa1", "Obsession Fragman"), video("xaaaaa2", "Saplantı Altyazılı Fragman (2)"),
            video("xaaaaa3", "SAPLANTI Dublajlı Fragman")))

    def test_only_what_is_sure_to_be_in_turkish(self):
        # 29 Aralık: the words Dailymotion's machine wrote of the original ones were broken; they play on YouTube.
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Obsession Fragman")))
        self.assertEqual([], self.keys(film(), video("xaaaaa1", "Obsession Orijinal Fragman")))
        self.assertEqual([("xaaaaa1", dt.OWN)], self.keys(film("Gelin", "Gelin", countries=["TR"]), video("xaaaaa1", "Gelin Fragman")))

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

    def test_one_that_does_not_open_never_goes_in_the_list(self):
        two = video("xaaaaa1", "Saplantı Dublajlı Fragman"), video("xaaaaa2", "Saplantı Altyazılı Fragman")
        self.assertEqual([("xaaaaa2", dt.SUB)], self.keys(film(), *two, opens=lambda id: id != "xaaaaa1"))
        page = lambda sizes: lambda u: "\n".join(f"#EXT-X-STREAM-INF:RESOLUTION={s}" for s in sizes) if "m3u8" in u else \
            '{"qualities": {"auto": [{"url": "https://a/b.m3u8"}]}}'
        self.assertTrue(dt.opens("xaaaaa1", page(["512x288", "1920x804"])))
        self.assertFalse(dt.opens("xaaaaa1", page(["512x288", "1280x720"])))
        self.assertFalse(dt.opens("xaaaaa1", lambda u: '{"error": {"code": "DM007"}}'))

    def test_a_series_season(self):
        now = video("xaaaaa2", "Yeraltı - Sezon 2 Fragman")
        self.assertEqual([("xaaaaa2", dt.OWN)], self.keys(series(2), video("xaaaaa1", "Yeraltı Fragman"), now))
        self.assertEqual([("xaaaaa2", dt.OWN)], self.keys(series(1), now))
        self.assertEqual([], self.keys(series(4), now))
        self.assertEqual([], self.keys(series(2), video("xaaaaa3", "Yeraltı 5.Bölüm - Yeraltı - Sezon 2 - Bölüm 5 - Fragman")))

    def test_written_beside_youtubes(self):
        d = {"picks": [film()], "cinema": [film()]}
        opened = []
        its = lambda **q: {"list": [video("xaaaaa1", "Saplantı Altyazılı Fragman")]}
        dt.fill(d, its, lambda id: not opened.append(id))
        self.assertEqual(["xaaaaa1"], opened)
        # In yesterday's list already: not opened again.
        dt.fill(d, its, lambda id: not opened.append(id), {("movie", 1): [{"k": "xaaaaa1", "n": dt.SUB}]})
        self.assertEqual(["xaaaaa1"], opened)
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

    def test_told_to_slow_down_it_waits_and_asks_again(self):
        # 29 Aralık: from GitHub Dailymotion said "too many requests" to 176 titles, and 108 films came down to 69.
        import email.message
        import io
        import urllib.error
        from unittest import mock
        slept, asked = [], []
        late = email.message.Message()
        late["Retry-After"] = "7"

        def open_(r, timeout):
            asked.append(r.full_url)
            if len(asked) <= 4:
                raise urllib.error.HTTPError(r.full_url, 429, "Too Many Requests", late, None)
            return io.BytesIO(b"{}")
        with mock.patch.object(dt.urllib.request, "urlopen", open_), mock.patch.object(dt, "PACE", dt.Pace(slept.append, lambda: sum(slept))):
            self.assertEqual("{}", dt.get("https://api.dailymotion.com/videos?a"))
        self.assertEqual(5, len(asked))
        self.assertGreaterEqual(sum(slept), 28)

    def test_a_title_not_answered_today_keeps_yesterdays(self):
        def closed(**q):
            raise OSError("closed")
        d = {"picks": [film(), dict(film(), id=6)]}
        dt.fill(d, closed, before={("movie", film()["id"]): [{"k": "xaaaaa1", "n": dt.SUB}]})
        self.assertEqual("xaaaaa1", d["picks"][0]["dm"][0]["k"])
        # Nothing known of it: the TV asks itself.
        self.assertNotIn("dm", d["picks"][1])


if __name__ == "__main__":
    unittest.main()
