import json
import os
import tempfile
import unittest
import zipfile

import speed_hints


class SpeedHintsTest(unittest.TestCase):
    META = {"baselineProfiles": [
        {"minApi": 28, "maxApi": 30, "baselineProfiles": ["baselineProfiles/1/a.dm"]},
        {"minApi": 31, "maxApi": 2147483647, "baselineProfiles": ["baselineProfiles/0/a.dm"]}]}

    def test_each_android_gets_its_own(self):
        self.assertEqual(speed_hints.pick(self.META, 28), "baselineProfiles/1/a.dm")
        self.assertEqual(speed_hints.pick(self.META, 31), "baselineProfiles/0/a.dm")
        self.assertIsNone(speed_hints.pick({}, 31))

    def test_a_missing_one_does_not_stop_the_build(self):
        with tempfile.TemporaryDirectory() as src, tempfile.TemporaryDirectory() as dst:
            with open(os.path.join(src, "output-metadata.json"), "w") as f:
                json.dump(self.META, f)
            os.makedirs(os.path.join(src, "baselineProfiles/0"))
            with zipfile.ZipFile(os.path.join(src, "baselineProfiles/0/a.dm"), "w") as z:
                z.writestr("primary.prof", "x")
            self.assertEqual(speed_hints.main(src, dst), 1)
            self.assertEqual(os.listdir(dst), ["app-31.dm"])


if __name__ == "__main__":
    unittest.main()
