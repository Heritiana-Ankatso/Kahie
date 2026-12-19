#!/usr/bin/env python3
"""Write `update.json`, the release asset the app's new-version check reads (Updates.kt).

versionCode and versionName come from `output-metadata.json`, which the Android Gradle
Plugin writes next to the APK it built, so they are those of that APK; sha256 is computed
from the APK itself.

Optional modules (docs/adr/0008-optional-modules.md): each `--module NAME=DIR` names a
module and the directory where Gradle built its split APK (`<module>/build/outputs/apk/release`).
Its APK must have the base's versionCode (Android refuses splits of another version). It is
copied next to the base APK as `NAME.module` (not `.apk`: app versions from before the modules
take the first `.apk` of a release as the APK to install), and update.json lists it under
"modules" with the file name it gets in the release, `kahie-android-<versionName>-NAME.module`.
"apk" names the base APK's file in the release, `kahie-android-<versionName>.apk`.

Usage: app/android/ci/update-json.py <apk-dir> [--expect-version-code N] [--module NAME=DIR ...] [--aapt2 PATH]
Writes <apk-dir>/update.json (exit status 1 if a directory does not hold exactly one APK
that matches its metadata, or a versionCode is not the expected one).
"""
import argparse
import hashlib
import json
import pathlib
import re
import shutil
import subprocess
import sys

MODULE_NAME = re.compile(r"[a-z][a-z0-9_]*")  # the rule Updates.kt applies


def built(apk_dir, check_code=True):
    """(APK path, versionCode, versionName) of the single APK Gradle built in `apk_dir`."""
    elements = json.loads((apk_dir / "output-metadata.json").read_text(encoding="utf-8"))["elements"]
    apks = sorted(p.name for p in apk_dir.glob("*.apk"))
    if len(elements) != 1 or apks != [elements[0]["outputFile"]]:
        raise ValueError(f"{apk_dir}: expected one APK described by output-metadata.json, found {apks}")
    code, name = elements[0]["versionCode"], elements[0]["versionName"]
    if check_code and (type(code) is not int or code < 1):
        raise ValueError(f"bad versionCode: {code!r}")
    return apk_dir / apks[0], code, name


def badging(aapt2, apk):
    """(versionCode, split name) from the APK's own manifest, as Android reads it."""
    out = subprocess.run([aapt2, "dump", "badging", str(apk)], check=True, capture_output=True, text=True).stdout
    line = next((l for l in out.splitlines() if l.startswith("package:")), "")
    code = re.search(r"versionCode='(\d+)'", line)
    split = re.search(r"split='([^']*)'", line)
    if not code:
        raise ValueError(f"{apk}: no versionCode in its manifest")
    return int(code.group(1)), split.group(1) if split else None


def sha256(path):
    with open(path, "rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def manifest(apk_dir, expect=None, modules=(), aapt2=None):
    """The contents of update.json for the single APK in `apk_dir` and the given modules.

    `modules` is a list of (name, module apk dir); each module's APK is copied into `apk_dir`.
    Gradle writes versionCode 0 in a module's output-metadata.json (the module takes the base's
    at build time), so with `aapt2` the module's versionCode and split name are read from its
    manifest; without it, from the metadata.
    """
    apk, code, name = built(apk_dir)
    if not isinstance(name, str) or not name:
        raise ValueError(f"bad versionName: {name!r}")
    if expect is not None and code != expect:
        raise ValueError(f"the APK has versionCode {code}, expected {expect}")
    data = {"versionCode": code, "versionName": name, "sha256": sha256(apk), "apk": f"kahie-android-{name}.apk"}
    listed = []
    for mod, mod_dir in modules:
        if not MODULE_NAME.fullmatch(mod) or mod in (m["name"] for m in listed):
            raise ValueError(f"bad or repeated module name: {mod!r}")
        mod_apk, mod_code, _ = built(mod_dir, check_code=aapt2 is None)
        if aapt2:
            mod_code, split = badging(aapt2, mod_apk)
            if split != mod:
                raise ValueError(f"module {mod}: its APK is the split {split!r}")
        if mod_code != code:
            raise ValueError(f"module {mod} has versionCode {mod_code}, the base has {code}")
        out = apk_dir / f"{mod}.module"
        shutil.copyfile(mod_apk, out)
        listed.append({"name": mod, "file": f"kahie-android-{name}-{mod}.module", "sha256": sha256(out)})
    if listed:
        data["modules"] = listed
    return data


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("apk_dir", type=pathlib.Path)
    ap.add_argument("--expect-version-code", type=int)
    ap.add_argument("--module", action="append", default=[], metavar="NAME=DIR")
    ap.add_argument("--aapt2", help="aapt2, to read each module's versionCode from its manifest")
    args = ap.parse_args(argv)
    try:
        modules = []
        for m in args.module:
            mod, sep, d = m.partition("=")
            if not sep:
                raise ValueError(f"--module takes NAME=DIR, got {m!r}")
            modules.append((mod, pathlib.Path(d)))
        data = manifest(args.apk_dir, args.expect_version_code, modules, args.aapt2)
    except (OSError, KeyError, ValueError, subprocess.CalledProcessError) as e:
        print(f"update-json: {e}", file=sys.stderr)
        return 1
    text = json.dumps(data) + "\n"
    (args.apk_dir / "update.json").write_text(text, encoding="utf-8")
    print(text, end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
