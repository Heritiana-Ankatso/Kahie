"""Compare two screenshots: in the box, the ink must have turned red (a selection recoloured).

Usage: python3 color_check.py before.png after.png x0 y0 x1 y1"""
import sys
from PIL import Image

before, after = (Image.open(p).convert("RGB") for p in sys.argv[1:3])
x0, y0, x1, y1 = map(int, sys.argv[3:7])
box = (min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))


def red(img):
    # The quick colour "Red" is #D1495B; anti-aliased edges are lighter, so accept a range.
    return sum(1 for r, g, b in img.crop(box).get_flattened_data() if r > 150 and g < 130 and b < 150 and r - g > 60)


b, a = red(before), red(after)
print(f"red pixels in stroke box: before {b}, after {a}")
if a - b < 100:
    print("the selected stroke did not turn red")
    sys.exit(1)
print("selection recoloured")
