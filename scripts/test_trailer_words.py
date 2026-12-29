"""Run: python3 -m unittest scripts/test_trailer_words.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_words as tw  # noqa: E402

U = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=US&a=77&id=5&l=en-US&aec=UHD"


def film(*names, **more):
    return {"type": "movie", "id": 5, "title": "Just Mercy", "trailer": "abcdefghijk", "imdb_id": "tt1", "countries": ["US"], "trailers": [{"k": "abcdefghijk", "n": n} for n in names or ("Orijinal fragman",)], **more}


class WrittenTest(unittest.TestCase):
    def test_apples_parts_are_one_text_without_marks(self):
        a = "WEBVTT\nX-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\n\n1\n00:00:01.500 --> 00:00:03.000 align:middle line:100%,end\n<i>Hiçbir şeyi hatırlamamak\rnasıl bir şey?</i>\n\n" \
            "2\n00:00:04.000 --> 00:00:05.000\nSınırda.\n"
        b = "WEBVTT\n\n2\n00:00:04.000 --> 00:00:05.000\nSınırda.\n\n3\n00:01:06.000 --> 00:01:07.000\nÜç.\n\n4\n00:01:08.000 --> 00:01:09.000\nDört.\n"
        pages = {"https://x/l.m3u8": "#EXTM3U\n#EXTINF:6,\na.webvtt\n#EXTINF:6,\nb.webvtt\n", "https://x/a.webvtt": a, "https://x/b.webvtt": b}
        got = tw.written("https://x/l.m3u8", pages.__getitem__)
        self.assertTrue(got.startswith("00:00:01,500 --> 00:00:03,000\nHiçbir şeyi hatırlamamak\nnasıl bir şey?\n\n"))
        self.assertEqual((4, 1), (got.count("-->"), got.count("Sınırda.")))


class SettleTest(unittest.TestCase):
    def settle(self, x, words, **apple):
        due = tw.settle({"films": [x]}, {"tt1": {"u": U, "w": 1920, "s": 1, "t": "", **apple}}, words)
        return x.get("apple_sub"), due

    def test_with_its_words_it_goes_in_the_list(self):
        kept = {"77": {"l": "en", "s": "…"}}
        self.assertEqual(({"u": U, "w": 1920, "s": 1, "l": "en"}, {}), self.settle(film("Türkçe altyazılı fragman"), kept))

    def test_without_words_never(self):
        # 29 Aralık: with nothing to read it stood before the film's YouTube trailer, whose words LeXia puts into Turkish.
        for words in ({}, {"77": {"l": "", "s": ""}}):
            self.assertEqual((None, {}), self.settle(film("Orijinal fragman"), words))

    def test_apples_own_turkish_goes_before_what_was_heard(self):
        address = "https://vod-fa-aoc.tv.apple.com/t.m3u8"
        self.assertEqual({"77": ("Just Mercy", address)}, self.settle(film(), {"77": {"l": "en", "s": "…"}}, t=address)[1])
        self.assertEqual({}, self.settle(film(), {"77": {"l": "tr", "s": "…"}}, t=address)[1])

    def test_a_turkish_film_or_a_dubbed_one_has_no_need(self):
        self.assertEqual((None, {}), self.settle(film(countries=["TR"]), {}))
        x = film(apple_sub={"u": U})
        self.assertEqual({}, tw.settle({"films": [x]}, {"tt1": {"u": U, "w": 1920}}, {}))
        self.assertNotIn("apple_sub", x)


if __name__ == "__main__":
    unittest.main()
