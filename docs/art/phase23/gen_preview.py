"""Mock of the song library and its entry buttons at 2x with the real 1.20.1 fonts, plus a text width check.

Run: python docs/art/phase23/gen_preview.py <1.20.1 client.jar> <unifont zip> <etched jar> [assets/etched_plus folder]
Coordinates mirror LibraryLayout.java, LibraryScreen.java, EtchLayout.java and RadioPanel.java.
"""
import json
import re
import sys
from io import BytesIO
from pathlib import Path
from zipfile import ZipFile
from PIL import Image

HERE = Path(__file__).resolve().parent
ASSETS = Path(sys.argv[4]) if len(sys.argv) > 4 else HERE.parents[2] / 'etched_plus/mod/src/main/resources/assets/etched_plus'
GUI = ASSETS / 'textures/gui'
ascii_png = Image.open(BytesIO(ZipFile(sys.argv[1]).read('assets/minecraft/textures/font/ascii.png'))).convert('RGBA')
hexes = {}
with ZipFile(sys.argv[2]) as z:
    for n in z.namelist():
        if n.endswith('.hex'):
            for r in z.read(n).decode().splitlines():
                k, v = r.split(':')
                hexes[int(k, 16)] = v
S = 2


def glyph(c):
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


def rgb(c):
    return (c >> 16, c >> 8 & 255, c & 255)


def text(im, s, x, y, color, shadow):
    if shadow:
        d = .5 if any(ord(c) > 127 for c in s) else 1
        text(im, s, x+d, y+d, color >> 2 & 0x3f3f3f, False)
    for c in s:
        m, a = glyph(c)
        if m:
            im.paste(rgb(color), (int(x*S), int(y*S)), m)
        x += a


def cut(s, room):
    if width(s) <= room:
        return s
    while width(s) > room-width('…'):
        s = s[:-1]
    return s+'…'


def wrap(s, w):
    out, cur = [], ''
    for word in re.findall(r'[^ ]+ ?', s) if s.isascii() else list(s):
        if width((cur+word).rstrip()) > w and cur:
            out.append(cur.rstrip())
            cur = ''
        cur += word
    return out+[cur.rstrip()]


sheets = {n: Image.open(GUI / f'{n}.png').convert('RGBA') for n in ['library', 'tools', 'sources', 'etching', 'radio_panel']}
bad = []


def fit(lang, what, s, room):
    if width(s) > room:
        bad.append(f'{lang} {what}: {width(s)}>{room} {s}')


SONGS = [('Never Gonna Give You Up (Official Video) 4K Remaster', 'Rick Astley', '3:33', 0), ('千本桜 feat.初音ミク', '黒うさP', '4:04', 0),
         ('【鋼琴】月光奏鳴曲 第三樂章 完整版 超高難度現場演奏', '小明的鋼琴教室', '7:12', 1), ('night drive', 'Unknown', '2:58', 2),
         ('Sweden', 'C418', '3:35', 0), ('夜航星', '不才', '4:51', 1), ('Long mix for building', 'someone', '1:02:03', 0),
         ('voice memo 14', 'Unknown', '--:--', 2)]


def page(lang, mode):
    raw = json.loads((ASSETS / f'lang/{lang}.json').read_text(encoding='utf-8'))
    ui = lambda k, *a: raw['etched_plus.library.ui.'+k].replace('%s', '{}').format(*a)
    im = Image.new('RGBA', (220*S, 222*S), '#3a3a3a')

    def blit(sheet, x, y, u, v, w, h):
        im.alpha_composite(sheets[sheet].crop((u, v, u+w, v+h)).resize((w*S, h*S), 0), (int(x*S), int(y*S)))

    def fill(x, y, x2, y2, c):
        im.alpha_composite(Image.new('RGBA', ((x2-x)*S, (y2-y)*S), c), (x*S, y*S))
    L = T = 4
    blit('library', L, T, 0, 0, 212, 214)
    text(im, ui('title'), L+8, T+6, 0x404040, False)
    blit('tools', L+196, T+4, 42, 152, 12, 12)
    fit(lang, 'hint', ui('search.hint'), 95)
    query = 'zzz' if mode == 'no_match' else ''
    text(im, query or ui('search.hint'), L+22+(0 if query else 6), T+22, 0xffffff if query else 0x54482f, bool(query))
    if not query:
        text(im, '_', L+22, T+22, 0xffffff, True)
    for x, k, on in [(129, 'scope.all', True), (167, 'scope.mine', False)]:
        blit('library', L+x, T+18, 216, 34 if on else 0, 38, 16)
        fit(lang, k, ui(k), 32)
        text(im, ui(k), L+x+(38-width(ui(k)))//2, T+22, 0xffc563 if on else 0xffffff, True)
    if mode in ('rows', 'loading'):
        for i, (name, artist, time, kind) in enumerate(SONGS):
            x, y = L+8, T+38+i*19
            lit = mode == 'rows' and i == 1
            if lit:
                fill(x+1, y+1, x+196, y+18, (255, 255, 255, 0x28))
                fill(x+1, y+1, x+2, y+18, '#ffc563')
            blit('library', x+4, y+3, 136+kind*12, 216, 12, 12)
            right = x+192-width(time)
            text(im, time, right, y+1, 0xb8ab90, False)
            text(im, cut(name, right-5-(x+20)), x+20, y+1, 0xffe7a8 if lit else 0xffffff, True)
            text(im, cut(artist, 172), x+20, y+9, 0xb8ab90, False)
        if mode == 'loading':
            fill(L+8, T+38, L+204, T+190, (0x51, 0x49, 0x38, 0xa0))
    else:
        fill(L+9, T+39, L+204, T+190, '#51493a')
        error = mode in ('failed', 'old')
        lines = wrap(ui('view.'+mode), 174)
        y = T+37+(84 if mode == 'failed' else 83)-len(lines)*10
        if error:
            blit('tools', L+102, y-13, 32, 176, 9, 9)
        for s in lines:
            text(im, s, L+106-width(s)//2, y, 0xff9090 if error else 0xffe1af, True)
            y += 10
        if mode == 'failed':
            fit(lang, 'retry', ui('retry'), 76)
            fill(L+66, T+131, L+146, T+149, '#000000')
            fill(L+67, T+132, L+145, T+148, '#707070')
            text(im, ui('retry'), L+106-width(ui('retry'))//2, T+136, 0xffffff, True)
    x = L+8
    if mode == 'loading':
        blit('sources', x, T+198, 40, 208, 7, 7)
        x += 10
    s = ui('loading') if mode == 'loading' else ui('count', 95 if mode == 'rows' else 0) if mode in ('rows', 'no_match', 'empty') else ''
    fit(lang, 'count', ui('count', 12345), 98)
    text(im, s, x, T+198, 0x404040, False)
    rows = mode in ('rows', 'loading')
    blit('library', L+118, T+195, 48+(0 if rows else 28), 216, 14, 14)
    blit('library', L+191, T+195, 90+(14 if rows else 28), 216, 14, 14)
    if rows:
        text(im, '3 / 12', L+133+(57-width('3 / 12'))//2, T+198, 0x404040, False)
    return im


def entries(lang):
    """Title rows of both windows with the new button."""
    raw = json.loads((ASSETS / f'lang/{lang}.json').read_text(encoding='utf-8'))
    im = Image.new('RGBA', (220*S, 222*S), '#3a3a3a')
    table = Image.open(BytesIO(ZipFile(sys.argv[3]).read('assets/etched/textures/gui/container/etching_table.png'))).convert('RGBA')

    def blit(sheet, x, y, u, v, w, h):
        im.alpha_composite(sheet.crop((u, v, u+w, v+h)).resize((w*S, h*S), 0), (x*S, y*S))
    title = {'en_us': ('Etching Table', 'Radio'), 'zh_tw': ('蝕刻台', '收音機'), 'zh_cn': ('蚀刻台', '收音机')}[lang]
    L, T = 22, 4
    blit(table, L, T, 0, 0, 176, 100)
    text(im, title[0], L+8, T+6, 0x404040, False)
    blit(sheets['etching'], L+149, T+22, 56, 0, 16, 16)
    blit(sheets['etching'], L+80, T+42, 0, 0, 54, 18)
    R = 120
    blit(sheets['radio_panel'], L, R, 0, 0, 176, 56)
    blit(sheets['radio_panel'], L+8, R+18, 0, 58, 142, 14)
    blit(sheets['radio_panel'], L+152, R+17, 0, 88, 16, 16)
    text(im, title[1], L+8, R+6, 0x404040, False)
    for y in (T+4, R+3):
        blit(sheets['library'], L+120, y, 0 if y < 20 else 14, 216, 14, 14)
        blit(sheets['tools'], L+137, y+3, 0, 168, 7, 7)
        blit(sheets['tools'], L+146, y+3, 0, 168, 7, 7)
        blit(sheets['tools'], L+157, y, 0, 152, 14, 14)
    fit(lang, 'title', title[0], 110)
    return im


modes = ['rows', 'loading', 'no_match', 'failed', 'old']
board = Image.new('RGBA', (220*S*6, 222*S*3))
for i, lang in enumerate(['en_us', 'zh_tw', 'zh_cn']):
    for j, mode in enumerate(modes):
        board.paste(page(lang, mode), (j*220*S, i*222*S))
    board.paste(entries(lang), (5*220*S, i*222*S))
board.save(HERE / 'previews/library_page.png')
print('\n'.join(bad) or 'all text fits')
