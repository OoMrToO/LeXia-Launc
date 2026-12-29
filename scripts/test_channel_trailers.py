"""Run: python3 -m unittest scripts/test_channel_trailers.py"""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import channel_trailers as ct  # noqa: E402

NOW = 1_798_500_000_000
KD = "https://kanaldvod.duhnet.tv/hls/-/I3/us_79_3/us_79_3.smil/playlist.m3u8"
ATV = "https://httxxkbiqd.erbvr.com/vms/2/11/20/21120d00-eff2/21120d00-eff2_1080p_3000k.mp4"
SHOW = "https://vmcdn.ciner.com.tr/ht/2026/12/28/DEFB20BE_1920x1080.mp4"


def video(u):
    return f'<script type="application/ld+json">{{"@type":"VideoObject","contentUrl":"{u}"}}</script>'


class Gone(OSError):
    code = 404


def net(pages):
    def get(url, first=0):
        if url not in pages:
            raise Gone(url)
        return pages[url]
    return get


def ep(title, episode, part=1, **more):
    return {"id": 7, "title": title, "video": "abcdefghijk", "episode": episode, "part": part, "at": NOW - 1000, **more}


UZAK = {
    ct.KANAL_D + "/uzak-sehir/fragmanlar": '<a href="/uzak-sehir/fragmanlar/uzak-sehir-79-bolum-fragmani"><a href="/uzak-sehir/fragmanlar/uzak-sehir-79-bolum-3-fragman">'
                                           '<a href="/uzak-sehir/fragmanlar/uzak-sehir-79-bolum-on-izleme">',
    ct.KANAL_D + "/uzak-sehir/fragmanlar/uzak-sehir-79-bolum-3-fragman": video(KD),
    ct.KANAL_D + "/uzak-sehir/fragmanlar/uzak-sehir-1-bolum-fragmani": video(KD.replace("79_3", "1")),
    KD: "#EXTM3U\n#EXT-X-STREAM-INF:RESOLUTION=1920x1080\na",
    KD.replace("79_3", "1"): "#EXTM3U\n#EXT-X-STREAM-INF:RESOLUTION=1920x1080\na",
}


class ChannelTrailersTest(unittest.TestCase):
    def own(self, t, pages):
        d = {"episode_trailers": [t]}
        self.new = ct.fill(d, NOW, net(pages))
        return d["episode_trailers"][0].get("own")

    def test_what_a_pages_address_says(self):
        for name, at in (("uzak-sehir-79-bolum-3-fragman", (79, 3)), ("daha-17-21-bolum-fragmani-2", (21, 2)), ("28-bolum-1-fragman", (28, 1)),
                         ("274-bolum-fragmani-baris-baktas", (274, 1)), ("153-bolum-fragmani", (153, 1)), ("46-bolum-on-izleme", None),
                         ("456-bolum-2-teaseri", None), ("1-bolum-fragmanlari", None)):
            self.assertEqual(at, ct.told(name), name)

    def test_the_very_same_trailer_only(self):
        self.assertEqual(KD, self.own(ep("Uzak Şehir", 79, 3), UZAK))
        self.assertEqual(1, self.new)
        # The episode's second one is not up there: YouTube's plays, never another in its place.
        self.assertIsNone(self.own(ep("Uzak Şehir", 79, 2), UZAK))
        self.assertIsNone(self.own(ep("Uzak Şehir", 80, 1), UZAK))

    def test_atv_and_show_tv(self):
        a = "/alti-ustu-istanbul/28-bolum-1-fragman/izle"
        self.assertEqual(ATV, self.own(ep("Altı Üstü İstanbul", 28), {
            ct.ATV + "/alti-ustu-istanbul/fragman": f'<a href="{a}">', ct.ATV + a: video(ATV), ATV: "video/mp4"}))
        s = "/programlar/fragman/guldur-guldur-457-bolum-fragmani/137001"
        self.assertEqual(SHOW, self.own(ep("Güldür Güldür Show", 457), {
            ct.SHOW + "/dizi-fragmanlari": '<a href="/programlar/tanitim/guldur-guldur/1534">',
            ct.SHOW + "/programlar/tanitim/guldur-guldur/1534": f'<a href="{s}">', ct.SHOW + s: video(SHOW), SHOW: "video/mp4"}))

    def test_only_what_opens_sharp_from_the_channels_own_servers(self):
        t = ep("Uzak Şehir", 79, 3)
        self.assertIsNone(self.own(dict(t), {**UZAK, KD: "#EXTM3U\n#EXT-X-STREAM-INF:RESOLUTION=1280x720\na"}))
        self.assertIsNone(self.own(dict(t), {k: v for k, v in UZAK.items() if k != KD}))
        page = ct.KANAL_D + "/uzak-sehir/fragmanlar/uzak-sehir-79-bolum-3-fragman"
        self.assertIsNone(self.own(dict(t), {**UZAK, page: video("https://example.com/a_1920x1080.mp4")}))

    def test_a_channel_that_does_not_answer_takes_nothing_away(self):
        def closed(url, first=0):
            raise OSError("ağ")
        d = {"episode_trailers": [ep("Uzak Şehir", 79, 3, own=KD)]}
        self.assertEqual(0, ct.fill(d, NOW, closed))
        self.assertEqual(KD, d["episode_trailers"][0]["own"])

    def test_a_series_with_nothing_else_gets_its_first_one(self):
        x = {"type": "tv", "id": 7, "title": "Uzak Şehir", "countries": ["TR"], "trailer": "abcdefghijk", "trailers": [{"k": "abcdefghijk", "n": "Fragman"}]}
        has = dict(x, id=8, dm=[{"k": "xaaaaa1", "n": "Fragman"}])
        d = {"series": [x, has]}
        ct.fill(d, NOW, net(UZAK))
        self.assertEqual([{"u": KD.replace("79_3", "1"), "n": "1. bölüm fragmanı"}], x["own"])
        self.assertNotIn("own", has)

    def test_through_the_day_only_the_new_ones_are_asked_about(self):
        asked = []

        def get(url, first=0):
            asked.append(url)
            return net(UZAK)(url, first)
        d = {"episode_trailers": [ep("Uzak Şehir", 79, 3, own=KD), dict(ep("Uzak Şehir", 79, 3), at=NOW - 3 * ct.LATELY), dict(ep("Dexter", 7), season=4)]}
        self.assertEqual(0, ct.fill(d, NOW, get, only_new=True))
        self.assertEqual([], asked)


if __name__ == "__main__":
    unittest.main()
