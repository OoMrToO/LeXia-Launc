import unittest
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))

import pick


class PickMetadataTest(unittest.TestCase):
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


if __name__ == "__main__":
    unittest.main()
