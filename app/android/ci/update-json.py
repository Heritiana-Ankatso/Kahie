#!/usr/bin/env python3
"""Write `update.json`, the release asset the app's new-version check reads (Updates.kt).

versionCode and versionName come from `output-metadata.json`, which the Android Gradle
Plugin writes next to the APK it built, so they are those of that APK; sha256 is computed
from the APK itself (for people checking a download: the app does not read it).

Usage: app/android/ci/update-json.py <apk-dir> [--expect-version-code N]
Writes <apk-dir>/update.json (exit status 1 if the directory does not hold exactly one APK
that matches the metadata, or the versionCode is not the expected one).
"""
import argparse
import hashlib
import json
import pathlib
import sys


def manifest(apk_dir, expect=None):
    """The contents of update.json for the single APK in `apk_dir`."""
    elements = json.loads((apk_dir / "output-metadata.json").read_text(encoding="utf-8"))["elements"]
    apks = sorted(p.name for p in apk_dir.glob("*.apk"))
    if len(elements) != 1 or apks != [elements[0]["outputFile"]]:
        raise ValueError(f"expected one APK described by output-metadata.json, found {apks}")
    code, name = elements[0]["versionCode"], elements[0]["versionName"]
    if type(code) is not int or code < 1:
        raise ValueError(f"bad versionCode: {code!r}")
    if not isinstance(name, str) or not name:
        raise ValueError(f"bad versionName: {name!r}")
    if expect is not None and code != expect:
        raise ValueError(f"the APK has versionCode {code}, expected {expect}")
    with open(apk_dir / apks[0], "rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    return {"versionCode": code, "versionName": name, "sha256": digest}


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("apk_dir", type=pathlib.Path)
    ap.add_argument("--expect-version-code", type=int)
    args = ap.parse_args(argv)
    try:
        data = manifest(args.apk_dir, args.expect_version_code)
    except (OSError, KeyError, ValueError) as e:
        print(f"update-json: {e}", file=sys.stderr)
        return 1
    text = json.dumps(data) + "\n"
    (args.apk_dir / "update.json").write_text(text, encoding="utf-8")
    print(text, end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
