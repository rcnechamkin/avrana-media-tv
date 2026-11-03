"""Regenerate the Avrana Media launcher icon and TV banner for the `avrana` flavor.

Every image is resized from an approved file in the AVRANA brand package v1.0.0;
nothing is drawn here. Usage (Pillow required):

    uv run --no-project --with pillow python avrana/make_brand_assets.py PATH/TO/AVRANA-Brand

Writes into app/src/avrana/res/, using the same file names and pixel sizes as
upstream's app/src/main/res/mipmap-* (the banner is 2x upstream's for sharpness).
"""

import sys
from pathlib import Path

from PIL import Image, ImageDraw

SPIRE_INK = (0x12, 0x12, 0x14, 255)  # brand token, also in values/colors_avrana.xml

ICON_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
BANNER_SIZE = (640, 360)
BANNER_LOCKUP_WIDTH = 0.84  # matches the share of upstream's banner taken by its logo


def resize(im: Image.Image, size: tuple[int, int]) -> Image.Image:
    return im.resize(size, Image.Resampling.LANCZOS)


def main(brand: Path, out: Path) -> None:
    android = brand / "04-Digital-Assets/App-Icons/android"
    foreground = Image.open(android / "avrana-app-icon-android-foreground_432.png").convert("RGBA")
    legacy = Image.open(android / "avrana-app-icon-android-legacy_512.png").convert("RGBA")
    lockup = Image.open(
        brand / "02-Logo-Exports/Product-Lockups/RGB/png/avrana-media-lockup-horizontal_cream_1920w.png"
    ).convert("RGBA")

    for density, px in ICON_SIZES.items():
        d = out / f"mipmap-{density}"
        d.mkdir(parents=True, exist_ok=True)
        fg_px = px * 108 // 48
        resize(foreground, (fg_px, fg_px)).save(d / "ic_launcher_foreground.webp", lossless=True)
        resize(legacy, (px, px)).save(d / "ic_launcher.webp", lossless=True)
        # Round legacy icon: the adaptive layers (ink background + foreground) under a circle mask,
        # which is what the launcher itself draws on API 26+.
        big = px * 4
        layered = Image.new("RGBA", (big, big), SPIRE_INK)
        fg = resize(foreground, (big * 108 // 72, big * 108 // 72))
        offset = (big - fg.width) // 2
        layered.alpha_composite(fg, (offset, offset))
        mask = Image.new("L", (big, big), 0)
        ImageDraw.Draw(mask).ellipse((0, 0, big - 1, big - 1), fill=255)
        round_icon = Image.new("RGBA", (big, big), (0, 0, 0, 0))
        round_icon.paste(layered, (0, 0), mask)
        resize(round_icon, (px, px)).save(d / "ic_launcher_round.webp", lossless=True)

    # TV banner: the cream Media lockup centred on transparent (adaptive foreground) and on Spire Ink (legacy).
    w, h = BANNER_SIZE
    lw = round(w * BANNER_LOCKUP_WIDTH)
    lh = round(lockup.height * lw / lockup.width)
    scaled = resize(lockup, (lw, lh))
    pos = ((w - lw) // 2, (h - lh) // 2)
    banner_fg = Image.new("RGBA", BANNER_SIZE, (0, 0, 0, 0))
    banner_fg.alpha_composite(scaled, pos)
    banner = Image.new("RGBA", BANNER_SIZE, SPIRE_INK)
    banner.alpha_composite(scaled, pos)
    d = out / "mipmap-xhdpi"
    banner_fg.save(d / "ic_banner_foreground.png", optimize=True)
    banner.save(d / "ic_banner.png", optimize=True)


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(__file__).resolve().parent.parent / "app/src/avrana/res")
