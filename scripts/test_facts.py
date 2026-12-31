"""Tests for facts.py (the second source, and the look over the day's list before it goes out)."""
import copy
import gzip
import io
import os
import sys
import unittest
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(__file__))

import facts

TODAY = "2026-12-26"


def film(n, **more):
    return dict({"type": "movie", "id": n, "title": f"Film {n}", "original_title": f"Film {n}", "imdb_id": f"tt{n:07d}", "year": "2020",
                 "meta": "Film  ·  2020  ·  Dram", "release": "2020-05-01", "genres": ["Dram"], "countries": ["TR"]}, **more)


def show(n, **more):
    return film(n, type="tv", **more)


def day_list(**more):
    d = {"date": TODAY, "picks": [film(i) for i in range(1, 21)], "top10": [film(i) for i in range(1, 11)], "top10tv": [show(i) for i in range(1, 11)],
         "platforms": [film(100 + i, provider="Netflix", added="2026-12-20", on=[{"p": "Netflix", "d": "2026-12-20"}]) for i in range(40)],
         "platform_soon": [], "cinema": [], "soon": [], "local": [], "netflix": [], "digital": [], "history": [],
         "genres": [{"name": "Dram", "films": [film(200 + i) for i in range(10)]}]}
    d.update(more)
    return d


class ImdbTest(unittest.TestCase):
    TSV = ("tconst\ttitleType\tprimaryTitle\toriginalTitle\tisAdult\tstartYear\tendYear\truntimeMinutes\tgenres\n"
           "tt0092099\tmovie\tTop Gun\tTop Gun\t0\t1986\t\\N\t109\tAction,Drama\n"
           "tt0000002\ttvSeries\tDizi\tDizi\t0\t\\N\t\\N\t\\N\t\\N\n"
           "tt0000003\tmovie\tBaşka\tBaşka\t0\t1999\t\\N\t90\tDrama\n")

    def test_reads_only_the_asked_titles(self):
        raw = io.BytesIO(gzip.compress(self.TSV.encode("utf-8")))
        with patch.object(facts.urllib.request, "urlopen", return_value=raw):
            got = facts.imdb_facts(["tt0092099", "tt0000002", "", None])
        self.assertEqual({"tt0092099": ("movie", "1986", ("Top Gun", "Top Gun")), "tt0000002": ("tvSeries", "", ("Dizi", "Dizi"))}, got)

    def test_imdb_out_of_reach_stops_nothing(self):
        with patch.object(facts.urllib.request, "urlopen", side_effect=OSError):
            self.assertEqual({}, facts.imdb_facts(["tt0092099"]))

    def test_a_year_two_sources_disagree_on_is_imdbs(self):
        x = film(1, title="Top Gun", original_title="Top Gun", year="2026", meta="Film  ·  2026  ·  Aksiyon")
        told = facts.compare([x], {"tt0000001": ("movie", "1986", ("Top Gun", "Top Gun"))})
        self.assertEqual(("1986", "Film  ·  1986  ·  Aksiyon"), (x["year"], x["meta"]))
        self.assertEqual(1, len(told))

    def test_a_year_apart_is_the_same_film(self):
        # A festival one year, cinemas the next.
        x = film(1, year="2021")
        self.assertEqual([], facts.compare([x], {"tt0000001": ("movie", "2020", ("Film 1", "Film 1"))}))
        self.assertEqual("2021", x["year"])

    def test_a_score_of_another_title_is_not_shown(self):
        # Another name, another year: TMDB points at the wrong IMDb page, and the score is that one's.
        x = film(1, imdb=9.1, meta="Film  ·  2020  ·  IMDb 9,1", reason="IMDb'de 8 ve üstü puan alan filmlerden.")
        facts.compare([x], {"tt0000001": ("movie", "1954", ("Something Else", "Something Else"))})
        self.assertEqual((0, "2020", "Film  ·  2020", ""), (x["imdb"], x["year"], x["meta"], x["reason"]))
        self.assertEqual("", x["imdb_id"])
        # A series under a film's page as well, whatever its name.
        y = show(2, imdb=9.1)
        facts.compare([y], {"tt0000002": ("movie", "2020", ("Film 2", "Film 2"))})
        self.assertEqual((0, ""), (y["imdb"], y["imdb_id"]))

    def test_a_film_imdb_calls_an_episode_keeps_its_page(self):
        # Recep İvedik 8 - Bölüm 1: Veresiye (26 Aralık): an episode for IMDb, the same work.
        x = film(1, title="Recep İvedik 8 - Bölüm 1: Veresiye", original_title="Recep İvedik 8 - Bölüm 1: Veresiye", year="2026", imdb=6.1)
        self.assertEqual([], facts.compare([x], {"tt0000001": ("tvEpisode", "2026", ("Bölüm 1: Veresiye", "Bölüm 1: Veresiye"))}))
        self.assertEqual((6.1, "tt0000001"), (x["imdb"], x["imdb_id"]))
        y = film(2, imdb=9.6)
        facts.compare([y], {"tt0000002": ("tvEpisode", "2020", ("Ozymandias", "Ozymandias"))})
        self.assertEqual(0, y["imdb"])

    def test_a_film_known_by_another_name_keeps_its_score(self):
        x = film(1, title="Yıldızlararası", original_title="Interstellar", year="2014", imdb=8.7)
        self.assertEqual([], facts.compare([x], {"tt0000001": ("movie", "2014", ("Interstellar", "Interstellar"))}))
        y = film(2, title="Gelibolu", original_title="Gelibolu", year="2005", imdb=7.7)
        self.assertEqual([], facts.compare([y], {"tt0000002": ("movie", "2005", ("Gallipoli", "Gallipoli"))}))
        self.assertEqual((8.7, 7.7), (x["imdb"], y["imdb"]))


class DayListTest(unittest.TestCase):
    def mended(self, **more):
        d = day_list(**more)
        told = facts.mend(d, TODAY)
        return d, told

    def test_a_right_list_is_left_as_it_is(self):
        d = day_list()
        before = copy.deepcopy(d)
        self.assertEqual([], facts.mend(d, TODAY))
        self.assertEqual(before, d)

    def test_what_is_not_out_is_not_among_what_is(self):
        # Vahşi Orman (8 Ocak) stood in three genre rows on 26 Aralık.
        late = film(300, release="2027-01-08", year="2027", title="Vahşi Orman")
        d, told = self.mended(genres=[{"name": "Dram", "films": [late] + [film(200 + i) for i in range(9)]}], netflix=[late, film(1)], local=[late, film(2)])
        self.assertNotIn(300, [x["id"] for x in d["genres"][0]["films"] + d["local"]])
        self.assertEqual(2, len(told))
        # Netflix's own list says what is watched there: it is out.
        self.assertIn(300, [x["id"] for x in d["netflix"]])

    def test_arrivals_say_what_can_be(self):
        def kept(x):
            return [y["id"] for y in self.mended(platforms=[x] + [film(100 + i, provider="Netflix", added="", on=[{"p": "Netflix", "d": ""}]) for i in range(40)])[0]["platforms"]][:1] == [x["id"]]
        row = lambda **m: film(7, **dict({"provider": "Netflix", "added": "2026-12-20", "on": [{"p": "Netflix", "d": "2026-12-20"}]}, **m))
        self.assertTrue(kept(row()))
        self.assertFalse(kept(row(added="2026-12-28")), "a day to come")
        self.assertFalse(kept(row(added="2026-10-01")), "long ago")
        self.assertFalse(kept(row(release="2026-12-24", year="2026")), "there before it was made")
        self.assertFalse(kept(row(provider="Kanal D")), "no platform")
        self.assertFalse(kept(row(on=[{"p": "TV+", "d": "2026-12-20"}])), "its own list does not have it")
        # A series with a new season began long before.
        self.assertTrue(kept(show(8, provider="Netflix", added="2026-12-20", season_new=True, on=[{"p": "Netflix", "d": "2026-12-20"}])))

    def test_what_comes_is_still_to_come(self):
        soon = film(9, release="2027-01-08", year="2027")
        d, _ = self.mended(soon=[soon, film(10)], platform_soon=[show(11, provider="Netflix", added="2027-01-08"), show(12, provider="Netflix", added="2026-12-25")])
        self.assertEqual([9], [x["id"] for x in d["soon"]])
        self.assertEqual([11], [x["id"] for x in d["platform_soon"]])

    def test_today_in_history_was_today(self):
        # Demir Leydi "15 yıl önce bugün", and its page said 13 Ocak 2012.
        d, _ = self.mended(history=[film(1, release="2011-12-26", year="2011", years=15), film(2, release="2012-01-13", year="2011", years=15), film(3, release="2011-12-26", year="2011", years=5)])
        self.assertEqual([1], [x["id"] for x in d["history"]])

    def test_a_series_with_an_episode_to_come_has_not_ended(self):
        # A "next" whose day has passed stays: the TV knows it for the last one out (Episodes.recent).
        a = show(1, ended=True, next_ep={"date": "2026-12-20", "season": 1, "episode": 2})
        b = show(2, ended=True, next_ep={"date": "2027-01-20", "season": 2, "episode": 1})
        self.mended(top10tv=[a, b] + [show(i) for i in range(3, 11)])
        self.assertTrue(a["ended"] and a["next_ep"])
        self.assertNotIn("ended", b)

    def test_a_film_no_older_than_its_release(self):
        x = film(1, year="2026", release="1986-05-16", meta="Film  ·  2026  ·  Dram")
        self.mended(top10=[x] + [film(i) for i in range(2, 11)])
        self.assertEqual(("1986", "Film  ·  1986  ·  Dram"), (x["year"], x["meta"]))

    def test_a_broken_day_keeps_the_day_before(self):
        good = day_list()
        self.assertEqual("", facts.broken(day_list(), good, []))
        self.assertIn("platforms", facts.broken(day_list(platforms=day_list()["platforms"][:10]), good, []))
        self.assertIn("top10", facts.broken(day_list(top10=[]), good, []))
        self.assertIn("yanlış", facts.broken(day_list(), good, ["x"] * 30))
        # A short row is short on other days too, and the first day has nothing before it.
        self.assertEqual("", facts.broken(day_list(history=[]), day_list(history=[film(1)]), []))
        self.assertEqual("", facts.broken(day_list(), None, []))


class PolishTest(unittest.TestCase):
    """What the whole list was looked through for on 26 Aralık ("bir genel cila turu")."""

    def test_a_name_written_in_capitals_is_read_as_a_name(self):
        for title, original, countries, want in (
                ("MAJESTELERİ", "Su majestad", ["ES"], "Majesteleri"),
                ("BLUE EYE SAMURAI", "BLUE EYE SAMURAI", ["US"], "Blue Eye Samurai"),
                ("INVINCIBLE", "INVINCIBLE", ["US"], "Invincible"),
                ("KIZIL GONCALAR", "KIZIL GONCALAR", ["TR"], "Kızıl Goncalar"),
                ("THE FURTHER MIS-ADVENTURES OF CLIFF BOOTH", "", ["US"], "The Further Mis-Adventures of Cliff Booth"),
                # Names that are so: short ones, letters with numbers.
                ("FROM", "FROM", ["US"], "FROM"), ("DOC", "DOC", ["MX"], "DOC"), ("U-571", "U-571", ["US"], "U-571"), ("WWE ECW", "", [], "WWE ECW"),
                ("Matrix", "The Matrix", ["US"], "Matrix")):
            self.assertEqual(want, facts.own_letters(title, original, countries))

    def test_a_story_has_one_space_between_words_and_an_end(self):
        self.assertEqual("Bir. İki.", facts.tidy("Bir.\n\nİki", story=True))
        self.assertEqual("Hırs olacak. İntikam olacak.", facts.tidy("Hırs olacak.  İntikam olacak."))
        self.assertEqual("Ne oldu?", facts.tidy(" Ne oldu? ", story=True))
        self.assertEqual("Geri dönüyor", facts.tidy("Geri dönüyor"))
        self.assertEqual("", facts.tidy("", story=True))

    def test_slips_at_a_sentences_beginning(self):
        self.assertEqual(facts.prose("Herşey bir gecede değişir. Birgün, süpriz bir misafir gelir."),
                         "Her şey bir gecede değişir. Bir gün, sürpriz bir misafir gelir.")
        self.assertEqual(facts.prose("İtirafte bulunur. Şavaş biter. Ünvanını alır."), "İtirafta bulunur. Savaş biter. Unvanını alır.")

    def test_slips_of_the_pen(self):
        """31 Aralık (the user: "yazım hatası var mı"), the day's own stories: Direniş, Just Mercy, Devrim Arabaları."""
        for wrong, right in (
            ("Bir adam itirafte bulunmak için gelir.", "Bir adam itirafta bulunmak için gelir."),
            ("Kanıt bulunmamasına arağmen", "Kanıt bulunmamasına rağmen"),
            ("Üç yahudi kardeş, 1200 yahudinin hayatını", "Üç Yahudi kardeş, 1200 Yahudinin hayatını"),
            ("Cumhuriyet Bayramı’ na kadar", "Cumhuriyet Bayramı’na kadar"),
            ("Türk istibarat teşkilatından birgün", "Türk istihbarat teşkilatından bir gün"),
            ("olduğunu farkeden, onunla şavaşmak", "olduğunu fark eden, onunla savaşmak"),
        ):
            self.assertEqual(right, facts.prose(wrong))
        for well in ("Savaş her şeyi değiştirir.", "'Baba' ne dedi?", "Hiçbir gün aynı değil.", "“Babam’ ve ben”"):
            self.assertEqual(well, facts.prose(well))

    def test_sentences_stand_apart(self):
        """29 Aralık, the day's own stories: 12 Maymun, U-571, Nuh'un Gemisi."""
        for raw, said in (("kurarak yaşamaya başlar.Bu virüsün", "kurarak yaşamaya başlar. Bu virüsün."),
                          ("bir umut doğar.I. Dünya Savaşı", "bir umut doğar. I. Dünya Savaşı."),
                          ("yolcuların , müziği", "yolcuların, müziği."), ("Kim ?", "Kim?"),
                          ("S.W.A.T. ekibi, Ph.D öğrencisi", "S.W.A.T. ekibi, Ph.D öğrencisi."), ("Bekle ...", "Bekle ..."),
                          ("Saat 20.30'da .hack izler", "Saat 20.30'da .hack izler.")):
            self.assertEqual(said, facts.prose(raw, story=True))

    def test_every_list_calls_a_series_by_one_name(self):
        # "Rauls" in the new-episode dates, "Dolandırıcılar" on its poster.
        d = day_list(netflix=[show(7, title="Dolandırıcılar", original_title="Rauls")], episodes=[{"id": 7, "title": "Rauls"}, {"id": 88, "title": "Başka"}],
                     episode_trailers=[{"id": 7, "title": "Rauls"}])
        facts.polish(d, TODAY)
        self.assertEqual(["Dolandırıcılar", "Başka"], [e["title"] for e in d["episodes"]])
        self.assertEqual("Dolandırıcılar", d["episode_trailers"][0]["title"])

    def test_a_platform_that_has_it_is_where_it_is_watched(self):
        # Recep İvedik 8: listed as new on Disney+, its own page did not know where it is.
        x = film(1, provider="Disney+", added="2026-12-11", on=[{"p": "Disney+", "d": "2026-12-11"}])
        y = show(2, provider="Netflix", added="2027-01-15", on=[{"p": "Netflix", "d": "2027-01-15"}])
        d = day_list(platforms=[x], platform_soon=[y])
        facts.polish(d, TODAY)
        self.assertEqual(["Disney+"], x["where"])
        self.assertNotIn("where", y)

    def test_polish_is_no_fault(self):
        d = day_list()
        d["picks"][0].update(title="SESSİZ GECELER", original_title="SESSİZ GECELER", overview="Bir  gece", similar=[{"type": "movie", "id": 5, "title": "ÇIĞLIK GECESİ"}])
        facts.polish(d, TODAY)
        self.assertEqual("Sessiz Geceler", d["picks"][0]["title"])
        self.assertEqual("Sessiz Geceler", d["picks"][0]["original_title"])
        self.assertEqual("Bir gece.", d["picks"][0]["overview"])
        self.assertEqual("Çığlık Gecesi", d["picks"][0]["similar"][0]["title"])
        self.assertEqual([], facts.mend(d, TODAY))


if __name__ == "__main__":
    unittest.main()
