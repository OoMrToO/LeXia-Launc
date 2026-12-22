"""check_lexia_lines.py: a lost, commented-out or unlisted LeXia line is caught."""
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_lexia_lines as c  # noqa: E402

REPO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


class LexiaLinesTest(unittest.TestCase):
    def check(self, source, rules="Player.kt", extra=None, lines="[ui/Player.kt]\n2x guard(a, b)\n"):
        with tempfile.TemporaryDirectory() as d:
            files = {c.LIST: lines, c.RULES: rules, f"{c.ROOT}/ui/Player.kt": source}
            files.update({f"{c.ROOT}/{k}": v for k, v in (extra or {}).items()})
            for name, text in files.items():
                path = os.path.join(d, name)
                os.makedirs(os.path.dirname(path), exist_ok=True)
                with open(path, "w", encoding="utf-8") as f:
                    f.write(text)
            return c.problems(d)

    def test_there_however_it_is_laid_out(self):
        self.assertEqual([], self.check('val u = "https://x" ; guard(a, b)\nguard(\n  a,\n  b) // LeXia: x'))

    def test_one_of_two_lost(self):
        self.assertEqual(1, len(self.check("guard(a, b)")))

    def test_commented_out_does_not_count(self):
        self.assertEqual(1, len(self.check("guard(a, b)\n// guard(a, b)")))
        self.assertEqual(1, len(self.check("guard(a, b)\n/* guard(a, b) */")))

    def test_new_edit_must_be_listed(self):
        ok = "guard(a, b); guard(a, b)"
        self.assertEqual(1, len(self.check(ok, extra={"Other.kt": "x() // LeXia: new"})))
        self.assertEqual([], self.check(ok, extra={"LeXiaOwn.kt": "x() // LeXia: own", "S.kt": "// LeXia stand-in\n// LeXia: y"}))

    def test_rules_must_name_the_file(self):
        self.assertEqual(1, len(self.check("guard(a, b); guard(a, b)", rules="nothing")))

    def test_file_gone(self):
        self.assertEqual(1, len(self.check("", rules="Player.kt Gone.kt", lines="[Gone.kt]\nx()\n")))

    def test_every_listed_line_of_the_repository_is_guarded(self):
        """Taking any one listed line out of the real files is noticed."""
        self.assertEqual([], c.problems(REPO))
        with open(os.path.join(REPO, c.LIST), encoding="utf-8") as f:
            want = c.listed(f.read())
        for name, lines in want.items():
            with open(os.path.join(REPO, c.ROOT, name), encoding="utf-8") as f:
                have = c.code(f.read())
            for times, line in lines:
                # Exactly as often as listed: one lost is one too few.
                self.assertEqual(times, have.count("".join(line.split())), f"{name}: {line}")


if __name__ == "__main__":
    unittest.main()
