#!/usr/bin/env python3
"""Builds the folder icon library (assets/icon-library/) from Material Symbols (Apache-2.0,
by Google): the Outlined font at weight 400, with its FILL axis kept so folders can show the
filled form, and a list of every icon with its codepoint and category.

Inputs are two npm packages, unpacked (npm pack, or the tarballs from registry.npmjs.org):
  @material-symbols/font-400        material-symbols-outlined.woff2 (the font)
  @iconify-json/material-symbols    metadata.json (the 17 categories)
Run:  python3 gen-icon-library.py FONT400_DIR ICONIFY_DIR
Needs fonttools and brotli (pip install fonttools brotli).

Outputs, in app/android/app/src/main/assets/icon-library/ (a folder of its own, so the
library can later move into an optional download without touching the app's code):
  material-symbols-outlined.ttf   the font, converted from WOFF2 (Android reads TTF)
  icons.tsv                       name <TAB> codepoint (hex) <TAB> category, one per icon
  LICENSE-material-symbols.txt    the Apache 2.0 licence that comes with the font
"""
import json
import pathlib
import sys

from fontTools.ttLib import TTFont

font_dir, iconify_dir = map(pathlib.Path, sys.argv[1:3])
OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/assets/icon-library"
OUT.mkdir(parents=True, exist_ok=True)

font = TTFont(font_dir / "material-symbols-outlined.woff2")
font.flavor = None
font.save(OUT / "material-symbols-outlined.ttf")
(OUT / "LICENSE-material-symbols.txt").write_text((font_dir / "LICENSE").read_text())

# Icon name -> codepoint: each icon is a ligature of its name's letters, whose glyph also has
# a private-use codepoint in the cmap.
cmap = font.getBestCmap()
glyph_to_cp = {}
for cp, g in cmap.items():
    if cp >= 0xE000:
        glyph_to_cp.setdefault(g, cp)
char_of = {g: chr(cp) for cp, g in cmap.items() if cp < 0xE000}
names = {}
for lookup in font["GSUB"].table.LookupList.Lookup:
    for sub in lookup.SubTable:
        sub = getattr(sub, "ExtSubTable", sub)
        for first, ligs in getattr(sub, "ligatures", {}).items():
            for lig in ligs:
                parts = [first] + list(lig.Component)
                if not all(p in char_of for p in parts) or lig.LigGlyph not in glyph_to_cp:
                    continue
                name = "".join(char_of[p] for p in parts)
                names.setdefault(name, glyph_to_cp[lig.LigGlyph])

# Categories: Iconify names use dashes and style suffixes (-outline, -rounded, -sharp...).
meta = json.loads((iconify_dir / "metadata.json").read_text())
suffixes = sorted((s for s in meta.get("suffixes", {}) if s), key=len, reverse=True)
category = {}
for cat, icons in meta["categories"].items():
    for icon in icons:
        base = icon
        for s in suffixes:
            if base.endswith("-" + s):
                base = base[: -len(s) - 1]
                break
        category.setdefault(base.replace("-", "_"), cat)

rows = sorted(names.items())
with open(OUT / "icons.tsv", "w") as f:
    for name, cp in rows:
        f.write(f"{name}\t{cp:x}\t{category.get(name, 'Other')}\n")
missing = sum(1 for n, _ in rows if n not in category)
print(f"{len(rows)} icons, {missing} without a category, font {(OUT / 'material-symbols-outlined.ttf').stat().st_size} bytes")
