import datetime
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import day_needed  # noqa: E402


class DayNeededTest(unittest.TestCase):
    # 21:30 UTC is already the next day in Turkey.
    NIGHT = datetime.datetime(2026, 12, 22, 21, 30, tzinfo=datetime.timezone.utc)

    def test_the_first_night_try_makes_it_and_the_others_stop(self):
        self.assertTrue(day_needed.needed("schedule", "7 21 * * *", "2026-12-22", self.NIGHT))
        self.assertFalse(day_needed.needed("schedule", "37 22 * * *", "2026-12-23", self.NIGHT))

    def test_midday_by_hand_and_unreadable_go_on(self):
        self.assertTrue(day_needed.needed("schedule", day_needed.REFRESH, "2026-12-23", self.NIGHT))
        self.assertTrue(day_needed.needed("workflow_dispatch", "", "2026-12-23", self.NIGHT))
        self.assertTrue(day_needed.needed("schedule", "7 21 * * *", None, self.NIGHT))

    def test_the_refresh_line_is_in_the_workflow(self):
        root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
        with open(os.path.join(root, ".github", "workflows", "daily-pick.yml"), encoding="utf-8") as f:
            self.assertIn(f'cron: "{day_needed.REFRESH}"', f.read())


if __name__ == "__main__":
    unittest.main()
