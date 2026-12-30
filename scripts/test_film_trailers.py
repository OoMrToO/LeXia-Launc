import datetime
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
        self.assertEqual({"Son Durak: Kan Bağı": "UWMzKXsY9A4", "Ennio": "ennio2aaaaa"}, ft.order(d, self.look, lambda v: True))
        self.assertEqual([{"k": "UWMzKXsY9A4", "n": "Orijinal fragman (1)"}, {"k": "xitSoRbHJ50", "n": "Orijinal fragman (2)"}],
                         d["picks"][0]["trailers"])
        self.assertEqual("ennio2aaaaa", d["local"][0]["trailer"])

    def test_the_rest_is_left_as_it_is_and_not_asked_about(self):
        d = {"picks": [film("Wonka", ("JIHbW_oYapk", "Türkçe dublaj fragman"), ("DMBMKLnqfSk", "Türkçe altyazılı fragman"))]}
        self.assertEqual({}, ft.order(d, self.look, lambda v: True))
        self.assertEqual((["JIHbW_oYapk"], "JIHbW_oYapk"), (self.asked, d["picks"][0]["trailer"]))

    def test_with_nothing_better_it_stays(self):
        d = {"picks": [film("Tek", ("closedaaaaa", "Orijinal fragman"))]}
        self.assertEqual({}, ft.order(d, self.look, lambda v: True))

    def test_one_closed_to_turkiye_goes_behind_one_that_is_open(self):
        """29 Aralık: "The Apothecary Diaries" opened with one for Asia alone; "Yapay"s, for Türkiye alone, does not open where this runs."""
        embed = 'x previewPlayabilityStatus\\":{\\"status\\":\\"%s\\",\\"reason'

        def of(status, regions=None):
            asked = []

            def get(url):
                asked.append(url)
                return embed % status if "/embed/" in url else '<meta itemprop="regionsAllowed" content="%s">' % regions if regions is not None else ""
            return ft.here("aaaaaaaaaaa", get), len(asked)
        self.assertEqual((True, 1), of("OK"))
        self.assertEqual((False, 2), of("UNPLAYABLE", "AF,BD,BN"))
        self.assertEqual((False, 2), of("UNPLAYABLE", ""))
        self.assertEqual((True, 2), of("UNPLAYABLE", "TR"))
        # Not told this time (its page comes without it now and then): asked again the next day, nothing is moved.
        self.assertEqual((None, 2), of("UNPLAYABLE"))
        d, memory = {"picks": [film("Tek", ("asiaaaaaaaa", "Orijinal fragman"), ("worldaaaaaa", "Orijinal fragman"))]}, {}
        self.assertEqual(({}, {"open": {}}), (ft.order(d, self.look, lambda v: None, memory, TODAY), memory))
        self.assertEqual((True, 1), of("LOGIN_REQUIRED", ""))

        asked, memory = [], {}
        here = lambda v: not asked.append(v) and v != "asiaaaaaaaa"
        for day in (TODAY, TODAY + datetime.timedelta(days=5)):
            d = {"picks": [film("Eczacı", ("asiaaaaaaaa", "Orijinal fragman (1)"), ("worldaaaaaa", "Orijinal fragman (2)"))]}
            self.assertEqual({"Eczacı": "worldaaaaaa"}, ft.order(d, self.look, here, memory, day))
        self.assertEqual(["asiaaaaaaaa", "worldaaaaaa"], asked, "asked once a month")
        ft.order({"picks": []}, self.look, here, memory, TODAY)
        self.assertEqual({}, memory["open"])

    def test_one_with_nothing_to_read_gives_way_to_the_same_films_with_words(self):
        d = {"picks": [film("In the Grey", ("nufP15iN4GE", "Orijinal fragman"), ("HVCAewLf6e8", "Orijinal kısa tanıtım")),
                       film("Başka", ("baskaaaaaaa", "Orijinal fragman"))]}
        self.assertEqual({"In the Grey": "HVCAewLf6e8"}, ft.better(d, self.look))
        self.assertEqual([("HVCAewLf6e8", "Orijinal kısa tanıtım"), ("nufP15iN4GE", "Orijinal fragman")], [(t["k"], t["n"]) for t in d["picks"][0]["trailers"]])
        self.assertEqual("baskaaaaaaa", d["picks"][1]["trailer"])
        self.assertEqual("jEDaVHmw7r4", d["better"]["Wb9um_4j2tM"], "Evde Tek Başına is in no list: the TV is told")

    def test_a_small_one_gives_way_to_one_tmdb_does_not_have(self):
        """30 Aralık ("kalite düşmesin"): the list's only one of this film is 720p on YouTube."""
        self.LOOKS = {**self.LOOKS, "jEDaVHmw7r4": ft.GONE}
        d = {"picks": [film("Bu Kız Beni Aşar", ("oWJJGXvL7PM", "Orijinal fragman"))]}
        self.assertEqual({"Bu Kız Beni Aşar": "3F0XwZex1jQ"}, ft.better(d, self.look))
        self.assertEqual([("3F0XwZex1jQ", "Orijinal fragman (1)"), ("oWJJGXvL7PM", "Orijinal fragman (2)")], [(t["k"], t["n"]) for t in d["picks"][0]["trailers"]])
        self.assertFalse(set(d["better"]) & {"dzdpqRGA1qc", "Wb9um_4j2tM"}, "one that is gone is not told of")

    def test_what_is_gone_from_youtube_is_offered_no_more(self):
        """29 Aralık: Tarot's list had two deleted ones behind its trailer."""
        looks = {"GGN26Q0MVVI": ft.GONE, "e-SIA7_YGCA": ft.GONE, "ZEtW1VQW9Vc": ft.GONE, "c393k8z45cw": ft.CLOSED}
        look = lambda v: looks.get(v, ft.GOOD)
        d = {"picks": [film("Tarot", ("tarot1aaaaa", "Türkçe altyazılı fragman (1)"), ("GGN26Q0MVVI", "Türkçe altyazılı fragman (2)"),
                            ("e-SIA7_YGCA", "Türkçe altyazılı fragman (3)")),
                       film("Seksenler", ("ZEtW1VQW9Vc", "Türkçe fragman")), film("Kapalı", ("c393k8z45cw", "Türkçe fragman"), ("kapali2aaaa", "Türkçe fragman"))]
             + [film(f"Film {i}", (f"film{i:07}", "Orijinal fragman")) for i in range(60)]}
        self.assertEqual(3, ft.sweep(d, look))
        self.assertEqual([{"k": "tarot1aaaaa", "n": "Türkçe altyazılı fragman"}], d["picks"][0]["trailers"])
        # Its only one: the TV looks for another by itself. One closed to other apps may play in LeXia's own player.
        self.assertEqual(("ZEtW1VQW9Vc", 1, 2), (d["picks"][1]["trailer"], len(d["picks"][1]["trailers"]), len(d["picks"][2]["trailers"])))

    def test_a_title_whose_every_trailer_is_dead_is_one_without(self):
        """30 Aralık (kullanıcı: "bir sorun eksik kalmasın"): "Seksenler" and four more had one trailer, deleted or closed to
        other apps. It counted as theirs, so none was looked for, and "Fragman" opened nothing."""
        looks = {"ZEtW1VQW9Vc": ft.GONE, "wx_jIrlEKjY": ft.CLOSED, "tarot2aaaaa": ft.GONE}
        look = lambda v: looks.get(v, ft.GOOD)
        d = {"picks": [film("Seksenler", ("ZEtW1VQW9Vc", "Türkçe fragman")), film("Arda", ("wx_jIrlEKjY", "Türkçe fragman")),
                       film("Tarot", ("tarot1aaaaa", "Türkçe fragman (1)"), ("tarot2aaaaa", "Türkçe fragman (2)"))]
             + [film(f"Film {i}", (f"film{i:07}", "Orijinal fragman")) for i in range(60)]}
        self.assertEqual(["Arda", "Seksenler"], ft.dead(d, look))
        self.assertEqual([("", []), ("", [])], [(x["trailer"], x["trailers"]) for x in d["picks"][:2]])
        self.assertEqual("tarot1aaaaa", d["picks"][2]["trailer"])
        refused = {"picks": [film(f"Film {i}", (f"film{i:07}", "Fragman")) for i in range(60)]}
        self.assertEqual([], ft.dead(refused, lambda v: ft.GONE), "YouTube shutting this job out is not films' trailers going")
        self.assertEqual("film0000000", refused["picks"][0]["trailer"])

    def test_youtubes_own_name_says_what_tmdbs_leaves_out(self):
        """30 Aralık: "Dexter: Resurrection" stood as "Türkçe fragman", which the TV offers as dubbed; its name on YouTube says "Türkçe Altyazılı"."""
        d = {"picks": [film("Dexter", ("dexter1aaaa", "Türkçe fragman (1)"), ("dexter2aaaa", "Türkçe fragman (2)"), ("dexter3aaaa", "Türkçe altyazılı fragman")),
                       film("Godzilla", ("godzillaaaa", "Türkçe kısa tanıtım")), film("Yok", ("sessizaaaaa", "Türkçe fragman"), ("orijinalaaa", "Orijinal fragman"))],
             "local": [{**film("Arap Kadri", ("arapaaaaaaa", "Türkçe fragman")), "countries": ["TR"]}]}
        called = {"dexter1aaaa": "Dexter: Resurrection | Resmi Fragman | Türkçe Altyazılı | HD", "dexter2aaaa": "Dexter: Resurrection | Fragman",
                  "godzillaaaa": "Godzilla Minus Zero | Alt Yazılı Teaser Fragman", "orijinalaaa": "Yok | Türkçe Altyazılı Fragman",
                  "arapaaaaaaa": "Arap Kadri | İngilizce Altyazılı Fragman"}
        self.assertEqual(2, ft.rename(d, called))
        self.assertEqual(["Türkçe altyazılı fragman (1)", "Türkçe fragman", "Türkçe altyazılı fragman (2)"], [t["n"] for t in d["picks"][0]["trailers"]])
        self.assertEqual("dexter1aaaa", d["picks"][0]["trailer"])
        self.assertEqual("Türkçe altyazılı kısa tanıtım", d["picks"][1]["trailers"][0]["n"])
        self.assertEqual(["Türkçe fragman", "Orijinal fragman"], [t["n"] for t in d["picks"][2]["trailers"]])
        self.assertEqual("Türkçe fragman", d["local"][0]["trailers"][0]["n"])
        self.assertEqual(0, ft.rename(d, called), "done once")

    def test_a_refusal_of_everything_takes_nothing_off(self):
        d = {"picks": [film(f"Film {i}", (f"a{i:010}", "Fragman"), (f"b{i:010}", "Fragman")) for i in range(60)]}
        self.assertEqual(0, ft.sweep(d, lambda v: ft.GONE))
        self.assertTrue(all(len(x["trailers"]) == 2 for x in d["picks"]))

    def test_another_countrys_trailer_is_not_the_films(self):
        """29 Aralık: "Sonra Gözler Görür" opened with an Italian page's trailer, "Gabby'nin Hayal Evi" with a Spanish one."""
        def of(own, *names, title=""):
            res = [{"key": f"k{i}", "name": n, "type": "Trailer", "site": "YouTube"} for i, n in enumerate(names)]
            with patch.object(pick, "tmdb", side_effect=lambda path, language: {"results": res if language == "en-US" else []}):
                return [t["k"] for t in pick.trailers_of({"type": "tv", "id": 1, "lang": own, "title": title})]
        self.assertEqual([], of("tr", "HIDE AND SEE! (2026) | Trailer italiano del crime drama turco | NETFLIX"))
        self.assertEqual(["k1"], of("en", "La Casa De Muñecas De Gabby | Trailer español", "Gabby's Dollhouse | Official Trailer"))
        self.assertEqual(["k0"], of("it", "Campioni | Trailer ufficiale | Netflix Italia"))
        self.assertEqual(["k0"], of("fr", "Father & Soldier - Trailer VOST"))
        self.assertEqual(["k0"], of("en", "The German Doctor | Official Trailer", title="The German Doctor"))

    def test_a_trailer_is_called_what_its_name_says(self):
        """29 Aralık, the day's own list: TMDB files some under the wrong language."""
        for name, lang, kind, want in (
                ("The Pitt | Season 1 Official Trailer", "tr", "Trailer", "Orijinal fragman"),
                ("Nine To Six: Official Teaser Trailer", "tr", "Trailer", "Orijinal fragman"),
                ("Labirent Fragman", "en", "Trailer", "Türkçe fragman"),
                ("Dune | Altyazılı Fragman", "en", "Trailer", "Türkçe altyazılı fragman"),
                ("ODYSSEY | Türkçe Alt Yazılı Fragman", "tr", "Trailer", "Türkçe altyazılı fragman"),
                ("Metruk Adam | Tarih Duyurusu", "tr", "Teaser", "Türkçe kısa tanıtım"),
                ("Tuzlu Kahve |  Teaser", "tr", "Teaser", "Türkçe kısa tanıtım"),
                ("Vahşi Orman | Official Trailer", "tr", "Trailer", "Türkçe fragman"),
                ("Dune | Official Trailer", "en", "Trailer", "Orijinal fragman")):
            self.assertEqual(want, pick.video_label({"name": name, "type": kind}, lang), name)

    def test_the_full_size_one_of_the_same_kind(self):
        v = lambda k, size, name, t="Trailer": {"key": k, "size": size, "name": name, "type": t, "site": "YouTube", "official": True}
        tr = [v("small", 720, "Fragman"), v("large", 1080, "Fragman"), v("dub", 720, "Türkçe Dublaj")]
        with patch.object(pick, "tmdb", side_effect=lambda path, language: {"results": tr if language == "tr-TR" else []}):
            out = pick.trailers_of({"type": "movie", "id": 1})
        # The dubbed one stays the main one (kullanıcı, 23 Kasım), whatever its size.
        self.assertEqual([("dub", "Türkçe dublaj fragman"), ("large", "Türkçe fragman (1)"), ("small", "Türkçe fragman (2)")],
                         [(t["k"], t["n"]) for t in out])


def answer(*videos):
    """A search answer: (channel, title, how long ago, id)."""
    return {"contents": [{"videoRenderer": {"videoId": i, "title": {"runs": [{"text": t}]}, "ownerText": {"runs": [{"text": c}]},
                                            "publishedTimeText": {"simpleText": a}}} for c, t, a, i in videos]}


TODAY = datetime.date(2026, 12, 28)


class TurkishTrailerTest(unittest.TestCase):
    """28 Aralık: films TMDB has no Turkish trailer of, looked for on the distributors' own Turkish pages."""
    DUNE = {"type": "movie", "id": 1, "title": "Dune: Çöl Gezegeni", "year": 2021, "trailer": "originalaaa",
            "trailers": [{"k": "originalaaa", "n": "Orijinal fragman"}]}

    def of(self, *videos, film=None):
        return [(t["k"], t["n"]) for t in ft.turkish(film or self.DUNE, answer(*videos), 2026)]

    def test_the_dubbed_one_first(self):
        self.assertEqual([("dubaaaaaaaa", "Türkçe dublaj fragman"), ("subaaaaaaaa", "Türkçe altyazılı fragman")], self.of(
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "subaaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni - Türkçe Dublajlı Fragman", "5 yıl önce", "dubaaaaaaaa")))

    def test_not_a_fans_another_film_or_another_time(self):
        self.assertEqual([], self.of(
            ("Fragman Dünyası", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "fanaaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni Bölüm İki | Altyazılı Fragman", "5 yıl önce", "secondaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "1 yıl önce", "lateaaaaaaa"),
            ("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Kamera Arkası (Altyazılı)", "5 yıl önce", "sceneaaaaaa"),
            ("Warner Bros.", "Dune | Official Trailer", "5 yıl önce", "englishaaaa")))

    def test_it_goes_before_the_others_when_it_plays(self):
        import copy
        a = answer(("Warner Bros. Türkiye", "Dune: Çöl Gezegeni | Altyazılı Fragman", "5 yıl önce", "subaaaaaaaa"))
        d = {"picks": [copy.deepcopy(self.DUNE)], "digital": [copy.deepcopy(self.DUNE)]}
        ft.fill(d, TODAY, {}, lambda q: a, lambda v: ft.GOOD)
        for x in (d["picks"][0], d["digital"][0]):
            self.assertEqual("subaaaaaaaa", x["trailer"])
            self.assertEqual([{"k": "subaaaaaaaa", "n": "Türkçe altyazılı fragman"}, {"k": "originalaaa", "n": "Orijinal fragman"}], x["trailers"])
        closed = {"picks": [copy.deepcopy(self.DUNE)]}
        ft.fill(closed, TODAY, {}, lambda q: a, lambda v: ft.CLOSED)
        self.assertEqual("originalaaa", closed["picks"][0]["trailer"])

    def test_a_foreign_series_is_looked_for_too(self):
        """30 Aralık ("o listeyi yine kullanalım"): only films were, and 59 series stood without a Turkish one. A later season's is new."""
        import copy
        asked = []
        loot = {"type": "tv", "id": 1, "title": "Worth", "year": 2022, "countries": ["US"], "trailer": "originalaaa", "trailers": [{"k": "originalaaa", "n": "Orijinal fragman"}]}

        def search(q):
            asked.append(q)
            return answer(("Fragman Dünyası", "Worth | Altyazılı Fragman", "1 yıl önce", "fanaaaaaaaa"), ("Apple TV Türkiye", "Worth: 3. Sezon | Resmi Fragman", "1 yıl önce", "seasonaaaaa"),
                          ("Apple TV Türkiye", "Worth | Resmi Fragman", "8 yıl önce", "anotheraaaa"))
        d, memory = {"picks": [copy.deepcopy(loot), copy.deepcopy(self.DUNE)]}, {}
        ft.fill(d, TODAY, memory, search, lambda v: ft.GOOD)
        self.assertEqual("seasonaaaaa", d["picks"][0]["trailer"])
        self.assertEqual("originalaaa", d["picks"][1]["trailer"], "the film has the same number, not the same memory")
        self.assertEqual({"tv:1", "1"}, set(memory))
        self.assertIn("Worth türkçe fragman", asked)

    def test_another_works_trailer_of_the_same_name(self):
        """31 Aralık: "Baywatch" (1989) got the 2017 film's from its distributor, "Fall" (2022) that of "The Fall" (2006),
        "Düşüş" too, which MUBI put out in 2024."""
        baywatch = {"type": "tv", "id": 4386, "title": "Sahil Güvenlik", "year": 1989, "countries": ["US"], "trailer": "originalaaa", "trailers": [{"k": "originalaaa", "n": "Orijinal fragman"}]}
        self.assertEqual([], self.of(("United International Pictures", "SAHİL GÜVENLİK | Türkçe Altyazılı İkinci Fragman", "9 yıl önce", "filminaaaaa"), film=baywatch))
        # A cinema page that tells of a season tells of the series.
        self.assertEqual(["sezon4aaaaa"], [k for k, _ in self.of(("Box Office Türkiye", "From 4. Sezon | Altyazılı Fragman", "8 ay önce", "sezon4aaaaa"),
                                                                 film={**baywatch, "title": "FROM", "year": 2022})])
        fall = {"type": "movie", "id": 985939, "title": "Düşüş", "year": 2022, "countries": ["GB"], "trailer": "originalaaa", "trailers": [{"k": "originalaaa", "n": "Orijinal fragman"}]}
        mubi = answer(("MUBI Türkiye", "DÜŞÜŞ | Resmi Fragman | Bir MUBI Sunumu", "2 yıl önce", "K72h7PgLNeY"))
        d, memory = {"picks": [fall]}, {"985939": {"day": "2026-12-29", "k": "K72h7PgLNeY", "n": "Türkçe fragman"}, "open": {"K72h7PgLNeY": ["2026-12-29", 1]}}
        ft.fill(d, TODAY, memory, lambda q: mubi, lambda v: ft.GOOD)
        self.assertEqual("originalaaa", d["picks"][0]["trailer"], "one kept from an earlier day goes too")
        self.assertNotIn("k", memory["985939"])

    def test_beyazperdes_page_is_official(self):
        for page in ("Beyazperde", "Box Office Türkiye", "Biletinial Fragman", "UIP Türkiye"):
            self.assertTrue(ft.et.all_official("", page), page)
        for page in ("Eski Fragman Evreni", "Rotten Tomatoes Trailers"):
            self.assertFalse(ft.et.all_official("", page), page)

    def test_one_that_has_a_turkish_one_is_not_searched(self):
        def search(q):
            raise AssertionError(q)
        ft.fill({"picks": [film("Wonka", ("a" * 11, "Türkçe altyazılı fragman"))]}, TODAY, {}, search)

    def test_a_few_a_day_and_what_was_found_is_kept(self):
        """28 Aralık: a hundred searches at once and YouTube answered none any more."""
        import copy
        asked, memory = [], {}
        films = lambda: {"picks": [{**copy.deepcopy(self.DUNE), "id": i, "title": f"Film {i}"} for i in range(50)]}

        def search(q):
            asked.append(q)
            return answer(("UIP Türkiye", "Film 3 | Altyazılı Fragman", "5 yıl önce", "film3aaaaaa"))
        ft.fill(films(), TODAY, memory, search, lambda v: ft.GOOD)
        self.assertEqual(ft.A_DAY, len(asked))
        d = films()
        ft.fill(d, TODAY + datetime.timedelta(days=1), memory, search, lambda v: ft.GOOD)
        self.assertEqual(2 * ft.A_DAY, len(set(asked)))
        self.assertEqual("film3aaaaaa", d["picks"][3]["trailer"])

    def test_a_turkish_title_without_any_is_looked_for(self):
        """30 Aralık: "Devrim Arabaları" and its like stood without a trailer; their directors have them on their own pages."""
        of = lambda f, *videos: [t["k"] for t in ft.ours(f, answer(*videos), 2026)]
        car = {"type": "movie", "id": 52668, "title": "Devrim Arabaları", "year": "2008", "director": "Tolga Örnek", "countries": ["TR"], "trailer": ""}
        self.assertEqual(["PN4mZ2mlNEk"], of(
            car, ("niko can", "Devrim Arabaları Fragman", "18 yıl önce", "fanaaaaaaaa"),
            ("Tolga Örnek", "Devrim Arabaları I Full HD", "10 yıl önce", "l9zp_xRkiLA"),
            ("Tolga Örnek", "Devrim Arabaları I Fragman", "3 yıl önce", "PN4mZ2mlNEk")))
        hill = {**car, "title": "Tepenin Ardı", "year": "2012", "director": "Emin Alper"}
        self.assertEqual(["FWMksOC_e44"], of(hill, ("Emin Alper Official", "Tepenin Ardı (Beyond The Hill) Fragman - Trailer", "7 yıl önce", "FWMksOC_e44"),
                                             ("TRT 2", "Tepenin Ardı | Fragman", "6 yıl önce", "Dx4SFRf4UP8")))
        club = {**car, "title": "Kaybedenler Kulübü", "year": "2011"}
        self.assertEqual([], of(club, ("TMC FİLM", "Kaybedenler Kulübü Yolda Fragman I 16 Mart'ta Sinemalarda...", "8 yıl önce", "LNJjJQgP3CU")))
        # An episode's is the channels' affair (episode_trailers.py), and stays as it is.
        self.assertEqual([], of({**car, "type": "tv", "title": "Menekşe", "year": "2026"}, ("Menekşe", "Menekşe 16. Bölüm 1. Fragman | \\", "2 gün önce", "K2nnGSc1m_Y")))
        # The film of the same name, not the series.
        cinema = ("Biletinial", "Nemlizade Fragman | Biletinial", "2 yıl önce", "qiNMU9gwo6c")
        self.assertEqual([], of({**car, "type": "tv", "title": "Nemlizade", "year": "2023", "director": ""}, cinema))
        self.assertEqual(["qiNMU9gwo6c"], of({**car, "title": "Nemlizade", "year": "2023"}, cinema))

    def test_what_was_found_for_a_turkish_title_goes_into_the_list(self):
        import copy
        car = {"type": "movie", "id": 52668, "title": "Devrim Arabaları", "year": "2008", "director": "Tolga Örnek", "countries": ["TR"], "trailer": ""}
        elif_ = {"type": "tv", "id": 49347, "title": "Elif", "countries": ["TR"], "trailer": ""}
        d = {"picks": [copy.deepcopy(car), elif_, {**car, "id": 2, "title": "Zemsta", "countries": ["PL"]}, {**car, "id": 3, "title": "Kanalda", "own": [{}]}],
             "local": [copy.deepcopy(car)]}
        asked, memory = [], {}

        def search(q):
            asked.append(q)
            return answer(("Tolga Örnek", "Devrim Arabaları I Fragman", "3 yıl önce", "PN4mZ2mlNEk"))
        ft.fill_ours(d, TODAY, memory, search, lambda v: ft.GOOD)
        self.assertEqual(["Devrim Arabaları Tolga Örnek fragman"], asked)
        for x in (d["picks"][0], d["local"][0]):
            self.assertEqual(("PN4mZ2mlNEk", [{"k": "PN4mZ2mlNEk", "n": "Türkçe fragman"}]), (x["trailer"], x["trailers"]))
        self.assertEqual("puhDN2H9rbc", elif_["trailer"])
        self.assertEqual(["", ""], [x["trailer"] for x in d["picks"][2:]])
        # One from abroad that was looked for by hand goes in too; the others from abroad are not this search's.
        rauls = {"type": "tv", "id": 336108, "title": "Dolandırıcılar", "countries": ["BR"], "trailer": ""}
        ft.fill_ours({"picks": [rauls]}, TODAY, {}, None, lambda v: ft.GOOD)
        self.assertEqual([{"k": "kMaQ2kSb64s", "n": "Orijinal fragman"}], rauls["trailers"])
        # The next day's list is made anew: what is remembered is put there without a search, unless it is gone.
        again = {"picks": [copy.deepcopy(car)]}
        ft.fill_ours(again, TODAY, memory, None, lambda v: ft.GOOD)
        self.assertEqual("PN4mZ2mlNEk", again["picks"][0]["trailer"])
        gone = {"picks": [copy.deepcopy(car)]}
        ft.fill_ours(gone, TODAY, memory, None, lambda v: ft.GONE)
        self.assertEqual("", gone["picks"][0]["trailer"])

    def test_after_a_refusal_no_more_is_asked(self):
        asked, memory = [], {}

        def search(q):
            asked.append(q)
            raise OSError("403")
        ft.fill({"picks": [{**self.DUNE, "id": i} for i in range(9)]}, TODAY, memory, search)
        self.assertEqual((1, {}), (len(asked), memory))


if __name__ == "__main__":
    unittest.main()
