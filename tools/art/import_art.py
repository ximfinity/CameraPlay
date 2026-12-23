#!/usr/bin/env python3
"""Copies generated art into the app, sized for a TV and compressed.

usage: python3 tools/art/import_art.py SRC_DIR [NAME ...]

Backdrops (names starting bg_) become JPEG, at most 2560 wide. Sprites stay PNG with
transparency, scaled to at most MAX_SIDE (or the size in SPRITE_MAX) on the long side, then
palette-quantized with libimagequant (pip install imagequant) when it's available.
Writes to app/src/main/assets/art/, replacing older copies in either format.
"""
import os
import sys

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "art")
BACKDROP_MAX = 2560
MAX_SIDE = 768
# Sprites drawn big on screen get more pixels.
SPRITE_MAX = {
    "logo_openplay": 1600, "idol_full": 1280, "trophy": 1024, "hoop": 1024,
    "tile_baseball": 768, "tile_temple": 768, "tile_bubbles": 768,
    "tile_hoops": 768, "tile_fruit": 768, "tile_golf": 768, "tile_dance": 768,
}
SKIP = {"app_icon", "preview_sheet"}

try:
    import imagequant
except ImportError:
    imagequant = None


def fit(im, side):
    k = side / max(im.size)
    if k >= 1:
        return im
    return im.resize((max(1, round(im.width * k)), max(1, round(im.height * k))), Image.LANCZOS)


def main():
    src = sys.argv[1]
    names = sys.argv[2:] or sorted(f[:-4] for f in os.listdir(src) if f.endswith(".png"))
    os.makedirs(OUT, exist_ok=True)
    for name in names:
        if name in SKIP:
            continue
        im = Image.open(os.path.join(src, name + ".png"))
        for ext in (".png", ".jpg"):
            old = os.path.join(OUT, name + ext)
            if os.path.exists(old):
                os.remove(old)
        if name.startswith("bg_"):
            out = os.path.join(OUT, name + ".jpg")
            fit(im.convert("RGB"), BACKDROP_MAX).save(out, quality=88, optimize=True, progressive=False)
        else:
            im = fit(im.convert("RGBA"), SPRITE_MAX.get(name, MAX_SIDE))
            if imagequant is not None:
                im = imagequant.quantize_pil_image(im, dithering_level=0.8, max_quality=95)
            out = os.path.join(OUT, name + ".png")
            im.save(out, optimize=True)
        print(f"{name}: {Image.open(out).size} {os.path.getsize(out) // 1024} KB")


if __name__ == "__main__":
    main()
