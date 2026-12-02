import math,random
from PIL import Image,ImageDraw,ImageFilter,ImageChops
from svgpathtools import parse_path
from noise import pnoise1,pnoise2
random.seed(7)
from gen import body,beard,horn,tail,incise
N=2048; U=N/108.0
S=0.85
def T(x,y): return (54+(x-55)*S, 80.5+(y-81)*S)
def px(p): return (p[0]*U,p[1]*U)
def wobble(pts,amp,freq,seed):
    out=[];n=len(pts)
    for i,(x,y) in enumerate(pts):
        a=pnoise1(i*freq+seed)*amp; b=pnoise1(i*freq+seed+50)*amp
        out.append((x+a,y+b))
    return out
def sample(d,step=0.15,tr=True):
    p=parse_path(d); pts=[]
    for seg in p:
        L=seg.length(); n=max(2,int(L/step))
        for k in range(n):
            z=seg.point(k/n); q=(z.real,z.imag); pts.append(T(*q) if tr else q)
    return pts
TERRA=(196,106,58); GLAZE=(30,23,19); INC=(206,122,74)
# 1 background
bg=Image.new('RGB',(N,N),TERRA)
lo=Image.new('L',(128,128))
for i in range(128):
    for j in range(128): lo.putpixel((i,j),int(128+60*pnoise2(i/40,j/40,octaves=3)))
lo=lo.resize((N,N),Image.BICUBIC)
grain=Image.effect_noise((N,N),22)
shade=ImageChops.add(lo,grain,scale=2,offset=-64)
bg=Image.composite(Image.new('RGB',(N,N),(214,124,74)),Image.new('RGB',(N,N),(170,88,46)),shade)
# 2 glaze mask
mask=Image.new('L',(N,N),0); md=ImageDraw.Draw(mask)
for k,d in enumerate([body,beard,horn,tail]):
    pts=wobble(sample(d),0.28,0.02,k*13); md.polygon([px(p) for p in pts],fill=255)
goatmask=mask.copy()
def brush(pts,w,seed):
    pts=wobble(pts,0.22,0.03,seed)
    for i in range(len(pts)-1):
        ww=w*(0.85+0.3*(pnoise1(i*0.05+seed)+0.5))
        md.line([px(pts[i]),px(pts[i+1])],fill=255,width=max(1,int(ww*U)))
        r=ww*U/2; x,y=px(pts[i]); md.ellipse([x-r,y-r,x+r,y+r],fill=255)
def line(a,b,step=0.15):
    n=max(2,int(math.dist(a,b)/step)); return [(a[0]+(b[0]-a[0])*t/n,a[1]+(b[1]-a[1])*t/n) for t in range(n+1)]
def poly(ps): 
    out=[]
    for i in range(len(ps)-1): out+=line(ps[i],ps[i+1])
    return out
# meander bands
def band(y0,h,x0,x1,seed):
    brush(line((x0,y0),(x1,y0)),0.8,seed); brush(line((x0,y0+h),(x1,y0+h)),0.8,seed+3)
    u=h*1.05; x=x0+0.6; s=seed
    while x+u<x1:
        a=y0+h-0.9; t=y0+0.9
        ps=[(x,a),(x,t),(x+u*0.8,t),(x+u*0.8,a-0.4*(h-1.8)-0.3),(x+u*0.4,a-0.4*(h-1.8)-0.3),(x+u*0.4,t+1.4)]
        brush(poly(ps),0.65,s); brush(line((x,a),(x+u,a)),0.65,s+1); x+=u; s+=7
band(22.5,5.2,14,94,100)
band(81.3,5.2,14,94,300)
# ground stroke merges w/ band top
# fillers: dot rosettes and triangles
def rosette(cx,cy,r,n=7):
    md.ellipse([px((cx-r*0.32,cy-r*0.32)),px((cx+r*0.32,cy+r*0.32))],fill=255)
    for k in range(n):
        a=2*math.pi*k/n+random.random()*0.2; x=cx+r*math.cos(a); y=cy+r*math.sin(a); rr=r*0.2*(0.8+0.4*random.random())
        md.ellipse([px((x-rr,y-rr)),px((x+rr,y+rr))],fill=255)
def tri(x,y,w,h,down=True):
    pts=[(x-w/2,y),(x+w/2,y),(x,y+h if down else y-h)]
    md.polygon([px(p) for p in wobble(poly(pts+[pts[0]]),0.12,0.05,x)],fill=255)
rosette(58,75.5,2.3); rosette(31,64,2.4); rosette(74,40,2.6); rosette(68.5,47.5,1.6,6); rosette(34.5,40,1.8,6)
for x in range(30,82,6): tri(x,27.7,3.2,2.6)
# dot row under top band? small dots near beard
for (x,y) in [(39,73),(37.5,76.5),(41,77)]:
    r=0.5; md.ellipse([px((x-r,y-r)),px((x+r,y+r))],fill=255)
mask=mask.filter(ImageFilter.GaussianBlur(1.2)).point(lambda v:255 if v>110 else int(v*2.2))
# 3 glaze color with variation + wear
glo=Image.new('L',(128,128))
for i in range(128):
    for j in range(128): glo.putpixel((i,j),int(128+80*pnoise2(i/25+9,j/25+3,octaves=2)))
glo=glo.resize((N,N),Image.BICUBIC)
glaze=Image.composite(Image.new('RGB',(N,N),(48,36,28)),Image.new('RGB',(N,N),(22,17,14)),glo)
# chips: random small holes in glaze
wear=Image.new('L',(N,N),255); wd=ImageDraw.Draw(wear)
for _ in range(500):
    x=random.uniform(18,90)*U; y=random.uniform(18,90)*U; r=random.uniform(0.6,2.8)
    wd.ellipse([x-r,y-r,x+r,y+r],fill=random.randint(0,120))
for _ in range(25):
    x=random.uniform(25,85)*U; y=random.uniform(25,85)*U; L=random.uniform(10,40); a=random.uniform(0,math.pi)
    wd.line([x,y,x+L*math.cos(a),y+L*math.sin(a)],fill=60,width=2)
mask=ImageChops.multiply(mask,wear)
img=Image.composite(glaze,bg,mask)
# 4 incisions
inc=Image.new('L',(N,N),0); idr=ImageDraw.Draw(inc)
for k,d in enumerate(incise):
    pts=wobble(sample(d,0.1),0.12,0.04,k*7+200)
    idr.line([px(p) for p in pts],fill=255,width=int(0.5*U),joint='curve')
e=T(36.3,42); r=0.75*S
idr.ellipse([px((e[0]-r,e[1]-r)),px((e[0]+r,e[1]+r))],outline=255,width=int(0.45*U))
inc=ImageChops.multiply(inc,mask)
img=Image.composite(Image.new('RGB',(N,N),INC),img,inc)
# vignette (curved pot surface)
v=Image.new('L',(N,N),0); vd=ImageDraw.Draw(v)
for k in range(60):
    t=k/60; r=N*0.75*(1-t); a=int(255*min(1,t*1.6))
    vd.ellipse([N/2-r,N/2-r,N/2+r,N/2+r],fill=a)
v=v.filter(ImageFilter.GaussianBlur(40))
img=Image.composite(img,ImageChops.multiply(img,Image.new('RGB',(N,N),(170,170,170))),v)
img.save('pot_full.png')
# preview crop to visible 72 + circle
c=img.crop((int(18*U),int(18*U),int(90*U),int(90*U))).resize((512,512),Image.LANCZOS)
m=Image.new('L',(512,512),0); ImageDraw.Draw(m).ellipse([0,0,511,511],fill=255)
out=Image.new('RGBA',(512,512),(0,0,0,0)); out.paste(c,(0,0),m); out.save('goat-pot.png')

O='/mnt/user-data/outputs/goatic'
import os; os.makedirs(O,exist_ok=True)
for name,sz in [('mdpi',108),('hdpi',162),('xhdpi',216),('xxhdpi',324),('xxxhdpi',432)]:
    os.makedirs(f'{O}/mipmap-{name}',exist_ok=True)
    img.resize((sz,sz),Image.LANCZOS).save(f'{O}/mipmap-{name}/ic_launcher_goat_fg.png',optimize=True)
    gm=goatmask.filter(ImageFilter.GaussianBlur(1.2)).resize((sz,sz),Image.LANCZOS)
    mono=Image.new('RGBA',(sz,sz),(255,255,255,0)); mono.putalpha(gm)
    mono.save(f'{O}/mipmap-{name}/ic_launcher_goat_mono.png',optimize=True)
img.crop((int(18*U),int(18*U),int(90*U),int(90*U))).resize((512,512),Image.LANCZOS).save(f'{O}/icon-512.png')
