"""Run: python3 -m unittest scripts/test_trailer_words.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_words as tw  # noqa: E402

U = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=US&a=77&id=5&l=en-US&aec=UHD"


class Said:
    def __init__(self, start, end, text, sure=-0.2, silence=0.0, words=None):
        self.words = words
        self.start, self.end, self.text, self.avg_logprob, self.no_speech_prob = start, end, text, sure, silence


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

    def test_only_what_was_heard_well(self):
        lines = [Said(i * 3, i * 3 + 2, f" Line {i}.") for i in range(5)]
        got = tw.chosen(lines + [Said(20, 21, " Line 4."), Said(22, 23, " Mumble", sure=-1.4), Said(24, 25, " ♪"), Said(26, 27, " You", silence=0.9)], "en")
        self.assertEqual(("en", 5), (got["l"], got["s"].count("-->")))
        for bad in (lines[:3], [Said(i, i + 1, f"x{i}", sure=-0.7) for i in range(9)]):
            self.assertEqual({"l": "", "s": ""}, tw.chosen(bad, "en"))
        self.assertEqual("", tw.chosen(lines, "tr")["l"])

    def test_half_a_minute_heard_in_one_go_is_a_line_for_each_sentence(self):
        # 29 Aralık, "Babil": the lines stood on the screen half a minute before they were said.
        class Word:
            def __init__(self, start, end, word):
                self.start, self.end, self.word = start, end, word
        words = [Word(1, 1.2, " Sorry,"), Word(1.2, 1.5, " Mr."), Word(1.5, 1.9, " Wayne?"), Word(9, 9.4, " I"), Word(9.4, 9.8, " am"), Word(12, 12.5, " the"), Word(12.5, 13, " stars.")]
        self.assertEqual([(1000, 1900, "Sorry, Mr. Wayne?"), (9000, 9800, "I am"), (12000, 13000, "the stars.")], tw.lines(Said(1, 13, "", words=words)))

    def test_the_sound_it_was_made_in(self):
        track = lambda lang, default, channels, more="": f'#EXT-X-MEDIA:TYPE=AUDIO,LANGUAGE="{lang}",DEFAULT={default},CHANNELS="{channels}"{more},URI="https://vod-fa-aoc.tv.apple.com/{lang}{channels}.m3u8"'
        self.assertEqual("https://vod-fa-aoc.tv.apple.com/de2.m3u8", tw.sound("\n".join([
            track("en", "NO", 2), track("de", "YES", 6), track("de", "YES", 2), track("de", "YES", 2, ',CHARACTERISTICS="public.accessibility.describes-video"')])))


class SettleTest(unittest.TestCase):
    def settle(self, x, words, **apple):
        due = tw.settle({"films": [x]}, {"tt1": {"u": U, "w": 1920, "s": 1, "t": "", **apple}}, words)
        return x.get("apple_sub"), list(due)

    def test_with_its_words_it_goes_in_the_list(self):
        heard = {"77": {"l": "en", "s": "…"}}
        self.assertEqual(({"u": U, "w": 1920, "s": 1, "l": "en"}, []), self.settle(film("Türkçe altyazılı fragman"), heard))

    def test_without_words_only_where_nothing_turkish_is(self):
        self.assertEqual((None, ["77"]), self.settle(film("Türkçe altyazılı fragman"), {}))
        self.assertEqual("", self.settle(film("Orijinal fragman"), {})[0]["l"])
        self.assertIsNone(self.settle(film("Orijinal fragman", dm=[{"k": "xaaaaa1", "n": "Türkçe altyazılı fragman"}]), {})[0])

    def test_one_not_heard_well_is_not_asked_again(self):
        self.assertEqual([], self.settle(film(), {"77": {"l": "", "s": ""}})[1])

    def test_a_turkish_film_or_a_dubbed_one_has_no_need(self):
        self.assertEqual((None, []), self.settle(film(countries=["TR"]), {}))
        x = film(apple_sub={"u": U})
        self.assertEqual({}, tw.settle({"films": [x]}, {"tt1": {"u": U, "w": 1920}}, {}))
        self.assertNotIn("apple_sub", x)


if __name__ == "__main__":
    unittest.main()
