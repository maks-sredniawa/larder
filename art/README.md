# Identity assets

Source art for the launcher icon and the Play listing. **Everything in `app/src/main/res` that draws
the mark is generated from here** — edit `mark.py` and regenerate, never hand-edit the path data in
the `VectorDrawable`s.

| Asset | Source | State |
| --- | --- | --- |
| `mark.py`'s curves and colours | drawn as curves for this app, see *Provenance* | final |
| `drawable/ic_launcher_{background,foreground,monochrome}.xml`, `drawable/ic_notification.xml`, `mipmap-*`, `play-icon-512.png` | `mark.py` → `make-launcher-icon.py` | generated |
| `app/src/main/assets/demo/` | `make-demo-files.py`: every picture, clip, sound and page of the demo is drawn or synthesised there | generated |
| `play-feature-graphic.png`, `play-feature-graphic-<tag>.png` (1024×500, one per translated listing; `COPY`) | `mark.py` + `theme/Color.kt` (+ `feature-background.png` if present) → `make-feature-graphic.py` | generated |
| `play-screenshots/<n>_<scene>-<tag>.png` | `scripts/screenshots.py --build release --numbered` → `pad-screenshot.py` | — |

## The mark

A folder standing in front of a house: the files, at home. `mark.py` is the single definition, and both
generators import it, so the launcher icon, the notification icon and the feature graphic cannot drift
into being different marks.

- **Three colours**, all in `mark.py`: `GROUND`, `HOUSE_INK` and `FOLDER_INK`. The folder is the strong
  one and is seen first. The house is light enough to be read as a house at 24dp. Recolouring is an edit
  there and a re-run.
- **In one colour the folder is an outline** (`ONE_COLOUR`): filled, it would melt into the house. The
  themed icon and the notification icon use that version.
- The slate ground is the icon's own and is not in the app's palette. The folder is the dark scheme's
  `primary`.
- The feature graphic **reads its colours out of `theme/Color.kt`**, so a regenerated palette
  reaches the listing by re-running the script. Pasted inks stay the old hue on a ground that moved.
- **The hole must be a real hole in the path**, not a shape painted in the background colour. A
  themed launcher (API 33+) tints the whole monochrome layer one flat colour, and a painted hole
  simply vanishes.

## Where the art has to come from

**Use art you have the right to ship.** This is not a formality — it is the thing most likely to
block a first Play upload, and it is discovered late.

- An icon traced from an **emoji font** carries that font's licence. Noto Emoji is Apache-2.0 or
  OFL depending on the release, and both impose obligations on the *outlines* — which is what
  tracing copies.
- A **stock icon** is somebody's asset with somebody's terms, whatever the site's marketing says.
- **Art you drew, or art generated from your own prompt, is clean.** Keep a note of which, in this
  file, so the provenance survives you forgetting it.

Rendering *text* with a font is a different question from redistributing its *outlines*: the OFL
explicitly permits documents produced with a font. `make-feature-graphic.py` renders the wordmark
with Noto Sans on that basis and ships no glyph outlines.

## Replacing the mark

```bash
# 1. Put the new curves and colours into art/mark.py, in the coordinates of the 108dp canvas.
#    From a picture, trace-mark.py prints the curves: python3 art/trace-mark.py concept.png

# 2. Regenerate everything that derives from it.
python3 art/make-launcher-icon.py       # icons, mipmaps, the 512² Play asset
python3 art/make-feature-graphic.py     # the 1024×500 listing graphics
```

`make-launcher-icon.py` prints a **safe-radius check** and will tell you when the art is clipped by
a circular launcher mask. It is a real constraint rather than a formality: a launcher may mask the
icon to a 66dp circle, so anything outside a 33dp radius from the centre is cut off.

Two sizes worth knowing, both already handled:

- The **notification icon** is centred and scaled up. At the launcher's own size the mark would be a
  speck in a 24dp slot.
- The **flat mipmaps** are cropped to the 72dp a launcher actually shows of the 108dp adaptive
  canvas, so they match what the adaptive icon looks like rather than appearing to shrink.

## The feature graphic and Play's crop

Play shows the 1024×500 graphic in a **16:9 box with `object-fit: cover`** on the search-results
card, so 68px of each side never reaches a viewer. It is correct in every local preview and in the
Console's uploader, and wrong only on the surface most people see. `make-feature-graphic.py` lays out
against the cropped frame, prints the spans it measured, and **exits 1** when the copy is clipped or
runs into the mark — shorten the tagline rather than moving the margin.

A photographic ground is `art/feature-background.png` (cover-fitted, never stretched). Record where
it came from in the provenance table below.

## Provenance

| File | Where it came from | Licence / terms |
| --- | --- | --- |
| `mark.py`'s curves | Original geometry, drawn for Larder | The app's own |
| `feature-background.png` | *(if used)* | |
