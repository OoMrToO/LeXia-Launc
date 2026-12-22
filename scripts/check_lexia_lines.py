#!/usr/bin/env python3
"""Stops a PR that loses LeXia's own lines in the copied player code (22 Aralık denetimi, G1).

nuvio/ is a copy; when it is brought up to date, the few lines LeXia added inside its files would go
silently (one of them keeps login headers on their own site). scripts/lexia_lines.txt lists them.
Checked: every listed line is still there as code (a commented-out one does not count), every copied
file with a "// LeXia:" mark is in the list, and every listed file is named in CLAUDE.md.
"""
import glob
import os
import re
import sys

ROOT = "nuvio/src/main/java/com/nuvio/tv"
LIST = "scripts/lexia_lines.txt"
RULES = "CLAUDE.md"
MARK = re.compile(r"(//|/\*\*?)\s*LeXia:")
# Strings are matched first, so "https://…" inside one is not taken for a comment.
TOKEN = re.compile(r'""".*?"""|"(?:\\.|[^"\\\n])*"|//[^\n]*|/\*.*?\*/', re.S)


def code(text):
    """The text without comments and white space."""
    kept = TOKEN.sub(lambda m: "" if m.group(0).startswith(("//", "/*")) else m.group(0), text)
    return re.sub(r"\s+", "", kept)


def listed(text):
    """{file: [(times, line)]} of the list."""
    out, name = {}, None
    for raw in text.split("\n"):
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("[") and line.endswith("]"):
            name = line[1:-1]
            out[name] = []
            continue
        if name is None:
            raise ValueError(f"line before any [file]: {line}")
        m = re.match(r"(\d+)x\s+(.*)", line)
        out[name].append((int(m.group(1)), m.group(2)) if m else (1, line))
    return out


def problems(base="."):
    def read(path):
        with open(os.path.join(base, path), encoding="utf-8") as f:
            return f.read()

    want, rules, bad = listed(read(LIST)), read(RULES), []
    if not want:
        bad.append(f"{LIST}: empty")
    for name, lines in want.items():
        path = f"{ROOT}/{name}"
        if not lines:
            bad.append(f"{LIST}: no line under [{name}]")
        if os.path.basename(name) not in rules:
            bad.append(f"{RULES}: does not name {name}")
        if not os.path.isfile(os.path.join(base, path)):
            bad.append(f"{path}: file is gone")
            continue
        have = code(read(path))
        for times, line in lines:
            n = have.count(re.sub(r"\s+", "", line))
            if n < times:
                bad.append(f"{path}: lost ({n} of {times}): {line}")
    top = os.path.join(base, ROOT)
    for f in sorted(glob.glob(f"{top}/**/*.kt", recursive=True)):
        name = os.path.relpath(f, top).replace(os.sep, "/")
        if os.path.basename(name).startswith("LeXia") or name in want:
            continue
        with open(f, encoding="utf-8") as h:
            text = h.read()
        # Whole files of LeXia's own (stand-ins) are not edits of copied code.
        if MARK.search(text) and "LeXia stand-in" not in text and "LeXia: not Nuvio code" not in text:
            bad.append(f"{ROOT}/{name}: has a \"LeXia:\" line but is not in {LIST}")
    return bad


def main():
    bad = problems()
    if bad:
        print("LeXia's own lines in the copied player code (put them back, or update the list):")
        print("\n".join(bad))
        sys.exit(1)
    print("LeXia lines: ok")


if __name__ == "__main__":
    main()
