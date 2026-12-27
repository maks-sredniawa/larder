"""The placeholder mark: the single definition of this app's identity.

**Replace this file.** It draws a rounded triangle with a hole punched through it — deliberately
generic, deliberately obviously a placeholder. Both generators import it (`make-launcher-icon.py`
emits it as `VectorDrawable` path data, `make-feature-graphic.py` rasterises it with PIL), so
whatever you put here cannot drift into being two different marks.

The way to replace it: draw or generate a concept image, run `python3 art/trace-mark.py <image>`,
and paste the curves it prints over MARK and HOLE below. Nothing else in the pipeline changes.
**Commit the concept image beside this file** and record where it came from in `art/README.md`.

**Use art you have the right to ship.** An icon traced from an emoji font, a stock icon or someone
else's mark is a licence obligation at best and a rejected Play upload at worst. Art you generated
from your own prompt, or drew, is clean.

The geometry is two subpaths: the shape, and the hole punched out of it. Coordinates are in
arbitrary units around an origin at the mark's centre; callers fit them to their own canvas with
`fit()`. y grows downward, as it does in both SVG and PIL.
"""

import re
from dataclasses import dataclass

# The icon's two colours — take both from the app's generated scheme (`scripts/gen_scheme.py`) rather
# than picking them for the icon, so the identity and the app agree. They are the *only* copy:
# make-launcher-icon.py writes ic_launcher_background.xml from GROUND, so recolouring the identity is
# an edit here and a re-run, never a second value somewhere else to keep in step. (It used to be
# two — this file and a hand-written background drawable — and an app built from the template found
# them disagreeing the first time its palette moved.)
#
# ⚠ **A dark tone of a warm hue is brown.** The first app built from this template tried its
# `primary` darkened for contrast as the ground and it read as mud; then a gradient, whose middle is
# the same mud at 44dp. What survived was a flat mid-tone role (`surfaceVariant`) under a light-ish
# ink (`primary`). Judge the ground at launcher size on a real home screen, light and dark.
GROUND = (0x10, 0x51, 0x3A)  # the icon's flat field: primary tone 30
MARK_INK = (0xF8, 0xFA, 0xF6)  # the mark on that field: the light scheme's `surface`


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
    hole: bool = False


# A rounded triangle pointing right. One outer contour.
LID = (
    "M-33,-75"
    "C-11,-75 11,-75 33,-75"
    "C37.97,-75 42,-70.97 42,-66"
    "C42,-64.33 42,-62.67 42,-61"
    "C42,-56.03 37.97,-52 33,-52"
    "C11,-52 -11,-52 -33,-52"
    "C-37.97,-52 -42,-56.03 -42,-61"
    "C-42,-62.67 -42,-64.33 -42,-66"
    "C-42,-70.97 -37.97,-75 -33,-75"
    "Z"
)

BODY = (
    "M-12,-44"
    "C-4,-44 4,-44 12,-44"
    "C38.51,-44 60,-22.51 60,4"
    "C60,19 60,34 60,49"
    "C60,63.36 48.36,75 34,75"
    "C11.33,75 -11.33,75 -34,75"
    "C-48.36,75 -60,63.36 -60,49"
    "C-60,34 -60,19 -60,4"
    "C-60,-22.51 -38.51,-44 -12,-44"
    "Z"
)

# The hole punched through the body.
KEYHOLE = (
    "M-7.5,24.13"
    "C-13.99,20.69 -17.3,13.27 -15.53,6.14"
    "C-13.75,-0.99 -7.35,-6 -0,-6"
    "C7.35,-6 13.75,-0.99 15.53,6.14"
    "C17.3,13.27 13.99,20.69 7.5,24.13"
    "C9.5,32.42 11.5,40.71 13.5,49"
    "C4.5,49 -4.5,49 -13.5,49"
    "C-11.5,40.71 -9.5,32.42 -7.5,24.13"
    "Z"
)

PARTS = (
    Subpath(LID),
    Subpath(BODY),
    Subpath(KEYHOLE, hole=True),
)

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


def fit(canvas, art_size, parts=PARTS):
    """A transform placing the mark centred on a square canvas at a given longest-side size.

    Returns a function mapping mark coordinates to canvas coordinates.
    """
    x0, y0, x1, y1 = bounds(parts)
    scale = art_size / max(x1 - x0, y1 - y0)
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    return lambda p: (canvas / 2 + (p[0] - cx) * scale, canvas / 2 + (p[1] - cy) * scale)
