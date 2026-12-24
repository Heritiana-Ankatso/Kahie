#!/usr/bin/env python3
"""Write update.json, the release asset the app's version check reads (Updates.kt).

Usage: update-json.py <apk-output-dir>

Reads the Android Gradle plugin's output-metadata.json in that directory, so the version is
the one built into the APK, and writes update.json next to it.
"""
import hashlib
import json
import pathlib
import sys


def manifest(out: pathlib.Path) -> dict:
    elements = json.loads((out / "output-metadata.json").read_text())["elements"]
    if len(elements) != 1:
        raise SystemExit(f"expected one APK in {out}, found {len(elements)}")
    apk = elements[0]
    code, name = apk["versionCode"], apk["versionName"]
    if not isinstance(code, int) or code < 1 or not name:
        raise SystemExit(f"bad version in output-metadata.json: {code!r} {name!r}")
    digest = hashlib.sha256((out / apk["outputFile"]).read_bytes()).hexdigest()
    return {"versionCode": code, "versionName": name, "sha256": digest}


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    directory = pathlib.Path(sys.argv[1])
    text = json.dumps(manifest(directory))
    (directory / "update.json").write_text(text + "\n")
    print(text)
