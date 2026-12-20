# Pixel-art mod logo built on the vanilla 1.20.1 music disc sprite.
# usage: python gen_icon.py <music_disc_13.png> <out.png> [cover]
#   default: 256x256 mod logo; "cover": 1440x900 (16:10) MC百科 cover, full bleed
import sys, random
from PIL import Image

src = Image.open(sys.argv[1]).convert("RGBA")
COVER = len(sys.argv) > 3 and sys.argv[3] == "cover"
if COVER:
    W, H, S, BORDER = 24, 15, 60, 0
    DX, DY, PX, PY = 4, 1, 17, 1
else:
    W, H, S, BORDER = 20, 20, 12, 8
    DX, DY, PX, PY = 2, 4, 13, 1
random.seed(1728)

# background: textured tan with vignette
tans = [(184,134,78),(176,127,72),(168,120,67),(190,141,84),(172,124,70)]
bg = Image.new("RGB", (W, H))
for y in range(H):
    for x in range(W):
        r, g, b = random.choice(tans)
        d = max(abs(x-(W-1)/2)/((W-1)/2), abs(y-(H-1)/2)/((H-1)/2))
        k = 1.0 - 0.22 * max(0.0, d - 0.55) / 0.45
        bg.putpixel((x, y), (int(r*k), int(g*k), int(b*k)))

# drop shadow
for y in range(16):
    for x in range(16):
        if src.getpixel((x, y))[3]:
            for sx, sy, f in ((1, 1, 0.62), (2, 2, 0.78)):
                px, py = x+DX+sx, y+DY+sy
                if 0 <= px < W and 0 <= py < H:
                    r, g, b = bg.getpixel((px, py))
                    bg.putpixel((px, py), (int(r*f), int(g*f), int(b*f)))

# disc: recolour the label of disc 13 to gold
recolor = {(255,216,0): (226,170,44), (255,255,255): (255,228,128)}
for y in range(16):
    for x in range(16):
        p = src.getpixel((x, y))
        if p[3]:
            bg.putpixel((x+DX, y+DY), recolor.get(p[:3], p[:3]))

# plus sign (pseudo-3D: highlight / face / side / shadow)
cells = [(2,0),(3,0),(2,1),(3,1),(0,2),(1,2),(2,2),(3,2),(4,2),(5,2),
         (0,3),(1,3),(2,3),(3,3),(4,3),(5,3),(2,4),(3,4),(2,5),(3,5)]
cs = set(cells)
for x, y in cells:                      # dark outline (orthogonal) + 1px drop shadow
    for ox, oy in ((-1,0),(1,0),(0,-1),(0,1),(1,1),(0,2),(1,2)):
        q = (x+ox, y+oy)
        if q in cs: continue
        px, py = PX+q[0], PY+q[1]
        if not (0 <= px < W and 0 <= py < H): continue
        if (ox, oy) in ((-1,0),(1,0),(0,-1),(0,1)):
            bg.putpixel((px, py), (74,46,16))
        elif bg.getpixel((px, py)) != (74,46,16):
            r, g, b = bg.getpixel((px, py))
            bg.putpixel((px, py), (int(r*0.7), int(g*0.7), int(b*0.7)))
for x, y in cells:
    face = (238,182,48)
    if (x, y-1) not in cs:
        face = (255,224,112)
    elif (x, y+1) not in cs:
        face = (190,128,28)
    bg.putpixel((PX+x, PY+y), face)

big = bg.resize((W*S, H*S), Image.NEAREST)
out = Image.new("RGB", (W*S + 2*BORDER, H*S + 2*BORDER), (62,40,22))
out.paste(big, (BORDER, BORDER))
out.save(sys.argv[2], optimize=True)
