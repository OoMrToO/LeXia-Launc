"""What the publishing jobs may see (31 Aralık): each secret only in the step that uses it, others' actions as one fixed copy."""
import glob
import os
import re
import unittest

FLOWS = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), ".github", "workflows", "*.yml")


class WorkflowSecretsTest(unittest.TestCase):
    def lines(self):
        for path in sorted(glob.glob(FLOWS)):
            with open(path, encoding="utf-8") as f:
                for n, line in enumerate(f, 1):
                    yield os.path.basename(path), n, line.rstrip("\n")

    def test_no_secret_is_given_to_a_whole_job(self):
        # Six spaces: under a job's own "env:". A step's is deeper. TMDB's key is in every APK already.
        wide = [f"{f}:{n}" for f, n, line in self.lines()
                if re.match(r" {0,6}[A-Z]\w*: .*secrets\.", line) and "!= ''" not in line and "TMDB" not in line]
        self.assertEqual([], wide)

    def test_an_action_that_is_not_githubs_own_is_one_fixed_copy(self):
        loose = [f"{f}:{n}" for f, n, line in self.lines()
                 for m in [re.search(r"uses: (\S+)", line)]
                 if m and not m[1].startswith(("actions/", "./")) and not re.search(r"@[0-9a-f]{40}$", m[1])]
        self.assertEqual([], loose)


if __name__ == "__main__":
    unittest.main()
