"""Run: python3 -m unittest scripts/test_trailer_loudness.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_loudness as tl  # noqa: E402


def day():
    return {"picks": [{"type": "movie", "id": 1, "title": "A"}, {"type": "tv", "id": 2, "title": "B", "own": [{"u": "https://k/a.mp4", "n": "x"}]}],
            "episode_trailers": [{"id": 3, "own": "https://k/b.m3u8"}, {"id": 4, "video": "y"}, {"id": 5, "own": "https://k/c.mp4"}]}


class TrailerLoudnessTest(unittest.TestCase):
    def test_every_one_of_the_channels_is_listened_to(self):
        self.assertEqual({"https://k/a.mp4", "https://k/b.m3u8", "https://k/c.mp4"}, tl.wanted(day()))

    def test_once_each_and_what_is_gone_is_forgotten(self):
        d, memory, asked = day(), {"https://k/a.mp4": -24.0, "old": -9.0}, []

        def measure(what):
            asked.append(what)
            if what == "https://k/c.mp4":
                raise OSError
            return -15.5
        tl.fill(d, memory, measure=measure)
        self.assertNotIn("https://k/a.mp4", asked)
        self.assertEqual({"https://k/a.mp4": -24.0, "https://k/b.m3u8": -15.5}, d["loud"])
        self.assertEqual(memory, d["loud"])

    def test_the_time_is_kept(self):
        d = day()
        tl.fill(d, {}, minutes=0, measure=lambda *a: self.fail("late"))
        self.assertEqual({}, d["loud"])

    def test_what_ffmpeg_says(self):
        self.assertEqual(-23.1, tl.said("t: 1 I: -70.0 LUFS\nSummary:\n  Integrated loudness:\n    I:         -23.1 LUFS\n    Threshold: -33 LUFS"))
        self.assertIsNone(tl.said("    I:         -70.0 LUFS"))
        self.assertIsNone(tl.said("nothing"))


if __name__ == "__main__":
    unittest.main()
