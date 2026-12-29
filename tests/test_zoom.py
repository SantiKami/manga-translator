"""ปุ่มซูมกับเว็บที่ล็อกขนาดภาพ ดักปุ่มและล้อเมาส์ และหน้าข้อความ (ไม่ใช้ AI)"""
import http.server,json,os,sys,tempfile,threading,time
from pathlib import Path
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); sys.path[:0]=["app"]
BLOCK="<script>for(const t of ['wheel','keydown'])addEventListener(t,e=>{if(e.ctrlKey){e.preventDefault();e.stopImmediatePropagation()}},{capture:true,passive:false})</script>"
FIT="<!doctype html><title>fit</title><meta name=viewport content='width=device-width,user-scalable=no,maximum-scale=1'><style>body{margin:0;touch-action:none}img{max-width:100vw;height:100vh;display:block;margin:auto}</style>"+BLOCK+"<img src=/page_en.png><img src=/page_en.png>"
DOC="<!doctype html><title>doc</title>"+BLOCK+"<p id=p style='font-size:16px'>"+"plain text only "*400
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s):
        png=s.path.endswith(".png"); d=Path("tests/page_en.png").read_bytes() if png else (DOC if "doc" in s.path else FIT).encode()
        s.send_response(200); s.send_header("Content-Type","image/png" if png else "text/html"); s.end_headers(); s.wfile.write(d)
    def log_message(*a): pass
threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1",8794),H).serve_forever,daemon=True).start()
sys.argv=["x"]
os.environ["QTWEBENGINE_CHROMIUM_FLAGS"]="--host-resolver-rules=\"MAP *.test 127.0.0.1\""
import main as M
M.Bridge.warm_up=lambda s:None
from PySide6.QtCore import QEventLoop,QPoint,QPointF,Qt,QTimer,QUrl
from PySide6.QtGui import QWheelEvent
from PySide6.QtTest import QTest
app,win=M.main(); ok=True
def wait(cond,sec):
    t=time.time()
    while time.time()-t<sec:
        l=QEventLoop(); QTimer.singleShot(50,l.quit); l.exec()
        if cond(): return True
def js(c):
    o=[]; win.page.runJavaScript(c,0,o.append); wait(lambda:o,5); return o[0] if o else None
def check(n,v,info=""):
    global ok; ok&=bool(v); print("PASS" if v else "FAIL",n,info,flush=True)
def width(): return (js("document.images[0].offsetWidth*visualViewport.scale") or 0)*win.view.zoomFactor()
def go(u,title): win.view.load(QUrl(u)); wait(lambda:js("document.title")==title and js("document.readyState")=="complete",8); wait(lambda:False,1.8)
btn={a.text():a for a in win.bar.actions() if a.text() in("−","+")}; label=lambda:win.a_zoom.text(); pause=lambda s=.8:wait(lambda:False,s)
go("http://reader.test:8794/fit","fit"); w0=width()
win.view.setZoomFactor(1.5); pause(); plain=width()/w0; win.view.setZoomFactor(1); pause()
check("site really pins the image",abs(plain-1)<.05,round(plain,2))
btn["+"].trigger(); pause(); btn["+"].trigger(); pause(); check("+ enlarges pinned image",abs(width()/w0-1.25)<.02 and label()=="125%",(round(width()/w0,3),label()))
for _ in range(3): btn["+"].trigger()
pause(1); check("fast clicks",abs(width()/w0-2)<.04 and label()=="200%",(round(width()/w0,3),label()))
w=win.view.focusProxy(); c=QPointF(w.width()/2,w.height()/2)
def wheel(dy,mod): app.sendEvent(w,QWheelEvent(c,QPointF(w.mapToGlobal(c)),QPoint(),QPoint(0,dy),Qt.MouseButton.NoButton,mod,Qt.ScrollPhase.NoScrollPhase,False)); pause()
win.grab().save("tests/app_zoom.png")
x0=js("visualViewport.pageLeft"); wheel(-240,Qt.KeyboardModifier.ShiftModifier); x1=js("visualViewport.pageLeft"); check("shift+wheel moves sideways",x1!=x0,(x0,x1))
y0=js("visualViewport.pageTop"); wheel(-240,Qt.KeyboardModifier.NoModifier); check("wheel still scrolls",js("visualViewport.pageTop")>y0)
wheel(-120,Qt.KeyboardModifier.ControlModifier); check("ctrl+wheel despite site block",label()=="175%" and abs(width()/w0-1.75)<.03,(round(width()/w0,3),label()))
go("http://reader.test:8794/fit?next","fit"); check("kept on next chapter",label()=="175%" and abs(width()/w0-1.75)<.03,(round(width()/w0,3),label()))
win.activateWindow(); w=win.view.focusProxy(); w.setFocus(); pause(.3); QTest.keyClick(w,Qt.Key.Key_Minus,Qt.KeyboardModifier.ControlModifier); pause(); check("ctrl+- despite site block",label()=="150%",label())
QTest.keyClick(w,Qt.Key.Key_0,Qt.KeyboardModifier.ControlModifier); pause(); check("ctrl+0 resets",label()=="100%" and abs(width()/w0-1)<.02,(round(width()/w0,3),label()))
go("http://other.test:8794/doc","doc"); btn["+"].trigger(); pause(); btn["+"].trigger(); pause()
check("text page reflows",label()=="125%" and js("visualViewport.scale")==1 and js("document.documentElement.scrollWidth<=innerWidth"),label())
for _ in range(3): btn["−"].trigger(); pause(.7)
check("below 100%",label()=="90%",label())
go("http://reader.test:8794/fit","fit"); check("each site keeps its own",label()=="100%",label())
print("RESULT","ok" if ok else "FAILED",flush=True); win.close(); M.finish(app,win,0 if ok else 1)
