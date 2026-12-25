"""Mock of the Sources page at 2x in all languages with the real 1.20.1 fonts, plus a text width check.

Run: python docs/art/phase21/gen_preview.py <1.20.1 client.jar> <unifont zip or -> (Pillow). Coordinates mirror ToolsScreen.java.
"""
import json
import re
import sys
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile
from PIL import Image

HERE = Path(__file__).resolve().parent
ASSETS = HERE.parents[2] / 'etched_plus/mod/src/main/resources/assets/etched_plus'
GUI = ASSETS / 'textures/gui'
jar = ZipFile(sys.argv[1])
ascii_png = Image.open(BytesIO(jar.read('assets/minecraft/textures/font/ascii.png'))).convert('RGBA')
hexes = {}
if sys.argv[2] != '-':
    with ZipFile(sys.argv[2]) as z:
        for n in z.namelist():
            if n.endswith('.hex'):
                for row in z.read(n).decode().splitlines():
                    k, v = row.split(':')
                    hexes[int(k, 16)] = v
SCALE = 2


def glyph(c):
    """2x mask and advance in GUI pixels."""
    o = ord(c)
    if c == ' ':
        return None, 4
    if o < 128:
        im = ascii_png.crop((o % 16*8, o//16*8, o % 16*8+8, o//16*8+8)).getchannel('A')
        box = im.getbbox()
        return im.resize((16, 16), 0), (box[2] if box else 0)+1
    v = hexes.get(o)
    if not v:
        return None, 9
    w = len(v)//4
    im = Image.new('L', (w, 16))
    for y in range(16):
        bits = int(v[y*w//4:(y+1)*w//4], 16)
        for x in range(w):
            if bits >> (w-1-x) & 1:
                im.putpixel((x, y), 255)
    box = im.getbbox()
    if w == 16 and 0x3000 <= o < 0xa000 or 0xff00 <= o < 0xff61:
        return im, 9
    return im.crop((box[0], 0, box[2], 16)), (box[2]-box[0])//2+1


def width(s):
    return sum(glyph(c)[1] for c in s)


def text(im, s, x, y, color, shadow):
    if shadow:
        text(im, s, x+.5 if ord(max(s)) > 127 else x+1, y+.5 if ord(max(s)) > 127 else y+1, tuple(c//4 for c in color), False)
    for c in s:
        m, a = glyph(c)
        if m:
            im.paste(color, (int(x*SCALE), int(y*SCALE)), m)
        x += a


def wrap(s, w):
    out = []
    for part in s.split('\n'):
        cur = ''
        for word in re.findall(r'[^ ]+ ?|[ ]', part) if part.isascii() else list(part):
            if width((cur+word).rstrip()) > w and cur:
                out.append(cur.rstrip())
                cur = ''
            cur += word
        out.append(cur.rstrip())
    return out


src = Image.open(GUI / 'sources.png').convert('RGBA')
tools = Image.open(GUI / 'tools.png').convert('RGBA')
bad = []


def fit(lang, what, s, room):
    if width(s) > room:
        bad.append(f'{lang} {what}: {width(s)}>{room} {s}')


def cut(s, room):
    if width(s) <= room:
        return s
    while width(s) > room-width('…'):
        s = s[:-1]
    return s+'…'


def page(lang, mode):
    raw = json.loads((ASSETS / f'lang/{lang}.json').read_text(encoding='utf-8'))
    t = lambda k, *a: raw['etched_plus.sources.ui.'+k].replace('%s', '{}').format(*a)
    ui = lambda k: raw['etched_plus.tools.ui.'+k]
    im = Image.new('RGBA', (184*SCALE, 174*SCALE), '#3a3a3a')

    def blit(sheet, x, y, u, v, w, h):
        im.alpha_composite(sheet.crop((u, v, u+w, v+h)).resize((w*SCALE, h*SCALE), 0), (x*SCALE, y*SCALE))
    L, T = 4, 20
    blit(src, L, T, 0, 0, 176, 150)
    blit(src, L+4, T-14, 176, 20, 80, 14)
    blit(src, L+86, T-16, 176, 0, 80, 19)
    for x, y, k, c in [(4, -10, 'tab.tools', (48,)*3), (86, -11, 'tab.sources', (64,)*3)]:
        fit(lang, k, t(k), 72)
        text(im, t(k), L+x+(80-width(t(k)))//2, T+y, c, False)
    text(im, t('title'), L+8, T+6, (64,)*3, False)
    blit(tools, L+160, T+4, 42, 152, 12, 12)
    if mode == 'old':
        lines = wrap(t('server_old'), 152)
        y = T+68-len(lines)*5
        blit(tools, L+84, y-13, 32, 176, 9, 9)
        for s in lines:
            text(im, s, L+(176-width(s))//2, y, (0x8b, 0x2a, 0x20), False)
            y += 10
    else:
        blit(src, L+7, T+17, 0, 152, 162, 42)
        blit(src, L+7, T+60, 0, 152, 162, 42)
        rows = [('youtube', 0, 17, 1, 'backup_only', 1, 'network'), ('youtube_relay', 1, 38, 1, 'checking', 5, ''),
                ('bilibili', 0, 60, 1, 'ok', 0, ''), ('bilibili_direct', 1, 81, 1, 'down', 2, 'refused')]
        if mode == 'locked':
            rows = [('youtube', 0, 17, 0, 'disabled', 4, ''), ('youtube_relay', 1, 38, 1, 'parent_off', 4, ''),
                    ('bilibili', 0, 60, 1, 'unknown', 3, ''), ('bilibili_direct', 1, 81, 0, 'disabled', 4, '')]
        colors = {'ok': (159, 255, 197), 'backup_only': (255, 224, 122), 'down': (255, 144, 144), 'checking': (255, 225, 175)}
        for name, child, y, on, state, light, why in rows:
            x = L+7+(17 if child else 4)
            y += T
            room = L+7+158-(x+15)
            blit(src, x, y+5, ((4 if mode == 'locked' else 0)+on)*12, 196, 11, 11)
            fit(lang, name, t('name.'+name), room)
            dim = state in ('disabled', 'parent_off')
            text(im, t('name.'+name), x+15, y+2, (0xb8, 0xab, 0x90) if dim else (255,)*3, True)
            blit(src, x+15, y+12, light*8, 208, 7, 7)
            s = t('state.'+state, t('name.youtube')) if state == 'parent_off' else t('state.'+state)
            fit(lang, state, s, room-10)
            if why:
                s = t('line', s, raw.get('etched_plus.sources.reason.'+why, why))
            if width(s) > room-10:
                s = t('state.'+state) if state == 'backup_only' else raw.get('etched_plus.sources.reason.'+why, why)
            text(im, cut(s, room-10), x+25, y+11, colors.get(state, (200,)*3), True)
        for k, v in raw.items():
            if '.sources.reason.' in k:
                fit(lang, k, v, 120)  # the game shows the bare reason when "state: reason" is too wide
        for s in [t('state.parent_off', t('name.bilibili')), t('state.unknown')]:
            fit(lang, 'state', s, 120)
        for note in [t('note'), t('ignored'), ui('no_permission'), ui('waiting')]:
            if len(wrap(note, 160)) > 2:
                bad.append(f'{lang} note {wrap(note, 160)}')
        for i, s in enumerate(wrap(ui('no_permission') if mode == 'locked' else t('note'), 160)):
            text(im, s, L+8, T+104+i*10, (64,)*3, False)
    for x, s, off in [(8, t('recheck'), mode != 'on'), (89, ui('back'), False)]:
        fit(lang, 'button', s, 75)
        im.paste('#000000', ((L+x)*2, (T+129)*2, (L+x+79)*2, (T+145)*2))
        im.paste('#3c3c3c' if off else '#707070', ((L+x+1)*2, (T+130)*2, (L+x+78)*2, (T+144)*2))
        text(im, s, L+x+(79-width(s))//2, T+133, (160,)*3 if off else (255,)*3, True)
    return im


board = Image.new('RGBA', (184*3*SCALE, 174*3*SCALE))
for i, lang in enumerate(['en_us', 'zh_tw', 'zh_cn']):
    for j, mode in enumerate(['on', 'locked', 'old']):
        board.paste(page(lang, mode), (j*184*SCALE, i*174*SCALE))
board.save(HERE / 'previews/sources_page.png')
print('\n'.join(bad) or 'all text fits')
