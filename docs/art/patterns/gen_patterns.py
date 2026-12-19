"""Regenerate the vinyl pattern masks, the press template icons and the preview sheet.

Run with Python and Pillow from anywhere; paths are resolved from this file.
Masks are white with alpha (255 = paint the layer colour, 0 = keep the base).
"""
from pathlib import Path
from io import BytesIO
from zipfile import ZipFile
import math
import random
from PIL import Image, ImageDraw

here = Path(__file__).resolve().parent
root = here.parents[2]
assets = root / "etched_plus/mod/src/main/resources/assets/etched_plus/textures"
items = assets / "item"
masks_dir = assets / "vinyl_pattern"
SEED = 1029
IDS = ["marble", "splatter", "swirl", "split", "rings", "sunburst", "gradient", "stars"]
TEMPLATES = ["split", "rings", "sunburst", "gradient", "stars"]

with ZipFile(root / "research/etched-3.0.4.jar") as jar:
    blank, etched = [
        Image.open(BytesIO(jar.read("assets/etched/textures/item/" + n + ".png"))).convert("RGBA")
        for n in ("blank_music_disc", "etched_music_disc")]
puck_tint = Image.open(items / "vinyl_puck_tint.png").convert("RGBA")


def alpha_set(im):
    return {(x, y) for y in range(im.height) for x in range(im.width) if im.getpixel((x, y))[3]}


# The disc mask must work on both the blank and the etched disc, so it uses the
# pixels opaque in BOTH (this also drops the larger etched centre hole).
DISC = alpha_set(blank) & alpha_set(etched)
PUCK = alpha_set(puck_tint)


# ---------------------------------------------------------------- noise helpers
def value_noise(seed):
    rnd = random.Random(seed)
    grid = {}

    def at(ix, iy):
        if (ix, iy) not in grid:
            grid[(ix, iy)] = rnd.random()
        return grid[(ix, iy)]

    def smooth(t):
        return t * t * (3 - 2 * t)

    def noise(x, y):
        ix, iy = math.floor(x), math.floor(y)
        fx, fy = smooth(x - ix), smooth(y - iy)
        a = at(ix, iy) + (at(ix + 1, iy) - at(ix, iy)) * fx
        b = at(ix, iy + 1) + (at(ix + 1, iy + 1) - at(ix, iy + 1)) * fx
        return a + (b - a) * fy
    return noise


# Pre-sample the lattice in a fixed order so results never depend on call order.
_n1 = value_noise(SEED)
_n2 = value_noise(SEED + 1)
for _i in range(-6, 8):
    for _j in range(-6, 8):
        _n1(_i, _j), _n2(_i, _j)


# ------------------------------------------------- pattern fields on unit disc
# (u, v) in [-1, 1]; v grows downward. Return coverage 0..1.
VEINS = [  # slope, offset, wobble amplitude, wobble frequency, phase, relative width
    (.65, -.42, .16, 3.0, 0.0, 1.0),
    (.65, .48, .12, 4.0, 1.3, 1.0),
    (-.35, .05, .10, 5.0, 2.1, .55),   # thin crossing vein, top masks only
]


def marble(u, v, res):
    # Meandering veins: distance to a wobbly diagonal line, plus a little noise.
    hw = .15 if res == 16 else .085
    for i, (a, b, amp, f, ph, rw) in enumerate(VEINS):
        if i == 2 and (res == 16 or not -.55 < u < .75):
            continue
        line = a * u + b + amp * math.sin(f * u + ph) + .18 * (_n1(u * 2.4 + 7 * i, 1.3 * i) - .5)
        if abs(v - line) / math.hypot(1, a) < hw * rw:
            return 1.0
    return 0.0


def swirl(u, v, res):
    r = math.hypot(u, v)
    a = math.atan2(v, u)
    # Two spiral arms; arm phase advances with radius.
    arms = 2
    phase = a * arms + r * 7.0 + 1.6 * (_n2(u * 2 + 5, v * 2 + 5) - .5)
    s = math.cos(phase)
    width = .25 if res == 16 else .4
    return 1.0 if s > 1 - width * 2 else 0.0


def split(u, v, res):
    return 1.0 if u < 0 else 0.0


def rings(u, v, res):
    r = math.hypot(u, v)
    if res == 32:
        return 1.0 if (.36 < r < .5) or (.7 < r < .84) else 0.0
    return 1.0 if (.38 < r < .62) or (r > .9) else 0.0


def sunburst(u, v, res):
    a = math.atan2(v, u)
    sectors = 8 if res == 16 else 12
    return 1.0 if math.floor((a + math.pi) / (2 * math.pi) * sectors + .5) % 2 == 0 else 0.0


def gradient(u, v, res):
    t = max(0.0, min(1.0, (u + .9) / 1.8))
    steps = 4 if res == 16 else 8
    return round(t * steps) / steps


FIELDS = dict(marble=marble, swirl=swirl, split=split, rings=rings,
              sunburst=sunburst, gradient=gradient)


# ------------------------------------------------------------- icon geometry
def icon_uv(x, y, kind):
    if kind == "disc":   # blank disc ellipse: cols 0..14, rows 3..12
        return (x - 7.0) / 7.5, (y - 7.5) / 5.0
    return (x - 7.5) / 7.0, (y - 8.0) / 5.5   # puck lump: cols 1..14, rows 3..13


def icon_mask(pid, kind):
    region = DISC if kind == "disc" else PUCK
    im = Image.new("RGBA", (16, 16))
    if pid in FIELDS:
        for x, y in region:
            u, v = icon_uv(x, y, kind)
            c = FIELDS[pid](u, v, 16)
            if c > 0:
                im.putpixel((x, y), (255, 255, 255, int(round(c * 255))))
    else:
        pts = (SPLATTER if pid == "splatter" else STARS)[kind]
        for (x, y) in pts:
            if (x, y) in region:
                im.putpixel((x, y), (255, 255, 255, 255))
    return im


def splatter_points(region, count, seed, kind):
    rnd = random.Random(seed)
    cells = sorted(region)
    pts = []
    while len(pts) < count:
        x, y = rnd.choice(cells)
        if all(abs(x - px) + abs(y - py) >= 3 for px, py in pts):
            pts.append((x, y))
    out = list(pts)
    # A couple of 2-pixel blobs so it reads as paint drops, not noise.
    for x, y in pts[:3]:
        nxt = (x + 1, y) if (x + 1, y) in region else (x, y + 1)
        out.append(nxt)
    return out


SPLATTER = dict(disc=splatter_points(DISC, 9, SEED + 10, "disc"),
                puck=splatter_points(PUCK, 10, SEED + 11, "puck"))


def plus(cx, cy, arm=1):
    pts = [(cx, cy)]
    for d in range(1, arm + 1):
        pts += [(cx + d, cy), (cx - d, cy), (cx, cy + d), (cx, cy - d)]
    return pts


STARS = dict(disc=plus(3, 7) + plus(11, 9) + [(9, 5), (5, 10), (13, 7)],
             puck=plus(4, 6) + plus(10, 10) + [(11, 5), (5, 11), (13, 8), (7, 8)])


def top_mask(pid):
    """32x32 top-down disc, 4x4 supersampled for soft edges."""
    ss = 4
    im = Image.new("RGBA", (32, 32))
    rnd = random.Random(SEED + 20)
    dots = []
    if pid == "splatter":
        while len(dots) < 22:
            u, v = rnd.uniform(-.92, .92), rnd.uniform(-.92, .92)
            r = math.hypot(u, v)
            if .22 < r < .92 and all(math.hypot(u - a, v - b) > .2 for a, b, _ in dots):
                dots.append((u, v, rnd.choice([.045, .06, .06, .085])))
    stars = []
    if pid == "stars":
        stars = [(-.5, -.25, .3), (.42, .38, .26), (.3, -.55, .16), (-.25, .6, .16),
                 (.7, -.1, .1), (-.72, .3, .1), (.05, .35, .08), (-.1, -.75, .08)]
    for y in range(32):
        for x in range(32):
            acc = 0.0
            for sy in range(ss):
                for sx in range(ss):
                    u = ((x + (sx + .5) / ss) - 16) / 16
                    v = ((y + (sy + .5) / ss) - 16) / 16
                    r = math.hypot(u, v)
                    if r > 1 or r < 2 / 16:
                        continue
                    if pid in FIELDS:
                        acc += FIELDS[pid](u, v, 32)
                    elif pid == "splatter":
                        acc += any(math.hypot(u - a, v - b) < s for a, b, s in dots)
                    else:
                        hit = False
                        for a, b, s in stars:
                            du, dv = abs(u - a), abs(v - b)
                            # four-point sparkle: thin cross with a soft body
                            if (du < s and dv < s * .16) or (dv < s and du < s * .16) or du + dv < s * .38:
                                hit = True
                        acc += hit
            c = acc / (ss * ss)
            if c > 0:
                im.putpixel((x, y), (255, 255, 255, int(round(c * 255))))
    return im


# ------------------------------------------------------------ template icons
iron = ["#" + c for c in "212121 2f2f2f 404040 515151 66645f 817e74 9e9c94 c8c6bc".split()]
brass = ["#" + c for c in "493122 79491e b5732f d5954b f1cc83".split()]

FIELD = [
    "..####..",
    ".######.",
    "########",
    "########",
    "########",
    "########",
    ".######.",
    "..####..",
]
ENGRAVE = {
    "split": [
        "..##....",
        ".###....",
        "####....",
        "####....",
        "####....",
        "####....",
        ".###....",
        "..##....",
    ],
    "rings": [
        "..####..",
        ".#....#.",
        "#..##..#",
        "#.#..#.#",
        "#.#..#.#",
        "#..##..#",
        ".#....#.",
        "..####..",
    ],
    "sunburst": [
        "...##...",
        ".#.##.#.",
        "..#..#..",
        "##.##.##",
        "##.##.##",
        "..#..#..",
        ".#.##.#.",
        "...##...",
    ],
    "gradient": [  # Bayer-dithered density rising left to right
        "".join("#" if FIELD[j][i] == "#" and [[0, 2], [3, 1]][j % 2][i % 2] <= i // 2 else "."
                for i in range(8)) for j in range(8)
    ],
    "stars": [
        "........",
        "..#.....",
        ".###..#.",
        "..#.....",
        ".....#..",
        "....###.",
        ".#...#..",
        "........",
    ],
}


def template_icon(pid):
    im = Image.new("RGBA", (16, 16))
    pen = ImageDraw.Draw(im)
    # Plate 14x13 (cols 1..14, rows 2..14) with chamfered corners.
    x0, y0, x1, y1 = 1, 2, 14, 14
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            corner = (x in (x0, x1)) and (y in (y0, y1))
            if corner:
                continue
            edge_l, edge_t = x == x0 or y == y0, False
            if x == x0 or y == y0 or (x == x0 + 1 and y == y0 + 1):
                c = iron[2]
            if x in (x0, x1) or y in (y0, y1):
                c = iron[0] if (x == x1 or y == y1) else iron[3]
            elif x == x0 + 1 or y == y0 + 1:
                c = iron[5]           # top-left bevel highlight
            elif x == x1 - 1 or y == y1 - 1:
                c = iron[2]           # bottom-right bevel shade
            else:
                c = iron[4] if (x + y) % 5 else iron[3]
            pen.point((x, y), c)
    # Rivets.
    for rx, ry in ((3, 4), (12, 4), (3, 12), (12, 12)):
        pen.point((rx, ry), iron[7])
    # Recessed round field (8x8 at cols 4..11, rows 4..11) with a lit lower rim.
    fx, fy = 4, 4
    for j, row in enumerate(FIELD):
        for i, ch in enumerate(row):
            if ch == "#":
                pen.point((fx + i, fy + j), iron[1])
    for j, row in enumerate(FIELD):
        for i, ch in enumerate(row):
            if ch != "#":
                continue
            below = j + 1 >= 8 or FIELD[j + 1][i] != "#"
            right = i + 1 >= 8 or FIELD[j][i + 1] != "#"
            above = j == 0 or FIELD[j - 1][i] != "#"
            if below or (right and j > 3):
                pen.point((fx + i, fy + j), iron[5])
            elif above or (i == 0 or FIELD[j][i - 1] != "#"):
                pen.point((fx + i, fy + j), iron[0])
    # Engraving in brass, shaded: top-left bright, bottom-right darker.
    eng = ENGRAVE[pid]
    for j, row in enumerate(eng):
        for i, ch in enumerate(row):
            if ch != "#":
                continue
            lit = (j == 0 or eng[j - 1][i] != "#") or (i == 0 or row[i - 1] != "#")
            shade = (j == 7 or eng[j + 1][i] != "#") and (i == 7 or row[i + 1] != "#")
            c = brass[4] if lit and not shade else brass[2] if shade and not lit else brass[3]
            pen.point((fx + i, fy + j), c)
    return im


# -------------------------------------------------------------- write files
def main():
    random.seed(SEED)
    out = {}
    for pid in IDS:
        for kind in ("disc", "puck"):
            out[(kind, pid)] = icon_mask(pid, kind)
        out[("top", pid)] = top_mask(pid)
    for (kind, pid), im in out.items():
        d = masks_dir / kind
        d.mkdir(parents=True, exist_ok=True)
        im.save(d / (pid + ".png"))
    templates = {pid: template_icon(pid) for pid in TEMPLATES}
    for pid, im in templates.items():
        im.save(items / (pid + "_press_template.png"))
    check(out)
    sheet(out, templates)


def check(out):
    for pid in IDS:
        for kind, region in (("disc", DISC), ("puck", PUCK)):
            painted = alpha_set(out[(kind, pid)])
            assert painted <= region, (kind, pid, painted - region)
            assert painted, (kind, pid)
        top = out[("top", pid)]
        for y in range(32):
            for x in range(32):
                if top.getpixel((x, y))[3]:
                    r = math.hypot(x + .5 - 16, y + .5 - 16)
                    assert 1.2 < r < 16.8, ("top", pid, x, y)
        for x, y in ((15, 15), (16, 15), (15, 16), (16, 16)):
            assert top.getpixel((x, y))[3] == 0, ("top hole", pid)
    for x in range(5, 10):
        for y in range(6, 9):
            if (x, y) not in alpha_set(blank) or (x, y) not in alpha_set(etched):
                for pid in IDS:
                    assert out[("disc", pid)].getpixel((x, y))[3] == 0, ("disc hole", pid)
    print("mask checks passed")


def shaded(shape, base_hex, layer_hex, mask):
    """Preview the intended render: tint = shading * colour; layer = shading * layer colour * mask."""
    base = tuple(bytes.fromhex(base_hex))
    lay = tuple(bytes.fromhex(layer_hex))
    im = Image.new("RGBA", shape.size)
    for y in range(shape.height):
        for x in range(shape.width):
            s = shape.getpixel((x, y))
            if not s[3]:
                continue
            k = s[0] / 255
            m = mask.getpixel((x, y))[3] / 255
            c = [int(k * (b * (1 - m) + l * m)) for b, l in zip(base, lay)]
            im.putpixel((x, y), (*c, 255))
    return im


def top_shape():
    im = Image.new("RGBA", (32, 32))
    for y in range(32):
        for x in range(32):
            r = math.hypot(x + .5 - 16, y + .5 - 16)
            if 2 <= r <= 16:
                g = 200 if r > 15 else 236 if int(r) % 3 else 224
                im.putpixel((x, y), (g, g, g, 255))
    return im


COMBOS = [("1d1d21", "f9fffe"), ("f9fffe", "b02e26"), ("3ab3da", "fed83d")]


def sheet(out, templates):
    blank_grey = blank.copy()
    top = top_shape()
    col_w, top_w = 136, 264
    width = 6 * col_w + 3 * top_w + 120
    row_h = 272
    height = 48 + len(IDS) * row_h + 180
    sh = Image.new("RGB", (width, height), "#808080")
    dr = ImageDraw.Draw(sh)
    heads = ["disc A", "disc B", "disc C", "puck A", "puck B", "puck C", "top A", "top B", "top C"]
    for i, h in enumerate(heads):
        x = 120 + (i * col_w if i < 6 else 6 * col_w + (i - 6) * top_w)
        dr.text((x + 64, 24), h, fill="white", anchor="mm")
    for r, pid in enumerate(IDS):
        y = 48 + r * row_h
        dr.text((60, y + 64), pid, fill="white", anchor="mm")
        for c, (b, l) in enumerate(COMBOS):
            for k, (kind, shape) in enumerate((("disc", blank_grey), ("puck", puck_tint))):
                im = shaded(shape, b, l, out[(kind, pid)]).resize((128, 128), Image.Resampling.NEAREST)
                sh.paste(im, (120 + (k * 3 + c) * col_w, y), im)
            im = shaded(top, b, l, out[("top", pid)]).resize((256, 256), Image.Resampling.NEAREST)
            sh.paste(im, (120 + 6 * col_w + c * top_w, y), im)
    y = 48 + len(IDS) * row_h + 16
    for i, pid in enumerate(TEMPLATES):
        im = templates[pid].resize((128, 128), Image.Resampling.NEAREST)
        sh.paste(im, (120 + i * col_w, y), im)
        dr.text((120 + i * col_w + 64, y + 142), pid + "_press_template", fill="white", anchor="mm")
    (here / "previews").mkdir(exist_ok=True)
    sh.save(here / "previews/sheet.png")


if __name__ == "__main__":
    main()
