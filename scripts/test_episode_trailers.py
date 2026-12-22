import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402

NOW = 1_797_969_600_000
HOUR = 3_600_000


def answer(*videos):
    """A search answer as YouTube gives it: (channel, title, age, id)."""
    items = []
    for channel, title, ago, vid in videos:
        v = {"videoId": vid, "title": {"runs": [{"text": title}]}, "ownerText": {"runs": [{"text": channel}]}}
        if ago:
            v["publishedTimeText"] = {"simpleText": ago}
        items.append({"videoRenderer": v})
    return {"contents": {"twoColumnSearchResultsRenderer": {"primaryContents": {"sectionListRenderer": {
        "contents": [{"itemSectionRenderer": {"contents": items}}]}}}}}


# YouTube's own titles of 22 Aralık 2026.
UZAK_SEHIR = [
    ("KanalD", "ETi Browni | Uzak Şehir 78. Bölüm 2. Fragman | Cihan, Alya'ya yüzük aldı!", "5 gün önce", "KANALD78_2a"),
    ("Uzak Şehir", "Uzak Şehir 78. Bölüm", "22 saat önce", "WHOLE78aaaa"),
    ("Uzak Şehir", "Alya, Cihan'ı Kurtardı! - Uzak Şehir 78. Bölüm (SON SAHNE)", "20 saat önce", "SCENE78aaaa"),
    ("Dizi Mi Bu", "Uzak Şehir 79. Bölüm 2. Fragmanı | Babam Ölüyor Cihan", "3 saat önce", "FAN79aaaaaa"),
    ("MHA TV", "Uzak Şehir 80. Bölüm 1. Fragman | Bebeği Kaybettik!", "1 saat önce", "FAN80aaaaaa"),
    ("Uzak Şehir", "Uzak Şehir 79. Bölüm 1. Tanıtım | \"Bu Akşam Düğün Var!\"", "22 saat önce", "OWN79aaaaaa"),
]


def newest(title, *videos):
    return et.newest(title, answer(*videos), NOW)


class EpisodeTrailersTest(unittest.TestCase):
    def test_the_newest_episodes_official_trailer_never_a_fans(self):
        self.assertEqual({"video": "OWN79aaaaaa", "episode": 79, "part": 1, "at": NOW - 22 * HOUR},
                         newest("Uzak Şehir", *UZAK_SEHIR))

    def test_an_episodes_second_trailer_comes_before_its_first(self):
        t = newest("Yeraltı",
                   ("NOW", "Yeraltı 28. Bölüm 1. Fragmanı", "5 gün önce", "NOW28_1aaaa"),
                   ("Yeraltı", "Yeraltı 28. Bölüm 2. Fragmanı - \"Efraim, PATLAT!\"", "17 dakika önce", "OWN28_2aaaa"))
        self.assertEqual(("OWN28_2aaaa", 28, 2), (t["video"], t["episode"], t["part"]))

    def test_another_series_of_the_channel_is_not_taken(self):
        t = newest("Menekşe",
                   ("STAR TV", "Sevdiğim Sensin 30. Bölüm Fragman (Final)", "4 saat önce", "STAR30aaaaa"),
                   ("Show TV", "Menekşe 13. Bölüm 1. Fragman | “Bunun hesabını vereceksin!”", "4 saat önce", "SHOW13aaaaa"))
        self.assertEqual("SHOW13aaaaa", t["video"])

    def test_a_number_in_the_name_or_a_season_is_not_the_episode(self):
        self.assertEqual(31, newest("Daha 17", ("Daha 17", "Daha 17 | 31. Bölüm 1. Fragmanı", "1 gün önce", "DAHA31aaaaa"))["episode"])
        self.assertEqual(2, newest("Eşref Tek", ("Eşref Tek", "Eşref Tek 1. Sezon 2. Bölüm Fragmanı Yayında!", "3 gün önce", "ESREF2aaaaa"))["episode"])

    def test_a_video_of_two_pages_is_official_when_both_are(self):
        title = "Güller ve Günahlar 46. Bölüm Fragmanı"
        for channel, ok in [("Güller ve Günahlar", True), ("Güller ve Günahlar ve KanalD", True), ("Güller ve Günahlar ve Dizi Merkezi", False)]:
            self.assertEqual(ok, newest("Güller ve Günahlar", (channel, title, "4 saat önce", "GULLER46aaa")) is not None, channel)

    def test_an_old_or_undated_trailer_is_no_news(self):
        title = "Eşref Rüya 47. Bölüm Final Fragmanı"
        for ago in ("6 ay önce", "2 hafta önce", "12 gün önce", None):
            self.assertIsNone(newest("Eşref Rüya", ("Eşref Rüya", title, ago, "RUYA47aaaaa")), ago)
        self.assertIsNotNone(newest("Eşref Rüya", ("Eşref Rüya", title, "2 gün önce", "RUYA47aaaaa")))

    def test_an_unexpected_answer_is_nothing(self):
        for odd in ({}, [], None, {"contents": {"videoRenderer": {"videoId": "x"}}}):
            self.assertIsNone(et.newest("Uzak Şehir", odd, NOW))

    def test_the_official_pages_are_the_apps_own_list(self):
        # Read from StreailerTrailers.kt: one list for the TV and the daily job.
        for name in ("Netflix Türkiye", "UIP Türkiye", "TRT 1", "KanalD", "Show TV", "NOW", "atv", "STAR TV", "Medyapım"):
            self.assertTrue(et.official("Uzak Şehir", name), name)
        for name in ("Dizi Treni", "Netflix Fan", "MHA TV", "Uzak Şehir Fan", "", "fragman veren sayfalar"):
            self.assertFalse(et.official("Uzak Şehir", name), name)

    def test_turkish_series_of_the_list_each_once(self):
        a = {"type": "tv", "id": 1, "title": "Uzak Şehir", "countries": ["TR"]}
        d = {"yerli_tv": {"shows": [{"pick": a}]}, "local": [dict(a), {"type": "movie", "id": 2, "title": "Film", "countries": ["TR"]}],
             "platforms": [{"type": "tv", "id": 3, "title": "The Rookie", "countries": ["US"]}, {"type": "tv", "id": 4, "title": "Çukur", "countries": ["TR"]}]}
        self.assertEqual({1: "Uzak Şehir", 4: "Çukur"}, et.series(d))

    def test_the_list_gets_what_was_found(self):
        d = {"local": [{"type": "tv", "id": 1, "title": "Uzak Şehir", "countries": ["TR"]},
                       {"type": "tv", "id": 4, "title": "Çukur", "countries": ["TR"]}]}
        found, answered = et.fill(d, NOW, lambda title: answer(*UZAK_SEHIR) if title == "Uzak Şehir" else answer())
        self.assertEqual((1, 2), (found, answered))
        self.assertEqual([{"id": 1, "title": "Uzak Şehir", "video": "OWN79aaaaaa", "episode": 79, "part": 1, "at": NOW - 22 * HOUR}],
                         d["episode_trailers"])

    def test_no_answer_leaves_the_day_without_them(self):
        def down(title):
            raise OSError("yok")
        d = {"local": [{"type": "tv", "id": 1, "title": "Uzak Şehir", "countries": ["TR"]}]}
        self.assertEqual((0, 0), et.fill(d, NOW, down))
        self.assertEqual([], d["episode_trailers"])


if __name__ == "__main__":
    unittest.main()
