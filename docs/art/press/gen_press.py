"""Run with Python and Pillow. Geometry and UVs use sixteenths of a block."""
from pathlib import Path
from PIL import Image, ImageDraw
import json
import math
import random

here = Path(__file__).resolve().parent
assets = here.parents[2] / 'etched_plus/mod/src/main/resources/assets/etched_plus'
preview = here / 'previews'
preview.mkdir(exist_ok=True)
rng = random.Random(71)
images = {}


def write(name, obj):
    path = assets / (name+'.json')
    path.parent.mkdir(exist_ok=True, parents=True)
    path.write_text(json.dumps(obj, indent=2)+'\n', encoding='utf8')


def save(name, image, kind='block'):
    images[name] = image
    path = assets / 'textures' / kind / (name+'.png')
    path.parent.mkdir(exist_ok=True, parents=True)
    image.save(path)
    if kind == 'item':
        write('models/item/'+name, dict(parent='minecraft:item/generated',
                                        textures=dict(layer0='etched_plus:item/'+name)))


def colors(s):
    return ['#'+c for c in s.split()]


wood = colors('392213 4d2e11 6d4218 90581f b5732f d5954b')
iron = colors('212121 2f2f2f 404040 515151 66645f 817e74 9e9c94 c8c6bc')
gold = colors('493122 79491e b5732f d5954b f1cc83')
vinyl = colors('131317 212121 2f2f2f 404040 515151 66645f')
fire = colors('6b201b b03215 e44f13 ff9023 ffda74')
for name, ramp, lines in [
        ('case', wood, [4, 3, 2, 1]), ('grain', wood, [3, 2, 3, 3]),
        ('cap', iron, [4, 4, 5, 4]), ('plate', iron, [2, 2, 3, 2]),
        ('steel', iron, [6, 5, 3, 2]), ('shaft', iron, [3, 6, 4, 2]),
        ('die', iron, [4, 2, 1, 2]), ('brass', gold, [4, 3, 2, 1])]:
    im = Image.new('RGBA', (16, 16))
    pen = ImageDraw.Draw(im)
    for y in range(16):
        for x in range(16):
            stripe = x if name == 'shaft' else y
            c = lines[stripe % 4]
            if name == 'grain' and (x in (0, 15) or y in (0, 15)):
                c = 4 if x == 0 or y == 0 else 1
            elif rng.random() < .2:
                c += rng.choice([-1, 1])
            if name == 'cap':
                if x in (0,9) or y in (0,11):
                    c = 6 if x == 0 or y == 0 else 3
                if x in (1,8) and y in (1,10):
                    c = 1
                if 2 <= x <= 7 and 3 <= y <= 8:
                    c = 1 if y in (3,5,7) else 5
            if name == 'plate':
                radius = math.hypot(x-5.5,y-5.5)
                c = 1 if radius > 5.6 else 5 if radius > 4.6 else 2 if radius > 3 else 3
            pen.point((x, y), ramp[max(0, min(len(ramp)-1, c))])
    if name == 'case':
        for x in (1, 14):
            pen.line((x, 1, x, 2), iron[1])
            pen.point((x, 1), iron[6])
        pen.rectangle((5, 0, 10, 3), fill=iron[1])
        pen.rectangle((6, 1, 9, 2), fill=gold[2])
        pen.line((6, 1, 9, 1), gold[4])
        pen.point((8, 1), gold[1])
    save('press_'+name, im)


def icon():
    img = Image.new('RGBA', (16, 16))
    return img, ImageDraw.Draw(img)


im, pen = icon()
for x, y in [(5, 2), (10, 3), (2, 6), (7, 6), (11, 8), (4, 10), (9, 12), (0, 11), (14, 5)]:
    for j, row in enumerate(['.43.', '5231', '1210', '.00.']):
        for i, c in enumerate(row):
            if c != '.' and x+i < 16:
                pen.point((x+i, y+j), vinyl[int(c)])
save('vinyl_pellets', im, 'item')
for hot in (False, True):
    im, pen = icon()
    for y, r in enumerate([3, 5, 6, 7, 7, 6, 5, 3], 3):
        pen.rectangle((8-r, y, 7+r, y+3), fill=vinyl[0])
        pen.line((9-r, y+2, 6+r, y+2), (fire if hot else vinyl)[1])
        pen.line((8-r, y, 7+r, y), (fire if hot else vinyl)[3 if y < 8 else 2])
        if r > 3:
            pen.line((9-r, y, 6+r, y), vinyl[2 if y > 5 else 3])
    for x, y in [(4, 5), (5, 5), (6, 4), (3, 6), (11, 7), (10, 8)]:
        pen.point((x, y), vinyl[4])
    for x, y in [(3, 10), (4, 11), (6, 11), (7, 11), (8, 11), (11, 10), (13, 9),
                 (6, 10), (7, 9), (7, 8), (10, 4), (9, 5), (10, 6), (5, 7)]:
        pen.point((x, y), fire[rng.choice([2, 3, 4])] if hot else vinyl[1])
    save(('hot' if hot else 'cold')+'_vinyl_puck', im, 'item')

im, pen = icon()
for y in range(16):
    for x in range(16):
        dx, dy = x-7.5, y-7.5
        r = math.hypot(dx, dy)
        if r < 1 or r > 7+rng.uniform(-.4, 1.25):
            continue
        c = 1 if r > 6.6 else 0 if r > 6 else 2 if r > 5 else 1 if r > 4 else 2
        if 2.6 < r < 6 and abs(dx-dy*.65) < 1.9:
            c += 2
        if r < 2.6:
            c = 4 if dy < 0 else 3
        if r > 6.7 and rng.random() < .35:
            c = 3
        pen.point((x, y), vinyl[c])
save('rough_vinyl_disc', im, 'item')

# North faces the operator. Each tuple describes an axis-aligned solid.
frame = [((0, 0, 0), (16, 4, 16), 'case'),
         ((2, 4, 2), (14, 5, 14), 'die'),
         ((3, 13, 2), (13, 16, 14), 'steel'),
         ((2, 12, 6), (14, 13, 10), 'die'),
         ((6, 12, 4.99), (10, 12.99, 6), 'brass'),
         ((6.5, 11.5, 6.5), (9.5, 12, 9.5), 'shaft')]
for x in (0, 14):
    frame += [((x, 6, 5), (x+2, 12, 11), 'shaft'),
              ((x, 4, 5), (x+2, 6, 11), 'die'),
              ((x, 12, 5), (x+2, 15, 11), 'steel')]
frame += [((2, 13, 1), (4, 15, 2), 'brass')]
platen = [((2.5, 10, 2.5), (13.5, 11, 13.5), 'die'),
          ((4, 11, 4), (12, 11.98, 12), 'steel'),
          ((7, 11.98, 7), (9, 15.99, 9), 'shaft')]
lever = [((2, 13.5, .25), (9, 14.5, 1), 'steel'),
         ((10, 13, 0), (15, 15, 1.5), 'case'),
         ((9, 13, 0), (10, 15, 1.5), 'brass'),
         ((2, 13, 0), (4, 15, .25), 'die')]

def surface(mat, side, width_hint):
    if side == 'up' and mat == 'steel' and width_hint == 10:
        return 'cap'
    if side == 'up' and mat == 'die' and width_hint == 12:
        return 'plate'
    if side in ('up', 'down') and mat in ('case', 'shaft'):
        return 'grain' if mat == 'case' else 'steel'
    return mat


def model(parts):
    textures = {'particle': 'etched_plus:block/press_grain'}
    elements = []
    for lo, hi, mat in parts:
        faces = {}
        w, h, d = [b-a for a, b in zip(lo, hi)]
        for direction in ('up', 'down', 'north', 'south', 'east', 'west'):
            tex = surface(mat, direction, w)
            textures[tex] = 'etched_plus:block/press_'+tex
            uv = [0, 0, d if direction in ('east', 'west') else w,
                  d if direction in ('up', 'down') else h]
            faces[direction] = dict(uv=uv, texture='#'+tex)
        elements.append({'from': lo, 'to': hi, 'faces': faces})
    return dict(parent='minecraft:block/block', textures=textures, elements=elements)


for suffix, parts in [('', frame), ('_platen', platen), ('_lever', lever)]:
    write('models/block/record_press'+suffix, model(parts))
write('models/item/record_press', model(frame+platen+lever))
write('blockstates/record_press', dict(variants={
    'facing='+s: dict(model='etched_plus:block/record_press', y=i*90)
    for i, s in enumerate(['north', 'east', 'south', 'west'])}))

sheet = Image.new('RGB', (4*144, 3*144), '#82786b')
for i, img in enumerate(images.values()):
    tile = img.resize((128, 128), Image.Resampling.NEAREST)
    sheet.paste(tile, ((i % 4)*144+8, (i//4)*144+8), tile)
sheet.save(preview/'textures.png')

# Depth-sort individual texels for an orthographic view from the northwest.
canvas = Image.new('RGB', (576, 576), '#e7dfcf')
draw = ImageDraw.Draw(canvas)
draw.ellipse((42, 280, 532, 527), fill='#cec3ae')
pixels = []


def project(x, y, z):
    return (round(288+16*(x-z)), round(288-8*(x+z-16)-18*(y-8)))


for (x, y, z), (X, Y, Z), mat in frame+platen+lever:
    for side, width, height, light, point in [
        ('up', X-x, Z-z, 1.1, lambda u, v: (X-u, Y, Z-v)),
        ('north', X-x, Y-y, 1, lambda u, v: (X-u, Y-v, z)),
        ('west', Z-z, Y-y, .78, lambda u, v: (x, Y-v, z+u))]:
        tex = images['press_'+surface(mat, side, X-x)]
        for u in range(math.ceil(width)):
            for v in range(math.ceil(height)):
                right, bottom = min(u+1, width), min(v+1, height)
                pts = [point(a, b) for a, b in [(u,v), (right,v), (right,bottom), (u,bottom)]]
                rgb = tuple(min(255, int(c*light)) for c in tex.getpixel((u,v))[:3])
                depth = sum(-a+b*.889-c for a,b,c in pts)
                pixels.append((depth, [project(*p) for p in pts], rgb))
for _, points, rgb in sorted(pixels):
    draw.polygon(points, fill=rgb)
canvas.save(preview/'press.png')
