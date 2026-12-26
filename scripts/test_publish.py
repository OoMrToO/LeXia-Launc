"""publish.yml's "Collect" step with a stand-in for GitHub's tool: what goes on the files site when GitHub stumbles."""
import os
import subprocess
import tempfile
import textwrap
import unittest

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

GH = """#!/bin/bash
n=$(cat "$COUNT" 2>/dev/null || echo 0)
if [ "$1" = api ]; then
  case $MODE in
    none) echo "gh: Not Found (HTTP 404)" >&2; exit 1 ;;
    down) echo "gh: Server Error (HTTP 502)" >&2; exit 1 ;;
  esac
  echo '{"tag_name":"latest"}'; exit 0
fi
case "$*" in *app-*) exit 1 ;; esac
echo $((n + 1)) > "$COUNT"
if [ $MODE = ok ] || { [ $MODE = flaky ] && [ $n -ge 1 ]; }; then
  mkdir -p rel; echo a > rel/app.apk; echo k > rel/kur.apk; echo 298 > rel/version.txt; exit 0
fi
exit 1
"""


def collect():
    with open(os.path.join(ROOT, ".github/workflows/publish.yml"), encoding="utf-8") as f:
        s = f.read()
    start = s.index("run: |\n", s.index("- name: Collect")) + len("run: |\n")
    return textwrap.dedent(s[start:s.index("- name: Deploy", start)].rsplit("\n", 1)[0] + "\n")


class PublishTest(unittest.TestCase):
    def run_step(self, mode):
        d = tempfile.mkdtemp()
        os.makedirs(d + "/bin")
        for name, text in (("gh", GH), ("sleep", "#!/bin/bash\n")):
            with open(f"{d}/bin/{name}", "w") as f:
                f.write(text)
            os.chmod(f"{d}/bin/{name}", 0o755)
        os.makedirs(d + "/work")
        with open(d + "/work/pick.json", "w") as f:
            f.write("{}")
        env = dict(os.environ, PATH=d + "/bin:" + os.environ["PATH"], MODE=mode, COUNT=d + "/count", GITHUB_REPOSITORY="a/b")
        r = subprocess.run(["bash", "-e", "-c", collect()], cwd=d + "/work", env=env, capture_output=True, text=True)
        files = {os.path.relpath(os.path.join(p, f), d + "/work/out") for p, _, fs in os.walk(d + "/work/out") for f in fs}
        return r.returncode, files

    def test_all_there(self):
        code, files = self.run_step("ok")
        self.assertEqual(0, code)
        self.assertTrue({"pick.json", "version.txt", "kur.apk", "apk/app.apk"} <= files)

    def test_asked_again(self):
        code, files = self.run_step("flaky")
        self.assertEqual(0, code)
        self.assertIn("version.txt", files)

    def test_nothing_is_published_without_the_update(self):
        # The old files stay where they are: a site without version.txt and the APK takes the update away.
        self.assertNotEqual(0, self.run_step("down")[0])

    def test_before_the_first_build_the_list_alone(self):
        code, files = self.run_step("none")
        self.assertEqual(0, code)
        self.assertIn("pick.json", files)
        self.assertNotIn("version.txt", files)


if __name__ == "__main__":
    unittest.main()
