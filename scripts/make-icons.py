#!/usr/bin/env python3
"""
Makes the Mac, Android and Windows app icons from the website's logo, so
every place Tellora shows its icon looks the same.

  Source   web/design/icon.svg     (the logo: a mint phone and a yellow Mac)
           web/design/favicon.svg  (a simpler version for 16 and 32 px)

  macOS    macos/Tellora/Assets.xcassets/AppIcon.appiconset/icon_*.png
  Android  res/drawable/ic_launcher_{background,foreground}.xml (adaptive
           icon vectors) and res/mipmap-*/ic_launcher[_round].webp

  Windows  windows/src/main/resources/icon.png (window, toasts) and tray.png
           (notification area), and windows/packaging/Tellora.ico (Start Menu
           and Desktop shortcuts)

The PNGs are drawn by headless Google Chrome, which renders the SVGs exactly
as the website does. The Android vectors repeat the artwork of icon.svg
below (ARTWORK): change both together.

Usage: python3 scripts/make-icons.py   (needs Google Chrome and Pillow)
"""
import subprocess
import tempfile
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ICON_SVG = ROOT / "web/design/icon.svg"
FAVICON_SVG = ROOT / "web/design/favicon.svg"
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

VIOLET = "#5b2ce6"


# ── Rendering ────────────────────────────────────────────────────────────────

def render(html_body: str, size: int, out: Path) -> None:
    """Screenshots `html_body` on a transparent size×size page."""
    with tempfile.TemporaryDirectory() as tmp:
        page = Path(tmp) / "page.html"
        page.write_text(
            "<!doctype html><html><body style='margin:0;background:transparent;"
            f"width:{size}px;height:{size}px;overflow:hidden'>{html_body}</body></html>"
        )
        shot = Path(tmp) / "shot.png"
        subprocess.run(
            [CHROME, "--headless", "--disable-gpu", "--hide-scrollbars",
             "--allow-file-access-from-files", "--force-device-scale-factor=1",
             "--default-background-color=00000000",
             f"--window-size={size},{size}", f"--screenshot={shot}", page.as_uri()],
            check=True, capture_output=True,
        )
        Image.open(shot).convert("RGBA").save(out)


def img(svg: Path, x: float, y: float, w: float) -> str:
    return (f"<img src='{svg.as_uri()}' style='position:absolute;left:{x}px;"
            f"top:{y}px;width:{w}px;height:{w}px'>")


# ── macOS ────────────────────────────────────────────────────────────────────
# Apple's grid: on a 1024 canvas the icon shape is 824×824, inset by 100.

MAC_SIZES = [(16, 1), (16, 2), (32, 1), (32, 2), (128, 1), (128, 2),
             (256, 1), (256, 2), (512, 1), (512, 2)]


def make_mac() -> None:
    folder = ROOT / "macos/Tellora/Assets.xcassets/AppIcon.appiconset"
    for pt, scale in MAC_SIZES:
        px = pt * scale
        svg = FAVICON_SVG if px <= 32 else ICON_SVG
        inset = px * 100 / 1024
        name = f"icon_{pt}x{pt}{'@2x' if scale == 2 else ''}.png"
        render(img(svg, inset, inset, px - 2 * inset), px, folder / name)
        print("  mac", name)


# ── Android ──────────────────────────────────────────────────────────────────

ANDROID_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def make_android_bitmaps() -> None:
    """Legacy launcher icons. Android 10+ uses the adaptive vectors instead."""
    res = ROOT / "android/app/src/main/res"
    for density, px in ANDROID_SIZES.items():
        folder = res / f"mipmap-{density}"
        tmp = folder / "tmp.png"
        # Square: the logo with a little margin, as launchers expect.
        render(img(ICON_SVG, px * 0.04, px * 0.04, px * 0.92), px, tmp)
        Image.open(tmp).save(folder / "ic_launcher.webp", "WEBP", lossless=True)
        # Round: a violet disc with the logo inside it.
        disc = (f"<div style='position:absolute;left:{px*0.04}px;top:{px*0.04}px;"
                f"width:{px*0.92}px;height:{px*0.92}px;border-radius:50%;"
                f"background:{VIOLET}'></div>")
        render(disc + img(ICON_SVG, px * 0.13, px * 0.13, px * 0.74), px, tmp)
        Image.open(tmp).save(folder / "ic_launcher_round.webp", "WEBP", lossless=True)
        tmp.unlink()
        print("  android", density)


def rrect(x, y, w, h, r) -> str:
    """A rounded rectangle as path data."""
    return (f"M{x + r},{y} h{w - 2 * r} a{r},{r} 0 0 1 {r},{r} v{h - 2 * r} "
            f"a{r},{r} 0 0 1 {-r},{r} h{-(w - 2 * r)} a{r},{r} 0 0 1 {-r},{-r} "
            f"v{-(h - 2 * r)} a{r},{r} 0 0 1 {r},{-r} z")


INK, MINT, YELLOW, LILAC = "#FF1C0F3F", "#FF4FE0A5", "#FFFFCB3D", "#FFC9B8FF"


def fill(d, color, alpha=None, note=None):
    out = f"            <!-- {note} -->\n" if note else ""
    out += f'            <path\n                android:pathData="{d}"\n'
    if alpha:
        out += f'                android:fillAlpha="{alpha}"\n'
    return out + f'                android:fillColor="{color}" />\n'


def stroke(d, color, width):
    return (f'            <path\n                android:pathData="{d}"\n'
            f'                android:strokeColor="{color}"\n'
            f'                android:strokeWidth="{width}"\n'
            f'                android:strokeLineCap="round" />\n')


# The artwork of icon.svg, on its 512 grid (without the violet square).
MAC_ART = (
    fill(rrect(176, 126, 296, 222, 26), INK, note="The Mac")
    + fill(rrect(192, 142, 264, 190, 14), YELLOW)
    + fill("M356,142 h62 l-86,190 h-62 z", "#FFFFFFFF", "0.24")
    + fill("M150,346 h346 v8 a24,24 0 0 1 -24,24 H174 a24,24 0 0 1 -24,-24 z", LILAC)
    + fill(rrect(305, 200, 22, 46, 11) + " " + rrect(383, 200, 22, 46, 11), INK)
    + stroke("M338,266 q17,17 34,0", INK, 12)
)
PHONE_ART = (
    fill(rrect(54, 116, 184, 330, 44), "#FF5B2CE6", note="The phone")
    + fill(rrect(66, 128, 160, 306, 36), INK)
    + fill(rrect(80, 142, 132, 278, 24), MINT)
    + fill("M162,142 h26 a24,24 0 0 1 24,24 v36 L108,420 h-4 a24,24 0 0 1 -24,-24 v-82 z",
           "#FFFFFFFF", "0.22")
    + fill(rrect(107, 226, 22, 46, 11) + " " + rrect(163, 226, 22, 46, 11), INK)
    + stroke("M130,294 q16,16 32,0", INK, 12)
)

# Where the artwork sits in the 108dp adaptive icon: centred, and small enough
# to stay inside the 66dp safe zone that every launcher mask keeps.
ART_SCALE = 0.135
ART_CENTER = (253, 272)  # centre of the artwork on the 512 grid


def make_android_vectors() -> None:
    drawable = ROOT / "android/app/src/main/res/drawable"
    tx = round(54 - ART_CENTER[0] * ART_SCALE, 3)
    ty = round(54 - ART_CENTER[1] * ART_SCALE, 3)
    phone = "".join("    " + line for line in PHONE_ART.splitlines(keepends=True))
    (drawable / "ic_launcher_foreground.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Tellora icon: a mint phone and a yellow Mac, as on the website
     (web/design/icon.svg). Generated by scripts/make-icons.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <group
        android:translateX="{tx}"
        android:translateY="{ty}"
        android:scaleX="{ART_SCALE}"
        android:scaleY="{ART_SCALE}">
        <group
            android:translateX="6"
            android:translateY="14"
            android:scaleX="0.92"
            android:scaleY="0.92">
{MAC_ART}            <group
                android:rotation="-7"
                android:pivotX="146"
                android:pivotY="290">
{phone}            </group>
        </group>
    </group>
</vector>
''')
    (drawable / "ic_launcher_background.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Tellora icon background: the website's violet.
     Generated by scripts/make-icons.py. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:pathData="M0,0h108v108h-108z"
        android:fillColor="#FF5B2CE6" />
</vector>
''')
    print("  android vectors")


# ── Windows ──────────────────────────────────────────────────────────────────
# Windows icons fill their square (no Apple-style inset). The small sizes use
# the simpler favicon, like the Mac's 16 and 32 px icons.

ICO_SIZES = [16, 24, 32, 48, 64, 128, 256]


def windows_icon(px: int, out: Path) -> None:
    if px <= 32:
        render(img(FAVICON_SVG, 0, 0, px), px, out)
    else:
        render(img(ICON_SVG, px * 0.04, px * 0.04, px * 0.92), px, out)


def write_ico(pngs: list[tuple[int, bytes]], out: Path) -> None:
    """An .ico with PNG-compressed entries (Windows Vista and later)."""
    import struct
    header = struct.pack("<HHH", 0, 1, len(pngs))
    offset = 6 + 16 * len(pngs)
    entries, data = b"", b""
    for size, png in pngs:
        dim = 0 if size >= 256 else size  # 0 means 256
        entries += struct.pack("<BBBBHHII", dim, dim, 0, 0, 1, 32, len(png), offset + len(data))
        data += png
    out.write_bytes(header + entries + data)


def make_windows() -> None:
    resources = ROOT / "windows/src/main/resources"
    windows_icon(256, resources / "icon.png")
    windows_icon(32, resources / "tray.png")
    packaging = ROOT / "windows/packaging"
    packaging.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        pngs = []
        for px in ICO_SIZES:
            png = Path(tmp) / f"{px}.png"
            windows_icon(px, png)
            pngs.append((px, png.read_bytes()))
        write_ico(pngs, packaging / "Tellora.ico")
    print("  windows icon.png, tray.png, Tellora.ico")


if __name__ == "__main__":
    make_mac()
    make_android_bitmaps()
    make_android_vectors()
    make_windows()
