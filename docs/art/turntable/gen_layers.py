"""Generate the transparent overlays on the same pixel grid as the vinyl."""
from math import hypot
from pathlib import Path
from PIL import Image

textures = Path(__file__).resolve().parents[3] / "etched_plus/mod/src/main/resources/assets/etched_plus/textures"
mask = Image.open(textures / "etching/disc_top.png").convert("RGBA")
assert mask.size == (32, 32)
out = textures / "block/turntable"
out.mkdir(parents=True, exist_ok=True)
for name in ("groove", "primary", "secondary", "hole"):
    image = Image.new("RGBA", mask.size)
    for y in range(32):
        for x in range(32):
            if not mask.getpixel((x, y))[3]:
                continue
            r = hypot(x - 15.5, y - 15.5)
            if name == "groove" and any(abs(r - g) < .5 for g in (7.5, 10.5, 13.5)):
                image.putpixel((x, y), (0, 0, 0, 41))
            elif (name == "primary" and r < 5.5 or
                  name == "secondary" and (r < 3 or 19 <= x < 21 and 15 <= y < 17)):
                image.putpixel((x, y), (255, 255, 255, 255))
            elif name == "hole" and r < 1:
                image.putpixel((x, y), (244, 236, 234, 255))
    image.save(out / (name + ".png"))
