# Generates upload.png (64x64) in Etched's parchment GUI palette.
import os
from PIL import Image
OUT = os.path.dirname(os.path.abspath(__file__))
im = Image.new('RGBA', (64, 64), (0, 0, 0, 0))
P = im.putpixel
def c(rgb): return rgb + (255,)

STATES = {
    # light edge, fill, dark edge, icon, icon highlight
    'normal':   ((224,202,159), (160,145,114), (84,76,59),  (41,37,28),  None),
    'hover':    ((250,185,239), (182,136,174), (101,76,97), (58,38,56),  None),
    'disabled': ((33,29,23),    (81,73,58),    (107,97,76), (109,99,77), None),
}
ICON = [
    "...##...",
    "..####..",
    ".######.",
    "########",
    "...##...",
    "...##...",
    "...##...",
    "...##...",
]
TRAY = [
    "#..........#",
    "#..........#",
    "############",
]
def draw_button(oy, st):
    hi, fill, sh, ic, ichi = STATES[st]
    W, H = 20, 18
    for y in range(H):
        for x in range(W):
            if y == 0 or x == 0: col = hi
            elif y == H-1 or x == W-1: col = sh
            else: col = fill
            P((x, oy+y), c(col))
    # corners like Etched: top-right / bottom-left use fill tone
    P((W-1, oy), c(fill)); P((0, oy+H-1), c(fill))
    pix = []
    for r, row in enumerate(ICON):
        for i, ch in enumerate(row):
            if ch == '#': pix.append((6+i, 3+r))
    for r, row in enumerate(TRAY):
        for i, ch in enumerate(row):
            if ch == '#': pix.append((4+i, 3+len(ICON)+r))
    s = set(pix)
    if ichi:  # engraved: light offset at +1,+1
        for (x, y) in pix:
            q = (x+1, y+1)
            if q not in s and 0 < q[0] < W-1 and 0 < q[1] < H-1:
                P((q[0], oy+q[1]), c(ichi))
    for (x, y) in pix:
        P((x, oy+y), c(ic))
for i, st in enumerate(['normal', 'hover', 'disabled']):
    draw_button(18*i, st)

def bar(oy, interior_rows):
    for y in range(5):
        for x in range(40):
            if y == 0 or x == 0: col = (55,55,55)
            elif y == 4 or x == 39: col = (255,255,255)
            else: col = interior_rows[y-1]
            P((20+x, oy+y), c(col))
    P((59, oy), c((139,139,139))); P((20, oy+4), c((139,139,139)))
bar(0, [(33,29,23), (41,37,28), (41,37,28)])
bar(5, [(250,226,170), (224,202,159), (160,145,114)])

im.save(os.path.join(OUT, 'upload.png'))
pv = Image.new('RGBA', (64, 64), (198,198,198,255)); pv.alpha_composite(im)
pv.resize((512, 512), Image.NEAREST).save(os.path.join(OUT, 'upload_preview.png'))
