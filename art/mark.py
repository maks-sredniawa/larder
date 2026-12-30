"""The mark: a folder standing in front of a house. The single definition of this app's identity.

Both generators import it (`make-launcher-icon.py` emits it as `VectorDrawable` path data,
`make-feature-graphic.py` rasterises it with PIL), so it cannot drift into being two different marks.
Where it came from is in `art/README.md`.

Coordinates are those of the 108dp adaptive-icon canvas, where the mark sits by eye rather than by its
bounding box: the folder is heavier than the roof. `place()` keeps that position, and `fit()` centres the
mark for everything that is not a launcher icon. y grows downward, as it does in both SVG and PIL.
"""

import re
from dataclasses import dataclass

# The only copy of the icon's colours: every drawable and picture is written from these.
GROUND = (0x37, 0x41, 0x4C)  # slate
HOUSE_INK = (0x84, 0x94, 0xA2)  # quiet, so that the folder is seen first
FOLDER_INK = (0x96, 0xD3, 0xB5)  # the dark scheme's `primary`

CANVAS = 108


@dataclass(frozen=True)
class Subpath:
    """One closed contour, as cubic path data.

    `d` is always wound CLOCKWISE on screen (positive shoelace area with y downward). A hole is
    stored the same way and reversed at read time by `nodes()`, so it is subtracted by the non-zero
    fill rule that both SVG and VectorDrawable use by default. That is what makes the hole a real
    hole rather than a shape painted in the background colour — and it is why it survives the
    monochrome layer, where Android tints everything one flat colour and a painted hole would vanish.
    """

    d: str
    ink: tuple = FOLDER_INK
    hole: bool = False


HOUSE = (
    "M47.42,25.87"
    "C53.43,31.09 59.45,36.31 65.47,41.54"
    "C66.16,42.14 65.74,43.28 64.82,43.28"
    "C63.93,43.28 63.04,43.28 62.16,43.28"
    "C62.16,43.8 62.16,44.32 62.16,44.84"
    "C62.16,45.2 61.86,45.49 61.5,45.49"
    "C61.02,45.49 60.54,45.49 60.06,45.49"
    "C59.75,45.49 59.46,45.37 59.25,45.16"
    "C58.22,44.13 57.2,43.11 56.18,42.09"
    "C55.84,41.75 55.38,41.56 54.9,41.56"
    "C51.59,41.56 48.27,41.56 44.95,41.56"
    "C41.34,41.56 38.4,44.49 38.4,48.11"
    "C38.4,54.28 38.4,60.45 38.4,66.63"
    "C38.4,67.53 37.67,68.26 36.76,68.26"
    "C35.53,68.26 34.31,68.26 33.08,68.26"
    "C31.49,68.26 30.21,66.98 30.21,65.4"
    "C30.21,58.02 30.21,50.65 30.21,43.28"
    "C29.32,43.28 28.44,43.28 27.55,43.28"
    "C26.61,43.28 26.17,42.13 26.86,41.5"
    "C32.63,36.3 38.39,31.1 44.16,25.9"
    "C45.08,25.07 46.48,25.05 47.42,25.87"
    "Z"
)

CHIMNEY = (
    "M55.19,33.04"
    "C55.19,31.24 55.19,29.44 55.19,27.64"
    "C55.19,27.09 55.63,26.65 56.18,26.65"
    "C57.35,26.65 58.52,26.65 59.7,26.65"
    "C60.24,26.65 60.68,27.09 60.68,27.64"
    "C60.68,31.02 60.68,34.41 60.68,37.79"
    "C58.85,36.21 57.02,34.63 55.19,33.04"
    "Z"
)

FOLDER = (
    "M44.95,44.84"
    "C47.8,44.84 50.64,44.84 53.48,44.84"
    "C54,44.84 54.5,45.04 54.87,45.41"
    "C55.8,46.34 56.72,47.27 57.65,48.19"
    "C58.02,48.56 58.52,48.77 59.04,48.77"
    "C64.17,48.77 69.31,48.77 74.44,48.77"
    "C76.25,48.77 77.72,50.24 77.72,52.05"
    "C77.72,58.43 77.72,64.82 77.72,71.21"
    "C77.72,73.02 76.25,74.49 74.44,74.49"
    "C64.61,74.49 54.78,74.49 44.95,74.49"
    "C43.15,74.49 41.68,73.02 41.68,71.21"
    "C41.68,63.51 41.68,55.81 41.68,48.11"
    "C41.68,46.3 43.15,44.84 44.95,44.84"
    "Z"
)

FOLDER_FACE = (
    "M46.43,48.11"
    "C48.93,48.11 51.43,48.11 53.93,48.11"
    "C54.16,48.11 54.39,48.21 54.55,48.37"
    "C55.53,49.35 56.5,50.32 57.47,51.29"
    "C57.64,51.46 57.86,51.55 58.1,51.55"
    "C63.06,51.55 68.01,51.55 72.97,51.55"
    "C73.78,51.55 74.44,52.21 74.44,53.03"
    "C74.44,58.6 74.44,64.17 74.44,69.74"
    "C74.44,70.55 73.78,71.21 72.97,71.21"
    "C64.12,71.21 55.28,71.21 46.43,71.21"
    "C45.61,71.21 44.95,70.55 44.95,69.74"
    "C44.95,63.02 44.95,56.3 44.95,49.59"
    "C44.95,48.77 45.61,48.11 46.43,48.11"
    "Z"
)

PARTS = (
    Subpath(HOUSE, HOUSE_INK),
    Subpath(CHIMNEY, HOUSE_INK),
    Subpath(FOLDER, FOLDER_INK),
)

# In one colour the folder is an outline, or it would melt into the house.
ONE_COLOUR = PARTS + (Subpath(FOLDER_FACE, hole=True),)

_NUM = re.compile(r"-?\d*\.?\d+(?:e-?\d+)?")


def _points(d):
    """Path data -> the flat control-point list: 1 start point plus 3 per cubic segment."""
    pts = []
    for chunk in re.finditer(r"[MC]([^MCZz]*)", d):
        nums = [float(v) for v in _NUM.findall(chunk.group(1))]
        pts += list(zip(nums[0::2], nums[1::2]))
    return pts


def nodes(e, tf=lambda p: p):
    """Control points, caller-transformed, wound for fill or hole."""
    pts = _points(e.d)
    if e.hole:
        pts.reverse()
    return [tf(p) for p in pts]


def path_data(e, tf=lambda p: p, precision=2):
    """SVG/VectorDrawable path data for one subpath."""
    n = nodes(e, tf)

    def f(p):
        return f"{round(p[0], precision):g},{round(p[1], precision):g}"

    out = [f"M{f(n[0])}"]
    for i in range(1, len(n), 3):
        out.append("C" + " ".join(f(n[i + j]) for j in range(3)))
    return "".join(out) + "Z"


def outline(e, tf=lambda p: p, steps=32):
    """The same subpath flattened to a polygon, for renderers that can't draw curves."""
    n = nodes(e, tf)
    pts = []
    for i in range(1, len(n), 3):
        (x0, y0), (x1, y1), (x2, y2), (x3, y3) = n[i - 1], n[i], n[i + 1], n[i + 2]
        for s in range(steps):
            t = s / steps
            u = 1 - t
            pts.append((
                u * u * u * x0 + 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t * x3,
                u * u * u * y0 + 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t * y3,
            ))
    return pts


def bounds(parts=PARTS):
    """Bounding box of the silhouette. Holes are ignored — a hole cannot extend the mark."""
    xs, ys = [], []
    for e in parts:
        if e.hole:
            continue
        for x, y in outline(e):
            xs.append(x)
            ys.append(y)
    return min(xs), min(ys), max(xs), max(ys)


def place(canvas):
    """A transform keeping the mark where it sits on the adaptive icon, for a canvas of this size."""
    return lambda p: (p[0] * canvas / CANVAS, p[1] * canvas / CANVAS)


def fit(canvas, art_size, parts=PARTS):
    """A transform placing the mark centred on a square canvas at a given longest-side size.

    Returns a function mapping mark coordinates to canvas coordinates.
    """
    x0, y0, x1, y1 = bounds(parts)
    scale = art_size / max(x1 - x0, y1 - y0)
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    return lambda p: (canvas / 2 + (p[0] - cx) * scale, canvas / 2 + (p[1] - cy) * scale)
