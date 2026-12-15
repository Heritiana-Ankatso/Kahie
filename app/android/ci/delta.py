#!/usr/bin/env python3
"""Make (and check) an update patch from one release APK to the next.

An update patch lets the app download only what changed (often around 1 % of the APK):
the app rebuilds the new APK from the one installed on the phone, checks that its SHA-256
is the one in `update.json`, and installs it; on any mismatch it downloads the full APK.
The reader is `Delta.kt`; this file is the writer and the reference reader.

Format "KAHIEDF1" (all integers 64-bit little-endian, two's complement):

    magic      8 bytes  b"KAHIEDF1"
    new_size   u64      size of the rebuilt APK
    ctrl_len   u64      length of the compressed control stream
    diff_len   u64      length of the compressed diff stream
    ctrl       zlib     triples (add, copy, seek): add `add` bytes of diff to old bytes,
    diff       zlib       then copy `copy` bytes of extra, then move the old position by `seek`
    extra      zlib     (to the end of the file)

The control, diff and extra streams are those of bsdiff 4 (Colin Percival's algorithm, as
written by the `bsdiff4` Python package), recompressed with zlib so that Android can read
them with java.util.zip alone.

Usage: delta.py make OLD.apk NEW.apk OUT.patch   (writes the patch and checks it rebuilds NEW)
       delta.py apply OLD.apk PATCH OUT.apk
"""
import re
import struct
import sys
import zlib

MAGIC = b"KAHIEDF1"
_NONZERO = re.compile(rb"[^\x00]+")


def _offtin(b):
    """bsdiff's sign-and-magnitude 64-bit integer."""
    y = int.from_bytes(b[:7] + bytes([b[7] & 0x7F]), "little")
    return -y if b[7] & 0x80 else y


def from_bsdiff4(blob):
    """Turn a BSDIFF40 patch (bzip2 streams) into a KAHIEDF1 patch (zlib streams)."""
    import bz2

    if blob[:8] != b"BSDIFF40":
        raise ValueError("not a BSDIFF40 patch")
    lc, ld, new_size = _offtin(blob[8:16]), _offtin(blob[16:24]), _offtin(blob[24:32])
    ctrl = bz2.decompress(blob[32:32 + lc])
    diff = bz2.decompress(blob[32 + lc:32 + lc + ld])
    extra = bz2.decompress(blob[32 + lc + ld:])
    if len(ctrl) % 24:
        raise ValueError("bad control stream")
    ctrl = b"".join(
        struct.pack("<q", _offtin(ctrl[i:i + 8])) for i in range(0, len(ctrl), 8)
    )
    return encode(new_size, ctrl, diff, extra)


def encode(new_size, ctrl, diff, extra):
    """A KAHIEDF1 patch from raw (uncompressed) streams; ctrl holds little-endian int64s."""
    c, d, e = (zlib.compress(x, 9) for x in (ctrl, diff, extra))
    return MAGIC + struct.pack("<QQQ", new_size, len(c), len(d)) + c + d + e


def apply(old, patch):
    """The bytes `patch` rebuilds from `old` (the same checks as Delta.kt)."""
    if patch[:8] != MAGIC:
        raise ValueError("not a Kahie update patch")
    new_size, lc, ld = struct.unpack("<QQQ", patch[8:32])
    ctrl = zlib.decompress(patch[32:32 + lc])
    diff = zlib.decompress(patch[32 + lc:32 + lc + ld])
    extra = zlib.decompress(patch[32 + lc + ld:])
    if len(ctrl) % 24:
        raise ValueError("bad control stream")
    out = bytearray()
    old_pos = diff_pos = extra_pos = 0
    for i in range(0, len(ctrl), 24):
        add, copy, seek = struct.unpack("<qqq", ctrl[i:i + 24])
        if add < 0 or copy < 0 or len(out) + add + copy > new_size:
            raise ValueError("bad control entry")
        if old_pos < 0 or old_pos + add > len(old) or diff_pos + add > len(diff):
            raise ValueError("control entry out of range")
        out += _add(diff[diff_pos:diff_pos + add], old[old_pos:old_pos + add])
        diff_pos += add
        old_pos += add
        if extra_pos + copy > len(extra):
            raise ValueError("control entry out of range")
        out += extra[extra_pos:extra_pos + copy]
        extra_pos += copy
        old_pos += seek
    if len(out) != new_size:
        raise ValueError("patch does not rebuild the whole file")
    return bytes(out)


def _add(d, o):
    """Bytewise (d + o) mod 256. Diffs of similar files are mostly zero bytes, so only the
    runs of non-zero bytes (found by the regex engine, in C) are added one by one."""
    out = bytearray(o)
    for m in _NONZERO.finditer(d):
        for i in range(m.start(), m.end()):
            out[i] = (out[i] + d[i]) & 0xFF
    return out


def make(old_path, new_path, out_path):
    import bsdiff4

    with open(old_path, "rb") as f:
        old = f.read()
    with open(new_path, "rb") as f:
        new = f.read()
    patch = from_bsdiff4(bsdiff4.diff(old, new))
    if apply(old, patch) != new:
        raise ValueError("the patch does not rebuild the new APK")
    with open(out_path, "wb") as f:
        f.write(patch)
    return len(patch), len(new)


def main(argv):
    if len(argv) == 4 and argv[0] == "make":
        size, full = make(*argv[1:])
        print(f"{argv[3]}: {size} bytes ({100 * size / full:.1f} % of the {full}-byte APK)")
        return 0
    if len(argv) == 4 and argv[0] == "apply":
        with open(argv[1], "rb") as f:
            old = f.read()
        with open(argv[2], "rb") as f:
            patch = f.read()
        with open(argv[3], "wb") as f:
            f.write(apply(old, patch))
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
