import datetime
import os
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import film_trailers as ft  # noqa: E402
import pick  # noqa: E402


def film(title, *videos):
    return {"type": "movie", "title": title, "trailer": videos[0][0], "trailers": [{"k": k, "n": n} for k, n in videos]}


class FilmTrailersTest(unittest.TestCase):
    """28 Aralık, the day's own list: "Son Durak: Kan Bağı" opened with an upright video, "Ennio" with a closed one."""
    LOOKS = {"xitSoRbHJ50": ft.UPRIGHT, "q5WBbULw_0U": ft.CLOSED, "closedaaaaa": ft.CLOSED}

    def look(self, video):
        self.asked.append(video)
        return self.LOOKS.get(video, ft.GOOD)

    def setUp(self):
        self.asked = []

    def test_one_that_plays_and_fills_the_screen_comes_first(self):
        d = {"picks": [film("Son Durak: Kan Bağı", ("xitSoRbHJ50", "Orijinal fragman (1)"), ("UWMzKXsY9A4", "Orijinal fragman (2)"))],
             "local": [film("Ennio", ("q5WBbULw_0U", "Orijinal fragman"), ("ennio2aaaaa", "Orijinal kısa tanıtım"))]}
        self.assertEqual({"Son Durak: Kan Bağı": "UWMzKXsY9A4", "Ennio": "ennio2aaaaa"}, ft.order(d, self.look))
        self.assertEqual([{"k": "UWMzKXsY9A4", "n": "Orijinal fragman (1)"}, {"k": "xitSoRbHJ50", "n": "Orijinal fragman (2)"}],
                         d["picks"][0]["trailers"])
        self.assertEqual("ennio2aaaaa", d["local"][0]["trailer"])

    def test_the_rest_is_left_as_it_is_and_not_asked_about(self):
        d = {"picks": [film("Wonka", ("JIHbW_oYapk", "Türkçe dublaj fragman"), ("DMBMKLnqfSk", "Türkçe altyazılı fragman"))]}
        self.assertEqual({}, ft.order(d, self.look))
        self.assertEqual((["JIHbW_oYapk"], "JIHbW_oYapk"), (self.asked, d["picks"][0]["trailer"]))

    def test_with_nothing_better_it_stays(self):
        d = {"picks": [film("Tek", ("closedaaaaa", "Orijinal fragman"))]}
        self.assertEqual({}, ft.order(d, self.look))

    def test_the_full_size_one_of_the_same_kind(self):
        v = lambda k, size, name, t="Trailer": {"key": k, "size": size, "name": name, "type": t, "site": "YouTube", "official": True}
        tr = [v("small", 720, "Fragman"), v("large", 1080, "Fragman"), v("dub", 720, "Türkçe Dublaj")]
        with patch.object(pick, "tmdb", side_effect=lambda path, language: {"results": tr if language == "tr-TR" else []}):
            out = pick.trailers_of({"type": "movie", "id": 1})
        # The dubbed one stays the main one (kullanıcı, 23 Kasım), whatever its size.
        self.assertEqual([("dub", "Türkçe dublaj fragman"), ("large", "Türkçe fragman (1)"), ("small", "Türkçe fragman (2)")],
                         [(t["k"], t["n"]) for t in out])


def answer(*videos):
    """A search answer: (channel, title, how long ago, id)."""
    return {"contents": [{"videoRenderer": {"videoId": i, "title": {"runs": [{"text": t}]}, "ownerText": {"runs": [{"text": c}]},
                                            "publishedTimeText": {"simpleText": a}}} for c, t, a, i in videos]}


TODAY = datetime.date(2026, 12, 28)


class TurkishTrailerTest(unittest.TestCase):
    """28 Aralık: films TMDB has no Turkish trailer of, looked for on the distributors' own Turkish pages."""
    DUNE = {"type": "movie", "id": 1, "title": "Dune: Çöl Gezegeni", "year": 2021, "trailer": "originalaaa",
            "trailers": [{"k": "originalaaa", "n": "Orijinal fragman"}]}

    def of(self, *videos, film=None):
        return [(t["k"], t["n"]) for t in ft.turkish(film or self.DUNE, answer(*videos), 2026)]

    def test_the_dubbed_one_first(self):
        self.assertEqual([("dubaaaaaaaa", "Türkçe dublaj fragman"), ("subaaaaaaaa", "Türkçe altyazılı fragman")], self.of(
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "subaaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni - Türkçe Dublajlı Fragman", "5 yıl önce", "dubaaaaaaaa")))

    def test_not_a_fans_another_film_or_another_time(self):
        self.assertEqual([], self.of(
            ("Fragman Dünyası", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "fanaaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni Bölüm İki | Altyazılı Fragman", "5 yıl önce", "secondaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "1 yıl önce", "lateaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Kamera Arkası (Altyazılı)", "5 yıl önce", "sceneaaaaaa"),
            ("Warner Bros.", "Dune | Official Trailer", "5 yıl önce", "englishaaaa")))

    def test_it_goes_before_the_others_when_it_plays(self):
        import copy
        a = answer(("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "subaaaaaaaa"))
        d = {"picks": [copy.deepcopy(self.DUNE)], "digital": [copy.deepcopy(self.DUNE)]}
        ft.fill(d, TODAY, {}, lambda q: a, lambda v: ft.GOOD)
        for x in (d["picks"][0], d["digital"][0]):
            self.assertEqual("subaaaaaaaa", x["trailer"])
            self.assertEqual([{"k": "subaaaaaaaa", "n": "Türkçe altyazılı fragman"}, {"k": "originalaaa", "n": "Orijinal fragman"}], x["trailers"])
        closed = {"picks": [copy.deepcopy(self.DUNE)]}
        ft.fill(closed, TODAY, {}, lambda q: a, lambda v: ft.CLOSED)
        self.assertEqual("originalaaa", closed["picks"][0]["trailer"])

    def test_one_that_has_a_turkish_one_is_not_searched(self):
        def search(q):
            raise AssertionError(q)
        ft.fill({"picks": [film("Wonka", ("a" * 11, "Türkçe altyazılı fragman"))]}, TODAY, {}, search)

    def test_a_few_a_day_and_what_was_found_is_kept(self):
        """28 Aralık: a hundred searches at once and YouTube answered none any more."""
        import copy
        asked, memory = [], {}
        films = lambda: {"picks": [{**copy.deepcopy(self.DUNE), "id": i, "title": f"Film {i}"} for i in range(50)]}

        def search(q):
            asked.append(q)
            return answer(("UIP Türkiye", "Film 3 | Altyazılı Fragman", "5 yıl önce", "film3aaaaaa"))
        ft.fill(films(), TODAY, memory, search, lambda v: ft.GOOD)
        self.assertEqual(ft.A_DAY, len(asked))
        d = films()
        ft.fill(d, TODAY + datetime.timedelta(days=1), memory, search, lambda v: ft.GOOD)
        self.assertEqual(2 * ft.A_DAY, len(set(asked)))
        self.assertEqual("film3aaaaaa", d["picks"][3]["trailer"])

    def test_after_a_refusal_no_more_is_asked(self):
        asked, memory = [], {}

        def search(q):
            asked.append(q)
            raise OSError("403")
        ft.fill({"picks": [{**self.DUNE, "id": i} for i in range(9)]}, TODAY, memory, search)
        self.assertEqual((1, {}), (len(asked), memory))


if __name__ == "__main__":
    unittest.main()
