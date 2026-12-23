import datetime
import unittest

import names


def t(i, title="Ad", poster="/p.jpg"):
    return [i, title, "", "2020", poster, ""]


class NamesTest(unittest.TestCase):
    def test_line_keeps_the_original_title_only_when_it_differs(self):
        r = {"id": 1, "title": "Yıldızlararası", "original_title": "Interstellar", "release_date": "2014-11-05", "poster_path": "/a.jpg"}
        self.assertEqual(names.line(r, "movie"), [1, "Yıldızlararası", "Interstellar", "2014", "/a.jpg", ""])
        self.assertEqual(names.line({"id": 2, "name": "Dark", "original_name": "Dark"}, "tv")[2], "")

    def test_weave_puts_a_local_title_after_four_and_each_once(self):
        got = names.weave([t(i) for i in range(1, 9)], [t(100), t(3), t(101)])
        self.assertEqual([x[0] for x in got], [1, 2, 3, 4, 100, 5, 6, 7, 8, 101])

    def test_weave_leaves_out_what_has_no_poster_or_name(self):
        self.assertEqual(names.weave([t(1, poster=""), t(2, title="")], []), [])

    def test_fresh_for_a_week(self):
        old = {"date": "2026-12-20", "m": [t(1)], "t": [t(2)]}
        self.assertTrue(names.fresh(old, datetime.date(2026, 12, 26)))
        self.assertFalse(names.fresh(old, datetime.date(2026, 12, 27)))
        self.assertFalse(names.fresh({}, datetime.date(2026, 12, 27)))


if __name__ == "__main__":
    unittest.main()
