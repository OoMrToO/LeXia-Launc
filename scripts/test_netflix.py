import json
import os
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, os.path.dirname(__file__))

import pick

HEAD = "country_name\tcountry_iso2\tweek\tcategory\tweekly_rank\tshow_title\tseason_title\tcumulative_weeks_in_top_10\n"


def line(country, week, kind, rank, title, weeks=1):
    return f"X\t{country}\t{week}\t{kind}\t{rank}\t{title}\tN/A\t{weeks}\n"


class NetflixTest(unittest.TestCase):
    def test_only_the_newest_turkish_week_with_each_series_once(self):
        rows = [HEAD, line("AR", "2026-12-27", "Films", 1, "Elsewhere"),
                line("TR", "2026-12-13", "Films", 1, "Old"),
                line("TR", "2026-12-20", "Films", 2, "Bad Day"), line("TR", "2026-12-20", "Films", 1, "Proxies", 2),
                line("TR", "2026-12-20", "TV", 1, "Grifters"), line("TR", "2026-12-20", "TV", 2, "From", 4),
                line("TR", "2026-12-20", "TV", 3, "From", 2), "half a line\n"]
        self.assertEqual(("2026-12-20", [("Proxies", 2), ("Bad Day", 1)], [("Grifters", 1), ("From", 4)]),
                         pick.netflix_ranks(rows))

    def test_a_shared_name_goes_to_the_one_netflix_has(self):
        def tmdb(path, **q):
            if path.startswith("search"):
                return {"results": [{"id": 1, "title": "The Intern", "popularity": 90},
                                    {"id": 2, "title": "The Intern", "popularity": 5},
                                    {"id": 3, "title": "The Intern Returns", "popularity": 99}]}
            has = [{"provider_id": 8}] if "/2/" in path else []
            return {"results": {"TR": {"flatrate": has}}}
        with patch.object(pick, "tmdb", tmdb):
            self.assertEqual(2, pick.netflix_match("The Intern", "movie"))

    def test_no_guess_between_two_of_the_same_name(self):
        def tmdb(path, **q):
            if path.startswith("search"):
                return {"results": [{"id": 1, "name": "From"}, {"id": 2, "name": "From"}]}
            return {"results": {}}
        with patch.object(pick, "tmdb", tmdb):
            self.assertIsNone(pick.netflix_match("From", "tv"))

    def by_another_name(self, others, netflix=True, first="Lioness", kind="tv"):
        """Netflix says "Special Ops: Lioness"; TMDB finds it as [first], with [others] for its other names."""
        asked = []

        def tmdb(path, **q):
            asked.append(path)
            if path.startswith("search"):
                return {"results": [{"id": 7, "name": first, "title": first}] if first else []}
            if path.endswith("alternative_titles"):
                return {"results" if kind == "tv" else "titles": [{"title": t} for t in others]}
            return {"results": {"TR": {"flatrate": [{"provider_id": 8}] if netflix else []}}}
        with patch.object(pick, "tmdb", tmdb):
            return pick.netflix_match("Special Ops: Lioness", kind), asked

    def test_found_by_its_other_name(self):
        self.assertEqual(7, self.by_another_name(["Special Ops: Lioness"])[0])
        self.assertEqual(7, self.by_another_name(["Özel Ekip", "Special Ops: Lioness"], kind="movie")[0])

    def test_another_name_alone_is_not_enough(self):
        self.assertIsNone(self.by_another_name(["Special Ops: Lioness"], netflix=False)[0], "Netflix Turkey does not have it")
        self.assertIsNone(self.by_another_name(["Special Ops"])[0], "only part of the name")
        self.assertIsNone(self.by_another_name([])[0])
        self.assertIsNone(self.by_another_name([], first=None)[0])

    def test_other_names_are_asked_only_when_the_name_is_not_found(self):
        found, asked = self.by_another_name(["Lioness"], first="Special Ops: Lioness")
        self.assertEqual(7, found)
        self.assertFalse([a for a in asked if a.endswith("alternative_titles")])

    def test_the_last_list_stays_until_it_is_old(self):
        here = os.getcwd()
        with tempfile.TemporaryDirectory() as d:
            os.chdir(d)
            try:
                with open("pick.json", "w") as f:
                    json.dump({"netflix": [{"id": 1}], "netflix_week": "2026-12-20"}, f)
                near, late = {}, {}
                pick.keep_netflix(near, "2026-12-30")
                pick.keep_netflix(late, "2027-01-05")
            finally:
                os.chdir(here)
        self.assertEqual("2026-12-20", near["netflix_week"])
        self.assertEqual({}, late)


if __name__ == "__main__":
    unittest.main()
