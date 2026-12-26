import datetime
import json
import unittest
import os
import sys
import tempfile
from datetime import date
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(__file__))

import pick


class PickMetadataTest(unittest.TestCase):
    def test_platform_aliases_are_canonical_and_stores_are_excluded(self):
        self.assertEqual("Disney+", pick.canonical_platform_name("DISNEY PLUS"))
        self.assertEqual("HBO Max", pick.canonical_platform_name("BluTV"))
        self.assertEqual("HBO Max", pick.canonical_platform_name("Max"))
        self.assertEqual("Apple TV+", pick.canonical_platform_name("Apple TV Plus"))
        self.assertEqual("", pick.canonical_platform_name("Apple TV"))
        self.assertEqual("", pick.canonical_platform_name("Apple TV Store"))

    def test_where_a_story_comes_from_and_a_series_stopped(self):
        film = {"keywords": {"keywords": [{"name": "Based on True Story"}, {"name": "based on novel or book"}, {"name": "war"}]}}
        self.assertEqual(["true", "book"], pick.based_on(film))
        self.assertEqual(["book"], pick.based_on({"keywords": {"results": [{"name": "based on novel or book"}]}}))
        self.assertEqual([], pick.based_on({"keywords": {"keywords": [{"name": "based on comic"}]}}))
        self.assertEqual([], pick.based_on({}))

        c = {"type": "tv", "kind": "Dizi", "rating": 7.0, "id": 5, "title": "Dizi", "overview": "", "backdrop": "/a.jpg", "year": "2024", "genres": ["Dram"]}
        def made(status):
            record = {"status": status, "keywords": {"results": [{"name": "based on true story"}]}}
            with patch.object(pick, "tmdb", return_value=record), patch.object(pick, "trailers_of", return_value=[]), \
                    patch.object(pick, "logo_of", return_value=""):
                return pick.entry(c, {}, True)
        self.assertEqual((True, True, ["true"]), tuple(made("Canceled").get(k) for k in ("ended", "canceled", "based")))
        self.assertNotIn("canceled", made("Ended"))
        self.assertTrue(made("Ended")["ended"])
        self.assertNotIn("ended", made("Returning Series"))
        # TMDB did not answer: not said to have none.
        with patch.object(pick, "tmdb", side_effect=OSError), patch.object(pick, "trailers_of", return_value=[]), \
                patch.object(pick, "logo_of", return_value=""):
            self.assertNotIn("based", pick.entry(c, {}, True))

    def test_platform_memory_marks_only_real_arrivals(self):
        seen = {}
        pick.remember(seen, {"movie-1": 0, "movie-2": 0}, True, "2026-12-01", True)
        self.assertEqual({"movie-1": "", "movie-2": ""}, seen)
        # Next day: a new title arrives, one is missing for a day.
        pick.remember(seen, {"movie-1": 0, "movie-3": 0}, True, "2026-12-02", False)
        self.assertEqual("2026-12-02", seen["movie-3"])
        self.assertTrue(seen["movie-2"].startswith("~2026-12-02|"))
        # It comes back: not new, its old value returns.
        pick.remember(seen, {"movie-1": 0, "movie-2": 0, "movie-3": 0}, True, "2026-12-03", False)
        self.assertEqual("", seen["movie-2"])
        # A half read catalog forgets nothing.
        pick.remember(seen, {"movie-1": 0}, False, "2026-12-04", False)
        self.assertEqual("2026-12-02", seen["movie-3"])
        # Gone for more than 14 days: forgotten.
        pick.remember(seen, {"movie-1": 0}, True, "2026-12-05", False)
        pick.remember(seen, {"movie-1": 0}, True, "2026-12-25", False)
        self.assertNotIn("movie-3", seen)
        # Its own markers ("_net") are never treated as titles.
        seen["_net"] = "1"
        pick.remember(seen, {"movie-1": 0}, True, "2026-12-26", False)
        self.assertEqual("1", seen["_net"])

    def test_platform_memory_learns_quietly_and_checks_old_titles(self):
        # Learning days forget the days given before (a shaky first read made old films "new").
        seen = {"movie-1": "", "movie-2": "2026-12-14", "movie-3": "~2026-12-14|2026-12-13", "_net": "1"}
        pick.remember(seen, {"movie-1": 0, "movie-2": 0, "movie-4": 0}, False, "2026-12-15", True)
        self.assertEqual("", seen["movie-2"])
        self.assertEqual("", seen["movie-4"])
        self.assertEqual("~2026-12-14|", seen["movie-3"])
        self.assertEqual("1", seen["_net"])
        # After learning: an old film is only pending until it is there again on a later day.
        old = lambda k: k == "movie-5" or k == "movie-6"
        pick.remember(seen, {"movie-1": 0, "movie-5": 0, "movie-6": 0, "movie-7": 0}, True, "2026-12-20", False, old)
        self.assertEqual("?2026-12-20", seen["movie-5"])
        self.assertEqual("2026-12-20", seen["movie-7"])
        pick.remember(seen, {"movie-1": 0, "movie-5": 0, "movie-6": 0, "movie-7": 0}, True, "2026-12-20", False, old)
        self.assertEqual("?2026-12-20", seen["movie-5"])
        # Next day: still there, so it came on its first day; one that slipped away was never new.
        pick.remember(seen, {"movie-1": 0, "movie-5": 0, "movie-7": 0}, True, "2026-12-21", False, old)
        self.assertEqual("2026-12-20", seen["movie-5"])
        self.assertNotIn("movie-6", seen)


    def test_exact_cinema_dates_split_now_and_soon(self):
        candidates = [
            {"id": 1, "type": "movie", "title": "Vizyon"},
            {"id": 2, "type": "movie", "title": "Yakında"},
            {"id": 3, "type": "movie", "title": "Eski"},
        ]
        dates = {1: "2026-12-11", 2: "2026-12-20", 3: "2026-10-01"}

        playing, coming = pick.classify_cinema(
            candidates,
            "2026-12-11",
            "2026-11-06",
            "2026-12-12",
            "2027-01-10",
            lambda c: dates[c["id"]],
        )
        self.assertEqual([1], [c["id"] for c in playing])
        self.assertEqual([2], [c["id"] for c in coming])

    def test_meta_prefers_imdb_but_falls_back_to_tmdb(self):
        with_imdb = pick.meta_of({
            "kind": "Film", "year": "2026", "genres": ["Dram"],
            "imdb": 8.1, "rating": 7.4,
        })
        with_tmdb = pick.meta_of({
            "kind": "Film", "year": "2026", "genres": ["Dram"],
            "rating": 7.4,
        })
        self.assertIn("IMDb 8,1", with_imdb)
        self.assertIn("TMDB 7,4", with_tmdb)

    def test_streaming_results_are_unique_and_keep_arrival_date(self):
        def full(c):
            return {"id": c["id"], "type": c["type"], "title": c["title"], "year": "2026"}

        got = pick.best_streaming([
            {"id": 1, "type": "movie", "title": "A", "provider": "Netflix", "added": "2026-12-11"},
            {"id": 1, "type": "movie", "title": "A", "provider": "Netflix", "added": "2026-12-11"},
            {"id": 2, "type": "tv", "title": "B", "provider": "Netflix", "added": "2026-12-10", "season_new": True},
        ], full)
        self.assertEqual([1, 2], [x["id"] for x in got])
        self.assertEqual("2026-12-11", got[0]["added"])
        self.assertTrue(got[1]["season_new"])

    def test_platform_results_keep_old_titles_without_scores(self):
        def full(c):
            return {"id": c["id"], "type": c["type"], "title": c["title"],
                    "year": c["release_date"][:4], "imdb": 0}

        got = pick.best_streaming([
            {"id": 456, "type": "tv", "title": "Simpsonlar",
             "provider": "Disney+", "added": "2026-12-12",
             "release_date": "1989-12-17"},
            {"id": 300, "type": "movie", "title": "Puansız yeni yapım",
             "provider": "MUBI", "added": "2026-12-12",
             "release_date": "2026-12-12"},
        ], full)
        self.assertEqual({456, 300}, {x["id"] for x in got})

    def test_logo_rejects_svg_wrong_language_and_tall_marks(self):
        logos = [
            {"file_path": "/wrong.svg", "iso_639_1": "tr", "aspect_ratio": 3.0, "vote_average": 9.0},
            {"file_path": "/english.png", "iso_639_1": "en", "aspect_ratio": 3.0, "vote_average": 8.0},
            {"file_path": "/turkish.png", "iso_639_1": "tr", "aspect_ratio": 2.5, "vote_average": 7.0},
            {"file_path": "/tall.png", "iso_639_1": "tr", "aspect_ratio": 0.8, "vote_average": 10.0},
        ]
        self.assertEqual("/turkish.png", pick.choose_logo(logos, turkish=True))

    def test_logo_foreign_film_gets_no_english_mark(self):
        logos = [{"file_path": "/proxies.png", "iso_639_1": "en", "aspect_ratio": 3.0, "vote_average": 5.0}]
        self.assertEqual("", pick.choose_logo(logos, original="es"))
        logos.append({"file_path": "/otro.png", "iso_639_1": "es", "aspect_ratio": 3.0, "vote_average": 1.0})
        self.assertEqual("/otro.png", pick.choose_logo(logos, original="es"))
        self.assertEqual("/proxies.png", pick.choose_logo(logos[:1], original="en"))

    def test_logo_skips_marks_in_other_languages(self):
        logos = [{"file_path": "/zh.png", "iso_639_1": "zh", "aspect_ratio": 3.0, "vote_average": 9.0}]
        self.assertEqual("", pick.choose_logo(logos, original="sv"))
        logos.append({"file_path": "/none.png", "iso_639_1": None, "aspect_ratio": 3.0, "vote_average": 1.0})
        self.assertEqual("/none.png", pick.choose_logo(logos, original="sv"))

    def test_logo_name_keeps_its_capitals(self):
        # TMDB's image addresses are case-sensitive; a lower-cased name is a missing picture.
        logos = [{"file_path": "/QmYp7yDk9.PNG", "iso_639_1": "en", "aspect_ratio": 3.0, "vote_average": 5.0}]
        self.assertEqual("/QmYp7yDk9.PNG", pick.choose_logo(logos))

    def test_a_mark_in_letters_the_viewer_cannot_read_is_not_used(self):
        # 25 Aralık: "Olay" stood under its Tamil mark, "Signal" under its Korean one.
        def mark(path, lang):
            return {"file_path": path, "iso_639_1": lang, "aspect_ratio": 3, "vote_average": 5}
        for lang in ("ta", "ko", "ja", "th", "zh", "cn", "hi", "ar", "ru"):
            self.assertEqual("", pick.choose_logo([mark("/own.png", lang)], original=lang), lang)
        # Turkish or language-free ones are still taken; a Spanish one is read.
        self.assertEqual("/tr.png", pick.choose_logo([mark("/own.png", "ko"), mark("/tr.png", "tr")], original="ko"))
        self.assertEqual("/free.png", pick.choose_logo([mark("/own.png", "ko"), mark("/free.png", None)], original="ko"))
        self.assertEqual("/own.png", pick.choose_logo([mark("/own.png", "es")], original="es"))

    def test_the_english_mark_when_the_film_goes_by_its_english_name(self):
        marks = [{"file_path": "/godzilla.png", "iso_639_1": "en", "aspect_ratio": 3, "vote_average": 5}]
        self.assertEqual("", pick.choose_logo(marks, original="ja"))
        self.assertEqual("/godzilla.png", pick.choose_logo(marks, original="ja", english=True))
        # Never on a Turkish film.
        self.assertEqual("", pick.choose_logo(marks, turkish=True, original="tr", english=True))

    def test_a_foreign_film_under_its_english_name_is_asked_for_its_english_mark(self):
        def answer(path, **params):
            if path.endswith("/images"):
                return {"logos": [{"file_path": "/en.png", "iso_639_1": "en", "aspect_ratio": 3, "vote_average": 5}]}
            return {"title": "Godzilla Minus Zero", "name": "Signal"}
        real, pick.tmdb = pick.tmdb, answer
        try:
            self.assertEqual("/en.png", pick.logo_of({"type": "movie", "id": 1, "lang": "ja", "title": "Godzilla: Minus Zero"}))
            self.assertEqual("", pick.logo_of({"type": "movie", "id": 1, "lang": "ja", "title": "Godzilla Eksi Sıfır"}))
            self.assertEqual("/en.png", pick.logo_of({"type": "tv", "id": 2, "lang": "ko", "title": "Signal"}))
        finally:
            pick.tmdb = real

    def test_turkey_provider_aliases_merge_blutv_and_skip_storefronts(self):
        detail = {
            "credits": {},
            "recommendations": {"results": []},
            "watch/providers": {"results": {"TR": {"flatrate": [
                {"provider_name": "Apple TV Store"},
                {"provider_name": "BluTV"},
                {"provider_name": "tabii"},
            ]}}},
        }
        with patch.object(pick, "tmdb", return_value=detail):
            got = pick.details_of({"id": 9, "type": "movie"})
        self.assertEqual(["HBO Max", "Tabii"], got["where"])

    def platforms_on(self, day, show, seen):
        """One platform with [show] in its catalog, read on [day]; (arrived, coming)."""
        providers = {"results": [{"provider_id": 119, "provider_name": "Amazon Prime Video", "display_priorities": {"TR": 1}}]}
        def tmdb(path, **asked):
            if path.startswith("watch/providers"):
                return providers
            # The platform's own channel announces it as well.
            return {"results": [show] if "first_air_date.gte" in asked and show["first_air_date"] >= asked["first_air_date.gte"] else [],
                    "networks": [{"id": 1024, "name": "Prime Video"}]}
        with tempfile.TemporaryDirectory() as folder:
            memory = os.path.join(folder, "seen.json")
            with open(memory, "w", encoding="utf-8") as f:
                json.dump({"_v": pick.SEEN_VERSION, "Prime Video": dict({"_since": "2026-11-01", "_net": "1"}, **seen)}, f)
            with patch.object(pick, "SEEN_FILE", memory), patch.object(pick, "tmdb_retry", side_effect=tmdb), \
                    patch.object(pick, "NETWORKS", {"Prime Video": (("1024",), "prime")}), patch.object(pick, "networks_of", return_value="1024"), \
                    patch.object(pick, "crawl", side_effect=lambda kind, *a, **k: ({f"tv-{show['id']}": ("tv", show)} if kind == "tv" else {}, True)):
                return pick.platforms(datetime.datetime.combine(date.fromisoformat(day), datetime.time(9)))

    def test_a_series_not_out_yet_is_coming_not_arrived(self):
        # 26 Aralık: Sahil Güvenlik (6 Ocak) was in Prime Video's catalog and "came yesterday".
        show = {"id": 248172, "name": "Sahil Güvenlik", "first_air_date": "2027-01-06", "poster_path": "/p.jpg",
                "backdrop_path": "/b.jpg", "overview": "Var."}
        seen = {"tv-248172": "2026-12-25"}
        told = lambda titles: [(c["title"], c["provider"], c["added"]) for c in titles]
        arrived, coming = self.platforms_on("2026-12-26", show, seen)
        self.assertEqual([], told(arrived))
        self.assertEqual([("Sahil Güvenlik", "Prime Video", "2027-01-06")], told(coming))
        # On its day it has come, that day.
        arrived, coming = self.platforms_on("2027-01-07", show, seen)
        self.assertEqual([("Sahil Güvenlik", "Prime Video", "2027-01-06")], told(arrived))
        self.assertEqual([], told(coming))

    def test_a_title_already_out_comes_on_the_day_it_was_added(self):
        show = {"id": 7, "name": "Dizi", "first_air_date": "2025-03-01", "poster_path": "/p.jpg", "backdrop_path": "/b.jpg", "overview": "Var."}
        arrived, coming = self.platforms_on("2026-12-26", show, {"tv-7": "2026-12-25"})
        self.assertEqual((["2026-12-25"], []), ([c["added"] for c in arrived], coming))

    def release_of(self, world, turkey, c=None):
        """What the list says of a film out in the world on [world] and in Turkey's cinemas on [turkey]."""
        c = c or pick.info({"id": 744, "title": "Film", "release_date": world}, "movie")
        rows = [{"iso_3166_1": "TR", "release_dates": [{"type": 3, "release_date": f"{turkey}T00:00:00.000Z"}]}]
        with patch.object(pick, "tmdb", return_value={"release_date": world, "release_dates": {"results": rows}}), \
                patch.object(pick, "trailers_of", return_value=[]), patch.object(pick, "logo_of", return_value=""):
            return pick.entry(c, {}, True)["release"]

    def test_an_old_film_back_in_cinemas_is_not_new(self):
        # 26 Aralık (TV): Top Gun (1986) stood first in "Yeni çıkanlar"; TMDB's only Turkish day is its return, 15 Mayıs 2026.
        self.assertEqual("1986-05-16", self.release_of("1986-05-16", "2026-05-15"))
        self.assertEqual("2022-08-11", self.release_of("2022-08-11", "2026-10-09"))
        # One that came to Turkey later than elsewhere keeps its Turkish day.
        self.assertEqual("2026-05-22", self.release_of("2025-09-04", "2026-05-22"))
        self.assertEqual("2003-02-28", self.release_of("2002-05-24", "2003-02-28"))
        # In cinemas now, or on its way there, the day is that of the return.
        back = dict(pick.info({"id": 744, "title": "Film", "release_date": "1986-05-16"}, "movie"), release_date="2027-01-15")
        self.assertEqual("2027-01-15", self.release_of("1986-05-16", "2027-01-15", back))

    def test_similar_titles_come_without_their_story(self):
        # They were 1,6 of the list's 4 MB; the film page asks for the story when it opens.
        near = {"id": 9, "title": "Benzer", "overview": "Uzun bir özet.", "backdrop_path": "/b.jpg", "poster_path": "/p.jpg", "release_date": "2020-01-01"}
        c = pick.info({"id": 5, "title": "Film", "overview": "Filmin özeti.", "release_date": "2024-01-01"}, "movie")
        with patch.object(pick, "tmdb", return_value={"recommendations": {"results": [near]}}), \
                patch.object(pick, "trailers_of", return_value=[]), patch.object(pick, "logo_of", return_value=""):
            e = pick.entry(c, {}, True)
        self.assertEqual("Filmin özeti.", e["overview"])
        self.assertEqual(["Benzer"], [s["title"] for s in e["similar"]])
        self.assertNotIn("overview", e["similar"][0])

    def test_digital_releases_use_exact_future_turkish_type_four_date(self):
        calls = []

        def fake_tmdb(path, **params):
            calls.append((path, params))
            if path == "discover/movie":
                return {"results": [{
                    "id": 42, "title": "Eski film", "release_date": "2020-04-10",
                    "overview": "Özet", "poster_path": "/poster.jpg",
                    "backdrop_path": "/backdrop.jpg",
                }]}
            if path == "movie/42/release_dates":
                return {"results": [{"iso_3166_1": "TR", "release_dates": [
                    {"type": 3, "release_date": "2026-01-15T00:00:00.000Z"},
                    {"type": 4, "release_date": "2026-01-20T00:00:00.000Z"},
                ]}]}
            self.fail(f"Unexpected TMDB request: {path}")

        with patch.object(pick, "tmdb", side_effect=fake_tmdb):
            got = pick.digital(date(2026, 1, 1))

        self.assertEqual(["2026-01-20"], [item["digital"] for item in got])
        self.assertEqual("4", calls[0][1]["with_release_type"])
        self.assertNotIn("primary_release_date.gte", calls[0][1])


class DigitalArrivalTest(unittest.TestCase):
    def test_release_note_names_the_platform(self):
        self.assertEqual("Disney+", pick.note_platform("Disney+"))
        self.assertEqual("Disney+", pick.note_platform("Disney Plus'ta"))
        self.assertEqual("Netflix", pick.note_platform("netflix"))
        self.assertEqual("Prime Video", pick.note_platform("Amazon Prime Video"))
        self.assertEqual("", pick.note_platform("today"))
        self.assertEqual("", pick.note_platform(""))
        self.assertEqual("", pick.note_platform("iTunes"))

    def test_a_film_out_on_a_platform_comes_even_when_its_catalog_is_late(self):
        recep = {"type": "movie", "id": 1584720, "title": "Recep İvedik 8", "digital": "2026-12-11", "digital_platform": "Disney+"}
        known = {"type": "movie", "id": 5, "digital": "2026-12-10", "digital_platform": "Netflix"}
        later = {"type": "movie", "id": 6, "digital": "2026-12-20", "digital_platform": "Netflix"}
        unknown = {"type": "movie", "id": 7, "digital": "2026-12-12"}
        got = pick.digital_arrivals([recep, known, later, unknown], [{"type": "movie", "id": 5}], "2026-12-14", "2026-11-14")
        self.assertEqual([1584720], [c["id"] for c in got])
        self.assertEqual("Disney+", got[0]["provider"])
        self.assertEqual("2026-12-11", got[0]["added"])


if __name__ == "__main__":
    unittest.main()
