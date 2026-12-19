"""Regenerate the nine vinyl sprites and the comparison sheet with Pillow."""
from pathlib import Path
from io import BytesIO
from zipfile import ZipFile
import random
from PIL import Image, ImageDraw, ImageChops

here = Path(__file__).resolve().parent
root = here.parents[2]
items = root / "etched_plus/mod/src/main/resources/assets/etched_plus/textures/item"
rng = random.Random(71)


def read(name):
    return Image.open(items / (name + ".png")).convert("RGBA")


pellets, puck, hot, rough = map(read, (
    "vinyl_pellets", "cold_vinyl_puck", "hot_vinyl_puck", "rough_vinyl_disc"))
with ZipFile(root / "research/etched-3.0.4.jar") as jar:
    blank, etched = [
        Image.open(BytesIO(jar.read("assets/etched/textures/item/" + name + ".png"))).convert("RGBA")
        for name in ("blank_music_disc", "etched_music_disc")]


def paint(source, palette, glints=()):
    # Preserve the original pixel clusters, indexing shades from dark to light.
    assert source.size == (16, 16)
    shades = sorted(c for count, c in source.getcolors() if c[3])
    colors = [tuple(bytes.fromhex(s)) for s in palette.split()]
    assert len(shades) == len(colors)
    lookup = dict(zip(shades, colors))
    out = Image.new("RGBA", source.size)
    for y in range(16):
        for x in range(16):
            pixel = source.getpixel((x, y))
            if not pixel[3]:
                continue
            r, g, b, a = lookup[pixel]
            if a < 255:
                a += rng.randint(-4, 4)
            out.putpixel((x, y), (r, g, b, a))
    for xy in glints:
        assert source.getpixel(xy)[3]
        out.putpixel(xy, (255, 250, 225, 255))
    assert out.getchannel("A").point(bool_mask).tobytes() == source.getchannel("A").tobytes()
    return out


def bool_mask(alpha):
    return 255 if alpha else 0


grey = "404040ff 6a6a6aff 929292ff bbbbbbff e0e0e0ff"
glass = "514b46ff 998361cc dcc499a4 f3dfbdbb fff5d9ff"
disc = "504b48ff 786952ff bba47dcb ebd9b79e fff6dcff"
overlay = Image.new("RGBA", hot.size)
for y in range(16):
    for x in range(16):
        color = hot.getpixel((x, y))
        if color[0] > color[1]:
            overlay.putpixel((x, y), color)

sprites = {
    "resin_pellets": paint(pellets, "51483fff 99805fff dcb57da3 efce98bc f8e3b9ce fff9e2ff"),
    "dyed_vinyl_pellets": paint(pellets, "404040ff 6a6a6aff 8c8c8cff aaaaaaff c6c6c6ff e0e0e0ff"),
    "vinyl_puck_tint": paint(puck, grey),
    "hot_vinyl_puck_overlay": overlay,
    "clear_vinyl_puck": paint(puck, glass, [(5, 3), (6, 3), (2, 5), (13, 7)]),
    "rough_vinyl_disc_tint": paint(rough, grey),
    "clear_rough_vinyl_disc": paint(rough, glass, [(2, 3), (1, 4), (14, 9)]),
    "clear_blank_music_disc": paint(blank, disc, [(3, 5), (4, 5), (2, 6), (12, 9)]),
    "clear_etched_music_disc": paint(etched, disc),
}
for name, sprite in sprites.items():
    sprite.save(items / (name + ".png"))

# Columns share a dye. The final row shows the two hot puck layers combined.
dyes = dict(Red="b02e26", Orange="f9801d", Yellow="fed83d",
            Lime="80c71f", Blue="3ab3da", Purple="8932b8")
sheet = Image.new("RGB", (9 * 144, 5 * 160 + 40), "#808080")
draw = ImageDraw.Draw(sheet)


def tile(col, row, sprite, caption=""):
    x, y = col * 144 + 8, row * 160 + 40
    scaled = sprite.resize((128, 128), Image.Resampling.NEAREST)
    sheet.paste(scaled, (x, y), scaled)
    if caption:
        draw.text((x + 64, y + 140), caption, fill="white", anchor="mm")


for i, title in enumerate(["Original", "Clear", "Tint / overlay", "Red", "Orange",
                           "Yellow", "Lime", "Light blue", "Purple"]):
    draw.text((i * 144 + 72, 20), title, fill="white", anchor="mm")
for row, (label, original, clear, tint) in enumerate([
        ("Pellets", pellets, "resin_pellets", "dyed_vinyl_pellets"),
        ("Puck", puck, "clear_vinyl_puck", "vinyl_puck_tint"),
        ("Rough disc", rough, "clear_rough_vinyl_disc", "rough_vinyl_disc_tint"),
        ("Hot puck", hot, "clear_vinyl_puck", "vinyl_puck_tint")]):
    base = sprites[clear]
    tile(0, row, original, label)
    tile(1, row, Image.alpha_composite(base, overlay) if row == 3 else base)
    tile(2, row, overlay if row == 3 else sprites[tint])
    for col, dye in enumerate(dyes.values(), 3):
        dyed = ImageChops.multiply(sprites[tint], Image.new("RGBA", (16, 16), "#" + dye))
        tile(col, row, Image.alpha_composite(dyed, overlay) if row == 3 else dyed)
for col, (sprite, label) in enumerate([
        (blank, "Etched / blank"), (sprites["clear_blank_music_disc"], "Clear blank"),
        (etched, "Etched / base"), (sprites["clear_etched_music_disc"], "Clear base")]):
    tile(col, 4, sprite, label)
(here / "previews").mkdir(exist_ok=True)
sheet.save(here / "previews/sheet.png")
