"""Phase 23 song library atlas (256x256): panel, All/Mine switch, entry button, page arrows, source icons.

Run: python docs/art/phase23/gen_library.py [textures/gui folder]  (Pillow). Default folder: the main mod sources.
Same frame, strip and brass button drawing and palette as phase 19-21.

Atlas (u,v,w,h):
  panel         (0,0,212,214)   search field (7,18,120,16), list (7,37,198,154) with 8 rows of 19
  switch        38x16 at (216, 0|17|34)      idle / hover / selected
  entry button  14x14 at (0|14|28, 216)      normal / hover / disabled
  page arrows   14x14 at (48|62|76, 216) previous, (90|104|118, 216) next
  source icons  12x12 at (136|148|160, 216)  YouTube, Bilibili, uploaded file
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else \
    HERE.parents[2] / 'etched_plus/mod/src/main/resources/assets/etched_plus/textures/gui'
PREVIEW = HERE / 'previews'
PREVIEW.mkdir(exist_ok=True)

sheet = Image.new('RGBA', (256, 256))
pen = ImageDraw.Draw(sheet)
INK = '#28252a'
BROWN = (81, 73, 58)
BROWN_DEEP = (33, 29, 23)
# face, light, dark, glyph, glyph outline
BRASS = [('#8a7650', '#ead6ac', '#51493a', '#fff3b8', INK), ('#ae8248', '#fff5ce', '#674325', '#ffffff', INK),
         ('#666666', '#8f8f8f', '#444444', '#a8a8a8', '#3a3a3a')]


def panel(x, y, w, h):
    pen.rectangle((x+2, y, x+w-3, y+h-1), '#000000')
    pen.rectangle((x, y+2, x+w-1, y+h-3), '#000000')
    pen.point([(x+1, y+1), (x+w-2, y+1), (x+1, y+h-2), (x+w-2, y+h-2)], '#000000')
    pen.rectangle((x+1, y+2, x+w-2, y+h-3), '#c6c6c6')
    pen.rectangle((x+2, y+1, x+w-3, y+h-2), '#c6c6c6')
    pen.rectangle((x+1, y+2, x+2, y+h-4), '#ffffff')
    pen.rectangle((x+2, y+1, x+w-4, y+2), '#ffffff')
    pen.point((x+3, y+3), '#ffffff')
    pen.rectangle((x+w-3, y+3, x+w-2, y+h-3), '#555555')
    pen.rectangle((x+3, y+h-3, x+w-3, y+h-2), '#555555')
    pen.point((x+w-4, y+h-4), '#555555')
    pen.point([(x+w-3, y+2), (x+2, y+h-3)], '#c6c6c6')


def inset(x, y, w, h, fill):
    pen.rectangle((x, y, x+w-1, y+h-1), '#ffffff')
    pen.rectangle((x, y, x+w-2, y+h-2), '#373737')
    pen.rectangle((x+1, y+1, x+w-2, y+h-2), fill)
    pen.point([(x+w-1, y), (x, y+h-1)], '#c6c6c6')


def button(x, y, w, h, kind):
    face, light, dark = BRASS[kind][:3]
    pen.rectangle((x, y, x+w-1, y+h-1), INK)
    pen.rectangle((x+1, y+1, x+w-2, y+h-2), dark)
    pen.rectangle((x+1, y+1, x+w-3, y+h-3), light)
    pen.rectangle((x+2, y+2, x+w-3, y+h-3), face)


# ---- panel ---------------------------------------------------------------------------------------
panel(0, 0, 212, 214)
inset(7, 18, 120, 16, '#8b8b8b')                       # search: paper field as in the radio window
pen.rectangle((8, 19, 125, 32), '#a09172')
pen.line((8, 32, 8, 19, 124, 19), '#e0ca9f')
pen.line((9, 32, 125, 32, 125, 19), '#544c3b')
pen.line((17, 28, 19, 30), '#3a3020', 2)               # magnifier
pen.ellipse((11, 22, 17, 28), '#d8ecec', '#3a3020')
pen.point([(13, 24), (14, 24), (13, 25)], '#ffffff')
inset(7, 37, 198, 154, BROWN)                          # song list
pen.line((8, 189, 8, 38, 203, 38), BROWN_DEEP)
for i in range(1, 8):
    y = 38+i*19-1
    pen.line((10, y, 202, y), (62, 55, 43))
    pen.line((10, y+1, 202, y+1), (94, 85, 68))

# ---- All / Mine switch ---------------------------------------------------------------------------
button(216, 0, 38, 16, 0)
button(216, 17, 38, 16, 1)
pen.rectangle((216, 34, 253, 49), INK)
pen.rectangle((217, 35, 252, 48), '#ae8248')
pen.rectangle((217, 35, 251, 47), BROWN_DEEP)
pen.rectangle((218, 36, 251, 47), '#3a3328')

# ---- entry button: records standing in a crate ---------------------------------------------------
SLEEVES = [('#e5554a', '#ffc563', '#6fd0e0'), ('#ff7a6e', '#ffe07a', '#9fe8f4'), ('#8a8a8a', '#a4a4a4', '#8a8a8a')]
for kind in range(3):
    x, y = kind*14, 216
    button(x, y, 14, 14, kind)
    wood, wood_dark = [('#d8b078', '#8c5a2c'), ('#f0cc90', '#9c662f'), ('#9c9c9c', '#5c5c5c')][kind]
    pen.rectangle((x+3, y+2, x+10, y+7), INK)
    for i, color in enumerate(SLEEVES[kind]):
        pen.line((x+4+i*2, y+3+(i == 1), x+4+i*2, y+7), color)
    pen.rectangle((x+9, y+4, x+10, y+7), INK)
    pen.rectangle((x+2, y+7, x+11, y+11), INK)
    pen.rectangle((x+3, y+8, x+10, y+8), wood)
    pen.rectangle((x+3, y+10, x+10, y+10), wood)
    pen.rectangle((x+3, y+9, x+10, y+9), wood_dark)

# ---- page arrows ---------------------------------------------------------------------------------
for side in range(2):
    for kind in range(3):
        x, y = 48+side*42+kind*14, 216
        button(x, y, 14, 14, kind)
        color, outline = BRASS[kind][3:]
        for off, c in [(1, outline), (0, color)]:
            for i in range(4):
                px = x+5+i if side == 0 else x+8-i
                pen.line((px, y+6-i+off, px, y+6+i+off), c)

# ---- source icons 12x12 --------------------------------------------------------------------------
x, y = 136, 216                                        # YouTube: red plate, play triangle
pen.rectangle((x+1, y+2, x+10, y+9), INK)
pen.rectangle((x, y+3, x+11, y+8), INK)
pen.rectangle((x+1, y+3, x+10, y+8), '#e5352b')
pen.line((x+2, y+3, x+9, y+3), '#ff8a7e')
pen.line((x+2, y+8, x+9, y+8), '#9c1f1a')
for i, h in enumerate([4, 2]):
    pen.line((x+5+i, y+4+i, x+5+i, y+7-i), '#ffffff')
pen.line((x+4, y+4, x+4, y+7), '#ffffff')
x = 148                                                # Bilibili: television with two aerials
pen.line((x+3, y, x+5, y+2), '#7fdcf5')
pen.line((x+8, y, x+6, y+2), '#7fdcf5')
pen.rectangle((x+1, y+2, x+10, y+10), INK)
pen.rectangle((x, y+3, x+11, y+9), INK)
pen.rectangle((x+1, y+3, x+10, y+9), '#2fa8d8')
pen.line((x+1, y+3, x+10, y+3), '#a8ecff')
pen.rectangle((x+2, y+4, x+9, y+8), '#eafaff')
pen.line((x+4, y+5, x+4, y+6), INK)
pen.line((x+7, y+5, x+7, y+6), INK)
pen.line((x+5, y+8, x+6, y+8), INK)
x = 160                                                # uploaded file: sheet with a note
pen.rectangle((x+1, y, x+10, y+11), INK)
pen.rectangle((x+2, y+1, x+9, y+10), '#f3ead2')
pen.line((x+2, y+10, x+9, y+10), '#b8a67c')
pen.rectangle((x+8, y, x+10, y+2), CLEAR := (0, 0, 0, 0))
pen.line((x+7, y, x+10, y+3), INK)
pen.point([(x+8, y+2), (x+7, y+2), (x+7, y+1), (x+8, y+3)], '#b8a67c')
pen.line((x+6, y+3, x+6, y+7), '#a8541c')
pen.point([(x+7, y+4), (x+7, y+5)], '#a8541c')
pen.rectangle((x+4, y+7, x+5, y+8), '#a8541c')
pen.point((x+6, y+7), '#a8541c')

sheet.save(OUT / 'library.png')
s = Image.new('RGBA', (172, 34), '#c6c6c6')
s.alpha_composite(sheet.crop((0, 214, 172, 232)))
for i in range(3):
    s.alpha_composite(sheet.crop((216, i*17, 254, i*17+16)), (i*42, 18))
s.resize((172*6, 34*6), Image.Resampling.NEAREST).save(PREVIEW / 'sprites_x6.png')
