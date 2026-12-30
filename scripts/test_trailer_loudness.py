"""Run: python3 -m unittest scripts/test_trailer_loudness.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import trailer_loudness as tl  # noqa: E402


def day():
    return {"picks": [{"type": "tv", "id": 2, "title": "B", "own": [{"u": "https://k/a.mp4", "n": "x"}, {"u": "https://k/c.mp4", "n": "y"}]}, {"type": "movie", "id": 1, "title": "A"}],
            "episode_trailers": [{"id": 3, "own": "https://k/b.m3u8"}, {"id": 2, "own": "https://k/a.mp4"}, {"id": 4, "video": "y"}]}


class TrailerLoudnessTest(unittest.TestCase):
    def test_every_one_of_lexias_own_is_listened_to(self):
        self.assertEqual(["https://k/a.mp4", "https://k/c.mp4", "https://k/b.m3u8"], tl.wanted(day()))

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

    def test_the_smallest_of_a_list_is_heard(self):
        listing = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=900\nbig.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=100\nsmall.m3u8\n"
        self.assertEqual("https://k/x/small.m3u8", tl.smallest("https://k/x/list.m3u8", listing))

    def test_the_time_is_kept(self):
        d = day()
        tl.fill(d, {}, minutes=0, measure=lambda *a: self.fail("late"))
        self.assertEqual({}, d["loud"])

    def test_apples_are_listened_to_in_turkish(self):
        u = "https://play-edge.itunes.apple.com/x/playlist.m3u8?a=1"
        self.assertEqual([u], tl.wanted({"picks": [{"title": "A", "atv": {"u": u, "w": 1912, "d": 1}}]}))
        track = lambda l, n, more="": f'#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio-stereo",LANGUAGE="{l}",DEFAULT={"YES" if l == "en" else "NO"},CHANNELS="{n}"{more},URI="https://x/{l}{n}.m3u8"'
        blind = track("tr", 2, ',CHARACTERISTICS="public.accessibility.describes-video"')
        self.assertEqual("https://x/tr2.m3u8", tl.apple_sound("\n".join([track("en", 2), track("tr", 6), track("tr", 2)])))
        self.assertEqual("https://x/en2.m3u8", tl.apple_sound("\n".join([track("en", 2), blind])))

    def test_what_ffmpeg_says(self):
        self.assertEqual(-23.1, tl.said("t: 1 I: -70.0 LUFS\nSummary:\n  Integrated loudness:\n    I:         -23.1 LUFS\n    Threshold: -33 LUFS"))
        self.assertIsNone(tl.said("    I:         -70.0 LUFS"))
        self.assertIsNone(tl.said("nothing"))


if __name__ == "__main__":
    unittest.main()
