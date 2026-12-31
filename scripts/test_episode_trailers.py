import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import episode_trailers as et  # noqa: E402

NOW = 1_797_969_600_000
HOUR = 3_600_000


OPENS = et.opens


def setUpModule():
    """No test asks YouTube whether a video plays, or what a page put out."""
    et.opens = lambda video: True
    et.feed = lambda page: []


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


class ClosedElsewhereTest(unittest.TestCase):
    """28 Aralık, YouTube's own answer: the maker's copy plays only on YouTube, the platform's everywhere. The TV
    could not play the first and showed the series' very first trailer in its place."""
    ESREF = [
        ("TİMSBİ Productions", "Eşref Tek 3. Bölüm Fragmanı | “Bütün İstanbul’da Beni Arıyorlar!”", "5 saat önce", "MkuRSVmbOZo"),
        ("Eşref Tek", "Eşref Tek 2. Bölüm Fragmanı | \"Eşref’in Ocağında Cesaretle Pişer Aş\"", "7 gün önce", "O4Kb1Q9ig_U"),
        ("Eşref Tek", "Eşref Tek 3. Bölüm Fragmanı | “Bütün İstanbul’da Beni Arıyorlar!”", "11 saat önce", "keQ6hr9k-n4"),
        ("Dizi Pause", "Eşref Tek 1. Sezon 3. Bölüm Fragmanı", "2 gün önce", "Um28eVCBIjQ"),
        ("Amazon Prime Video Türkiye", "3. Bölüm Fragmanı | Eşref Tek | Prime Video Türkiye", "11 saat önce", "Ty1l7N_ChpI"),
    ]
    CLOSED = {"MkuRSVmbOZo", "keQ6hr9k-n4"}

    def test_the_copy_that_plays_is_taken(self):
        t = et.newest("Eşref Tek", answer(*self.ESREF), NOW, lambda v: v not in self.CLOSED)
        self.assertEqual(("Ty1l7N_ChpI", 3), (t["video"], t["episode"]))

    def test_never_an_older_episodes_in_its_place(self):
        t = et.newest("Eşref Tek", answer(*self.ESREF), NOW, lambda v: v == "O4Kb1Q9ig_U")
        self.assertEqual(3, t["episode"])

    def test_a_closed_one_in_the_list_gives_way(self):
        old = {"id": 1, "video": "MkuRSVmbOZo", "episode": 3, "part": 1, "at": NOW}
        new = {**old, "video": "Ty1l7N_ChpI", "at": NOW - 6 * HOUR}
        self.assertEqual([new], et.merge([old], [new], lambda v: v not in self.CLOSED)[1])
        self.assertEqual([], et.merge([old], [new])[1])
        self.assertEqual([], et.merge([old], [{**new, "episode": 2}], lambda v: v not in self.CLOSED)[1])

    def test_what_youtube_answers(self):
        import unittest.mock as mock
        import urllib.error
        said = lambda code: mock.patch("urllib.request.urlopen", side_effect=urllib.error.HTTPError("", code, "", None, None))
        for code, ok in [(401, False), (403, False), (404, False), (429, True), (500, True)]:
            with said(code):
                self.assertEqual(ok, OPENS("Ty1l7N_ChpI"), code)
        with mock.patch("urllib.request.urlopen", side_effect=OSError("yok")):
            self.assertTrue(OPENS("Ty1l7N_ChpI"))


PRIME = et.PAGES["Prime Video Türkiye"]
OWN = "UC9KLY6Eftv__Ml3EQVbVasA"


def iso(ms):
    import datetime
    return datetime.datetime.fromtimestamp(ms / 1000, datetime.timezone.utc).isoformat()


def xml(*videos):
    """A page's feed as YouTube writes it: (channel, title, came at, id)."""
    from xml.sax.saxutils import escape
    return ('<?xml version="1.0" encoding="UTF-8"?><feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" '
            'xmlns:media="http://search.yahoo.com/mrss/" xmlns="http://www.w3.org/2005/Atom"><title>Sayfa</title>' + "".join(
                f"<entry><yt:videoId>{i}</yt:videoId><title>{escape(t)}</title><author><name>{escape(c)}</name></author>"
                f"<published>{iso(at)}</published></entry>" for c, t, at, i in videos) + "</feed>").encode()


class FeedTest(unittest.TestCase):
    """28 Aralık: "fragmanları daha sağlam alabileceğimiz yer var mı": what the pages put out, told by themselves."""
    # The page's own titles of that day.
    PRIME_SAID = [
        ("Amazon Prime Video Türkiye", "Yeni yıl kararlarının hiçbir işe yaramadığını düşünüyorum. | Ofis | Prime Video Türkiye", NOW - HOUR, "OFIS1aaaaaa"),
        ("Amazon Prime Video Türkiye", "3. Bölüm Fragmanı | Eşref Tek | Prime Video Türkiye", NOW - 11 * HOUR, "Ty1l7N_ChpI"),
    ]
    SHOWS = {"local": [{"type": "tv", "id": 337372, "title": "Eşref Tek", "countries": ["TR"]},
                       {"type": "tv", "id": 5, "title": "Mehmed: Fetihler Sultanı", "countries": ["TR"]}]}

    def test_the_name_after_the_episode(self):
        said = {PRIME: et.entries(xml(*self.PRIME_SAID))}
        self.assertEqual({"video": "Ty1l7N_ChpI", "episode": 3, "part": 1, "at": NOW - 11 * HOUR},
                         et.newest("Eşref Tek", {}, NOW, said=said))
        # Another series' name there is another series, and a part of a name is no name.
        self.assertIsNone(et.newest("Eşref", {}, NOW, said=said))
        self.assertIsNone(et.named("Ofis", "eşref tek 3. bölüm fragmanı | ofis | prime video türkiye"))

    def test_the_feed_comes_first_and_only_the_rest_is_searched(self):
        asked, searched = [], []
        d = {**self.SHOWS, "episode_trailers": [{"id": 5, "title": "Mehmed: Fetihler Sultanı", "video": "MEHMED96aaa", "episode": 96,
                                                 "part": 1, "at": NOW - 7 * 24 * HOUR, "page": OWN}]}

        def feed(page):
            asked.append(page)
            return et.entries(xml(*self.PRIME_SAID)) if page == PRIME else et.entries(xml(
                ("Mehmed: Fetihler Sultanı", "Mehmed: Fetihler Sultanı 97. Bölüm 2. Fragmanı @trt1", NOW - HOUR, "MEHMED97bbb"))) if page == OWN else []

        found, answered = et.fill(d, NOW, lambda t: searched.append(t) or answer(), None, feed, all_searched=False)
        self.assertEqual((2, 2, []), (found, answered, searched))
        self.assertIn(OWN, asked)
        # Its own page is remembered for the next look; the pages everybody knows need not be.
        self.assertEqual([None, OWN], [t.get("page") for t in d["episode_trailers"]])
        self.assertEqual((97, 2), (d["episode_trailers"][1]["episode"], d["episode_trailers"][1]["part"]))

    def test_a_page_that_does_not_answer_leaves_it_to_the_search(self):
        def feed(page):
            raise OSError("yok")
        d = dict(self.SHOWS)
        et.fill(d, NOW, lambda t: answer(("Eşref Tek", "Eşref Tek 3. Bölüm Fragmanı", "2 saat önce", "ESREF3aaaaa")) if t == "Eşref Tek" else answer(),
                None, feed, all_searched=False)
        self.assertEqual(["ESREF3aaaaa"], [t["video"] for t in d["episode_trailers"]])

    def test_the_search_tells_the_page_it_was_on(self):
        a = answer(("Mehmed: Fetihler Sultanı", "Mehmed: Fetihler Sultanı 97. Bölüm 2. Fragmanı @trt1", "1 saat önce", "MEHMED97bbb"))
        for v in et.every(a, "videoRenderer"):
            v["ownerText"]["runs"][0]["navigationEndpoint"] = {"browseEndpoint": {"browseId": OWN}}
        self.assertEqual(OWN, et.newest("Mehmed: Fetihler Sultanı", a, NOW)["page"])

    def test_an_old_one_is_no_news_and_a_fans_is_none(self):
        said = {"x": et.entries(xml(("Prime Video Türkiye", "Eşref Tek 2. Bölüm Fragmanı", NOW - 9 * 24 * HOUR, "ESREF2aaaaa"),
                                    ("Dizi Pause", "Eşref Tek 4. Bölüm Fragmanı", NOW - HOUR, "FAN4aaaaaaa")))}
        self.assertIsNone(et.newest("Eşref Tek", {}, NOW, said=said))


class ThroughTheDayTest(unittest.TestCase):
    """28 Aralık: Eşref Tek's 3rd episode's trailer came in the morning; the night's list had the 2nd's until the next one."""
    OLD = {"id": 337372, "title": "Eşref Tek", "video": "ESREF2aaaaa", "episode": 2, "part": 1, "at": NOW - 8 * 24 * HOUR}

    def new(self, **x):
        return {**self.OLD, "video": "ESREF3aaaaa", "episode": 3, "at": NOW - 2 * HOUR, **x}

    def test_the_new_episodes_trailer_takes_the_old_ones_place(self):
        other = {**self.OLD, "id": 1, "title": "Uzak Şehir", "video": "UZAK79aaaaa", "episode": 79}
        now, came = et.merge([self.OLD, other], [self.new()])
        self.assertEqual(["ESREF3aaaaa", "UZAK79aaaaa"], [t["video"] for t in now])
        self.assertEqual([3], [t["episode"] for t in came])

    def test_nothing_new_is_nothing_to_write(self):
        self.assertEqual(([self.OLD], []), et.merge([self.OLD], [{**self.OLD, "at": NOW}]))
        self.assertEqual(([self.OLD], []), et.merge([self.OLD], []))

    def test_an_older_answer_does_not_take_it_back(self):
        second = self.new(part=2, video="ESREF3bbbbb")
        self.assertEqual([], et.merge([second], [self.new(at=NOW)])[1])
        self.assertEqual([], et.merge([self.new()], [self.OLD])[1])

    def test_a_new_season_counted_from_one_is_new(self):
        self.assertEqual(1, len(et.merge([self.OLD], [self.new(episode=1)])[1]))

    def test_the_file_is_written_only_when_one_came(self):
        import json, os, tempfile
        show = {"type": "tv", "id": 337372, "title": "Eşref Tek", "countries": ["TR"]}
        tmdb = lambda path, **q: {"last_episode_to_air": {"season_number": 1, "episode_number": 2, "air_date": "2026-12-22"},
                                  "next_episode_to_air": {"season_number": 1, "episode_number": 3, "air_date": "2026-12-29"}}
        found = lambda title: answer(("Prime Video Türkiye", "Eşref Tek 3. Bölüm Fragmanı", "2 saat önce", "ESREF3aaaaa"))
        kept, et.PICK = et.PICK, os.path.join(tempfile.mkdtemp(), "pick.json")
        try:
            with open(et.PICK, "w", encoding="utf-8") as f:
                json.dump({"date": "2026-12-28", "local": [show], "episode_trailers": [self.OLD]}, f)
            self.assertEqual(1, et.refresh(NOW, tmdb, found, lambda: []))
            with open(et.PICK, encoding="utf-8") as f:
                d = json.load(f)
            self.assertEqual(("2026-12-28", [show]), (d["date"], d["local"]))
            self.assertEqual({"season": 1, "episode": 3, "date": "2026-12-29"}, d["episode_trailers"][0]["of"])
            before = os.stat(et.PICK).st_mtime_ns
            self.assertEqual(0, et.refresh(NOW, tmdb, found, lambda: []))
            self.assertEqual(before, os.stat(et.PICK).st_mtime_ns)
        finally:
            et.PICK = kept


def page(*videos, more=None):
    """A page of the channel's videos as YouTube gives it: (title, age, id)."""
    items = [{"richItemRenderer": {"content": {"lockupViewModel": {"contentId": vid, "metadata": {"lockupMetadataViewModel": {
        "title": {"content": title}, "metadata": {"contentMetadataViewModel": {"metadataRows": [{"metadataParts": [
            {"text": {"content": "37\xa0B görüntüleme"}}, {"text": {"content": ago}}]}]}}}}}}}} for title, ago, vid in videos]
    if more:
        items.append({"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": more}}}})
    return {"contents": items, "chips": {"continuationCommand": {"token": "ANOTHER"}}}


# "TV Promos" on 22 Aralık 2026.
PROMOS = [
    ("The Pitt Season 3 Trailer (HD) Noah Wyle medical drama", "1 gün önce", "PITTs3aaaaa"),
    ("Dexter: Resurrection 2x09 Promo \"Credit Where Credit Is Due\" (HD)", "4 gün önce", "DEXTER209aa"),
    ("Dexter: Resurrection 2x08 Promo \"Rule Number One\" (HD)", "7 gün önce", "DEXTER208aa"),
    ("9-1-1 10x07 Promo (HD)", "2 gün önce", "NINE1007aaa"),
    ("Georgie & Mandy's First Marriage 3x10 / 3x11 Promo (HD) Young Sheldon spinoff series", "3 gün önce", "GEORGIE310a"),
    ("FBI 9x10 Promo (HD)", "12 gün önce", "FBI910aaaaa"),
]


def tmdb(path, **q):
    """TMDB's answers for them; two series are called "FBI"-like names to choose between."""
    shows = {10: ("Dexter: Diriliş", "Dexter: Resurrection", 2), 20: ("9-1-1", "9-1-1", 10), 21: ("9-1-1: Lone Star", "9-1-1: Lone Star", 5),
             30: ("Georgie & Mandy's First Marriage", "Georgie & Mandy's First Marriage", 3)}
    if path == "search/tv":
        words = et.plain(q["query"])
        return {"results": [{"id": i, "name": n, "original_name": o} for i, (n, o, _) in sorted(shows.items(), reverse=True) if words in et.plain(o)]}
    return {"last_episode_to_air": {"season_number": shows[int(path.split("/")[1])][2]}}


class PromosTest(unittest.TestCase):
    """Yabancı diziler (kullanıcı, 22 Aralık: "yabancı dizi için de yap"): the networks' episode promos, gathered by "TV Promos"."""

    def test_each_series_newest_episode_promo(self):
        got = et.promos([page(*PROMOS)], NOW)
        self.assertEqual({"video": "DEXTER209aa", "season": 2, "episode": 9, "part": 1, "at": NOW - 96 * HOUR}, got["Dexter: Resurrection"])
        self.assertEqual("NINE1007aaa", got["9-1-1"]["video"])
        self.assertEqual((3, 10), (got["Georgie & Mandy's First Marriage"]["season"], got["Georgie & Mandy's First Marriage"]["episode"]))
        # Season trailers (TMDB has them) and old promos are not episode news.
        self.assertEqual(3, len(got))

    def test_the_next_page_is_followed_not_another_list(self):
        self.assertEqual("NEXT", et.more(page(*PROMOS, more="NEXT")))
        self.assertIsNone(et.more(page(*PROMOS)))

    def test_the_series_is_found_by_its_whole_name(self):
        self.assertEqual((20, "9-1-1"), et.identify("9-1-1", 10, tmdb))
        self.assertEqual((10, "Dexter: Diriliş"), et.identify("Dexter: Resurrection", 2, tmdb))
        self.assertIsNone(et.identify("Boston Blue", 2, tmdb))
        # An old series of the same name is far from this season.
        self.assertIsNone(et.identify("9-1-1", 1, tmdb))

    def test_they_join_the_turkish_ones(self):
        d = {"episode_trailers": [{"id": 1, "video": "OWN79aaaaaa"}, {"id": 20, "video": "KEEPaaaaaaa"}]}
        self.assertEqual(2, et.fill_foreign(d, NOW, lambda: [page(*PROMOS)], tmdb))
        self.assertEqual([(1, "OWN79aaaaaa"), (20, "KEEPaaaaaaa"), (10, "DEXTER209aa"), (30, "GEORGIE310a")],
                         [(t["id"], t["video"]) for t in d["episode_trailers"]])
        self.assertEqual(("Dexter: Diriliş", 2, 9), tuple(d["episode_trailers"][2][k] for k in ("title", "season", "episode")))

    def test_tmdb_failing_for_one_leaves_the_others(self):
        def shaky(path, **q):
            if "Dexter" in q.get("query", ""):
                raise OSError("yok")
            return tmdb(path, **q)
        d = {"episode_trailers": []}
        self.assertEqual(2, et.fill_foreign(d, NOW, lambda: [page(*PROMOS)], shaky))


def show(last, following=None, *sizes):
    """A series as TMDB tells it: its last and next episode (season, number, day), episodes in each season."""
    def ep(e):
        return e and {"season_number": e[0], "episode_number": e[1], "air_date": e[2]}
    return {"last_episode_to_air": ep(last), "next_episode_to_air": ep(following),
            "seasons": [{"season_number": 0, "episode_count": 9}] + [{"season_number": i + 1, "episode_count": n} for i, n in enumerate(sizes)]}


class WhichEpisodeTest(unittest.TestCase):
    """TV, 23 Aralık: the trailer of an episode already being watched was told. The list says which episode it is for,
    as TMDB counts it (the channel's "79. bölüm" is the third season's 16th there), with its day."""

    def of(self, number, s, **more):
        got = et.placed({"episode": number, **more}, s)
        return got and (got["season"], got["episode"], got["date"])

    def test_the_channels_number_is_found_in_its_season(self):
        uzak = show((3, 15, "2026-12-21"), (3, 16, "2027-01-04"), 28, 35, 20)
        self.assertEqual((3, 16, "2027-01-04"), self.of(79, uzak))
        # The one already out, and one two ahead (a series on every day), whose day is not known.
        self.assertEqual((3, 15, "2026-12-21"), self.of(78, uzak))
        self.assertEqual((3, 17, ""), self.of(80, uzak))
        self.assertEqual((3, 13, ""), self.of(76, uzak))

    def test_a_series_that_counts_each_season_from_one(self):
        self.assertEqual((2, 9, "2026-12-27"), self.of(9, show((2, 8, "2026-12-20"), (2, 9, "2026-12-27"), 12, 12)))

    def test_the_first_of_a_new_season(self):
        self.assertEqual((2, 1, "2026-12-27"), self.of(14, show((1, 13, "2026-06-20"), (2, 1, "2026-12-27"), 13, 12)))

    def test_no_next_day_known(self):
        self.assertEqual((1, 26, ""), self.of(26, show((1, 25, "2026-12-17"), None, 25)))

    def test_a_series_not_begun(self):
        self.assertEqual((1, 1, "2026-12-27"), self.of(1, show(None, (1, 1, "2026-12-27"), 8)))

    def test_numbers_that_do_not_fit_are_left_unsaid(self):
        self.assertIsNone(self.of(457, show((15, 9, "2026-12-19"), None, *[30] * 15)))
        self.assertIsNone(self.of(5, {}))

    def test_a_foreign_series_says_its_season_itself(self):
        s = show((2, 8, "2026-12-20"), (2, 9, "2026-12-27"), 10, 10)
        self.assertEqual((2, 9, "2026-12-27"), self.of(9, s, season=2))
        self.assertEqual((2, 8, "2026-12-20"), self.of(8, s, season=2))

    def test_the_list_carries_it_and_one_failure_spoils_nothing(self):
        def answers(path, **q):
            if path == "tv/2":
                raise OSError("yok")
            return show((3, 15, "2026-12-21"), (3, 16, "2027-01-04"), 28, 35, 20)
        d = {"episode_trailers": [{"id": 1, "episode": 79}, {"id": 2, "episode": 4}]}
        self.assertEqual(1, et.place(d, answers))
        self.assertEqual({"season": 3, "episode": 16, "date": "2027-01-04"}, d["episode_trailers"][0]["of"])
        self.assertNotIn("of", d["episode_trailers"][1])

    def test_the_episodes_before_the_newest_keep_their_video(self):
        """31 Aralık: Eşref Tek's third episode had no picture; a frame of its own trailer stands there on the TV."""
        t = lambda n, video, **more: {"id": 7, "video": video, "episode": n, "of": {"season": 1, "episode": n, "date": ""}, **more}
        before = {"episode_videos": {f"7:1:{n}": "AAAAAAAAAA%d" % n for n in range(1, 9)}, "episode_trailers": [t(9, "BBBBBBBBBB9")]}
        d = {"episode_trailers": [t(10, "CCCCCCCCC10"), {"id": 8, "video": "DDDDDDDDDD1", "episode": 4, "season": 2}, {"id": 9, "video": "EEEEEEEEEE1", "episode": 4}]}
        et.remember(d, before)
        # The last eight, in the order of the episodes, not of the letters (10 after 9).
        self.assertEqual([f"7:1:{n}" for n in range(3, 11)], sorted((k for k in d["episode_videos"] if k.startswith("7:")), key=lambda k: int(k[4:])))
        self.assertEqual("CCCCCCCCC10", d["episode_videos"]["7:1:10"])
        self.assertEqual("DDDDDDDDDD1", d["episode_videos"]["8:2:4"])
        # Which episode it is for is not known: said of none.
        self.assertFalse([k for k in d["episode_videos"] if k.startswith("9:")])


if __name__ == "__main__":
    unittest.main()
