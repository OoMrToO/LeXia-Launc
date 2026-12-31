#!/usr/bin/env python3
"""Stops a PR that puts slow work where a page opens, comes back or is left (14 Aralık: the
screensaver list worked out in MainActivity.onPause made every page opened from home stutter).

Inside onCreate/onStart/onResume/onPause/onStop/onWindowFocusChanged of app/ pages, these calls
must run off the main thread (Thread { }, Perf.later, a worker…). A line that is known to be cheap
there can say so with a "// main-ok: why" comment.

The records (SharedPreferences) are asked of applicationContext everywhere, never of a page.
"""
import glob
import re
import sys

ROOT = "app/src/main/java/tv/lexia/launcher"
LIFE = re.compile(r"\s*override fun (onCreate|onStart|onResume|onPause|onStop|onWindowFocusChanged)\(")
HEAVY = re.compile(
    r"Apps\.all\(|PickFile\.json\(|readText\(|queryIntentActivities|saverFilms\(\)|saverMoreKinds\(|"
    r"Taste\.profile\(|ForYou\.offers\(|JSONObject\(File"
)
OFF = re.compile(r"Thread\s*\{|Perf\.later\(|\.submit\s*\{|\.execute\s*\{|worker|lane")


def body(lines, i):
    depth, j = 0, i
    while j < len(lines):
        depth += lines[j].count("{") - lines[j].count("}")
        if j > i and depth <= 0:
            break
        j += 1
    return j


def main():
    bad = []
    for f in sorted(glob.glob(f"{ROOT}/*.kt")):
        lines = open(f, encoding="utf-8").read().split("\n")
        i = 0
        while i < len(lines):
            m = LIFE.match(lines[i])
            if not m:
                i += 1
                continue
            end = body(lines, i)
            off_depth = None
            depth = 0
            for k in range(i, end):
                line = lines[k]
                if off_depth is None and OFF.search(line):
                    off_depth = depth
                depth += line.count("{") - line.count("}")
                if off_depth is not None and depth <= off_depth:
                    off_depth = None
                    continue
                if off_depth is None and HEAVY.search(line) and "main-ok" not in line:
                    bad.append(f"{f}:{k + 1}: {m.group(1)}: {line.strip()}")
            i = end + 1
    # A page's own context keeps its records Android's way: the page that closes waits for the disk
    # (31 Aralık, Kept.kt). They are asked of the app itself.
    for f in sorted(glob.glob(f"{ROOT}/*.kt") + glob.glob("nuvio/src/main/java/com/nuvio/tv/**/LeXia*.kt", recursive=True)):
        if f.endswith("/App.kt"):
            continue
        for n, line in enumerate(open(f, encoding="utf-8").read().split("\n"), 1):
            if re.search(r"(?<!applicationContext\.)(?<!\bapp\.)getSharedPreferences\(", line):
                bad.append(f"{f}:{n}: records asked of a page (use applicationContext): {line.strip()}")
    # An animation that never ends keeps the whole screen being drawn (14 Aralık: the update dot).
    for f in sorted(glob.glob(f"{ROOT}/*.kt")):
        for n, line in enumerate(open(f, encoding="utf-8").read().split("\n"), 1):
            if re.search(r"ValueAnimator\.INFINITE|repeatCount\s*=\s*-1|Animation\.INFINITE", line) and "loop-ok" not in line:
                bad.append(f"{f}:{n}: endless animation (stop it, or say why with // loop-ok): {line.strip()}")
    if bad:
        print("Slow work on the main thread where a page opens or is left (move it to Perf.later / a thread):")
        print("\n".join(bad))
        sys.exit(1)
    print("main thread: ok")


if __name__ == "__main__":
    main()
