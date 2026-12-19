# Generates all Phase 6 etching art for Etched Plus.
# Run:  python gen_etching.py      (needs Pillow; reads ../../../research/etched-3.0.4.jar for previews)
# Outputs (relative to this folder, same names as the asset contract):
#   textures/gui/etching.png, textures/etching/{groove,arm,spark}.png, textures/etching/disc_top.png (optional extra),
#   etching_anim/etch.json, previews/*.png, previews/storyboard.png, previews/etch_preview.gif, geometry.txt
import io, json, math, os, zipfile
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
JAR = os.path.normpath(os.path.join(HERE, '..', '..', '..', 'research', 'etched-3.0.4.jar'))
def out(*p):
    path = os.path.join(HERE, *p); os.makedirs(os.path.dirname(path), exist_ok=True); return path
def c(h, a=255):
    h = h.lstrip('#'); return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), a)

# ---------------------------------------------------------------- palette (Etched GUI)
TAN, TAN_HI, TAN_SH = c('A09172'), c('E0CA9F'), c('544C3B')
PINK, PINK_HI, PINK_SH = c('B688AE'), c('FAB9EF'), c('654C61')
DIS, DIS_HI, DIS_SH = c('51493A'), c('211D17'), c('6B614C')   # sunken: top-left dark, bottom-right light
INK, INK_HOVER, INK_DIS = c('29251C'), c('3A2638'), c('6D634D')
RED, RED_HI = c('AE1E1E'), c('E05050')
GREEN, GREEN_HI, GREEN_SH = c('4C8A2C'), c('86C95A'), c('2B5218')
VINYL = [c('212121'), c('2F2F2F'), c('404040'), c('626262'), c('9D9D9D')]

# ================================================================ 1. GUI sheet 128x128
gui = Image.new('RGBA', (128, 128), (0, 0, 0, 0))
P = gui.putpixel

BTN = {  # light edge, fill, dark edge, ink, ink-accent
    'normal':   (TAN_HI, TAN, TAN_SH, INK, TAN_HI),
    'hover':    (PINK_HI, PINK, PINK_SH, INK_HOVER, PINK_HI),
    'disabled': (DIS_HI, DIS, DIS_SH, INK_DIS, DIS),
}
# icon (13x13 area at x 2..14): vinyl ring + groove + centre, tonearm from a pivot at the top-right
def btn_icon_pixels():
    # concentric vinyl (outline ring + inner ring + spindle) and a burin/needle coming in from the top-right
    ink, cut, tip = set(), set(), set()
    cx, cy = 6.0, 8.0
    for y in range(14):
        for x in range(14):
            d = math.hypot(x + 0.5 - cx, y + 0.5 - cy)
            if 4.7 <= d <= 5.9 or 2.0 <= d <= 3.0 or d <= 0.75: ink.add((x, y))
    needle = set()
    for y in range(14):
        for x in range(14):
            px, py = x + 0.5, y + 0.5
            # distance to segment (13.2,0.3)->(9.6,3.9)
            ax, ay, bx, by = 13.2, 0.3, 9.4, 4.1
            vx, vy = bx - ax, by - ay
            u = max(0, min(1, ((px - ax) * vx + (py - ay) * vy) / (vx * vx + vy * vy)))
            if math.hypot(px - (ax + u * vx), py - (ay + u * vy)) <= 0.95: needle.add((x, y))
    for (x, y) in list(needle):
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                ink.discard((x + dx, y + dy))
    ink |= needle
    tip.add((8, 4)); ink.discard((8, 4))
    tip |= {(9, 6), (7, 3)}           # tiny sparks beside the tip
    for p in tip: ink.discard(p)
    return ink, cut, tip
def draw_button(oy, st):
    hi, fill, sh, ink, acc = BTN[st]
    W, H = 48, 18
    for y in range(H):
        for x in range(W):
            if y == 0 or x == 0: col = hi
            elif y == H - 1 or x == W - 1: col = sh
            else: col = fill
            P((x, oy + y), col)
    P((W - 1, oy), fill); P((0, oy + H - 1), fill)
    ox, iy = 2, 2
    
    inkp, cutp, tipp = btn_icon_pixels()
    for (x, y) in cutp: P((ox + x, oy + iy + y), fill)
    for (x, y) in inkp: P((ox + x, oy + iy + y), ink)
    for (x, y) in tipp: P((ox + x, oy + iy + y), acc)
for i, st in enumerate(['normal', 'hover', 'disabled']):
    draw_button(18 * i, st)

# spinning disc icon, 8 frames, 45 deg steps (clockwise as seen on screen)
def disc_icon(theta_deg):
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    th = math.radians(theta_deg)
    for y in range(16):
        for x in range(16):
            dx, dy = x + 0.5 - 8, y + 0.5 - 8
            d = math.hypot(dx, dy)
            if d > 7.3: continue
            a = math.atan2(dy, dx)
            diff = abs((a - th + math.pi) % (2 * math.pi) - math.pi)
            if d <= 0.8: col = c('211D17')                    # spindle hole
            elif d <= 2.7:                                     # label
                col = PINK
                ld = math.hypot(dx - 1.6 * math.cos(th + math.pi), dy - 1.6 * math.sin(th + math.pi))
                if ld < 0.9: col = PINK_HI                     # rotating label dot
                elif d > 2.0: col = PINK_SH
            elif d > 6.5: col = VINYL[2]                       # rim
            else:
                col = VINYL[1] if int(d * 1.6) % 2 else VINYL[0]   # grooves
                if diff < math.radians(24) and d > 3.2: col = VINYL[4] if d < 5.6 else VINYL[3]  # sheen streak
            im.putpixel((x, y), col)
    return im
frames = [(48, 0), (64, 0), (80, 0), (96, 0), (48, 16), (64, 16), (80, 16), (96, 16)]
for k, pos in enumerate(frames):
    gui.alpha_composite(disc_icon(-90 + 45 * k), pos)

# status icons 9x9
def stamp(rows, ox, oy, cmap):
    for r, row in enumerate(rows):
        for i, ch in enumerate(row):
            if ch in cmap: P((ox + i, oy + r), cmap[ch])
stamp([".........",
       ".......hh",
       "......h#s",
       "hh...h#s.",
       "#sh.h#s..",
       ".s#h#s...",
       "..s#s....",
       "...s.....",
       "........."], 0, 56, {'#': GREEN, 'h': GREEN_HI, 's': GREEN_SH})
stamp([".........",
       ".hh...hh.",
       ".h##.h##.",
       "..####s..",
       "...##s...",
       "..h###s..",
       ".h#s..##.",
       ".##....#.",
       "........."], 9, 56, {'#': RED, 'h': RED_HI, 's': c('6E1010')})
stamp(["..ddddd..",
       ".dllllld.",
       "dlllhllld",
       "dlllhllld",
       "dlllhhhld",
       "dllllllld",
       "dllllllld",
       ".dllllld.",
       "..ddddd.."], 18, 56, {'d': TAN_SH, 'l': TAN_HI, 'h': INK})
stamp(["...###...",
       "...###...",
       "...###...",
       ".#######.",
       "..#####..",
       "...###...",
       "....#....",
       "t.......t",
       "ttttttttt"], 27, 56, {'#': INK, 't': TAN_SH})

# info card 32x32 9-slice source with 4 px borders
CX, CY = 0, 72
for y in range(32):
    for x in range(32):
        e = min(x, y, 31 - x, 31 - y)
        if e == 0:   col = TAN_HI if (x == 0 or y == 0) and not (x == 31 or y == 31) else TAN_SH
        elif e == 1: col = TAN
        elif e == 2: col = TAN
        elif e == 3: col = TAN_SH if (x == 3 or y == 3) and not (x == 28 or y == 28) else TAN_HI  # sunken inner frame
        else:        col = c('B5A27D')                                                     # inner paper
        P((CX + x, CY + y), col)
P((CX + 31, CY), TAN); P((CX, CY + 31), TAN)
P((CX + 28, CY + 3), TAN); P((CX + 3, CY + 28), TAN)
gui.save(out('textures', 'gui', 'etching.png'))

# ================================================================ 2. groove 64x64
R_OUT_N, R_IN_N = 0.92, 0.40          # normalised (r / 32) outer & inner groove edge
N_RINGS = 7
groove = Image.new('RGBA', (64, 64), (0, 0, 0, 0))
ring_r = [R_IN_N * 32 + 1.0 + k * ((R_OUT_N - R_IN_N) * 32 - 2.0) / (N_RINGS - 1) for k in range(N_RINGS)]
SS = 4
for y in range(64):
    for x in range(64):
        acc_a = 0.0; acc_v = 0.0
        for sy in range(SS):
            for sx in range(SS):
                d = math.hypot(x + (sx + 0.5) / SS - 32, y + (sy + 0.5) / SS - 32)
                if d < R_IN_N * 32 or d > R_OUT_N * 32: continue
                a, v = 0.22, 0.55                       # faint cut band between rings
                for k, rr in enumerate(ring_r):
                    t = abs(d - rr)
                    if t < 0.75:
                        a = max(a, 0.95); v = 1.0 if k % 2 == 0 else 0.85
                    elif t < 1.1:
                        a = max(a, 0.45); v = max(v, 0.7)
                acc_a += a; acc_v += v * a
        if acc_a > 0:
            A = acc_a / (SS * SS); V = acc_v / acc_a
            groove.putpixel((x, y), (int(255 * V),) * 3 + (int(255 * A),))
groove.save(out('textures', 'etching', 'groove.png'))

# optional extra: top-down blank disc 32x32 (grayscale, tint with disc colour like Etched does)
disc_top = Image.new('RGBA', (32, 32), (0, 0, 0, 0))
for y in range(32):
    for x in range(32):
        d = math.hypot(x + 0.5 - 16, y + 0.5 - 16)
        if d > 15.9: continue
        if d <= 1.4: continue                                # spindle hole (transparent)
        if d > 15.0: col = c('626262')
        elif d > 14.2: col = c('9D9D9D')
        elif d < 2.4: col = c('9D9D9D')
        else:
            col = c('D9D9D9')
            if (x + 0.5 - 16) < -(y + 0.5 - 16) * 0.2 - 6 and 6 < d < 13: col = c('E8E8E8')
        disc_top.putpixel((x, y), col)
disc_top.save(out('textures', 'etching', 'disc_top.png'))

# ================================================================ 3. arm 16x16, pivot at (0,8), tip at texel x=14.5
arm = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
A = arm.putpixel
WOOD = [c('B5732F'), c('90581F'), c('6D4218'), c('4D2E11')]
METAL = [c('F0F0F0'), c('C6C6C6'), c('8B8B8B'), c('555555')]
for y in range(16):                    # half hub (pivot cap), centred on the left edge
    for x in range(4):
        d = math.hypot(x + 0.5, y + 0.5 - 8)
        if d <= 3.2:
            A((x, y), WOOD[2] if d > 2.3 else (WOOD[0] if y < 8 else WOOD[1]))
A((0, 7), METAL[1]); A((0, 8), METAL[2])   # pivot pin
for x in range(3, 11):                 # tube
    A((x, 7), METAL[1] if x % 4 else METAL[0])
    A((x, 8), METAL[2])
A((3, 6), WOOD[3]); A((3, 9), WOOD[3])
head = ["hhh",
        "hHm",
        "mMm",
        "sss"]
for r, row in enumerate(head):
    for i, ch in enumerate(row):
        A((11 + i, 6 + r), {'h': WOOD[0], 'H': c('D08A3E'), 'm': WOOD[1], 'M': WOOD[1], 's': WOOD[2]}[ch])
A((14, 7), c('C6C6C6')); A((14, 8), c('FFFFFF'))   # needle tip (x 14..15 -> centre 14.5)
A((15, 8), c('FFE7A0', 170))
arm.save(out('textures', 'etching', 'arm.png'))

# ================================================================ 4. spark 32x8 (4 frames)
spark = Image.new('RGBA', (32, 8), (0, 0, 0, 0))
GOLD = [c('FFFFFF'), c('FFF4C8'), c('FFD66B'), c('F0A030'), c('B86A1E')]
def sp(f, x, y, col, a=255):
    spark.putpixel((f * 8 + x, y), col[:3] + (a,))
f0 = {(3, 3): 0, (4, 3): 0, (3, 4): 0, (4, 4): 0,
      (3, 2): 1, (4, 2): 1, (3, 5): 1, (4, 5): 1, (2, 3): 1, (2, 4): 1, (5, 3): 1, (5, 4): 1,
      (3, 1): 2, (4, 6): 2, (1, 4): 2, (6, 3): 2, (3, 0): 3, (4, 7): 3, (0, 4): 3, (7, 3): 3,
      (2, 2): 3, (5, 5): 3, (5, 2): 3, (2, 5): 3}
for (x, y), k in f0.items(): sp(0, x, y, GOLD[k], 255 if k < 3 else 200)
f1 = {(3, 3): 0, (4, 4): 1, (3, 4): 1, (4, 3): 1, (3, 2): 2, (4, 5): 2, (2, 4): 2, (5, 3): 2,
      (3, 1): 3, (4, 6): 3, (1, 4): 3, (6, 3): 3}
for (x, y), k in f1.items(): sp(1, x, y, GOLD[k], 255 if k < 3 else 170)
f2 = {(3, 3): 1, (4, 4): 2, (3, 4): 2, (4, 3): 2, (3, 2): 3, (5, 4): 3}
for (x, y), k in f2.items(): sp(2, x, y, GOLD[k], 230 if k < 3 else 140)
sp(3, 3, 4, GOLD[3], 200); sp(3, 4, 4, GOLD[4], 120); sp(3, 3, 3, GOLD[4], 110)
spark.save(out('textures', 'etching', 'spark.png'))

# ================================================================ 5. geometry + timeline
PIV = (3.0, 12.0)                       # block px (x, z), stylus rotation origin
CEN = (8.0, 8.0)
L = 7.25                                # pivot -> needle tip, block px (arm quad 8x8 px, tip at texel 14.5)
R_DISC = 5.0
R_OUT, R_IN = R_OUT_N * R_DISC, R_IN_N * R_DISC + 0.0   # 4.6 / 2.0 px
def rotY(vx, vz, deg):                  # Minecraft Axis.YP rotation (+Z towards +X)
    t = math.radians(deg)
    return (vx * math.cos(t) + vz * math.sin(t), -vx * math.sin(t) + vz * math.cos(t))
# model stylus plane x=4, z 7..14 ; its tip end (z=7) after -45 rotation about (3,12)
tx, tz = rotY(4 - 3, 7 - 12, -45); STY_TIP = (PIV[0] + tx, PIV[1] + tz)
bx, bz = rotY(4 - 3, 14 - 12, -45); STY_BACK = (PIV[0] + bx, PIV[1] + bz)
REST_PHI = math.degrees(math.atan2(STY_TIP[1] - PIV[1], STY_TIP[0] - PIV[0]))   # screen angle, z down
D_PC = math.hypot(CEN[0] - PIV[0], CEN[1] - PIV[1])
PHI_PC = math.degrees(math.atan2(CEN[1] - PIV[1], CEN[0] - PIV[0]))
def phi_for_r(r):    # arm screen angle (choose the +side: arm swings over the front edge)
    ca = (L * L + D_PC * D_PC - r * r) / (2 * L * D_PC)
    return PHI_PC + math.degrees(math.acos(max(-1, min(1, ca))))
def yaw_from_phi(phi): return REST_PHI - phi      # yaw relative to rest; + = Minecraft +Y rotation sense
def phi_from_yaw(yaw): return REST_PHI - yaw
def tip(phi, lift=0.0):
    l = L * math.cos(math.radians(lift))
    return (PIV[0] + l * math.cos(math.radians(phi)), PIV[1] + l * math.sin(math.radians(phi)))
PARK_PHI = 12.0
YAW_PARK = round(yaw_from_phi(PARK_PHI), 1)
YAW_OUT = round(yaw_from_phi(phi_for_r(R_OUT - 0.1)), 1)
YAW_IN = round(yaw_from_phi(phi_for_r(R_IN + 0.1)), 1)

T0, T1 = 1.0, 6.8                       # cutting window
LIFT = 16.0
cut_keys = []
n = 12
for k in range(n + 1):
    t = T0 + (T1 - T0) * k / n
    p = k / n
    r = (R_OUT - 0.1) - p * ((R_OUT - 0.1) - (R_IN + 0.1))
    cut_keys.append([round(t, 3), round(yaw_from_phi(phi_for_r(r)), 2), 'linear'])
cut_keys[0][2] = 'inout'
timeline = {
    "duration": 8.0,
    "disc_diameter_px": 10,
    "tracks": {
        "disc_drop_px": [[0.0, 7.0, "linear"], [0.3, 7.0, "linear"], [0.62, 0.0, "in"], [0.72, 0.7, "out"],
                          [0.81, 0.0, "in"], [0.87, 0.18, "out"], [0.93, 0.0, "in"],
                          [7.6, 0.0, "linear"], [7.72, 2.5, "out"], [8.0, 6.0, "out"]],
        "disc_rpm": [[0.0, 0.0, "linear"], [1.0, 0.0, "linear"], [1.8, 18.0, "in"], [2.8, 45.0, "out"],
                     [6.9, 45.0, "linear"], [7.5, 0.0, "out"]],
        "arm_yaw_deg": [[0.0, 0.0, "linear"], [0.1, 0.0, "linear"], [0.42, YAW_PARK, "inout"], [0.66, YAW_PARK, "linear"],
                        [0.9, YAW_OUT, "inout"]] + cut_keys[1:] + [
                        [7.05, YAW_IN, "linear"], [7.45, YAW_PARK, "inout"], [7.65, YAW_PARK, "linear"],
                        [7.95, 0.0, "inout"]],
        "arm_lift_deg": [[0.0, 0.0, "linear"], [0.15, LIFT, "out"], [0.86, LIFT, "linear"], [1.0, 0.0, "in"],
                         [7.0, 0.0, "linear"], [7.22, LIFT, "out"], [7.8, LIFT, "linear"], [8.0, 0.0, "in"]],
        "groove_progress": [[0.0, 0.0, "linear"], [1.0, 0.0, "linear"], [6.8, 1.0, "linear"]],
        "glow": [[0.0, 0.0, "linear"], [1.0, 0.0, "linear"], [1.3, 1.0, "out"]] +
                [[round(1.3 + 0.55 * k, 2), (0.7 if k % 2 else 1.0), "inout"] for k in range(1, 11)] +
                [[7.0, 0.75, "inout"], [7.45, 0.35, "out"], [7.6, 1.0, "out"], [8.0, 0.0, "in"]],
        "label_alpha": [[0.0, 0.0, "linear"], [5.8, 0.0, "linear"], [6.4, 1.0, "inout"]],
    },
    "events": [
        {"t": 0.0, "sound": "etched_plus:etching.start", "volume": 1.0, "pitch": 1.0},
        {"t": 0.62, "sound": "etched_plus:etching.start", "volume": 0.45, "pitch": 1.6},
        {"t": 1.0, "until": 1.2, "particles": "etch_spark", "rate_per_s": 40},
        {"t": 1.2, "until": 6.8, "particles": "etch_spark", "rate_per_s": 7},
        {"t": 1.0, "until": 6.8, "loop_sound": "etched_plus:etching.scratch", "volume": 0.6},
        {"t": 1.0, "until": 7.0, "preview_audio": True},
        {"t": 5.9, "sound": "etched_plus:etching.label", "volume": 0.9, "pitch": 1.0},
        {"t": 7.6, "sound": "etched_plus:etching.pop", "volume": 1.0, "pitch": 1.0},
        {"t": 7.6, "pop": True},
    ],
}
with open(out('etching_anim', 'etch.json'), 'w', encoding='utf-8') as f:
    tr = timeline['tracks']
    lines = ['{', '  "duration": 8.0,', '  "disc_diameter_px": 10,', '  "tracks": {']
    names = list(tr)
    for i, k in enumerate(names):
        keys = ', '.join(json.dumps(v) for v in tr[k])
        lines.append('    "%s": [%s]%s' % (k, keys, ',' if i < len(names) - 1 else ''))
    lines += ['  },', '  "events": [']
    for i, e in enumerate(timeline['events']):
        lines.append('    ' + json.dumps(e) + (',' if i < len(timeline['events']) - 1 else ''))
    lines += ['  ]', '}']
    f.write('\n'.join(lines) + '\n')
json.loads(open(out('etching_anim', 'etch.json'), encoding='utf-8').read())

with open(out('geometry.txt'), 'w', encoding='utf-8') as f:
    f.write("pivot P=(%.2f,%.2f)  disc centre C=(%.1f,%.1f)  |PC|=%.3f px  angle(PC)=%.2f deg (screen, z down)\n" % (PIV + CEN + (D_PC, PHI_PC)))
    f.write("model stylus after -45: back end (%.3f,%.3f) -> tip end (%.3f,%.3f); rest screen angle %.2f deg\n" % (STY_BACK + STY_TIP + (REST_PHI,)))
    f.write("arm length L=%.2f px; groove r_out=%.2f r_in=%.2f px (needle aims 0.1 px inside the band)\n" % (L, R_OUT, R_IN))
    for name, yaw in [('rest', 0.0), ('park', YAW_PARK), ('outer', YAW_OUT), ('inner', YAW_IN)]:
        t = tip(phi_from_yaw(yaw)); r = math.hypot(t[0] - CEN[0], t[1] - CEN[1])
        f.write("  %-5s yaw=%7.2f deg  tip=(%.2f,%.2f)  r=%.2f px\n" % (name, yaw, t[0], t[1], r))

# ================================================================ 6. previews
def upscale(im, s=8, bg=(198, 198, 198, 255)):
    b = Image.new('RGBA', im.size, bg); b.alpha_composite(im)
    return b.resize((im.size[0] * s, im.size[1] * s), Image.NEAREST)
upscale(gui, 4).save(out('previews', 'etching_gui_x4.png'))
upscale(gui.crop((0, 0, 112, 104)), 8).save(out('previews', 'etching_gui_x8.png'))
upscale(groove, 8, (40, 40, 40, 255)).save(out('previews', 'groove_x8.png'))
upscale(arm, 8, (47, 47, 47, 255)).save(out('previews', 'arm_x8.png'))
upscale(spark, 8, (33, 33, 33, 255)).save(out('previews', 'spark_x8.png'))
upscale(disc_top, 8, (47, 47, 47, 255)).save(out('previews', 'disc_top_x8.png'))

# ---- timeline evaluator (ease belongs to the key you are moving TOWARDS)
def ease(e, u):
    if e == 'step': return 0.0
    if e == 'in': return u * u
    if e == 'out': return 1 - (1 - u) * (1 - u)
    if e == 'inout': return u * u * (3 - 2 * u)
    return u
def sample(track, t):
    if t <= track[0][0]: return track[0][1]
    for a, b in zip(track, track[1:]):
        if t <= b[0]:
            u = (t - a[0]) / (b[0] - a[0]) if b[0] > a[0] else 1
            return a[1] + (b[1] - a[1]) * ease(b[2], u)
    return track[-1][1]
def disc_angle(t, dt=0.01):   # integrate rpm -> degrees (clockwise on screen)
    ang = 0.0; s = 0.0
    while s < t:
        ang += sample(tr['disc_rpm'], s) * 6.0 * dt; s += dt
    return ang

# ---- top-view renderer
z = zipfile.ZipFile(JAR)
top_tex = Image.open(io.BytesIO(z.read('assets/etched/textures/block/etching_table_top.png'))).convert('RGBA')
label_tex = Image.open(io.BytesIO(z.read('assets/etched/textures/item/music_label_top.png'))).convert('RGBA')
S = 24                                  # screen px per block px
def render(t, size=16 * S):
    img = Image.new('RGBA', (size, size), (58, 90, 58, 255))
    img.alpha_composite(top_tex.resize((size, size), Image.NEAREST))
    drop = sample(tr['disc_drop_px'], t)
    gp = sample(tr['groove_progress'], t); glow = sample(tr['glow'], t); la = sample(tr['label_alpha'], t)
    yaw = sample(tr['arm_yaw_deg'], t); lift = sample(tr['arm_lift_deg'], t)
    ang = disc_angle(t)
    # disc layer (10 px) built at hi-res then rotated
    D = 10 * S
    disc = disc_top.resize((D, D), Image.NEAREST)
    g = groove.resize((D, D), Image.NEAREST)
    # radial reveal mask
    rmin = (R_OUT_N - gp * (R_OUT_N - R_IN_N)) * D / 2
    mask = Image.new('L', (D, D), 0)
    if gp > 0:
        md = ImageDraw.Draw(mask); md.ellipse((0, 0, D - 1, D - 1), fill=255)
        md.ellipse((D / 2 - rmin, D / 2 - rmin, D / 2 + rmin, D / 2 + rmin), fill=0)
    ga = Image.eval(g.getchannel('A'), lambda v: v)
    from PIL import ImageChops
    ga = ImageChops.multiply(ga, mask)
    cut = Image.new('RGBA', (D, D), (70, 70, 70, 255)); cut.putalpha(ga)
    disc.alpha_composite(cut)
    if glow > 0:
        warm = Image.new('RGBA', (D, D), (255, 180, 80, 0))
        lum = ImageChops.multiply(g.convert('L'), ga)
        add = Image.merge('RGB', [Image.eval(lum, lambda v, k=k: int(v * k * glow * 0.55 / 255)) for k in (255, 180, 80)])
        base = disc.convert('RGB'); base = ImageChops.add(base, add)
        disc = Image.merge('RGBA', (*base.split(), disc.getchannel('A')))
    if la > 0:
        lab = Image.new('RGBA', (D, D), (0, 0, 0, 0)); ld = ImageDraw.Draw(lab)
        rr = 0.36 * D / 2
        ld.ellipse((D / 2 - rr, D / 2 - rr, D / 2 + rr, D / 2 + rr), fill=(182, 70, 70, int(255 * la)))
        ld.ellipse((D / 2 - rr * 0.55, D / 2 - rr * 0.2, D / 2 - rr * 0.1, D / 2 + rr * 0.25), fill=(240, 220, 160, int(255 * la)))
        hole = 1.4 / 16 * D
        ld.ellipse((D / 2 - hole, D / 2 - hole, D / 2 + hole, D / 2 + hole), fill=(0, 0, 0, 0))
        disc.alpha_composite(lab)
    disc = disc.rotate(-ang, resample=Image.BICUBIC)
    sc = 1.0 + drop * 0.03                 # fake perspective: closer = bigger
    Ds = int(D * sc)
    disc_s = disc.resize((Ds, Ds), Image.BICUBIC)
    cx, cy = CEN[0] * S, CEN[1] * S
    # shadow
    if drop > 0.05:
        sh = Image.new('RGBA', (size, size), (0, 0, 0, 0)); sd = ImageDraw.Draw(sh)
        a = int(110 * max(0.2, 1 - drop / 8))
        sd.ellipse((cx - D / 2 + 6, cy - D / 2 + 6, cx + D / 2 + 6, cy + D / 2 + 6), fill=(0, 0, 0, a))
        img.alpha_composite(sh)
    img.alpha_composite(disc_s, (int(cx - Ds / 2 - drop * S * 0.3), int(cy - Ds / 2 - drop * S * 0.3)))
    # arm
    phi = phi_from_yaw(yaw)
    lscale = math.cos(math.radians(lift))
    aw = int(8 * S * lscale); ah = 8 * S
    arm_img = arm.resize((16 * S // 2, 16 * S // 2), Image.NEAREST).resize((max(1, aw), ah), Image.NEAREST)
    big = Image.new('RGBA', (2 * aw + 2, ah), (0, 0, 0, 0)); big.alpha_composite(arm_img, (aw + 1, 0))
    if lift > 0.5:
        shadow = Image.new('RGBA', big.size, (0, 0, 0, 0))
        shadow.putalpha(Image.eval(big.getchannel('A'), lambda v: v * 90 // 255))
        shr = shadow.rotate(-phi, resample=Image.BICUBIC, expand=True)
        off = lift * 0.35 * S / 4
        img.alpha_composite(shr, (int(PIV[0] * S - shr.size[0] / 2 + off), int(PIV[1] * S - shr.size[1] / 2 + off)))
    br = big.rotate(-phi, resample=Image.NEAREST, expand=True)
    img.alpha_composite(br, (int(PIV[0] * S - br.size[0] / 2), int(PIV[1] * S - br.size[1] / 2)))
    # sparks at the tip while cutting
    if 1.0 <= t <= 6.8 and lift < 1:
        tp = tip(phi)
        import random
        rnd = random.Random(int(t * 100))
        for k in range(3):
            fr = spark.crop((8 * k, 0, 8 * k + 8, 8)).resize((S + 8, S + 8), Image.NEAREST)
            ox = tp[0] * S + rnd.uniform(-1, 1) * S * (k + 0.5) - fr.size[0] / 2
            oy = tp[1] * S + rnd.uniform(-1, 1) * S * (k + 0.5) - fr.size[1] / 2
            img.alpha_composite(fr, (int(ox), int(oy)))
    # model's static stylus (zero-width plane; shown as thin dashed line for reference)
    dd = ImageDraw.Draw(img)
    sx0, sz0 = STY_BACK[0] * S, STY_BACK[1] * S; sx1, sz1 = STY_TIP[0] * S, STY_TIP[1] * S
    for k in range(0, 20, 2):
        a0, a1 = k / 20, (k + 1) / 20
        dd.line((sx0 + (sx1 - sx0) * a0, sz0 + (sz1 - sz0) * a0, sx0 + (sx1 - sx0) * a1, sz0 + (sz1 - sz0) * a1), fill=(255, 255, 255, 70), width=2)
    return img

shots = [0.3, 1.0, 3.0, 5.0, 6.2, 7.6]
W = 16 * S
board = Image.new('RGBA', (3 * W + 40, 2 * (W + 30) + 20), (30, 30, 30, 255))
bd = ImageDraw.Draw(board)
for i, t in enumerate(shots):
    x = 10 + (i % 3) * (W + 10); y = 10 + (i // 3) * (W + 30)
    board.alpha_composite(render(t), (x, y))
    bd.text((x + 4, y + W + 6), "t=%.1fs  yaw=%.1f lift=%.0f groove=%.2f glow=%.2f label=%.2f drop=%.1f" % (
        t, sample(tr['arm_yaw_deg'], t), sample(tr['arm_lift_deg'], t), sample(tr['groove_progress'], t),
        sample(tr['glow'], t), sample(tr['label_alpha'], t), sample(tr['disc_drop_px'], t)), fill=(230, 230, 230, 255))
board.save(out('previews', 'storyboard.png'))

gif = [render(t / 15.0, 16 * 12 * 2).resize((256, 256), Image.BILINEAR).convert('P', palette=Image.ADAPTIVE) for t in range(0, 121)]
gif[0].save(out('previews', 'etch_preview.gif'), save_all=True, append_images=gif[1:], duration=67, loop=0)
print(open(out('geometry.txt'), encoding='utf-8').read())
