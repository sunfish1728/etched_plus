"""Generate labPBR companions without changing any diffuse texture."""
from pathlib import Path
from io import BytesIO
from zipfile import ZipFile
from PIL import Image

ROOT = Path(__file__).resolve().parents[3]
ASSETS = ROOT / "etched_plus/mod/src/main/resources/assets"
TEX = ASSETS / "etched_plus/textures"


def material(image, target, metal=False, hot=False):
    rgba = image.convert("RGBA")
    spec = Image.new("RGBA", rgba.size, (0, 0, 0, 255))
    normal = Image.new("RGBA", rgba.size, (128, 128, 255, 255))
    w, h = rgba.size

    def height(x, y, fallback):
        if 0 <= x < w and 0 <= y < h and rgba.getpixel((x, y))[3]:
            return sum(rgba.getpixel((x, y))[:3]) // 3
        return fallback

    for y in range(h):
        for x in range(w):
            r, g, b, alpha = rgba.getpixel((x, y))
            if not alpha:
                continue
            grey = (r + g + b) // 3
            # Iron uses metal ID 230. Vinyl reflects about 4 percent at normal incidence.
            gloss = (158 if metal else 201) + grey // 6
            emission = (140 + r * 100 // 255) * alpha // 255 if hot and r > b else 255
            spec.putpixel((x, y), (gloss, 230 if metal else 10, 0, emission))
            dx = height(x-1, y, grey) - height(x+1, y, grey)
            dy = height(x, y+1, grey) - height(x, y-1, grey)
            scale = 7 if metal else 18
            normal.putpixel((x, y), (128 + round(dx/scale), 128 + round(dy/scale), 255, 255))
    target.parent.mkdir(parents=True, exist_ok=True)
    for suffix, output in [("_s", spec), ("_n", normal)]:
        output.save(target.with_name(target.stem + suffix + ".png"))


def generate():
    bases = {}
    for name in ("cold_vinyl_puck hot_vinyl_puck hot_vinyl_puck_overlay clear_vinyl_puck "
                 "vinyl_puck_tint rough_vinyl_disc rough_vinyl_disc_tint clear_rough_vinyl_disc "
                 "clear_blank_music_disc clear_etched_music_disc").split():
        path = TEX / "item" / (name + ".png")
        material(Image.open(path), path, hot=name.startswith("hot_"))
    for name in ["press_die", "press_plate"]:
        path = TEX / "block" / (name + ".png")
        material(Image.open(path), path, metal=True)
    bases["top"] = Image.open(TEX / "etching/disc_top.png")
    material(bases["top"], TEX / "etching/disc_top.png")
    bases["puck"] = Image.open(TEX / "item/vinyl_puck_tint.png")
    bases["rough"] = Image.open(TEX / "item/rough_vinyl_disc_tint.png")
    with ZipFile(ROOT / "research/etched-3.0.4.jar") as jar:
        for shape in ["blank", "etched"]:
            path = "assets/etched/textures/item/" + shape + "_music_disc.png"
            bases[shape] = Image.open(BytesIO(jar.read(path)))
            material(bases[shape], ASSETS.parent / path)
    # PatternAtlas samples the base by integer division and takes alpha from the mask.
    for shape, base in bases.items():
        family = shape if shape in ("top", "puck") else "disc"
        base = base.convert("RGBA")
        for mask in (TEX / "vinyl_pattern" / family).glob("*.png"):
            alpha = Image.open(mask).convert("RGBA").getchannel("A")
            layer = Image.new("RGBA", alpha.size)
            for y in range(layer.height):
                for x in range(layer.width):
                    layer.putpixel((x, y), base.getpixel(
                        (x * base.width // layer.width, y * base.height // layer.height)))
            layer.putalpha(alpha)
            for variant in ["", "_clear"]:
                material(layer, TEX / "shaded" / shape / (mask.stem + variant + ".png"))


if __name__ == "__main__":
    generate()
