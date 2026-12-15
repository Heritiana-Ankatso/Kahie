#!/usr/bin/env python3
"""Tests of delta.py, the update patch format the app reads (Delta.kt).

Usage: python3 app/android/ci/test_delta.py   (the bsdiff4 round trip runs only where the
bsdiff4 package is installed, as in the android-release workflow)
"""
import importlib.util
import pathlib
import random
import struct
import unittest

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("delta", HERE / "delta.py")
delta = importlib.util.module_from_spec(spec)
spec.loader.exec_module(delta)


def ctrl(*triples):
    return b"".join(struct.pack("<qqq", *t) for t in triples)


class Delta(unittest.TestCase):
    def test_hand_made_patch(self):
        old = b"hello, old world"
        # "hello" + 1 on its last byte, then "!" from extra, then skip ", old " and keep "world".
        diff = b"\0\0\0\0\1" + b"\0" * 5
        patch = delta.encode(11, ctrl((5, 1, 6), (5, 0, 0)), diff, b"!")
        self.assertEqual(delta.apply(old, patch), b"hellp!world")

    def test_bytes_wrap_around(self):
        patch = delta.encode(2, ctrl((2, 0, 0)), b"\x01\xff", b"")
        self.assertEqual(delta.apply(b"\xff\x02", patch), b"\x00\x01")

    def test_rejects_bad_patches(self):
        good = delta.encode(3, ctrl((3, 0, 0)), b"\0\0\0", b"")
        for bad in (
            b"BSDIFF40" + good[8:],                                   # wrong magic
            delta.encode(4, ctrl((3, 0, 0)), b"\0\0\0", b""),          # too short a result
            delta.encode(3, ctrl((4, 0, 0)), b"\0\0\0\0", b""),        # reads past the old file
            delta.encode(3, ctrl((0, 3, 0)), b"", b"ab"),              # reads past extra
            delta.encode(3, ctrl((-1, 4, 0)), b"", b"abcd"),           # negative length
        ):
            with self.assertRaises(ValueError):
                delta.apply(b"abc", bad)

    def test_bsdiff4_round_trip(self):
        try:
            import bsdiff4
        except ImportError:
            self.skipTest("bsdiff4 not installed")
        rng = random.Random(7)
        old = bytes(rng.randrange(256) for _ in range(200_000))
        new = bytearray(old)
        new[1000:1000] = b"inserted bytes"
        for i in range(0, len(new), 997):
            new[i] = (new[i] + 3) & 0xFF
        new = bytes(new[:150_000]) + b"tail" * 100
        patch = delta.from_bsdiff4(bsdiff4.diff(old, new))
        self.assertEqual(delta.apply(old, patch), new)
        self.assertLess(len(patch), len(new) // 4)


if __name__ == "__main__":
    unittest.main()
