"""Run: python3 -m unittest scripts/test_trailer_loudness.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_loudness as tl  # noqa: E402

APPLE = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=%d&id=1"


def day():
    return {"picks": [{"type": "movie", "id": 1, "title": "A", "apple": {"u": APPLE % 7, "w": 1920}, "dm": [{"k": "xa", "n": "Fragman"}]},
                      {"type": "tv", "id": 2, "title": "B", "apple_sub": {"u": APPLE % 8, "w": 1920, "s": 1, "l": "en"}, "own": [{"u": "https://k/a.mp4", "n": "x"}]}],
            "episode_trailers": [{"id": 2, "dm": "xb"}, {"id": 3, "own": "https://k/b.m3u8"}, {"id": 4, "video": "y"}]}


class TrailerLoudnessTest(unittest.TestCase):
    def test_every_one_of_lexias_own_is_listened_to(self):
        w = tl.wanted(day())
        self.assertEqual({"7", "8", "xa", "xb", "https://k/a.mp4", "https://k/b.m3u8"}, set(w))
        self.assertEqual((True, False), (w["7"][2], w["8"][2]))

    def test_once_each_and_what_is_gone_is_forgotten(self):
        d, memory, asked = day(), {"7": -24.0, "old": -9.0}, []

        def measure(where, what, turkish):
            asked.append(what)
            if what == "xb":
                raise OSError
            return None if what == "xa" else -15.5
        tl.fill(d, memory, measure=measure)
        self.assertNotIn(APPLE % 7, asked)
        self.assertEqual({"7": -24.0, "8": -15.5, "https://k/a.mp4": -15.5, "https://k/b.m3u8": -15.5}, d["loud"])
        self.assertEqual(memory, d["loud"])

    def test_the_time_is_kept(self):
        d = day()
        tl.fill(d, {}, minutes=0, measure=lambda *a: self.fail("late"))
        self.assertEqual({}, d["loud"])

    def test_what_ffmpeg_says(self):
        self.assertEqual(-23.1, tl.said("t: 1 I: -70.0 LUFS\nSummary:\n  Integrated loudness:\n    I:         -23.1 LUFS\n    Threshold: -33 LUFS"))
        self.assertIsNone(tl.said("    I:         -70.0 LUFS"))
        self.assertIsNone(tl.said("nothing"))

    def test_the_sound_the_tv_plays(self):
        def line(group, language, default, more=""):
            return f'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="{group}",LANGUAGE="{language}",CHANNELS="2",DEFAULT={default}{more},URI="https://vod-fa-aoc.tv.apple.com/{group}-{language}.m3u8"'
        l = "\n".join([line("audio-stereo", "en", "YES"), line("audio-stereo", "tr", "NO"), line("audio-stereo", "tr", "NO", ',CHARACTERISTICS="public.accessibility.describes-video"')])
        self.assertTrue(tl.apple_sound(l, True).endswith("audio-stereo-tr.m3u8"))
        self.assertTrue(tl.apple_sound(l, False).endswith("audio-stereo-en.m3u8"))


if __name__ == "__main__":
    unittest.main()
