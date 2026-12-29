"""สลับโมเดลในโปรแกรมจริง (ต้องมีทั้งสองโมเดลใน LM Studio): เมนู การแปลใหม่ แคชแยกกัน และกรณีไม่มีโมเดล"""
import http.server,json,os,sys,tempfile,threading,time
from pathlib import Path
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); sys.path[:0]=["app"]
HTML=b"<!doctype html><title>t</title><img src=/page_en.png style='width:700px'><p id=p>Your settings are saved automatically every five minutes.</p>"
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s):
        d=HTML if s.path=="/" else Path("tests/page_en.png").read_bytes()
        s.send_response(200); s.send_header("Content-Type","text/html" if s.path=="/" else "image/png"); s.end_headers(); s.wfile.write(d)
    def log_message(*a): pass
threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1",8793),H).serve_forever,daemon=True).start()
sys.argv=["x"]
import main as M, engine
from common import load_config
from PySide6.QtCore import QEventLoop,QTimer,QUrl
app,win=M.main(); ok=True
def wait(cond,sec):
    t=time.time()
    while time.time()-t<sec:
        l=QEventLoop(); QTimer.singleShot(50,l.quit); l.exec()
        if cond(): return time.time()-t
def js(c):
    o=[]; win.page.runJavaScript(c,0,o.append); wait(lambda:o,5); return o[0] if o else None
def check(n,v,info=""):
    global ok; ok&=bool(v); print("PASS" if v else "FAIL",n,info,flush=True)
def loaded(): return [m["modelKey"] for m in json.loads(engine.subprocess.run([engine.lms_exe(),"ps","--json"],capture_output=True,text=True,encoding="utf-8").stdout)]
FAST,GOOD=M.MODELS; act={a.data():a for a in win.models.actions()}; dones=[]; pats=[]
win.bridge.done.connect(lambda i,o:dones.append(o)); win.bridge.patch.connect(lambda i,p:pats.append(json.loads(p)["dst"]))
wait(lambda:"พร้อม" in win.msg.text() or "ไม่สำเร็จ" in win.msg.text(),60)
check("starts fast",win.model_button.text()=="AI: เร็ว" and act[FAST].isChecked() and not act[GOOD].isChecked(),win.msg.text())
win.view.load(QUrl("http://127.0.0.1:8793/")); wait(lambda:js("document.images.length&&document.images[0].complete"),8); wait(lambda:False,.6)
win.a_images.trigger(); wait(lambda:pats,30); n0=len(dones)          # สลับกลางคัน ขณะยังแปลไม่จบหน้า
act[GOOD].trigger(); check("button locked while switching",not win.model_button.isEnabled())
s=wait(lambda:win.model_button.isEnabled(),60); check("switched mid-page",win.model_button.text()=="AI: แปลดี" and act[GOOD].isChecked(),f"{s and round(s,1)}s {win.msg.text()}")
pats.clear(); t=time.time(); r=wait(lambda:len(dones)>n0,45); good=list(pats); check("page redone with new model",r and dones[-1] and len(good)>=6,f"{r and round(r,1)}s {good[:3]}")
check("only new model loaded",loaded()==[GOOD],loaded()); check("choice saved",load_config()["llm_model"]==GOOD)
check("overlay shown",js("document.images[0].nextElementSibling!==null&&document.images[0].nextElementSibling.style.pointerEvents=='none'"))
E=win.bridge.engine; files=lambda:len(list(E.cache.glob("*.json"))); check("cache kept per model",files()==2,files())  # หน้าที่ค้างอยู่ตอนสลับแปลจบด้วยตัวเดิม แล้วแปลใหม่ด้วยตัวใหม่
win.a_page.trigger(); TH="/[ก-๙]/.test(p.textContent)"; check("page mode works on new model",wait(lambda:js(TH),25) is not None,js("p.textContent"))
real=engine.subprocess.run
def fake(a,**k):
    r=real(a,**k)
    if a[1]=="ls": r.stdout="[]"
    return r
engine.subprocess.run=fake; act[FAST].trigger(); wait(lambda:win.model_button.isEnabled(),20); engine.subprocess.run=real
check("missing model keeps current",win.cfg["llm_model"]==GOOD and win.model_button.text()=="AI: แปลดี" and act[GOOD].isChecked() and win.popup.isVisible() and "ดาวน์โหลด" in win.popup.text(),win.popup.text())
check("page text comes back after failed switch",wait(lambda:js(TH),20) is not None)
act[FAST].trigger(); s=wait(lambda:win.model_button.isEnabled(),40); check("back to fast",win.model_button.text()=="AI: เร็ว" and loaded()==[FAST] and load_config()["llm_model"]==FAST and not win.popup.isVisible(),f"{s and round(s,1)}s")
win.a_images.trigger(); n0=len(dones); r=wait(lambda:len(dones)>n0,20); check("old model page from cache",r is not None and r<1.5,r and round(r,2))
orig=E.tr.ensure_ready; warned=[]; M.QMessageBox.warning=lambda *a:warned.append(a[2])
def broken():
    if win.cfg["llm_model"]==GOOD: raise engine.LlmError("การ์ดจอเต็ม")
    orig()
E.tr.ensure_ready=broken; act[GOOD].trigger(); wait(lambda:warned,20); check("load failure keeps current",warned and "การ์ดจอเต็ม" in warned[0] and win.cfg["llm_model"]==FAST and act[FAST].isChecked() and win.model_button.isEnabled(),warned)
win.resize(1280,900); wait(lambda:False,.5); win.grab().save("tests/app_switch.png")
ok or print((M.DATA/"app.log").read_text("utf-8")[-2500:]); print("RESULT","ok" if ok else "FAILED",flush=True); win.close(); M.finish(app,win,0 if ok else 1)
