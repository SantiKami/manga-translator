"""python tests/live.py URL images|page ชื่อไฟล์ [จำนวนครั้งที่เลื่อน] : เปิดเว็บจริง เลือกโหมด แล้วเก็บภาพหน้าจอ"""
import os,sys,tempfile,time
url,mode,name=sys.argv[1:4]; screens=int((sys.argv[4:] or [0])[0]); os.environ["MANGA_TRANSLATOR_DATA"]=os.environ.get("KEEP") or tempfile.mkdtemp(); sys.path[:0]=["app"]; sys.argv=["x",url]
import main as M
from PySide6.QtCore import QEventLoop,QTimer
app,win=M.main()
from PySide6.QtCore import Qt; win.setAttribute(Qt.WidgetAttribute.WA_TransparentForMouseEvents); win.view.setEnabled(False)  # เมาส์ผู้ใช้จะได้ไม่เลื่อนหน้าทดสอบ
def wait(c,sec):
    t=time.time()
    while time.time()-t<sec:
        l=QEventLoop(); QTimer.singleShot(100,l.quit); l.exec()
        if c(): return True
def js(c):
    o=[]; win.page.runJavaScript(c,0,o.append); wait(lambda:o,5); return o[0] if o else None
ld=[]; win.page.loadFinished.connect(ld.append); wait(lambda:ld,20); wait(lambda:False,5)
print("title",js("document.title"),"| url",win.view.url().toString())
print("links",js("[...new Set([...document.querySelectorAll('a[href*=\"/chapter/\"],a[href*=mangaplus]')].map(a=>a.href))].slice(0,6).join(' ')"))
print("imgs",js("JSON.stringify([...document.images].filter(i=>i.naturalWidth>300).slice(0,5).map(i=>[i.src.slice(0,40),i.naturalWidth,i.naturalHeight,i.offsetWidth,i.offsetHeight]))"))
if os.environ.get("DUMP"):
    P=win.bridge.engine.process; K=[0]
    def rec(d,*a,**k): K[0]+=1; open(f'{os.environ["DUMP"]}/{K[0]}.img','wb').write(d); return P(d,*a,**k)
    win.bridge.engine.process=rec
G="JSON.stringify([scrollY,document.documentElement.scrollWidth,innerWidth])"; print("scroll/width before",js(G))
n=[];t=time.time(); win.bridge.patch.connect(lambda *a:n.append(time.time()-t)); win.bridge.text.connect(lambda *a:n.append(time.time()-t))
if mode!="none":
    (win.a_images if mode=="images" else win.a_page).trigger(); wait(lambda:n,25); wait(lambda:False,2 if screens else 14)
    for _ in range(screens): js("scrollBy(0,innerHeight*1.5)"); wait(lambda:False,3)
print("scroll/width after",js(G))
print("pieces",len(n),"first",n and round(n[0],2),"|",win.msg.text(),"| blocked",win.ads.blocked)
win.view.grab().save(f"tests/{name}.png"); print((M.DATA/"app.log").read_text("utf-8")[-1500:]); win.close(); M.finish(app,win,0)
