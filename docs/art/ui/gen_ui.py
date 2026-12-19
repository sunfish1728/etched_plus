"""Rebuild the 128 px atlas and four 3x interface studies with Pillow."""
from pathlib import Path
from zipfile import ZipFile
from io import BytesIO
from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
OUT = ROOT / 'etched_plus/mod/src/main/resources/assets/etched_plus/textures/gui'
PREVIEW = HERE / 'previews'
PREVIEW.mkdir(exist_ok=True)
OUT.mkdir(exist_ok=True, parents=True)
jar = ZipFile(ROOT / 'research/etched-3.0.4.jar')


def asset(name):
    return Image.open(BytesIO(jar.read('assets/etched/textures/'+name+'.png'))).convert('RGBA')


table = asset('gui/container/etching_table')
brown = table.getpixel((80, 70))
sheet = Image.new('RGBA', (128, 128))
pen = ImageDraw.Draw(sheet)
ink = '#28252a'
gold = '#ffc563'
shine = '#fff3b8'


def bevel(x, y, w, h, face, light, shadow):
    pen.rectangle((x, y, x+w-1, y+h-1), '#201e20')
    pen.rectangle((x+1, y+1, x+w-2, y+h-2), shadow)
    pen.rectangle((x+1, y+1, x+w-3, y+h-3), light)
    pen.rectangle((x+2, y+2, x+w-3, y+h-3), face)
    pen.line((x+2, y+h-4, x+w-4, y+h-4), shadow)


def vinyl(x, y, frame, hub):
    pen.ellipse((x, y, x+9, y+9), ink)
    pen.ellipse((x+1, y+1, x+8, y+8), '#434047')
    pen.ellipse((x+2, y+2, x+7, y+7), ink)
    for i in (frame, frame+4):
        a, b = [(4,1),(7,2),(8,4),(7,7),(5,8),(2,7),(1,5),(2,2)][i%8]
        pen.point((x+a,y+b), shine if i==frame else '#948e92')
    pen.ellipse((x+3, y+3, x+6, y+6), hub)
    pen.rectangle((x+4, y+4, x+5, y+5), ink)


grey = ('#696969','#a6a6a6','#494949')
normal = ('#8b7958','#ead6ac','#51493a')
hover = ('#ae8248','#fff5ce','#674325')
for i, colors in enumerate([grey, normal, hover, ('#c59252','#fffbdc','#8e5937')]):
    y = 18*i
    bevel(0, y, 54, 18, *colors)
    vinyl(4, y+5, 1, gold if i else '#a6a6a6')
    pen.line((15,y+4,15,y+8,11,y+12), ink, 3)
    pen.line((15,y+4,15,y+8,11,y+12), '#eee4cd' if i else '#bcbcbc')
    pen.rectangle((13,y+3,16,y+5), ink)
    pen.line((14,y+4,15,y+4), gold if i else '#999999')

for i, colors in enumerate([normal,hover,grey]):
    y = i*16
    bevel(56,y,16,16,*colors)
    for offset,color in [(1,ink),(0,shine if i!=2 else '#aaaaaa')]:
        t = y+offset
        pen.line((60,t+9,60,t+11,67,t+11,67,t+9),color)
        pen.line((63,t+4,63,t+9),color,2)
        pen.line((60,t+7,63,t+4,64,t+4,67,t+7),color)

for i in range(8):
    vinyl(i*12+1,73,i,gold)
for offset,color in [(1,ink),(0,'#94f4b8')]:
    pen.line((2,90+offset,5,93+offset,10,87+offset),color,2)
pen.polygon([(18,85),(23,95),(13,95)],'#ff8e7c')
pen.line((18,88,18,91),brown)
pen.point((18,93),brown)
pen.line((29,93,29,87,34,86,34,92),gold)
for x in [26,31]:
    pen.ellipse((x,92,x+3,94),gold)
sheet.save(OUT/'etching.png')


def sprite(img,x,y,u,v,w,h):
    img.alpha_composite(sheet.crop((u,v,u+w,v+h)),(x,y))


def mock(state):
    img = table.crop((0,0,176,180))
    d = ImageDraw.Draw(img)
    d.fontmode = '1'
    font = ImageFont.load_default(size=9)

    def write(x,y,line,color='white'):
        d.text((x,y),line,font=font,fill=color)

    def item(name,x,y):
        img.alpha_composite(asset('item/'+name),(x,y))

    write(8,5,'Etching Table','#404040')
    write(8,84,'Inventory','#404040')
    img.paste(table.crop((0,180,158,196)),(9,21))
    if state:
        write(11,23,'https://audio.test/night.ogg')
        item('blank_music_disc',44,43)
        item('music_label_bottom',62,43)
        item('music_label_top',62,43)
        for i,pattern in enumerate(['flat','cross','eye','parallel','star','gold']):
            x,y = (18 if i<3 else 144),41+i%3*14
            u = 14 if i==0 else 0
            img.paste(table.crop((u,212,u+14,226)),(x,y))
            for suffix in ([''] if i==5 else ['_bottom','_top']):
                img.alpha_composite(asset('item/'+pattern+'_label'+suffix).crop((1,1,15,15)),(x,y))
    else:
        for x,key in [(44,'music_disc'),(62,'music_label')]:
            item('empty_etching_table_slot_'+key,x,43)
    sprite(img,149,22,56,0,16,16)
    sprite(img,80,42,0,18 if state==2 else 0,54,18)
    write(105,46,'Etch',ink)
    write(104,45,'Etch','white' if state==2 else '#d0d0d0')
    f = [10,1,8,9][state]
    sprite(img,48,66,f%8*12,72+f//8*12,12,12)
    line = ['Waiting','Download 42%','Ready  Night...','Invalid URL'][state]
    font = ImageFont.load_default(size=8)
    write(62,66 if state==1 else 67,line,['#ffe1af','#ffe1af','#9fffc5','#ff9090'][state])
    if state==1:
        d.rectangle((48,77,127,78),'#2a231d')
        d.rectangle((48,77,80,78),'#ffbf61')
    return img


board = Image.new('RGB',(376,384),'#262327')
for n in range(4):
    panel = mock(n)
    board.paste(panel,(8+184*(n%2),8+188*(n//2)),panel)
board.resize((1128,1152),Image.Resampling.NEAREST).save(PREVIEW/'screen_mock.png')
