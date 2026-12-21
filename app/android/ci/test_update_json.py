#!/usr/bin/env python3
"""Tests of update-json.py, including that it writes the keys Updates.kt reads.

Usage: python3 app/android/ci/test_update_json.py
"""
import hashlib
import importlib.util
import json
import pathlib
import re
import tempfile
import unittest

HERE = pathlib.Path(__file__).resolve().parent
UPDATES_KT = HERE.parent / "app/src/main/java/app/kahie/Updates.kt"
spec = importlib.util.spec_from_file_location("update_json", HERE / "update-json.py")
update_json = importlib.util.module_from_spec(spec)
spec.loader.exec_module(update_json)


class UpdateJson(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = pathlib.Path(tmp.name)
        self.apk = self.dir / "app-release.apk"
        self.apk.write_bytes(b"not really an APK")
        self.metadata(47)

    def metadata(self, code):
        element = {"versionCode": code, "versionName": "0.1.0", "outputFile": "app-release.apk"}
        (self.dir / "output-metadata.json").write_text(json.dumps({"version": 3, "elements": [element]}))

    def test_writes_the_apk_version_and_digest(self):
        self.assertEqual(update_json.main([str(self.dir), "--expect-version-code", "47"]), 0)
        self.assertEqual(
            json.loads((self.dir / "update.json").read_text()),
            {"versionCode": 47, "versionName": "0.1.0", "sha256": hashlib.sha256(self.apk.read_bytes()).hexdigest(),
             "apk": "kahie-android-0.1.0.apk"},
        )

    def module(self, name, code=47):
        d = self.dir / name
        d.mkdir()
        (d / f"{name}-release.apk").write_bytes(b"a split " + name.encode())
        element = {"versionCode": code, "versionName": "0.1.0", "outputFile": f"{name}-release.apk"}
        (d / "output-metadata.json").write_text(json.dumps({"version": 3, "elements": [element]}))
        return d

    def test_lists_modules_and_copies_them_beside_the_apk(self):
        cas = self.module("cas")
        self.assertEqual(update_json.main([str(self.dir), "--module", f"cas={cas}"]), 0)
        data = json.loads((self.dir / "update.json").read_text())
        copied = self.dir / "cas.module"
        self.assertEqual(copied.read_bytes(), b"a split cas")
        self.assertEqual(data["modules"], [{"name": "cas", "file": "kahie-android-0.1.0-cas.module",
                                            "sha256": hashlib.sha256(b"a split cas").hexdigest()}])
        # Not an .apk: updaters from before the modules take the first .apk of a release.
        self.assertEqual(sorted(p.name for p in self.dir.glob("*.apk")), ["app-release.apk"])

    def test_rejects_a_module_of_another_version(self):
        cas = self.module("cas", code=46)
        self.assertEqual(update_json.main([str(self.dir), "--module", f"cas={cas}"]), 1)

    def test_reads_a_module_version_from_its_manifest_with_aapt2(self):
        cas = self.module("cas", code=0)  # what Gradle writes for a module
        fake = self.dir / "aapt2"
        fake.write_text("#!/bin/sh\necho \"package: name='app.kahie' versionCode='47' split='cas'\"\n")
        fake.chmod(0o755)
        self.assertEqual(update_json.main([str(self.dir), "--module", f"cas={cas}", "--aapt2", str(fake)]), 0)
        fake.write_text("#!/bin/sh\necho \"package: name='app.kahie' versionCode='46' split='cas'\"\n")
        self.assertEqual(update_json.main([str(self.dir), "--module", f"cas={cas}", "--aapt2", str(fake)]), 1)
        fake.write_text("#!/bin/sh\necho \"package: name='app.kahie' versionCode='47' split='recognition'\"\n")
        self.assertEqual(update_json.main([str(self.dir), "--module", f"cas={cas}", "--aapt2", str(fake)]), 1)

    def test_rejects_a_module_name_the_app_would_ignore(self):
        bad = self.module("Cas")
        self.assertEqual(update_json.main([str(self.dir), "--module", f"Cas={bad}"]), 1)

    def test_has_every_key_the_app_reads(self):
        parse = re.search(r"fun parse\(.*?\n    }", UPDATES_KT.read_text(), re.S).group()
        read = dict((key, kind) for kind, key in re.findall(r'o\.(?:get|opt)(\w+)\("(\w+)"', parse))
        # `patches` is added at release time by the android-release workflow (see test_delta.py).
        self.assertEqual(read, {"versionCode": "Long", "versionName": "String", "sha256": "String", "apk": "String",
                                "patches": "JSONArray", "modules": "JSONArray"})
        module = re.findall(r'm\.opt\w+\("(\w+)"', parse)
        self.assertEqual(module, ["name", "file", "sha256", "patches"])
        data = update_json.manifest(self.dir)
        self.assertIs(type(data["versionCode"]), int)
        self.assertIs(type(data["versionName"]), str)
        self.assertRegex(data["sha256"], "^[0-9a-f]{64}$")
        self.assertIs(type(data["apk"]), str)

    def test_rejects_another_version_code(self):
        self.assertEqual(update_json.main([str(self.dir), "--expect-version-code", "48"]), 1)
        self.assertFalse((self.dir / "update.json").exists())

    def test_rejects_a_version_code_that_is_not_a_positive_integer(self):
        for bad in ("47", 0, True):
            self.metadata(bad)
            with self.assertRaises(ValueError):
                update_json.manifest(self.dir)

    def test_rejects_a_second_apk(self):
        (self.dir / "other.apk").write_bytes(b"x")
        self.assertEqual(update_json.main([str(self.dir)]), 1)

    def test_rejects_missing_metadata(self):
        (self.dir / "output-metadata.json").unlink()
        self.assertEqual(update_json.main([str(self.dir)]), 1)


if __name__ == "__main__":
    unittest.main()
