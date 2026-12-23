"""Stand-in symbol sheet for testing the reader pipeline before the owner has written theirs.

Writes `symbol-samples.json` in the app's format ({tex: [sample, ...]}, a sample is a list of
strokes of [x, y] in dp, x from the sample's left edge, y from the baseline) from the skeletons of
glyphs of the system fonts given. Different fonts stand for different writers. Not real handwriting.

    python3 -I standin.py out.json FONT.ttf [FONT.ttf ...]
"""
import json, random, sys
import numpy as np
from PIL import Image, ImageDraw, ImageFont

SYMS = ([str(i) for i in range(10)] + [chr(c) for c in range(97, 123)] + list("ABCEFGHMNPQRZ")
        + ["\\" + n for n in "alpha beta gamma delta theta lambda mu pi sigma phi omega Delta".split()]
        + list("+-=<>()[]|,.!/") + ["\\" + n for n in "pm times cdot sqrt infty in subset to forall exists sum int".split()]
        + ["\\{", "\\}"])
SHOWN = {"\\alpha": "α", "\\beta": "β", "\\gamma": "γ", "\\delta": "δ", "\\theta": "θ", "\\lambda": "λ", "\\mu": "μ",
         "\\pi": "π", "\\sigma": "σ", "\\phi": "φ", "\\omega": "ω", "\\Delta": "Δ", "\\pm": "±", "\\times": "×",
         "\\cdot": "·", "\\sqrt": "√", "\\infty": "∞", "\\in": "∈", "\\subset": "⊂", "\\to": "→", "\\forall": "∀",
         "\\exists": "∃", "\\sum": "∑", "\\int": "∫", "\\{": "{", "\\}": "}"}


def thin(img):
    """Zhang-Suen thinning of a boolean array."""
    img = img.copy()
    changed = True
    while changed:
        changed = False
        for step in (0, 1):
            p = np.pad(img, 1)
            P = [p[:-2, 1:-1], p[:-2, 2:], p[1:-1, 2:], p[2:, 2:], p[2:, 1:-1], p[2:, :-2], p[1:-1, :-2], p[:-2, :-2]]
            B = sum(x.astype(int) for x in P)
            seq = P + [P[0]]
            A = sum(((~seq[i]) & seq[i + 1]).astype(int) for i in range(8))
            if step == 0:
                c = (~P[0] | ~P[2] | ~P[4]) & (~P[2] | ~P[4] | ~P[6])
            else:
                c = (~P[0] | ~P[2] | ~P[6]) & (~P[0] | ~P[4] | ~P[6])
            d = img & (B >= 2) & (B <= 6) & (A == 1) & c
            if d.any():
                img &= ~d
                changed = True
    return img


def chains(sk):
    """Skeleton pixels to polylines: greedy walks over 8-neighbours."""
    pts = set(zip(*np.nonzero(sk)))
    out = []
    while pts:
        # start from an end point if there is one
        def deg(q):
            return sum((q[0] + a, q[1] + b) in pts for a in (-1, 0, 1) for b in (-1, 0, 1) if (a, b) != (0, 0))
        start = min(pts, key=lambda q: (deg(q), q))
        line = [start]; pts.discard(start)
        cur = start
        while True:
            nb = [(cur[0] + a, cur[1] + b) for a in (-1, 0, 1) for b in (-1, 0, 1) if (a, b) != (0, 0) and (cur[0] + a, cur[1] + b) in pts]
            if not nb:
                break
            nb.sort(key=lambda q: abs(q[0] - cur[0]) + abs(q[1] - cur[1]))
            cur = nb[0]; pts.discard(cur); line.append(cur)
        if len(line) > 1:
            out.append(line)
    return out


def sample(font, ch, rnd, size):
    S = 4  # supersample
    W = H = size * 3 * S
    im = Image.new("L", (W, H), 0)
    d = ImageDraw.Draw(im)
    base = size * 2 * S
    d.text((size * S, base), ch, font=font, fill=255, anchor="ls")
    a = np.array(im) > 128
    sk = thin(a)
    ch_ = chains(sk)
    if not ch_:
        return None
    xs = [x for l in ch_ for _, x in l]
    x0 = min(xs)
    # random shear and wobble, like a different hand
    shear = rnd.uniform(-0.15, 0.15)
    sx, sy = rnd.uniform(0.9, 1.1), rnd.uniform(0.9, 1.1)
    out = []
    for l in ch_:
        st = []
        for k in range(0, len(l), 2):
            y, x = l[k]
            yy = (y - base) / S
            xx = (x - x0) / S + shear * -yy
            st.append([round(xx * sx + rnd.gauss(0, .15), 1), round(yy * sy + rnd.gauss(0, .15), 1)])
        if len(st) > 1:
            out.append(st)
    return out or None


def main():
    out, fonts = sys.argv[1], sys.argv[2:]
    rnd = random.Random(1)
    size = 30
    lib = {}
    for fp in fonts:
        font = ImageFont.truetype(fp, size * 4)
        for tex in SYMS:
            for _ in range(3):
                s = sample(font, SHOWN.get(tex, tex), rnd, size)
                if s:
                    lib.setdefault(tex, []).append(s)
    json.dump(lib, open(out, "w"))
    print(len(lib), "symbols,", sum(len(v) for v in lib.values()), "samples")


main()
