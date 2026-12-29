"""ลบข้อความเดิมได้หมดไหม: ข้อความแตะลายเส้น, บอลลูนปกติ (ไม่ใช้ LLM)
ตัวกลวงใหญ่ที่วาดติดกับภาพ: ต้องคงภาพเดิมไว้ทั้งหมด และคำแปลต้องไม่ทับตัวอักษรเดิม
วัด % ของหมึกตัวอักษรเดิมที่ยังมองเห็นหลังแปะคำแปล และเส้นภาพนอกกรอบต้องไม่หาย"""
import os,sys,tempfile
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); sys.path[:0]=["app","tests"]
import cv2,numpy as np
from PIL import Image,ImageDraw,ImageFont
from PySide6.QtGui import QGuiApplication
app=QGuiApplication([])
from engine import Ocr,group,render
import make_page
def art(kind):
    im=Image.new("L",(840,1200),255); d=ImageDraw.Draw(im); rng=np.random.default_rng(3)
    for a in np.linspace(0,6.28,40): d.line([(420+330*np.cos(a),260+220*np.sin(a)),(420+(200 if kind=="hollow" else 120)*np.cos(a),260+(75 if kind=="hollow" else 40)*np.sin(a))],fill=0,width=2)
    d.ellipse((110,270,330,560),fill=20); d.ellipse((480,275,640,540),outline=0,width=3)
    for _ in range(260):
        x,y=rng.uniform(490,630),rng.uniform(290,530); d.line([(x,y),(x+7,y+10)],fill=0,width=1)
    return im
def text(kind):
    """คืนแผ่นตัวอักษร (L, 255 = ว่าง) และหน้ากากหมึก"""
    t=Image.new("LA",(840,1200),(255,0)); d=ImageDraw.Draw(t)
    if kind=="hollow":
        d.text((400,262),"なんのか!?",font=ImageFont.truetype("C:/Windows/Fonts/msgothic.ttc",62),anchor="mm",fill=(255,255),stroke_width=6,stroke_fill=(0,255)); t=t.rotate(5,resample=Image.BICUBIC,center=(400,262))
    else: d.text((400,262),"WHAT IS THAT?!",font=ImageFont.truetype("C:/Windows/Fonts/comicbd.ttf",44),anchor="mm",fill=(0,255))
    return t
o=Ocr(); ok=True; sheet=[]
def paste(img,b,others,thai):
    x,y,w,h,png=render(img,b,thai,"Leelawadee UI",others); p=cv2.imdecode(np.frombuffer(png,np.uint8),-1); a=p[...,3:]/255.
    out=img.copy(); out[y:y+h,x:x+w]=(p[...,:3]*a+img[y:y+h,x:x+w]*(1-a)).round(); return out
for kind in("hollow","touching"):
    base=art(kind).convert("LA"); t=text(kind); page=Image.alpha_composite(base.convert("RGBA"),t.convert("RGBA")).convert("RGB")
    img=cv2.cvtColor(np.array(page),cv2.COLOR_RGB2BGR); bs=group(o.read(img),img.shape)
    if not bs: print("FAIL",kind,"OCR ไม่เจอข้อความ"); ok=False; continue
    b=max(bs,key=lambda b:b.box[2]-b.box[0]); others=[k for k in bs if k is not b]
    blank=paste(img,b,others," "); g=np.array(t); ink=(g[...,1]>200)&(g[...,0]<60)&(np.array(art(kind))>200)  # ไม่นับส่วนที่ทับพื้นดำของภาพ
    if kind=="hollow":
        thai=paste(img,b,others,"อะไรเหรอ?!"); drawn=np.abs(thai.astype(int)-img).max(2)>40; lost=(np.abs(blank.astype(int)-img).max(2)>8).sum(); over=(drawn&ink).sum()/ink.sum()
        good=lost==0 and over<0.03 and drawn.sum()>300; ok&=good; print("PASS" if good else "FAIL",kind,repr(b.text),f"art changed {lost}px, lettering covered {over:.1%}, caption {drawn.sum()}px"); sheet.append(np.hstack([img,thai])); continue
    left=(blank[...,0][ink]<110).mean(); far=np.ones(ink.shape,bool); x0,y0,x1,y1=map(int,b.box); far[max(0,y0-12):y1+12,max(0,x0-12):x1+12]=False
    lost=(np.abs(blank.astype(int)-img).max(2)[far]>40).sum()
    good=left<0.03 and lost==0; ok&=good; print("PASS" if good else "FAIL",kind,repr(b.text),f"ink left {left:.1%}, art changed outside box {lost}px")
    sheet.append(np.hstack([img,paste(img,b,others,"อะไรเหรอ?!")]))
img=cv2.cvtColor(np.array(make_page.page("en")),cv2.COLOR_RGB2BGR); bs=group(o.read(img),img.shape); out=img.copy()
for b in bs: out=paste(out,b,[k for k in bs if k is not b]," ")
box=[(60,50,380,240),(560,40,860,150),(50,460,410,620),(490,470,850,640),(60,910,430,1100),(500,1040,850,1240)]
ring=Image.new("L",(900,1300)); d=ImageDraw.Draw(ring); [d.ellipse(b,outline=255,width=3) for b in box]; ring=np.array(ring)>0
kept=(out[...,0][ring]<90).mean()/(img[...,0][ring]<90).mean(); inner=np.zeros(ring.shape,np.uint8); [cv2.ellipse(inner,((b[0]+b[2])//2,(b[1]+b[3])//2),((b[2]-b[0])//2-12,(b[3]-b[1])//2-12),0,0,360,1,-1) for b in box]
dirt=(out[...,0][inner>0]<200).mean(); good=kept>0.99 and dirt<0.0005; ok&=good; print("PASS" if good else "FAIL","bubbles",f"outline kept {kept:.1%}, dirt inside {dirt:.3%}")
cv2.imwrite("tests/out_erase.png",np.vstack(sheet)) if sheet else None
print("RESULT","ok" if ok else "FAILED"); sys.exit(not ok)
