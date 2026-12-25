"""Android launcher icon + Play Store icon from the iOS app icon (ios-app/HANative/Assets.xcassets/AppIcon.appiconset).

    python3 -m venv /tmp/iconenv && /tmp/iconenv/bin/pip install pillow
    /tmp/iconenv/bin/python scripts/make-icon.py

Writes the adaptive icon's foreground (the glowing house, feathered into transparency so it sits on the gradient
background drawable `ic_launcher_background.xml`) for every density, and `docs/play-icon-512.png` (full-bleed square:
Play applies its own mask). The house is sized for the 66 dp safe zone so circle masks don't cut its corners.
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "..", "ios-app", "HANative", "Assets.xcassets", "AppIcon.appiconset", "AppIcon.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")

# The house in the 1024 px source spans about x 120…900; the crop keeps it with its glow, inside the baked-in corners.
CROP = (64, 64, 960, 960)
HOUSE_PX = 780
# Background gradient, same as ic_launcher_background.xml (sampled from the source's corners).
TOP_LEFT = (12, 34, 66)
BOTTOM_RIGHT = (5, 10, 40)


def foreground_art() -> Image.Image:
    """The crop with its edges faded to transparent (rounded rectangle), so no seam shows on the gradient."""
    art = Image.open(SRC).convert("RGBA").crop(CROP)
    w, h = art.size
    mask = Image.new("L", art.size, 0)
    inset = 70
    ImageDraw.Draw(mask).rounded_rectangle((inset, inset, w - inset, h - inset), radius=220, fill=255)
    mask = mask.filter(ImageFilter.GaussianBlur(45))
    art.putalpha(mask)
    return art


def gradient(size: int) -> Image.Image:
    img = Image.new("RGBA", (size, size))
    px = img.load()
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2 * (size - 1))
            px[x, y] = tuple(round(a + (b - a) * t) for a, b in zip(TOP_LEFT, BOTTOM_RIGHT)) + (255,)
    return img


def place(art: Image.Image, canvas: int, house_fraction: float) -> Image.Image:
    """`art` scaled so the house is `house_fraction` of the canvas, centred on a transparent canvas."""
    scale = canvas * house_fraction / HOUSE_PX
    side = round(art.width * scale)
    scaled = art.resize((side, side), Image.LANCZOS)
    out = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    out.alpha_composite(scaled, ((canvas - side) // 2, (canvas - side) // 2))
    return out


def main() -> None:
    if not os.path.exists(SRC):
        sys.exit(f"missing {SRC}")
    art = foreground_art()
    # 108 dp canvas; the house about 50 dp wide fits the 66 dp safe circle with its corners.
    for folder, px in {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}.items():
        d = os.path.join(RES, f"mipmap-{folder}")
        os.makedirs(d, exist_ok=True)
        place(art, px, 50 / 108).save(os.path.join(d, "ic_launcher_foreground.png"), optimize=True)
    store = gradient(512)
    store.alpha_composite(place(art, 512, 0.66))
    store.convert("RGB").save(os.path.join(ROOT, "docs", "play-icon-512.png"), optimize=True)
    print("ok")


if __name__ == "__main__":
    main()
