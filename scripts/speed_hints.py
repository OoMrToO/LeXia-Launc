#!/usr/bin/env python3
"""Puts the two forms of LeXia's speed list (".dm", SpeedHints.kt) beside the APK after a release build.

Android Gradle makes them for the APK it just built and says in output-metadata.json which Android
each is for. usage: speed_hints.py <apk output folder> <folder to copy to>
Nothing to copy is a warning, not a failed build: the update installs without the list too.
"""
import json
import os
import shutil
import sys
import zipfile


def pick(metadata, sdk):
    """The list's path for Android [sdk], as the metadata names it; None when there is none."""
    for p in metadata.get("baselineProfiles", []):
        if p.get("minApi", 0) <= sdk <= p.get("maxApi", 2**31 - 1) and p.get("baselineProfiles"):
            return p["baselineProfiles"][0]
    return None


def main(src, dst):
    with open(os.path.join(src, "output-metadata.json"), encoding="utf-8") as f:
        metadata = json.load(f)
    missing = 0
    for sdk in (28, 31):
        path = pick(metadata, sdk)
        full = os.path.join(src, path) if path else ""
        if not path or not os.path.isfile(full) or "primary.prof" not in zipfile.ZipFile(full).namelist():
            print(f"::warning::Android {sdk} için hazırlık listesi yok; TV güncellemeyi listesiz kurar.")
            missing += 1
            continue
        shutil.copy(full, os.path.join(dst, f"app-{sdk}.dm"))
        print(f"app-{sdk}.dm: {os.path.getsize(full)} bayt")
    return missing


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
