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
    def test_turkish_series_not_only_on_a_channel_this_week(self):
        """31 Aralık: "Yerli Diziler" had only what is on television now."""
        def series(i, **more):
            return {"id": i, "name": f"Dizi {i}", "poster_path": "/p.jpg", "overview": "Özet.", "genre_ids": [18], **more}
        asked = []
        def tmdb(path, **q):
            asked.append(q)
            if q.get("with_status") == "3":
                raise OSError("yok")
            return {"results": [series(1), series(2, genre_ids=[10767]), series(3, overview=""), *[series(i) for i in range(4, 30)]]}
        with patch.object(pick, "tmdb_retry", side_effect=tmdb):
            rows = pick.yerli_rows(datetime.datetime(2026, 12, 31))
        # A row not reached is left out; the others stand.
        self.assertEqual({"yerli_platform", "yerli_loved", "yerli_classic"}, set(rows))
        self.assertEqual([1, 4, 5], [c["id"] for c in rows["yerli_loved"]][:3])
        self.assertTrue(all(len(r) == 14 and all(c["type"] == "tv" for c in r) for r in rows.values()))
        for q in asked:
            self.assertEqual(("TR", "tr"), (q["with_origin_country"], q["with_original_language"]))
            self.assertLessEqual(q["first_air_date.lte"], "2026-12-31")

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

    def test_logo_that_is_an_advert_or_another_language_is_passed_over(self):
        # 31 Aralık: Harry Potter stood under "YENİ DİZİ | 25 ARALIK | HBO max", the Minions under their Azerbaijani name.
        for wrong in ("/pxyhtqspBwOcq8LxAsxaB5QNQEr.png", "/zdPNBEnIFqePBJB7ndFZ5yam156.png"):
            logos = [{"file_path": wrong, "iso_639_1": "tr", "aspect_ratio": 3.0, "vote_average": 9.0}]
            self.assertEqual("", pick.choose_logo(logos, original="en"))
            logos.append({"file_path": "/name.png", "iso_639_1": "en", "aspect_ratio": 3.0, "vote_average": 1.0})
            self.assertEqual("/name.png", pick.choose_logo(logos, original="en"))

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

    def test_of_two_marks_the_one_with_enough_points(self):
        # 26 Aralık: TMDB gives any size asked for, a small mark stretched.
        def mark(path, width, votes, lang="en"):
            return {"file_path": path, "iso_639_1": lang, "aspect_ratio": 3, "vote_average": votes, "width": width}
        self.assertEqual("/big.png", pick.choose_logo([mark("/small.png", 300, 9), mark("/big.png", 1200, 1)]))
        self.assertEqual("/good.png", pick.choose_logo([mark("/good.png", 700, 9), mark("/big.png", 3000, 1)]))
        # The language comes first all the same, and a small one is better than none.
        self.assertEqual("/tr.png", pick.choose_logo([mark("/tr.png", 300, 1, "tr"), mark("/big.png", 1200, 9)]))
        # The TV is told how wide a small one is; nothing is said of the others, or of one no longer small.
        for logo, told in (("/tr.png", 300), ("/big.png", None), ("/unknown.png", None), ("", None)):
            x = {"logo": logo, "lw": 5}
            pick.tell_width(x)
            self.assertEqual(told, x.get("lw"), logo)

    def test_a_picture_narrower_than_the_screen_gives_way_to_a_wide_one(self):
        def shot(path, width, votes=5, lang=None, aspect=1.778, count=3):
            return {"file_path": path, "width": width, "vote_average": votes, "iso_639_1": lang, "aspect_ratio": aspect, "vote_count": count}
        own = shot("/own.jpg", 1280, 5)
        better = [shot("/en.jpg", 3840, 9, "en"), shot("/thin.jpg", 3840, 9, aspect=2.4), shot("/none.jpg", 3840, 0, count=0),
                  shot("/poor.jpg", 3840, 2), shot("/fine.jpg", 1920, 4), shot("/also.jpg", 1920, 3)]
        self.assertEqual("/fine.jpg", pick.wide_backdrop("/own.jpg", [own] + better))
        self.assertEqual("/own.jpg", pick.wide_backdrop("/own.jpg", [own] + better[:4]))
        # Wide enough itself, or not known: it stays.
        self.assertEqual("/own.jpg", pick.wide_backdrop("/own.jpg", [shot("/own.jpg", 1920, 1)] + better))
        self.assertEqual("/own.jpg", pick.wide_backdrop("/own.jpg", better))
        self.assertEqual("", pick.wide_backdrop("", better))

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

    def catalogs(self, day, catalogs, seen=None, details=None, seasons=None, air=(), nets=None, fresh=None, films=None, apple=()):
        """platforms() over whole made-up catalogs: {platform: [TMDB results]}; (arrived, coming, the memory after).
        [details] are series by id, [seasons] the platforms TMDB gives for (series, season), [air] the series with an
        episode in the asked days, [nets] a platform's own channel (series), [fresh] its new series there, [apple] Apple's own films."""
        ids = {n: i for i, n in enumerate(catalogs, 100)}
        raw = {"Disney+": "Disney Plus", "Prime Video": "Amazon Prime Video", "TOD": "TOD TV"}
        kinds = lambda rows, kind: {f"{kind}-{m['id']}": (kind, m) for m in rows if ("name" in m) == (kind == "tv")}
        def crawl(kind, limit=0, **asked):
            if "with_networks" in asked:
                name = asked["with_networks"].split("|")[0]
                rows = ((fresh or {}) if "first_air_date.gte" in asked else (nets or {})).get(name, [])
                return kinds([m for m in rows if m.get("first_air_date", "") >= asked.get("first_air_date.gte", "")], kind), True
            name = next(n for n, i in ids.items() if str(i) == asked["with_watch_providers"])
            return kinds(catalogs[name], kind), True
        def tmdb(path, **asked):
            if path.startswith("watch/providers"):
                return {"results": [{"provider_id": i, "provider_name": raw.get(n, n), "display_priorities": {"TR": i}} for n, i in ids.items()]}
            if path.startswith("discover/tv"):
                rows = {m["id"]: m for m in air}
                if "with_watch_providers" in asked:
                    name = next(n for n, i in ids.items() if str(i) == asked["with_watch_providers"])
                    rows = {m["id"]: m for m in air if m in catalogs[name]}
                elif "with_networks" in asked:
                    rows = {m["id"]: m for m in air if m in (nets or {}).get(asked["with_networks"].split("|")[0], [])}
                return {"results": [m for m in rows.values() if "air_date.gte" in asked]}
            parts = path.split("/")
            if parts[0] == "tv" and len(parts) == 2:
                return (details or {}).get(int(parts[1]), {})
            if parts[0] == "movie":
                return films[int(parts[1])]
            if parts[2:3] == ["season"]:
                names = (seasons or {}).get((int(parts[1]), int(parts[3])), [])
                return {"results": {"TR": {"flatrate": [{"provider_name": raw.get(n, n)} for n in names]}}}
            raise AssertionError(path)
        with tempfile.TemporaryDirectory() as folder:
            memory = os.path.join(folder, "seen.json")
            start = {"_v": pick.SEEN_VERSION}
            for n in catalogs:
                start[n] = dict({"_since": "2026-11-01", "_net": "1"}, **(seen or {}).get(n, {}))
            start.update({k: v for k, v in (seen or {}).items() if k.startswith("_")})
            with open(memory, "w", encoding="utf-8") as f:
                json.dump(start, f)
            with patch.object(pick, "SEEN_FILE", memory), patch.object(pick, "tmdb_retry", side_effect=tmdb), patch.object(pick, "tmdb", side_effect=tmdb), \
                    patch.object(pick, "NETWORKS", {n: ((n,), n) for n in nets or {}}), patch.object(pick, "FRESH_NETWORKS", {n: ((n,), n) for n in fresh or {}}), \
                    patch.object(pick, "networks_of", side_effect=lambda name, *a: name), patch.object(pick, "crawl", side_effect=crawl), \
                    patch.object(pick, "apple_films", return_value=(kinds(apple, "movie"), True)):
                arrived, coming = pick.platforms(datetime.datetime.combine(date.fromisoformat(day), datetime.time(9)))
            with open(memory, encoding="utf-8") as f:
                return arrived, coming, json.load(f)

    FILM = {"id": 1, "title": "Kung Fu Panda", "release_date": "2008-06-04", "poster_path": "/p.jpg", "backdrop_path": "/b.jpg", "overview": "Var."}
    SERIES = {"id": 7, "name": "Dizi", "first_air_date": "2024-02-01", "poster_path": "/p.jpg", "backdrop_path": "/b.jpg", "overview": "Var."}

    def row(self, items):
        """What the app reads of [items]."""
        return pick.best_streaming(items, lambda c: {"id": c["id"], "type": c["type"], "title": c["title"], "year": c["year"], "release": c["release_date"]})

    def test_a_title_says_every_platform_it_is_on_and_since_when(self):
        # 26 Aralık (kullanıcı): "bazı filmler yeni platforma girmiş gibi". New on TV+, on Prime Video for years: the app can tell only when it is told of both.
        arrived, _, _ = self.catalogs("2026-12-26", {"Prime Video": [self.FILM], "TV+": [self.FILM]},
                                      {"Prime Video": {"movie-1": ""}, "TV+": {"movie-1": "2026-12-25"}})
        got = self.row(arrived)
        self.assertEqual(1, len(got))
        self.assertEqual(("TV+", "2026-12-25"), (got[0]["provider"], got[0]["added"]))
        self.assertEqual({"Prime Video": "", "TV+": "2026-12-25"}, {o["p"]: o["d"] for o in got[0]["on"]})

    def test_a_title_new_on_two_platforms_is_new_on_both(self):
        arrived, _, _ = self.catalogs("2026-12-26", {"TV+": [self.FILM], "HBO Max": [self.FILM]},
                                      {"TV+": {"movie-1": "2026-12-25"}, "HBO Max": {"movie-1": "2026-12-22"}})
        got = self.row(arrived)
        self.assertEqual([("HBO Max", "2026-12-22")], [(x["provider"], x["added"]) for x in got])
        self.assertEqual({"HBO Max": "2026-12-22", "TV+": "2026-12-25"}, {o["p"]: o["d"] for o in got[0]["on"]})

    def test_one_shaky_read_does_not_take_a_title_off_its_platform(self):
        # Netflix's catalog read 157 titles fewer within one day (26 Aralık); gone since yesterday is still there, gone for a week is not.
        for gone, there in (("2026-12-25", True), ("2026-12-18", False)):
            arrived, _, _ = self.catalogs("2026-12-26", {"Netflix": [], "TV+": [self.FILM], "MUBI": [self.SERIES]},
                                          {"Netflix": {"movie-1": f"~{gone}|"}, "TV+": {"movie-1": "2026-12-25"}, "MUBI": {"tv-7": ""}})
            self.assertEqual(there, "Netflix" in {o["p"] for o in self.row(arrived)[0]["on"]}, gone)

    def test_a_title_listed_late_says_so(self):
        # 15 of the 182 arrivals of December came onto the list days after they came to the platform: the bell looked only at the day.
        on = lambda *days: [{"p": p, "d": d, **({"l": l} if l else {})} for p, d, l in days]
        old = {"platforms": [{"type": "movie", "id": 1, "on": on(("TV+", "2026-12-18", "2026-12-22"))}, {"type": "movie", "id": 2, "provider": "Netflix", "added": "2026-12-20"}]}
        rows = [{"type": "movie", "id": 1, "on": on(("TV+", "2026-12-18", ""), ("HBO Max", "2026-12-23", ""), ("Netflix", "", ""))},
                {"type": "movie", "id": 2, "on": on(("Netflix", "2026-12-20", ""))},
                {"type": "movie", "id": 3, "on": on(("Netflix", "2026-12-26", ""), ("TOD", "2026-12-01", ""))}]
        pick.mark_listed(rows, old, "2026-12-26")
        self.assertEqual(on(("TV+", "2026-12-18", "2026-12-22"), ("HBO Max", "2026-12-23", "2026-12-26"), ("Netflix", "", "")), rows[0]["on"])
        self.assertEqual(on(("Netflix", "2026-12-20", "")), rows[1]["on"])
        # There since a day nobody knows: none is made up from the old list's.
        known = [{"type": "movie", "id": 2, "on": on(("Netflix", "", ""))}]
        pick.mark_listed(known, old, "2026-12-26")
        self.assertEqual(on(("Netflix", "", "")), known[0]["on"])
        # Over a week ago is no news, however late it is listed.
        late = [{"type": "movie", "id": 9, "on": on(("HBO Max", "2026-12-17", ""))}]
        pick.mark_listed(late, {}, "2026-12-26")
        self.assertEqual(on(("HBO Max", "2026-12-17", "")), late[0]["on"])
        # On its day there is nothing to add; one from weeks ago is no news.
        self.assertEqual(on(("Netflix", "2026-12-26", ""), ("TOD", "2026-12-01", "")), rows[2]["on"])

    def test_a_title_that_slipped_out_of_todays_read_keeps_its_place(self):
        told = lambda gone: [(x["title"], x["provider"], x["added"]) for x in self.row(self.catalogs(
            "2026-12-26", {"Netflix": [self.SERIES]}, {"Netflix": {"tv-7": "", "movie-1": f"~{gone}|2026-12-20"}}, films={1: self.FILM})[0])]
        self.assertEqual([("Kung Fu Panda", "Netflix", "2026-12-20")], told("2026-12-25"))
        self.assertEqual([], told("2026-12-21"))

    def test_a_new_season_is_told_only_where_it_really_is(self):
        # The Rookie's ninth season airs on ABC; Netflix has its old ones, and "Yarın Netflix'te" was said of it.
        details = {7: {"last_episode_to_air": {"season_number": 3, "episode_number": 2, "air_date": "2026-12-20"},
                       "seasons": [{"season_number": 3, "air_date": "2026-12-13"}], "networks": [{"id": 2, "name": "ABC"}]}}
        got = lambda seasons, seen: self.row(self.catalogs("2026-12-26", {"Netflix": [self.SERIES], "Disney+": [self.SERIES]},
            dict({"Netflix": {"tv-7": ""}, "Disney+": {"tv-7": ""}}, **seen), details, seasons, air=[self.SERIES])[0])
        self.assertEqual([], got({}, {"_seasons": {}}))
        here = got({(7, 3): ["Disney+"]}, {"_seasons": {}})
        self.assertEqual([("Disney+", "2026-12-26", True)], [(x["provider"], x["added"], x.get("season_new")) for x in here])
        self.assertEqual([{"p": "Disney+", "d": "2026-12-26"}], here[0]["on"])
        # The day it was first seen there stays; the first time LeXia looks, no day is made up.
        self.assertEqual("2026-12-22", got({(7, 3): ["Disney+"]}, {"_seasons": {"Disney+|7|3": "2026-12-22"}})[0]["added"])
        self.assertEqual("", got({(7, 3): ["Disney+"]}, {})[0]["added"])

    def test_a_platforms_own_season_comes_the_day_it_airs(self):
        details = {7: {"last_episode_to_air": {"season_number": 3, "episode_number": 2, "air_date": "2026-12-20"},
                       "seasons": [{"season_number": 3, "air_date": "2026-12-13"}], "networks": [{"id": 2, "name": "Netflix"}]}}
        arrived, _, _ = self.catalogs("2026-12-26", {"Netflix": [self.SERIES]}, {"Netflix": {"tv-7": ""}}, details, air=[self.SERIES])
        self.assertEqual([("Netflix", "2026-12-13")], [(x["provider"], x["added"]) for x in self.row(arrived)])

    def test_a_season_to_come_is_told_for_its_own_platform_only(self):
        # The Pitt (HBO Max) stood in "Yakında" as TV+'s; The Rookie (ABC) as Netflix's.
        soon = {"next_episode_to_air": {"season_number": 3, "episode_number": 1, "air_date": "2027-01-07"}}
        on = {"TV+": [self.SERIES], "HBO Max": [self.SERIES]}
        def coming(network):
            return self.row(self.catalogs("2026-12-26", on, {"TV+": {"tv-7": ""}, "HBO Max": {"tv-7": ""}},
                                          {7: dict(soon, networks=[{"id": 3, "name": network, "origin_country": "US"}])}, air=[self.SERIES])[1])
        self.assertEqual([("HBO Max", "2027-01-07", 3)], [(x["provider"], x["added"], x["season"]) for x in coming("HBO Max")])
        self.assertEqual(["HBO Max"], [x["provider"] for x in coming("HBO")])
        self.assertEqual([], coming("ABC"))

    def test_hbos_new_series_is_on_hbo_max_the_day_it_airs(self):
        # Harry Potter (HBO, 25 Aralık) was on no platform's list: JustWatch did not have it yet and only BluTV's channel was read.
        new = {"id": 224377, "name": "Harry Potter", "first_air_date": "2026-12-25", "poster_path": "/p.jpg", "backdrop_path": "/b.jpg", "overview": "Var."}
        old = dict(new, id=9, name="Eski", first_air_date="2026-06-01")
        arrived, _, seen = self.catalogs("2026-12-26", {"HBO Max": [self.FILM]}, {"HBO Max": {"movie-1": ""}}, fresh={"HBO Max": [new, old]})
        self.assertEqual([("Harry Potter", "HBO Max", "2026-12-25")], [(x["title"], x["provider"], x["added"]) for x in self.row(arrived)])
        # An older one is JustWatch's to say: not everything HBO ever made is in Turkey.
        self.assertNotIn("tv-9", seen["HBO Max"])

    def test_apples_own_film_on_tv_plus_was_on_apple_tv_plus(self):
        # Sharper, Spirited (26 Aralık): JustWatch has no Apple TV+ in Turkey, so they were TV+'s alone.
        new = dict(self.FILM, id=2, title="Yeni Apple Filmi", release_date="2026-10-01")
        def told(before, films):
            arrived, _, seen = self.catalogs("2026-12-26", {"TV+": [self.FILM], "Apple TV+": [self.SERIES]},
                                             {"TV+": {"movie-1": "2026-12-20"}, "Apple TV+": dict({"tv-7": ""}, **before)}, nets={"Apple TV+": [self.SERIES]}, apple=films)
            return {x["title"]: {o["p"]: o["d"] for o in x["on"]} for x in self.row(arrived)}, seen["Apple TV+"]
        # The first time they are read nothing of it is "new" there.
        got, seen = told({}, [self.FILM, new])
        self.assertEqual({"Kung Fu Panda": {"TV+": "2026-12-20", "Apple TV+": ""}}, got)
        self.assertEqual("", seen["movie-2"])
        # From then on one more is.
        got, _ = told({"_films": "1", "movie-1": ""}, [self.FILM, new])
        self.assertEqual({"Apple TV+": "2026-12-26"}, got["Yeni Apple Filmi"])

    def test_apples_films_are_those_it_has_in_every_country(self):
        # Its own are everywhere; what it only rents for America is not (by the company's name Sharper was missed, 26 Aralık).
        own, rented = ("movie", self.FILM), ("movie", dict(self.FILM, id=2))
        lands = {"US": ({"movie-1": own, "movie-2": rented}, True), "GB": ({"movie-1": own}, True), "DE": ({"movie-1": own}, True)}
        def read(**changed):
            answers, asked = dict(lands, **changed), []
            def crawl(kind, limit=0, **p):
                asked.append((kind, p["with_watch_providers"]))
                return answers[p["watch_region"]]
            with patch.object(pick, "crawl", side_effect=crawl):
                return pick.apple_films(), set(asked)
        self.assertEqual((({"movie-1": own}, True), {("movie", "350")}), read())
        # One country half read, or without an answer: nothing counts as gone, nor as learnt.
        self.assertEqual(({}, False), read(GB=({"movie-1": own}, False))[0])
        self.assertEqual(({}, False), read(DE=({}, True))[0])

    def test_a_hulu_series_disney_plus_has_is_its_own(self):
        # Only Murders in the Building: Hulu's at home, Disney+'s everywhere else; JustWatch had not listed the season yet.
        details = {7: {"last_episode_to_air": {"season_number": 3, "episode_number": 2, "air_date": "2026-12-20"},
                       "seasons": [{"season_number": 3, "air_date": "2026-12-13"}], "networks": [{"id": 453, "name": "Hulu"}]}}
        got = lambda *has: [(x["provider"], x["added"]) for x in self.row(self.catalogs("2026-12-26", {n: [self.SERIES] for n in has}, {n: {"tv-7": ""} for n in has}, details, air=[self.SERIES])[0])]
        self.assertEqual([("Disney+", "2026-12-13")], got("Disney+", "Netflix"))
        self.assertEqual([], got("Netflix"))

    def test_a_name_has_no_double_spaces(self):
        self.assertEqual("Florida işte bu, Adamım", pick.info({"id": 1, "name": "Florida işte bu,  Adamım "}, "tv")["title"])

    def test_the_maker_of_a_series_is_known_by_its_channel(self):
        home = lambda *names, land="US": pick.home_of([{"name": n, "origin_country": land} for n in names])
        self.assertEqual("HBO Max", home("HBO"))
        self.assertEqual("HBO Max", home("Max"))
        self.assertEqual("", home("Max", land="NO"))
        self.assertEqual("Apple TV+", home("Apple TV"))
        self.assertEqual("Netflix", home("Netflix"))
        self.assertEqual("Tabii", home("tabii", land="TR"))
        self.assertEqual("", home("ABC"))
        self.assertEqual("", home())

    def test_where_it_streams_knows_what_the_catalogs_know(self):
        # JustWatch has no Apple TV+ for Turkey: "Nocturne" was nowhere, "Star City" only on TV+.
        detail = {"networks": [{"name": "Apple TV"}], "watch/providers": {"results": {"TR": {"flatrate": [{"provider_name": "TV+"}]}}}}
        with patch.object(pick, "tmdb", return_value=detail), patch.dict(pick.ON, {"tv-9": ["TV+", "Apple TV+"]}, clear=True):
            self.assertEqual(["Apple TV+", "TV+"], pick.details_of({"id": 9, "type": "tv"})["where"])

    def test_the_line_under_a_title_is_true(self):
        # Every title was "Bu hafta en çok izlenen…" or "IMDb'de haftanın en yüksek puanlı…", Şeytan (1973) and films not out yet as well.
        film = dict(pick.info({"id": 5, "title": "Film", "release_date": "1973-12-26"}, "movie"), genres=["Korku"], votes=5000)
        said = lambda c, release="1973-12-26": pick.reason_of(c, release, "2026-12-26")
        with patch.object(pick, "WEEKLY", {"movie-6", "tv-6"}):
            self.assertEqual("", said(film))
            self.assertEqual("IMDb'de 8 ve üstü puan alan filmlerden.", said(dict(film, imdb=8.1)))
            self.assertEqual("İzleyicilerden yüksek puan alıyor.", said(dict(film, imdb=7.4)))
            self.assertEqual("", said(dict(film, imdb=9.1, votes=40)))
            self.assertEqual("Bu hafta en çok izlenen korku filmlerinden.", said(dict(film, id=6)))
            self.assertEqual("Bu hafta en çok izlenen dizilerden.", said({"type": "tv", "id": 6}))
            self.assertEqual("IMDb'de 8 ve üstü puan alan dizilerden.", said({"type": "tv", "id": 5, "imdb": 8.4, "votes": 5000}))
            # Not out yet: nobody has watched it.
            self.assertEqual("", said(dict(film, id=6, imdb=8.9), "2027-01-08"))

    def test_the_year_is_the_films_not_the_day_it_came_here(self):
        # Asked for Turkey's digital or cinema releases, TMDB may give the Turkish day as the film's.
        c = pick.info({"id": 744, "title": "Top Gun", "release_date": "2026-05-15"}, "movie")
        with patch.object(pick, "tmdb", return_value={"release_date": "1986-05-16"}), \
                patch.object(pick, "trailers_of", return_value=[]), patch.object(pick, "logo_of", return_value=""):
            e = pick.entry(c, {}, True)
        self.assertEqual("1986", e["year"])
        self.assertIn("1986", e["meta"])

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


class SeriesFactsTest(unittest.TestCase):
    """26 Aralık, the look over every fact ("bir genel cila turu")."""
    FOX = {"name": "FOX", "origin_country": "TR"}
    SHOW = {"name": "Show TV", "origin_country": "TR"}

    def channel(self, networks, season=None):
        d = {"id": 85590, "networks": networks, "last_episode_to_air": {"season_number": 15}}
        asked = []

        def tmdb(path, **q):
            asked.append(path)
            if season is None:
                raise OSError
            return {"networks": season}

        with patch.object(pick, "tmdb_retry", side_effect=tmdb):
            return pick.channel_of(d), asked

    def test_a_series_that_changed_channels_is_on_the_one_it_is_on_now(self):
        # Güldür Güldür Show began on FOX (now NOW) and is on Show TV: LeXia wrote NOW.
        self.assertEqual("Show TV", self.channel([self.FOX, self.SHOW], [self.SHOW])[0])
        self.assertEqual("NOW", self.channel([self.FOX, self.SHOW], [self.FOX])[0])
        # The season does not say (or both): the later of the two.
        self.assertEqual("Show TV", self.channel([self.FOX, self.SHOW], [])[0])
        self.assertEqual("Show TV", self.channel([self.FOX, self.SHOW], [self.FOX, self.SHOW])[0])
        self.assertEqual("Show TV", self.channel([self.FOX, self.SHOW])[0])

    def test_one_channel_is_not_asked_about(self):
        self.assertEqual(("Show TV", []), self.channel([self.SHOW, {"name": "Netflix", "origin_country": ""}]))
        self.assertEqual(("NOW", []), self.channel([self.FOX, {"name": "NOW", "origin_country": "TR"}]))
        self.assertEqual((None, []), self.channel([{"name": "Show TV", "origin_country": "US"}]))

    def test_seasons_are_the_ones_that_are_out(self):
        # "5 sezon" stood under FROM with the fifth not begun.
        out = lambda n, last: pick.seasons_out({"number_of_seasons": n, "first_air_date": "2022-02-20",
                                                "last_episode_to_air": last and {"season_number": last}}, "2026-12-26")
        self.assertEqual(4, out(5, 4))
        self.assertEqual(3, out(3, 3))
        # Seasons numbered by their year, and a record without its last episode.
        self.assertEqual(3, out(3, 2026))
        self.assertEqual(2, out(2, None))
        self.assertEqual(0, pick.seasons_out({"number_of_seasons": 1, "first_air_date": "2027-01-21"}, "2026-12-26"))
        self.assertEqual(0, pick.seasons_out({}, "2026-12-26"))

    def test_turkey_has_its_own_age_bands(self):
        self.assertEqual(["Genel", "6+", "7+", "10+", "13+", "13+", "13+", "16+", "16+", "18+", "18+", ""],
                         [pick.age_band(v) for v in ("Genel İzleyici", "6A", "7+", "10+", "12", "13A", "14+", "15", "16+", "18", "21", "NR")])

    def test_a_series_whose_new_season_lists_nobody_has_its_players(self):
        """31 Aralık: Güller ve Günahlar stood with no cast at all."""
        def asked(path, **_):
            if path.endswith("aggregate_credits"):
                return {"cast": [{"name": "A", "roles": [{"character": ""}, {"character": "Zeynep"}], "profile_path": "/a.jpg"}, {"name": "B"}]}
            return {"credits": {"cast": []}}
        with patch.object(pick, "tmdb", side_effect=asked):
            got = pick.details_of({"type": "tv", "id": 300388})["cast"]
        self.assertEqual([{"name": "A", "role": "Zeynep", "photo": "/a.jpg"}, {"name": "B", "role": "", "photo": ""}], got)

    def test_a_film_by_two_says_both(self):
        crew = [{"job": "Director", "name": "Anthony Russo"}, {"job": "Writer", "name": "X"}, {"job": "Director", "name": "Joe Russo"}, {"job": "Director", "name": "C"}]
        with patch.object(pick, "tmdb", return_value={"credits": {"crew": crew}}):
            self.assertEqual("Anthony Russo, Joe Russo", pick.details_of({"type": "movie", "id": 1})["director"])

    def test_a_series_followed_by_date_takes_its_new_name(self):
        old = {"episodes": [{"id": 336108, "title": "Rauls", "backdrop": "/a.jpg", "seen": "2026-12-19"}, {"id": 2, "title": "Dizi", "seen": "2026-12-19"}]}
        records = {"tv/336108": {"name": "Dolandırıcılar"}, "tv/2": {"name": "เพลิงพระนาง"}}
        here = os.getcwd()
        with tempfile.TemporaryDirectory() as t:
            os.chdir(t)
            try:
                with open("pick.json", "w", encoding="utf-8") as f:
                    json.dump(old, f)
                with patch.object(pick, "tmdb", side_effect=lambda path, **q: records[path]):
                    got = pick.episodes([], "2026-12-26", {})
            finally:
                os.chdir(here)
        self.assertEqual(["Dolandırıcılar", "Dizi"], [e["title"] for e in got])


if __name__ == "__main__":
    unittest.main()
