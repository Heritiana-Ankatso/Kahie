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
            {"versionCode": 47, "versionName": "0.1.0", "sha256": hashlib.sha256(self.apk.read_bytes()).hexdigest()},
        )

    def test_has_every_key_the_app_reads(self):
        parse = re.search(r"fun parse\(.*?\n    }", UPDATES_KT.read_text(), re.S).group()
        read = dict((key, kind) for kind, key in re.findall(r'o\.(?:get|opt)(\w+)\("(\w+)"', parse))
        # `patches` is added at release time by the android-release workflow (see test_delta.py).
        self.assertEqual(read, {"versionCode": "Long", "versionName": "String", "sha256": "String", "patches": "JSONArray"})
        data = update_json.manifest(self.dir)
        self.assertIs(type(data["versionCode"]), int)
        self.assertIs(type(data["versionName"]), str)
        self.assertRegex(data["sha256"], "^[0-9a-f]{64}$")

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
