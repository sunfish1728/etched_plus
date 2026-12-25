"""Phase 21 sources atlas (256x256): page panel, group strips, page tabs, tick boxes, status lights.

Run: python docs/art/phase21/gen_sources.py  (Pillow). Writes textures/gui/sources.png and previews/sprites_x6.png.
Same frame, strip and LED drawing and the same palette as docs/art/phase19/gen_tools.py.
"""
from pathlib import Path
from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
OUT = ROOT / 'etched_plus/mod/src/main/resources/assets/etched_plus/textures/gui'
PREVIEW = HERE / 'previews'
PREVIEW.mkdir(exist_ok=True)

sheet = Image.new('RGBA', (256, 256))
pen = ImageDraw.Draw(sheet)
INK = '#28252a'
SHINE = '#fff3b8'
BROWN = (81, 73, 58)
BROWN_DEEP = (33, 29, 23)
CLEAR = (0, 0, 0, 0)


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


def strip(x, y, w, h):
    pen.rectangle((x, y, x+w-1, y+h-1), '#ffffff')
    pen.rectangle((x, y, x+w-2, y+h-2), '#373737')
    pen.rectangle((x+1, y+1, x+w-2, y+h-2), BROWN)
    pen.line((x+1, y+1, x+w-2, y+1), BROWN_DEEP)
    pen.line((x+1, y+1, x+1, y+h-2), BROWN_DEEP)


# ---- (0,0) page panel 176x150, no rows -----------------------------------------------------------
panel(0, 0, 176, 150)
pen.line((8, 125, 167, 125), '#a8a8a8')  # divider above the buttons
pen.line((8, 126, 167, 126), '#ffffff')

# ---- (0,152) group strip 162x42: parent row 21, child row 21, elbow joining them -----------------
strip(0, 152, 162, 42)
for off, color in [(1, BROWN_DEEP), (0, '#b8ab90')]:
    pen.line((9+off, 169+off, 9+off, 182+off, 14+off, 182+off), color)

# ---- (176,0) page tabs 80 wide: selected 19 high (covers the panel's top 3 px), idle and hover 16 -
def tab(x, y, h, face, light, dark):
    pen.rectangle((x+2, y, x+77, y+h-1), '#000000')
    pen.rectangle((x, y+2, x+79, y+h-1), '#000000')
    pen.point([(x+1, y+1), (x+78, y+1)], '#000000')
    pen.rectangle((x+1, y+2, x+78, y+h-1), face)
    pen.rectangle((x+2, y+1, x+77, y+h-1), face)
    pen.rectangle((x+1, y+2, x+2, y+h-1), light)
    pen.rectangle((x+2, y+1, x+76, y+2), light)
    pen.rectangle((x+77, y+3, x+78, y+h-1), dark)


tab(176, 0, 19, '#c6c6c6', '#ffffff', '#555555')
pen.point([(176, 17), (176, 18), (255, 17), (255, 18)], '#ffffff')  # blend into the panel highlight
pen.point((255, 16), '#000000')
tab(176, 20, 16, '#a0a0a0', '#d0d0d0', '#5a5a5a')
tab(176, 37, 16, '#c9b184', '#fff5ce', '#674325')

# ---- (0,196) tick boxes 11x11, index = ticked + 2*(0 normal, 1 hover, 2 locked) ------------------
BOX = [('#17130f', '#ead6ac', '#51493a'), ('#2c2118', '#fff5ce', '#ae8248'), ('#3f3a31', '#8a8272', '#5b5446')]
MARK = [('#ffc563', '#a8742a'), ('#fff3b8', '#ae8248'), ('#a39b8a', '#5b5446')]
for kind in range(3):
    for on in range(2):
        x = (kind*2+on)*12
        face, light, dark = BOX[kind]
        pen.rectangle((x, 196, x+10, 206), INK)
        pen.rectangle((x+1, 197, x+9, 205), dark)
        pen.line((x+1, 197, x+8, 197), light)
        pen.line((x+1, 197, x+1, 204), light)
        pen.rectangle((x+2, 198, x+8, 204), face)
        if on:
            top, low = MARK[kind]
            pen.line((x+3, 202, x+4, 203, x+8, 199), low)
            pen.line((x+3, 201, x+4, 202, x+8, 198), top)

# ---- (0,208) status lights 7x7; each state has its own mark, so colour is not the only cue -------
def led(x, face, light, dark, mark=(), mark_color=INK):
    y = 208
    pen.rectangle((x+1, y, x+5, y+6), INK)
    pen.rectangle((x, y+1, x+6, y+5), INK)
    pen.rectangle((x+1, y+1, x+5, y+5), face)
    pen.point([(x+1, y+5), (x+5, y+1), (x+5, y+5)], dark)
    pen.point([(x+1, y+1), (x+2, y+1), (x+1, y+2)], light)
    pen.point([(x+px, y+py) for px, py in mark], mark_color)


led(0, '#4fcf7f', '#c8ffd9', '#2b7a49', [(1, 3), (2, 4), (3, 3), (4, 2), (5, 1)], '#0f3d20')       # 0 ok: tick
led(8, '#ffd84a', '#fff3b8', '#a8742a', [(3, 1), (3, 2), (3, 3), (3, 5)], '#4a3208')               # 1 backup: !
led(16, '#e5554a', '#ffb3a8', '#8c2a24', [(2, 2), (4, 2), (3, 3), (2, 4), (4, 4)], '#ffffff')      # 2 down: x
led(24, '#8f8f8f', '#d4d4d4', '#555555', [(2, 3), (3, 3), (4, 3)], '#2e2e2e')                      # 3 unknown: dash
led(32, '#4a4a4a', '#5c5c5c', '#383838', [(1, 5), (2, 4), (3, 3), (4, 2), (5, 1)], '#9a9a9a')      # 4 off: slash
RING = [(3, 1), (5, 1), (5, 3), (5, 5), (3, 5), (1, 5), (1, 3), (1, 1)]
for f in range(8):                                                                                 # 5..12 checking: spinner
    x = 40+f*8
    led(x, '#3a363d', '#3a363d', '#3a363d')
    for back, color in [(2, '#8a5a1c'), (1, '#e09a3a'), (0, SHINE)]:
        px, py = RING[(f-back) % 8]
        pen.point((x+px, 208+py), color)

sheet.save(OUT / 'sources.png')
sheet.crop((0, 150, 170, 218)).resize((1020, 408), Image.Resampling.NEAREST).save(PREVIEW / 'sprites_x6.png')
