#!/usr/bin/env python3
"""Accessibility checks of the app's resources (P1-39, P1-46), runnable without the SDK.

1. Contrast (WCAG 2.2 AA) of the design-token pairs in res/values/colors.xml and
   res/values-night/colors.xml: text >= 4.5:1, icons / state indicators >= 3:1.
2. Every UI string (all strings*.xml files) exists in the French and Malagasy translations (a missing string falls
   back to English, which a screen reader then reads in the wrong voice).
3. Every icon drawable used by the toolbar is referenced with a label (contentDescription)
   in Kotlin: `iconButton(R.drawable.x, R.string.y)` or `tool(..., R.drawable.x, R.string.y)`.
   An icon beside its own text (a menu row `MenuEntry(R.drawable.x, label)`, a chip `chipIcon(...)`)
   or one marked `// decorative: <why>` is labelled by that text.

Usage: app/android/ci/a11y-check.py   (exit status 1 on any failure)
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

RES = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/res"
SRC = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/java"

# (foreground, background, minimum ratio, what it is)
PAIRS = [
    ("kahie_on_surface", "kahie_surface", 4.5, "toolbar text and icons"),
    ("kahie_on_surface_muted", "kahie_surface", 4.5, "secondary text (page number)"),
    ("kahie_on_accent", "kahie_accent", 4.5, "selected tool icon"),
    ("kahie_accent", "kahie_surface", 3.0, "selected tool / swatch ring against the bar"),
    ("kahie_tip_fg", "kahie_tip_bg", 4.5, "tip text"),
    ("kahie_tip_action", "kahie_tip_bg", 4.5, "tip buttons"),
    ("kahie_ok", "kahie_surface", 3.0, "sync status: online"),
    ("kahie_pending", "kahie_surface", 3.0, "sync status: connecting"),
    ("kahie_error", "kahie_surface", 3.0, "sync status: offline"),
    ("#1D1D1F", "kahie_paper", 4.5, "default pen ink on the paper (white in both themes)"),
    ("kahie_on_surface", "kahie_surface_raised", 4.5, "text in dialogs, sheets and floating pills"),
    ("kahie_on_surface_muted", "kahie_surface_raised", 4.5, "secondary text in dialogs and sheets"),
    ("kahie_accent", "kahie_surface_raised", 3.0, "selected tool and icons in floating pills"),
    ("kahie_accent", "kahie_accent_soft", 4.5, "tonal buttons (New folder, Add page) and More icons"),
    ("kahie_on_surface", "kahie_accent_soft", 4.5, "current page row in the pages screen"),
    ("kahie_on_accent", "kahie_accent", 4.5, "primary button (New notebook)"),
    ("kahie_on_surface_muted", "kahie_folder", 4.5, "item count on a folder in the default colour"),
    ("kahie_accent", "kahie_folder", 3.0, "folder icon on the default folder colour"),
]


def colours(path):
    out = {}
    for el in ET.parse(path).getroot():
        if el.tag == "color":
            out[el.get("name")] = el.text.strip()
    return out


def resolve(name, table, base):
    v = name if name.startswith("#") else table.get(name, base.get(name))
    while v and v.startswith("@color/"):
        n = v[len("@color/"):]
        v = table.get(n, base.get(n))
    return v


def luminance(hex_colour):
    h = hex_colour.lstrip("#")[-6:]
    rgb = [int(h[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    lin = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in rgb]
    return 0.2126 * lin[0] + 0.7152 * lin[1] + 0.0722 * lin[2]


def ratio(a, b):
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def strings(path):
    root = ET.parse(path).getroot()
    return {el.get("name") for el in root if el.tag in ("string", "plurals") and el.get("translatable") != "false"}


def main():
    bad = 0
    base = colours(RES / "values/colors.xml")
    for theme, path in (("light", RES / "values/colors.xml"), ("dark", RES / "values-night/colors.xml")):
        table = colours(path) if path.exists() else {}
        for fg, bg, need, what in PAIRS:
            a, b = resolve(fg, table, base), resolve(bg, table, base)
            if not a or not b:
                print(f"[{theme}] missing colour {fg} or {bg}")
                bad += 1
                continue
            r = ratio(a, b)
            ok = r >= need
            print(f"[{theme}] {'ok  ' if ok else 'FAIL'} {r:5.2f}:1 (>= {need}) {fg} on {bg} — {what}")
            bad += 0 if ok else 1

    def all_strings(folder):
        out = set()
        for f in sorted((RES / folder).glob("strings*.xml")):
            out |= strings(f)
        return out

    en = all_strings("values")
    for lang in ("fr", "mg"):
        missing = sorted(en - all_strings(f"values-{lang}"))
        if missing:
            print(f"values-{lang}: {len(missing)} strings missing: {', '.join(missing)}")
            bad += 1
        else:
            print(f"values-{lang}: all {len(en)} strings translated")

    code = "\n".join(p.read_text() for p in SRC.rglob("*.kt"))
    lines = code.splitlines()
    icons = sorted(p.stem for p in (RES / "drawable").glob("ic_*.xml") if not p.stem.startswith("ic_launcher"))

    def labelled(line, use):
        # A string resource follows the icon (`iconButton(R.drawable.x, R.string.y)`), or the icon sits
        # beside its own visible text, which is then what a screen reader reads: a menu row
        # (`MenuEntry(R.drawable.x, label)`, whose label IconMenu sets as the row's contentDescription) or a
        # chip (`chipIcon(view, R.drawable.x)` on a chip that has its text), or the line says why the icon
        # is decorative (`// decorative: ...`).
        return (re.search(r"R\.string\.\w+", use) or re.search(r"\b(MenuEntry|chipIcon)\(", line)
                or "// decorative:" in line)

    for icon in icons:
        pat = re.compile(rf"R\.drawable\.{icon}\b[^)\n]*")
        uses = [(line, m.group(0)) for line in lines for m in pat.finditer(line)]
        unlabelled = [u for line, u in uses if not labelled(line, u)]
        if unlabelled:
            print(f"icon {icon} is used without a label: {unlabelled}")
            bad += 1
    # Icons: SVG arc flags must be separated from the next number ("a2 2 0 0 1 3 3", not
    # "a2 2 0 013 3"). Android's vector parser reads "013" as one number and drops the whole
    # path, so the icon is invisible (this hid the pen, eraser, undo and redo icons).
    for f in sorted(RES.glob("drawable*/*.xml")):
        for d in re.findall(r'android:pathData="([^"]*)"', f.read_text()):
            if re.search(r"[aA]\s*[-+]?[\d.]+[\s,]+[-+]?[\d.]+[\s,]+[-+]?[\d.]+[\s,]*[01]\s*,?\s*[01](?=[\d.\-+])", d):
                print(f"{f.name}: arc flags run into the next number in {d[:60]!r}")
                bad += 1
    print("a11y-check:", "OK" if not bad else f"{bad} problem(s)")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
