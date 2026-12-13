import unittest
import os
import sys
import json
from datetime import date
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(__file__))

import pick


class PickMetadataTest(unittest.TestCase):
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

    def test_seasonal_context_prioritizes_special_dates_and_seasons(self):
        self.assertEqual(
            ("YILBAŞI SEÇKİSİ", ("christmas", "holiday")),
            pick.seasonal_context(date(2026, 12, 25)),
        )
        self.assertEqual(
            ("YENİ YIL SEÇKİSİ", ("new year", "new year's eve")),
            pick.seasonal_context(date(2026, 12, 26)),
        )
        self.assertEqual(
            ("SEVGİLİLER GÜNÜ SEÇKİSİ", ("valentine", "romance")),
            pick.seasonal_context(date(2027, 2, 14)),
        )
        self.assertEqual(
            ("YAZ FİLMLERİ", ("summer", "vacation")),
            pick.seasonal_context(date(2027, 7, 1)),
        )
        self.assertEqual(
            ("CADILAR BAYRAMI SEÇKİSİ", ("halloween", "haunted")),
            pick.seasonal_context(date(2027, 10, 1)),
        )

    def test_seasonal_movies_resolve_keywords_and_filter_incomplete_results(self):
        def fake_tmdb(path, **params):
            if path == "search/keyword":
                return {"results": [{"id": 101 if params["query"] == "christmas" else 202,
                                     "name": params["query"]}]}
            if path == "discover/movie":
                self.assertEqual("101%7C202", params["with_keywords"])
                movie = {
                    "id": 42, "title": "Yılbaşı filmi", "release_date": "2020-12-20",
                    "overview": "Özet", "poster_path": "/poster.jpg",
                    "backdrop_path": "/backdrop.jpg",
                }
                return {"results": [movie, dict(movie, id=43, poster_path=None)]}
            self.fail(f"Unexpected TMDB request: {path}")

        with patch.object(pick, "tmdb", side_effect=fake_tmdb):
            title, got = pick.seasonal_movies(date(2026, 12, 12))

        self.assertEqual("YILBAŞI SEÇKİSİ", title)
        self.assertEqual([42], [item["id"] for item in got])

    def test_cinemeta_fills_missing_metadata_without_replacing_tmdb(self):
        response = {
            "meta": {
                "name": "Fallback title",
                "description": "Fallback overview",
                "genres": ["Drama", "Mystery"],
                "runtime": "120 min",
                "imdbRating": "7.8",
                "year": "2026",
            }
        }
        with patch.object(pick, "fetch", return_value=json.dumps(response).encode("utf-8")) as fetch:
            got = pick.cinemeta_meta({"type": "movie", "imdb_id": "tt1234567"})
        self.assertEqual("Fallback overview", got["overview"])
        self.assertEqual(["Drama", "Mystery"], got["genres"])
        self.assertEqual(120, got["runtime"])
        fetch.assert_called_once()

    def test_tvmaze_supplies_next_episode_as_episode_fallback(self):
        lookup = {"id": 99}
        show = {"_embedded": {"nextepisode": {"airdate": "2026-12-20", "season": 3, "number": 4}}}
        responses = iter([json.dumps(lookup).encode("utf-8"),
                          json.dumps(show).encode("utf-8")])
        with patch.object(pick, "fetch", side_effect=lambda url: next(responses)):
            next_ep, last_ep = pick.tvmaze_episode({"type": "tv", "imdb_id": "tt7654321"})
        self.assertEqual({"date": "2026-12-20", "season": 3, "episode": 4}, next_ep)
        self.assertEqual({}, last_ep)


if __name__ == "__main__":
    unittest.main()
