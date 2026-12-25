"""Prints how much memory the screen tests still held after clearing up, the least of each minute (pr-build)."""
import re
import sys

LINE = re.compile(r"^\[(\d+)[.,]\d+s\].*?(\d+)M->(\d+)M\((\d+)M\)")


def by_minute(lines):
    least = {}
    for line in lines:
        m = LINE.match(line)
        if m:
            minute, left = int(m.group(1)) // 60, int(m.group(3))
            least[minute] = min(left, least.get(minute, left))
    return sorted(least.items())


if __name__ == "__main__":
    try:
        with open(sys.argv[1], encoding="utf-8") as f:
            for minute, left in by_minute(f):
                print(f"{minute:3d}. dk  {left:5d} MB")
    except OSError as e:
        print("no memory log:", e)
