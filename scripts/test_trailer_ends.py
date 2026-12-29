"""Run: python3 -m unittest scripts/test_trailer_ends.py"""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_ends as te  # noqa: E402

BLACK = bytes(te.SIZE)


def moving(seconds):
    """A film: no two of its pictures are alike."""
    return [bytes((i * 37 + k * 11) % 200 + 20 for k in range(te.SIZE)) for i in range(seconds * te.RATE)]


def still(seconds, level=120):
    return [bytes([level]) * te.SIZE] * (seconds * te.RATE)


def card(seconds):
    small = bytes.fromhex(te.CARD)
    f = bytes(small[(y * 4 // te.HIGH) * 24 + (x // 4) * 3 + c] for y in range(te.HIGH) for x in range(te.WIDE) for c in range(3))
    return [f] * (seconds * te.RATE)


class TrailerEndsTest(unittest.TestCase):
    def test_netflix_card_is_left_out_whole(self):
        film = moving(15)
        self.assertEqual(len(film), te.over(film + [BLACK] * 2 + card(12)))
        self.assertEqual(len(film), te.over(film + [BLACK] * 2 + card(12) + [BLACK] * 3))

    def test_a_films_own_last_words_are_never_cut(self):
        # kullanıcı, 23 Aralık: "şu tarihte sinemalarda" is to be read.
        self.assertIsNone(te.over(moving(15) + still(6)))
        self.assertIsNone(te.over(moving(20)))
        self.assertIsNone(te.over([BLACK] * 40))

    def test_thin_words_changing_on_a_dark_ground_are_not_a_still_picture(self):
        # "Yapay" (29 Aralık): "directed by", "written by", "in select theaters Christmas Day", one after another.
        def words(at):
            f = bytearray([14, 18, 24] * (te.WIDE * te.HIGH))
            for x in range(at, at + 6):
                for c in range(3):
                    f[(9 * te.WIDE + x) * 3 + c] += 40
            return [bytes(f)] * (3 * te.RATE)
        self.assertIsNone(te.over(moving(15) + words(4) + words(12) + words(20) + words(9)))

    def test_a_long_still_picture_stands_five_seconds(self):
        self.assertEqual((15 + te.SHOWN) * te.RATE, te.over(moving(15) + still(12)))

    def test_each_video_is_looked_at_once(self):
        with tempfile.TemporaryDirectory() as folder:
            before, te.FILE = te.FILE, os.path.join(folder, "ends.json")
            try:
                asked = []

                def measure(id):
                    asked.append(id)
                    if id == "xbad":
                        raise OSError("closed")
                    return 89.0 if id == "xaaaa" else 0
                te.ends(["xaaaa", "xbbbb", "xbad"], measure)
                self.assertEqual({"xaaaa": 89.0}, te.ends(["xaaaa"], measure))
                self.assertEqual(1, asked.count("xaaaa"))
                with open(te.FILE) as f:
                    self.assertEqual({"xaaaa": 89.0}, json.load(f))
            finally:
                te.FILE = before


if __name__ == "__main__":
    unittest.main()
