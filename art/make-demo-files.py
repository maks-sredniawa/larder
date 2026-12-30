#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["pillow>=11", "numpy>=2"]
# ///
"""Draws and synthesises the demo's sample files into app/src/main/assets/demo. Needs ffmpeg."""

import datetime as dt
import math
import random
import shutil
import subprocess
import tempfile
import wave
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app/src/main/assets/demo"
FILES = OUT / "files"
LIMIT = 2_000_000
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
RATE = 44_100
TRIP = "Photos/2026 Lake trip"

entries: list[tuple[int, str]] = []


def place(path: str, when: str) -> Path:
    moment = dt.datetime.fromisoformat(when).replace(tzinfo=dt.timezone.utc)
    entries.append((int(moment.timestamp() * 1000), path))
    target = FILES / path
    target.parent.mkdir(parents=True, exist_ok=True)
    return target


def mix(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def sky(size, top, bottom):
    w, h = size
    t = np.linspace(0, 1, h)[:, None, None]
    grid = np.array(top) * (1 - t) + np.array(bottom) * t
    noise = np.random.default_rng(1).uniform(-0.5, 0.5, (h, w, 1))
    return Image.fromarray(np.clip(np.broadcast_to(grid, (h, w, 3)) + noise, 0, 255).astype("uint8"))


def hills(draw, w, base, height, colour, seed, bottom):
    r = random.Random(seed)
    waves = [(r.uniform(0.6, 3.2), r.uniform(0, 6.3), r.uniform(0.2, 1)) for _ in range(4)]
    total = sum(a for *_, a in waves)
    line = [
        (x, base - height * (0.5 + 0.5 * sum(a * math.sin(f * 6.28 * x / w + p) for f, p, a in waves) / total))
        for x in range(0, w + 8, 8)
    ]
    draw.polygon([(0, bottom), *line, (w, bottom)], fill=colour)


def ripples(draw, box, colour, seed, count, shift=0.0):
    x0, y0, x1, y1 = box
    r = random.Random(seed)
    for _ in range(count):
        depth = r.random()
        y = y0 + (y1 - y0) * depth**1.4
        length = (x1 - x0) * (0.02 + 0.07 * depth)
        x = r.uniform(x0, x1) + math.sin(shift * 6.28 + y) * length * 0.35
        draw.line([(x, y), (x + length, y)], fill=colour, width=max(2, round((y1 - y0) * 0.006 * (0.5 + depth))))


def boat(draw, x, y, s, hull=(178, 58, 44)):
    draw.polygon([(x - s, y), (x + s, y), (x + s * 0.72, y + s * 0.36), (x - s * 0.72, y + s * 0.36)], fill=hull)
    draw.line([(x - s, y), (x + s, y)], fill=(245, 232, 214), width=max(2, round(s * 0.07)))
    draw.line([(x - s * 0.2, y + s * 0.1), (x - s * 1.3, y + s * 0.5)], fill=(120, 84, 52), width=max(2, round(s * 0.06)))


def person(draw, x, y, s, shirt):
    draw.rounded_rectangle([x - s * 0.22, y - s * 0.6, x + s * 0.22, y + s * 0.05], s * 0.15, fill=shirt)
    draw.ellipse([x - s * 0.17, y - s * 0.98, x + s * 0.17, y - s * 0.62], fill=(92, 60, 44))


def pines(draw, w, base, size, colour, seed, count):
    r = random.Random(seed)
    for _ in range(count):
        x, s = r.uniform(0, w), size * r.uniform(0.6, 1.2)
        for level in range(3):
            y = base - s * 0.28 * level
            half = s * (0.26 - 0.06 * level)
            draw.polygon([(x - half, y), (x + half, y), (x, y - s * 0.45)], fill=colour)


def morning(w=2000, h=1500):
    im = sky((w, h), (150, 196, 214), (248, 226, 196))
    d = ImageDraw.Draw(im)
    lake = h * 0.56
    for i, c in enumerate([(154, 182, 190), (112, 150, 156), (70, 114, 112)]):
        hills(d, w, lake + 4, h * (0.34 - 0.09 * i), c, 11 + i, lake + 6)
    pines(d, w, lake + 6, h * 0.09, (42, 82, 76), 5, 60)
    d.rectangle([0, lake, w, h], fill=(120, 170, 180))
    ripples(d, (0, lake + 20, w, h), (166, 204, 206), 3, 90)
    boat(d, w * 0.62, h * 0.74, w * 0.09)
    return im


def jetty(w=1500, h=2000):
    im = sky((w, h), (92, 158, 200), (206, 230, 232))
    d = ImageDraw.Draw(im)
    lake = h * 0.42
    hills(d, w, lake + 4, h * 0.1, (92, 134, 140), 21, lake + 6)
    d.rectangle([0, lake, w, h], fill=(64, 130, 152))
    ripples(d, (0, lake + 10, w, h), (104, 164, 180), 8, 110)
    top, low, vanish = w * 0.035, w * 0.36, lake + h * 0.03
    d.polygon([(w / 2 - top, vanish), (w / 2 + top, vanish), (w / 2 + low, h), (w / 2 - low, h)], fill=(176, 134, 92))
    for i in range(1, 34):
        t = (i / 34) ** 2.2
        y, half = vanish + (h - vanish) * t, top + (low - top) * t
        d.line([(w / 2 - half, y), (w / 2 + half, y)], fill=(118, 84, 56), width=max(2, round(12 * t) + 1))
    for i in (0.12, 0.3, 0.62):
        y, half = vanish + (h - vanish) * i, top + (low - top) * i
        for side in (-1, 1):
            x, s = w / 2 + side * half, 18 + 60 * i
            d.rectangle([x - s / 2, y - s * 3, x + s / 2, y + s], fill=(92, 64, 44))
    return im


def picnic(w=2000, h=1500):
    im = sky((w, h), (134, 170, 92), (98, 140, 70))
    d = ImageDraw.Draw(im)
    r = random.Random(4)
    for _ in range(500):
        x, y = r.uniform(0, w), r.uniform(0, h)
        d.line([(x, y), (x + r.uniform(-8, 8), y - 26)], fill=(82, 122, 58), width=4)
    x0, y0, x1, y1, n = 300, 200, 1700, 1300, 28
    d.rectangle([x0, y0, x1, y1], fill=(246, 238, 226))
    cw, ch = (x1 - x0) / n, (y1 - y0) / 22
    for i in range(n):
        for j in range(22):
            if i % 2 or j % 2:
                c = (186, 52, 48) if i % 2 and j % 2 else (222, 140, 130)
                d.rectangle([x0 + i * cw, y0 + j * ch, x0 + (i + 1) * cw - 1, y0 + (j + 1) * ch - 1], fill=c)
    for x, y, s in ((700, 640, 210), (1240, 900, 170)):
        d.ellipse([x - s, y - s, x + s, y + s], fill=(250, 250, 246))
        d.ellipse([x - s * 0.76, y - s * 0.76, x + s * 0.76, y + s * 0.76], fill=(228, 230, 226))
    for i in range(3):
        d.pieslice([560 + i * 60, 540 + i * 50, 800 + i * 60, 780 + i * 50], 200, 330, fill=(226, 62, 64), outline=(66, 132, 72), width=18)
    for dx, dy in ((-60, -40), (50, -50), (0, 40), (70, 45), (-70, 55)):
        d.ellipse([1240 + dx - 40, 900 + dy - 40, 1240 + dx + 40, 900 + dy + 40], fill=(108, 60, 116))
    d.rounded_rectangle([1130, 330, 1560, 590], 40, fill=(168, 118, 68))
    for i in range(8):
        d.line([(1130, 350 + i * 32), (1560, 350 + i * 32)], fill=(132, 88, 48), width=6)
    d.arc([1190, 200, 1500, 520], 180, 360, fill=(132, 88, 48), width=24)
    return im


def campfire(w=2000, h=1500):
    im = sky((w, h), (10, 14, 34), (34, 40, 70))
    d = ImageDraw.Draw(im)
    r = random.Random(9)
    for _ in range(620):
        x, y, s = r.uniform(0, w), r.uniform(0, h * 0.66), r.choice((1, 1, 2, 2, 3))
        c = r.randint(150, 255)
        d.ellipse([x - s, y - s, x + s, y + s], fill=(c, c, min(255, c + 16)))
    hills(d, w, h * 0.72, h * 0.12, (14, 20, 34), 31, h)
    d.rectangle([0, h * 0.72, w, h], fill=(18, 20, 26))
    cx, cy = w * 0.5, h * 0.86
    for i in range(16, 0, -1):
        d.ellipse([cx - i * 44, cy - i * 14, cx + i * 44, cy + i * 14], fill=mix((92, 48, 24), (18, 20, 26), i / 16))
    for s, c in ((1, (214, 84, 34)), (0.7, (240, 146, 46)), (0.4, (252, 220, 130))):
        d.polygon([(cx - 100 * s, cy), (cx - 70 * s, cy - 130 * s), (cx - 30 * s, cy - 90 * s), (cx, cy - 280 * s),
                   (cx + 40 * s, cy - 110 * s), (cx + 80 * s, cy - 160 * s), (cx + 100 * s, cy)], fill=c)
    for a in (-1, 1):
        d.line([(cx - 130 * a, cy + 30), (cx + 130 * a, cy - 20)], fill=(70, 44, 30), width=34)
    person(d, w * 0.31, h * 0.88, 260, (66, 50, 58))
    person(d, w * 0.69, h * 0.88, 240, (48, 58, 76))
    return im


def sunrise(w=2000, h=1500, rise=0.5):
    im = sky((w, h), mix((58, 66, 118), (104, 140, 190), rise), mix((214, 116, 96), (254, 206, 140), rise))
    d = ImageDraw.Draw(im)
    lake, s = h * 0.62, min(w, h) * 0.09
    y = lake + s - (rise * 1.1) * h * 0.26
    d.ellipse([w * 0.44 - s, y - s, w * 0.44 + s, y + s], fill=(255, 238, 190))
    hills(d, w, lake + 4, h * 0.1, mix((52, 48, 82), (88, 84, 116), rise), 41, lake + 6)
    d.rectangle([0, lake, w, h], fill=mix((92, 74, 112), (168, 140, 152), rise))
    ripples(d, (0, lake + 10, w, h), mix((150, 100, 118), (240, 190, 156), rise), 12, 70, rise)
    return im


def panorama(w=5000, h=1250):
    im = sky((w, h), (140, 184, 214), (252, 222, 186))
    d = ImageDraw.Draw(im)
    lake = h * 0.58
    for i, c in enumerate([(160, 180, 194), (120, 150, 160), (78, 116, 118)]):
        hills(d, w, lake + 4, h * (0.4 - 0.1 * i), c, 51 + i, lake + 6)
    pines(d, w, lake + 6, h * 0.12, (44, 82, 78), 6, 130)
    d.rectangle([0, lake, w, h], fill=(128, 168, 180))
    ripples(d, (0, lake + 14, w, h), (190, 206, 204), 7, 160)
    boat(d, w * 0.24, h * 0.78, 120)
    x = w * 0.78
    d.rectangle([x, lake - 150, x + 260, lake + 20], fill=(150, 98, 66))
    d.polygon([(x - 40, lake - 150), (x + 130, lake - 270), (x + 300, lake - 150)], fill=(92, 58, 48))
    d.rectangle([x + 100, lake - 80, x + 160, lake + 20], fill=(70, 46, 40))
    d.polygon([(0, h), (0, h * 0.94), (w * 0.4, h * 0.985), (w, h * 0.92), (w, h)], fill=(196, 176, 134))
    return im


def tomatoes(w=1600, h=1200):
    im = sky((w, h), (232, 224, 206), (206, 196, 176))
    d = ImageDraw.Draw(im)
    r = random.Random(15)
    d.rectangle([0, h * 0.84, w, h], fill=(156, 130, 104))
    for i in range(3):
        cx, base = w * (0.2 + 0.3 * i), h * 0.9
        d.line([(cx, base), (cx, h * 0.12)], fill=(170, 136, 88), width=14)
        for _ in range(46):
            x, y, s = cx + r.uniform(-170, 170), r.uniform(h * 0.16, h * 0.66), r.uniform(34, 70)
            d.ellipse([x - s, y - s * 0.5, x + s, y + s * 0.5], fill=r.choice(((62, 116, 58), (82, 140, 66), (48, 96, 54))))
        for _ in range(9):
            x, y, s = cx + r.uniform(-130, 130), r.uniform(h * 0.26, h * 0.68), r.uniform(28, 44)
            d.ellipse([x - s, y - s, x + s, y + s], fill=r.choice(((212, 54, 40), (224, 96, 44), (198, 40, 40))))
            d.ellipse([x - s * 0.5, y - s * 0.6, x - s * 0.1, y - s * 0.25], fill=(246, 170, 150))
        d.polygon([(cx - 140, h * 0.7), (cx + 140, h * 0.7), (cx + 104, base + 30), (cx - 104, base + 30)], fill=(186, 98, 66))
        d.rectangle([cx - 156, h * 0.68, cx + 156, h * 0.73], fill=(170, 84, 56))
    return im


def garden_plan(w=2000, h=1400):
    im = Image.new("RGB", (w, h), (250, 247, 238))
    d = ImageDraw.Draw(im)
    ink, small, large = (62, 58, 52), ImageFont.truetype(FONT, 26), ImageFont.truetype(FONT, 48)
    d.text((100, 60), "Garden, spring 2026", font=large, fill=ink)
    beds = [("Tomatoes", 0, 0, 5), ("Beans", 1, 0, 7), ("Carrots", 2, 0, 9),
            ("Lettuce", 0, 1, 6), ("Strawberries", 1, 1, 8), ("Herbs", 2, 1, 5)]
    for name, col, row, plants in beds:
        x, y = 100 + col * 620, 180 + row * 520
        d.rounded_rectangle([x, y, x + 540, y + 400], 20, fill=(222, 208, 182), outline=ink, width=4)
        for i in range(plants):
            for j in range(4):
                cx, cy = x + 540 * (i + 0.5) / plants, y + 80 + j * 72
                d.ellipse([cx - 18, cy - 18, cx + 18, cy + 18], fill=(120, 160, 96), outline=(62, 104, 58), width=3)
        d.text((x + 20, y + 350), f"{name}, {plants * 4} plants, 2.7 × 2.0 m", font=small, fill=ink)
    d.line([(100, 1260), (600, 1260)], fill=ink, width=4)
    d.text((100, 1280), "0          2.5 m", font=small, fill=ink)
    d.text((1700, 1280), "North ↑", font=small, fill=ink)
    return im.quantize(48, dither=Image.Dither.NONE)


def manual() -> list[Image.Image]:
    ink = (40, 40, 40)
    small, large = ImageFont.truetype(FONT, 20), ImageFont.truetype(FONT, 36)
    first, second = (Image.new("L", (1000, 1414), 255) for _ in range(2))
    d = ImageDraw.Draw(first)
    d.text((90, 90), "Boiler: how to restart it", font=large, fill=0)
    d.rounded_rectangle([250, 200, 750, 720], 24, outline=0, width=4)
    d.ellipse([400, 290, 600, 490], outline=0, width=4)
    d.line([(500, 390), (560, 330)], fill=0, width=5)
    for i, label in enumerate("ABC"):
        d.ellipse([330 + i * 130, 570, 400 + i * 130, 640], outline=0, width=4)
        d.text((357 + i * 130, 655), label, font=small, fill=0)
    steps = ["1. Check that the pressure is between 1.0 and 1.5 bar.", "2. Turn knob A to zero and wait ten seconds.",
             "3. Press B until the light goes out.", "4. Turn knob A back to where it was.",
             "5. If the light comes on again, call the service."]
    for i, line in enumerate(steps):
        d.text((90, 800 + i * 48), line, font=small, fill=0)
    d = ImageDraw.Draw(second)
    d.text((90, 90), "Service record", font=large, fill=0)
    for i in range(9):
        y = 180 + i * 60
        d.line([(90, y), (910, y)], fill=0, width=2)
        if i < 8:
            d.text((100, y + 18), f"{2019 + i}-10-{4 + i * 2:02d}    Yearly check    {1.2 + (i % 3) / 10:.1f} bar", font=small, fill=0)
    return [first, second]


def jpeg(im, path, when, cap, **extra):
    target = place(path, when)
    for quality in range(88, 20, -4):
        im.save(target, "JPEG", quality=quality, optimize=True, progressive=False, **extra)
        if target.stat().st_size <= cap:
            return
    raise SystemExit(f"{path} does not fit in {cap} bytes")


def taken(when, orientation=None):
    exif = Image.Exif()
    if orientation:
        exif[0x0112] = orientation
    exif[0x0132] = when.replace("-", ":").replace("T", " ")
    return exif


def sound(samples, target):
    samples = samples / max(1e-9, np.abs(samples).max()) * 0.6
    with wave.open(str(target), "wb") as out:
        out.setparams((1, 2, RATE, 0, "NONE", ""))
        out.writeframes((samples * 32767).astype("<i2").tobytes())


def song(seconds=32):
    out = np.zeros(RATE * (seconds + 3))
    chords = [(220.0, 261.6, 329.6, 440.0), (174.6, 220.0, 261.6, 349.2), (130.8, 196.0, 261.6, 329.6), (196.0, 246.9, 293.7, 392.0)]
    rng, step = np.random.default_rng(3), 0.25
    for i in range(int((seconds - 2) / step)):
        note = chords[(i // 8) % 4][(0, 1, 2, 3, 2, 1, 2, 1)[i % 8]]
        period = int(RATE / note)
        string, tone = rng.uniform(-1, 1, period), []
        for _ in range(int(2.2 * note)):
            tone.append(string)
            string = 0.498 * (string + np.roll(string, 1))
        tone = np.concatenate(tone)
        at = int(i * step * RATE)
        out[at : at + len(tone)] += tone * (0.7 if i % 8 else 1)
    out = out[: RATE * seconds]
    out *= np.minimum(1, np.arange(len(out)) / (RATE * 1.5)) * np.minimum(1, np.arange(len(out))[::-1] / (RATE * 2))
    return out


def water(seconds):
    noise = np.random.default_rng(5).normal(size=RATE * seconds)
    kernel = np.hanning(160)
    t = np.arange(len(noise)) / RATE
    soft = np.convolve(noise, kernel / kernel.sum(), "same") * (0.55 + 0.45 * np.sin(2 * np.pi * t / 3.7))
    return soft * np.minimum(1, t / 2) * np.minimum(1, t[::-1] / 2)


def crossing(t, w=854, h=480):
    im = sky((w, h), (92, 84, 140), (252, 170, 112))
    d = ImageDraw.Draw(im)
    lake = h * 0.56
    d.ellipse([w * 0.7 - 34, lake - 60, w * 0.7 + 34, lake + 8], fill=(255, 226, 160))
    hills(d, w, lake + 3, h * 0.16, (110, 84, 120), 61, lake + 4)
    d.rectangle([0, lake, w, h], fill=(150, 106, 124))
    ripples(d, (0, lake + 8, w, h), (226, 160, 128), 14, 46, t * 6)
    boat(d, w * (0.08 + 0.8 * t), h * 0.74 + 3 * math.sin(t * 60), 62)
    person(d, w * (0.08 + 0.8 * t) + 6, h * 0.745 + 3 * math.sin(t * 60), 58, (40, 62, 84))
    return im


def video(path, when, frames, fps, cap, audio=None):
    target = place(path, when)
    with tempfile.TemporaryDirectory() as folder:
        folder = Path(folder)
        for i, frame in enumerate(frames):
            frame.save(folder / f"{i:04d}.png")
        command = ["ffmpeg", "-y", "-loglevel", "error", "-framerate", str(fps), "-i", str(folder / "%04d.png")]
        if audio is not None:
            sound(audio, folder / "sound.wav")
            command += ["-i", str(folder / "sound.wav"), "-c:a", "aac", "-b:a", "48k", "-shortest"]
        command += ["-c:v", "libx264", "-profile:v", "main", "-preset", "veryslow", "-crf", "27", "-pix_fmt", "yuv420p",
                    "-g", str(fps * 2), "-map_metadata", "-1", "-fflags", "+bitexact", "-movflags", "+faststart", str(target)]
        subprocess.run(command, check=True)
    if target.stat().st_size > cap:
        raise SystemExit(f"{path} is {target.stat().st_size} bytes, over {cap}")


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    place("Packing list.txt", "2026-06-12T18:05:00").write_text(
        "Lake trip, 14-15 June\n\n[x] tent\n[x] sleeping bags\n[x] picnic blanket\n[ ] matches\n[ ] head torch\n[ ] sun cream\n"
        "[ ] rain jackets\n[ ] phone charger\n\nKeys for the boat are with Anna\n"
    )
    pages = manual()
    pages[0].save(place("Documents/Boiler manual and service record 2019-2026.pdf", "2026-10-18T09:30:00"), "PDF",
                  resolution=120, save_all=True, append_images=pages[1:], quality=45)
    with tempfile.TemporaryDirectory() as folder:
        sound(song(), Path(folder) / "song.wav")
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", f"{folder}/song.wav", "-c:a", "aac", "-b:a", "48k",
                        "-map_metadata", "-1", "-fflags", "+bitexact", "-movflags", "+faststart",
                        str(place("Music/Song idea.m4a", "2026-03-02T21:14:00"))], check=True)
    for name, when, picture, cap in (
        ("IMG_20260614_091204", "2026-06-14T09:12:04", morning, 110_000),
        ("IMG_20260614_173015", "2026-06-14T17:30:15", picnic, 170_000),
        ("IMG_20260614_210952", "2026-06-14T21:09:52", campfire, 110_000),
        ("IMG_20260615_063540", "2026-06-15T06:35:40", sunrise, 110_000),
        ("PANO_20260615_070211", "2026-06-15T07:02:11", panorama, 190_000),
    ):
        jpeg(picture(), f"{TRIP}/{name}.jpg", when, cap, exif=taken(when))
    sideways = jetty().transpose(Image.Transpose.ROTATE_90)
    jpeg(sideways, f"{TRIP}/IMG_20260614_114730.jpg", "2026-06-14T11:47:30", 110_000, exif=taken("2026-06-14T11:47:30", 6))
    tomatoes().save(place("Photos/Garden/Tomatoes.webp", "2026-08-09T10:20:00"), "WEBP", quality=60, method=6)
    garden_plan().save(place("Photos/Garden/Garden plan.png", "2026-02-21T16:40:00"), "PNG", optimize=True)
    video("Videos/VID_20260614_180233.mp4", "2026-06-14T18:02:33", (crossing(i / 449) for i in range(450)), 15, 650_000, water(30))
    video("Videos/VID_20260615_064011.mp4", "2026-06-15T06:40:11",
          (sunrise(480, 854, rise=i / 149) for i in range(150)), 15, 150_000)

    (OUT / "list.txt").write_text("".join(f"{when} {path}\n" for when, path in sorted(entries, key=lambda e: e[1])))
    total = 0
    for _, path in sorted(entries, key=lambda e: e[1]):
        size = (FILES / path).stat().st_size
        total += size
        print(f"{size:>9,}  {path}")
    print(f"{total:>9,}  in all")
    if total > LIMIT:
        raise SystemExit(f"Over {LIMIT:,} bytes")


if __name__ == "__main__":
    main()
