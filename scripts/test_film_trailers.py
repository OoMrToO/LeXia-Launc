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


if __name__ == "__main__":
    unittest.main()
