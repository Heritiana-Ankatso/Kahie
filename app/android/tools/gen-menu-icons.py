#!/usr/bin/env python3
"""Generates the menu icon drawables (res/drawable/ic_m_*.xml) from Lucide icons (ISC licence,
see app/web/vendor/lucide/): the ones the web app uses, in app/web/src/icons.js, and the
menu-only ones in lucide-menu-icons.json next to this script (inner SVG markup copied verbatim
from lucide-static 1.84.0, the same version as the web set). A few icons Lucide has no match
for (drawing instruments, eraser modes, plot analyses) are Kahie's own, drawn on the same 24 px
grid in the same stroke style (KAHIE below). Stroke icons, tinted by the theme like the toolbar
icons. Run from anywhere: python3 app/android/tools/gen-menu-icons.py

SVG arc flags are written separated ("a2 2 0 0 1 3 3"): Android's vector parser drops a path
whose flags run into the next number ("0 013 3"), which makes the icon invisible.
"""
import json
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[2]
JS = (ROOT / "web/src/icons.js").read_text()
MENU = json.loads((pathlib.Path(__file__).resolve().parent / "lucide-menu-icons.json").read_text())
OUT = ROOT / "android/app/src/main/res/drawable"

# drawable name -> Lucide key in icons.js
ICONS = {
    "ic_m_text": "text",
    "ic_m_math": "math",
    "ic_m_plot": "plot",
    "ic_m_image": "image",
    "ic_m_cursor": "select",
    "ic_m_search": "search",
    "ic_m_paper": "file",
    "ic_m_pages": "copy",
    "ic_m_notebooks": "notebook",
    "ic_m_shapes": "shapes",
    "ic_m_ruler": "ruler",
    "ic_m_help": "book",
    "ic_m_settings": "settings",
    # Menu-only icons (lucide-menu-icons.json)
    "ic_m_rename": "pencil-line",
    "ic_m_move_up": "arrow-up",
    "ic_m_move_down": "arrow-down",
    "ic_m_move_to": "folder-input",
    "ic_m_folder": "folder",
    "ic_m_folder_new": "folder-plus",
    "ic_m_library": "library",
    "ic_m_restore": "archive-restore",
    "ic_m_camera": "camera",
    "ic_m_paste": "clipboard-paste",
    "ic_m_attach": "paperclip",
    "ic_m_gallery": "images",
    "ic_m_language": "languages",
    "ic_m_device": "smartphone",
    "ic_m_export": "file-down",
    "ic_m_import": "file-up",
    "ic_m_export_pdf": "file-output",
    "ic_m_import_pdf": "file-input",
    "ic_m_share": "share-2",
    "ic_m_sync_share": "users",
    "ic_m_sync_join": "log-in",
    "ic_m_sync_settings": "refresh-cw",
    "ic_m_backup": "archive",
    "ic_m_scroll_vertical": "arrow-down-up",
    "ic_m_scroll_horizontal": "arrow-left-right",
    "ic_m_template": "layout-template",
    "ic_m_template_save": "bookmark-plus",
    "ic_m_template_saved": "bookmark",
    "ic_m_markdown": "file-text",
    "ic_m_latex": "sigma",
    "ic_m_png": "file-image",
    "ic_m_svg": "file-code",
    "ic_m_history": "history",
    "ic_m_pages_all": "files",
    "ic_m_page": "file",
    "ic_m_page_range": "list-ordered",
    "ic_m_folder_settings": "folder-cog",
    "ic_m_palette": "palette",
    "ic_m_icons": "smile-plus",
    "ic_m_sort": "arrow-down-up",
    "ic_m_off": "power-off",
    "ic_m_duplicate": "copy-plus",
    "ic_m_to_front": "bring-to-front",
    "ic_m_to_back": "send-to-back",
    "ic_m_close": "x",
    "ic_m_group": "group",
    "ic_m_ungroup": "ungroup",
    "ic_m_crop": "crop",
    "ic_m_type": "type",
    "ic_m_text_size": "a-large-small",
    "ic_m_compass": "drafting-compass",
    "ic_m_tutorial": "graduation-cap",
    "ic_m_report": "message-circle-warning",
    "ic_m_selection": "square-dashed-mouse-pointer",
    "ic_m_pdf_text": "text-select",
    "ic_m_portrait": "rectangle-vertical",
    "ic_m_landscape": "rectangle-horizontal",
    "ic_m_size_custom": "ruler-dimension-line",
    "ic_m_infinite": "infinity",
    "ic_m_tangent": "tangent",
    "ic_m_area": "chart-area",
    "ic_m_pencil": "pencil",
    "ic_m_brush": "brush",
    "ic_m_mode": "sliders-horizontal",
    "ic_m_toolbar": "panel-top",
    "ic_m_theme": "sun-moon",
    "ic_m_bug": "bug",
    "ic_m_updates": "download",
    "ic_m_check": "check",
    "ic_m_handwriting": "pen-line",
    # Kahie's own (KAHIE below)
    "ic_m_protractor": "kahie-protractor",
    "ic_m_square_45": "kahie-square-45",
    "ic_m_square_30_60": "kahie-square-30-60",
    "ic_m_eraser_stroke": "kahie-eraser-stroke",
    "ic_m_eraser_area": "kahie-eraser-area",
    "ic_m_roots": "kahie-roots",
    "ic_m_extrema": "kahie-extrema",
    "ic_m_inflections": "kahie-inflections",
    "ic_m_asymptotes": "kahie-asymptotes",
    "ic_m_intersections": "kahie-intersections",
    # Shape tool (one per kind of figure)
    "ic_s_segment": "kahie-s-segment",
    "ic_s_arrow": "kahie-s-arrow",
    "ic_s_double_arrow": "kahie-s-double-arrow",
    "ic_s_triangle": "kahie-s-triangle",
    "ic_s_right_triangle": "kahie-s-right-triangle",
    "ic_s_square": "kahie-s-square",
    "ic_s_rectangle": "kahie-s-rectangle",
    "ic_s_polygon": "kahie-s-polygon",
    "ic_s_free_polygon": "kahie-s-free-polygon",
    "ic_s_polyline": "kahie-s-polyline",
    "ic_s_circle": "kahie-s-circle",
    "ic_s_ellipse": "kahie-s-ellipse",
    "ic_s_bezier": "kahie-s-bezier",
    "ic_s_quadratic": "kahie-s-quadratic",
    "ic_s_parabola": "kahie-s-parabola",
    "ic_s_hyperbola": "kahie-s-hyperbola",
    # Line styles (pen settings, shape menu, selection)
    "ic_line_solid": "kahie-line-solid",
    "ic_line_dashed": "kahie-line-dashed",
    "ic_line_dotted": "kahie-line-dotted",
}

# Icons Lucide has no match for, drawn for Kahie on Lucide's grid (24 px, 2 px margin, round caps).
KAHIE = {
    # Shape tool: the figure itself, with dots on the points that can be dragged.
    "kahie-s-segment": '<path d="M4 20 20 4" /><circle cx="4" cy="20" r="1.2" /><circle cx="20" cy="4" r="1.2" />',
    "kahie-s-arrow": '<path d="M4 20 20 4" /><path d="M11 4h9v9" />',
    "kahie-s-double-arrow": '<path d="M4 20 20 4" /><path d="M11 4h9v9" /><path d="M13 20H4v-9" />',
    "kahie-s-triangle": '<path d="M12 4 21 20H3z" />',
    "kahie-s-right-triangle": '<path d="M4 4v16h16z" /><path d="M4 15h5v5" />',
    "kahie-s-square": '<path d="M4 4h16v16H4z" />',
    "kahie-s-rectangle": '<path d="M2 6h20v12H2z" />',
    "kahie-s-polygon": '<path d="M12 2.5 21.5 9.4 17.9 20.5H6.1L2.5 9.4z" />',
    "kahie-s-free-polygon": '<path d="M3 7 11 3 21 9 17 20 7 16z" /><circle cx="3" cy="7" r="1.2" /><circle cx="17" cy="20" r="1.2" />',
    "kahie-s-polyline": '<path d="M2 18 8 8 13 15 22 5" /><circle cx="8" cy="8" r="1.2" /><circle cx="13" cy="15" r="1.2" />',
    "kahie-s-circle": '<circle cx="12" cy="12" r="9" /><path d="M12 12h9" />',
    "kahie-s-ellipse": '<path d="M2 12a10 6 0 1 0 20 0a10 6 0 1 0 -20 0z" />',
    "kahie-s-bezier": '<path d="M3 19C7 3 17 21 21 5" /><path d="M3 19 7 5" /><path d="M21 5 17 19" />',
    "kahie-s-quadratic": '<path d="M3 20Q12 -4 21 20" />',
    "kahie-s-parabola": '<path d="M5 3C5 14 9 20 12 20s7-6 7-17" /><path d="M12 13v1" /><path d="M2 21h20" />',
    "kahie-s-hyperbola": '<path d="M3 3c5 4 5 14 0 18" /><path d="M21 3c-5 4-5 14 0 18" /><path d="M4 4l16 16" /><path d="M20 4 4 20" />',
    # Line styles: a plain line, a dashed one and a dotted one.
    "kahie-line-solid": '<path d="M3 12h18" />',
    "kahie-line-dashed": '<path d="M3 12h4" /><path d="M10 12h4" /><path d="M17 12h4" />',
    "kahie-line-dotted": '<path d="M3 12h.01" /><path d="M7.5 12h.01" /><path d="M12 12h.01" /><path d="M16.5 12h.01" /><path d="M21 12h.01" />',
    # A half-disc with its inner arc and a centre mark.
    "kahie-protractor": '<path d="M2 18a10 10 0 0 1 20 0z" /><path d="M7 18a5 5 0 0 1 10 0" /><path d="M12 8v2" />'
                        '<path d="M5.2 11.2l1.4 1.4" /><path d="M18.8 11.2l-1.4 1.4" />',
    # Set squares: the right angle bottom left, a cut-out inside.
    "kahie-square-45": '<path d="M4 4v16h16z" /><path d="M8 12v4h4z" />',
    "kahie-square-30-60": '<path d="M6 2v18h10z" /><path d="M9 11v6h3.4z" />',
    # Eraser modes: the whole stroke goes (stroke, crossed out), or only the part under the eraser.
    "kahie-eraser-stroke": '<path d="M2 17c2.5-4 5-5.5 7.5-3.5s5.5 3 8.5-1.5" /><path d="M16 3l5 5" /><path d="M21 3l-5 5" />',
    "kahie-eraser-area": '<path d="M2 17c1.5-2.4 3-3.8 4.5-4.2" /><path d="M17.5 11.5c1.6-.4 3-1.6 4.5-3.5" />'
                         '<path d="M17.45 12.77A5.5 5.5 0 0 1 16.39 15.31" /><path d="M15.31 16.39A5.5 5.5 0 0 1 12.77 17.45" />'
                         '<path d="M11.23 17.45A5.5 5.5 0 0 1 8.69 16.39" /><path d="M7.61 15.31A5.5 5.5 0 0 1 6.55 12.77" />'
                         '<path d="M6.55 11.23A5.5 5.5 0 0 1 7.61 8.69" /><path d="M8.69 7.61A5.5 5.5 0 0 1 11.23 6.55" />'
                         '<path d="M12.77 6.55A5.5 5.5 0 0 1 15.31 7.61" /><path d="M16.39 8.69A5.5 5.5 0 0 1 17.45 11.23" />',
    # Plot analyses: a curve and the point or line the analysis finds.
    "kahie-roots": '<path d="M2 13h20" /><path d="M4 4c1.5 9 4 15 8 15s6.5-6 8-15" />',
    "kahie-extrema": '<path d="M3 20c3-13 15-13 18 0" /><path d="M8 7h8" />',
    "kahie-inflections": '<path d="M3 20c7 0 11-16 18-16" /><circle cx="12" cy="12" r="2" />',
    "kahie-asymptotes": '<path d="M12 2v3" /><path d="M12 8v3" /><path d="M12 14v3" /><path d="M12 20v2" />'
                        '<path d="M3 17c5 0 7-3 7.5-13" /><path d="M13.5 20c.5-10 2.5-13 7.5-13" />',
    "kahie-intersections": '<path d="M3 18L21 6" /><path d="M3 7c7 0 11 4 18 12" /><circle cx="12" cy="12" r="2" />',
}

NUM = r"[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?"


def fix_arcs(d: str) -> str:
    """Separate the two arc flags from the numbers around them."""
    out, i, n = [], 0, len(d)
    sep = re.compile(r"[\s,]*")
    while i < n:
        c = d[i]
        if c in "aA":
            out.append(c)
            i += 1
            while True:
                j = i
                args = []
                for k in range(7):
                    j = sep.match(d, j).end()
                    if k in (3, 4):
                        if j < n and d[j] in "01":
                            args.append(d[j])
                            j += 1
                        else:
                            args = None
                            break
                    else:
                        m = re.compile(NUM).match(d, j)
                        if not m:
                            args = None
                            break
                        args.append(m.group())
                        j = m.end()
                if args is None:
                    break
                out.append(" " + " ".join(args))
                i = j
            continue
        out.append(c)
        i += 1
    return "".join(out)


def attrs(tag: str) -> dict:
    return dict(re.findall(r'([\w-]+)="([^"]*)"', tag))


def to_paths(markup: str) -> list:
    paths = []
    for tag in re.findall(r"<(?:path|circle|rect|line|polyline)\b[^>]*>", markup):
        a = attrs(tag)
        name = tag[1:].split()[0]
        if name == "path":
            paths.append(a["d"])
        elif name == "circle":
            cx, cy, r = float(a["cx"]), float(a["cy"]), float(a["r"])
            paths.append(f"M{cx - r} {cy}a{r} {r} 0 1 0 {2 * r} 0a{r} {r} 0 1 0 {-2 * r} 0z")
        elif name == "rect":
            x, y, w, h = (float(a[k]) for k in ("x", "y", "width", "height"))
            r = float(a.get("rx", a.get("ry", 0)))
            if r:
                paths.append(
                    f"M{x + r} {y}h{w - 2 * r}a{r} {r} 0 0 1 {r} {r}v{h - 2 * r}a{r} {r} 0 0 1 {-r} {r}"
                    f"h{-(w - 2 * r)}a{r} {r} 0 0 1 {-r} {-r}v{-(h - 2 * r)}a{r} {r} 0 0 1 {r} {-r}z"
                )
            else:
                paths.append(f"M{x} {y}h{w}v{h}h{-w}z")
        elif name == "line":
            paths.append(f"M{a['x1']} {a['y1']}L{a['x2']} {a['y2']}")
        elif name == "polyline":
            pts = a["points"].split()
            paths.append("M" + "L".join(pts))
    return [fix_arcs(re.sub(r"\s+", " ", p).strip()) for p in paths]


def markup(key: str) -> str:
    if key in KAHIE:
        return KAHIE[key]
    m = re.search(rf"'{key}':\s*'((?:[^'\\]|\\.)*)'", JS)
    if m:  # the web set first, so both apps draw the same icon
        return m.group(1)
    if key in MENU:
        return MENU[key]
    raise SystemExit(f"icon {key!r} not found in icons.js or lucide-menu-icons.json")


for drawable, key in ICONS.items():
    body = "\n".join(
        f'    <path android:pathData="{p}" android:fillColor="#00000000" android:strokeColor="#FFFFFFFF"\n'
        f'        android:strokeWidth="1.8" android:strokeLineCap="round" android:strokeLineJoin="round"/>'
        for p in to_paths(markup(key))
    )
    origin = f"Kahie's own '{key}'" if key in KAHIE else f"Lucide '{key}' (ISC)"
    (OUT / f"{drawable}.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f"<!-- Generated by app/android/tools/gen-menu-icons.py from {origin} -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24"\n'
        '    android:tint="?android:attr/colorControlNormal">\n'
        f"{body}\n</vector>\n"
    )
    print("wrote", drawable)
