"""เปิดโปรแกรมจริงกับเว็บจำลอง: ภาพ blob (แบบ MangaDex), ภาพข้ามโดเมน, โฆษณา, การเลื่อน, ปุ่มสลับ"""
import os,sys,tempfile,threading,time,json,http.server
os.environ["MANGA_TRANSLATOR_DATA"]=os.environ.get("KEEP") or tempfile.mkdtemp()
sys.path[:0]=["app"]
from pathlib import Path
HTML="""<!doctype html><title>t</title><body style="margin:0;background:#222"><div class="adsbygoogle" id="ad_top" style="height:90px;background:red">AD</div>
<div id=r style="display:flex;flex-direction:column;align-items:center"></div><img src="http://localhost:8792/page_ja.png" style="width:500px;display:block;margin:auto">
<script>window.adRan=0;fetch('/page_en.png').then(r=>r.blob()).then(b=>{const i=new Image;i.src=URL.createObjectURL(b);i.style.width='700px';r.append(i)});window.sawBridge=!!(window.__mt||(window.qt&&qt.webChannelTransport));</script>
<div id=doc style="background:#fff;width:700px;margin:auto"><h1>Getting started</h1><p id=p1>Before you install the package, read the <a href="/x">release notes</a> and run <code>npm install</code> in your project folder.</p>
<p id=p2>Your settings are saved automatically every five minutes.</p><pre id=pre>const total = add(1, 2);</pre><ul><li>Fast</li><li id=li><b>Safe:</b> nothing leaves your computer.</li></ul><p id=th>ข้อความนี้เป็นภาษาไทยอยู่แล้ว</p><p id=mix>昨日、<b>友達</b>と<a href="/tokyo">東京</a>で<i>映画</i>を見ました<sup><a href="#n">[1]</a></sup>。</p><p id=ja>このページは日本語で書かれています。</p></div>
<script src="https://securepubads.g.doubleclick.net/tag/js/gpt.js" onload="adRan=1" onerror="adRan=-1"></script>"""
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s):
        s.path=s.path.split("?")[0]
        d=HTML.encode() if s.path=="/" else (Path("tests")/Path(s.path).name).read_bytes() if s.path.endswith(".png") else None
        s.send_response(200 if d else 404); s.send_header("Content-Type","text/html; charset=utf-8" if s.path=="/" else "image/png"); s.end_headers(); s.wfile.write(d or b"")
    def log_message(*a): pass
for p in(8791,8792): threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1",p),H).serve_forever,daemon=True).start()
sys.argv=["x"]
os.environ["QTWEBENGINE_CHROMIUM_FLAGS"]="--host-resolver-rules=\"MAP *.test 127.0.0.1\""
import main as M
from PySide6.QtCore import QEventLoop,QTimer,QUrl
app,win=M.main()
def wait(cond,sec):
    t=time.time()
    while time.time()-t<sec:
        l=QEventLoop(); QTimer.singleShot(50,l.quit); l.exec()
        if cond(): return time.time()-t
def js(c,world=0):
    o=[]; win.page.runJavaScript(c,world,o.append); wait(lambda:o,5); return o[0] if o else None
ok=True
def check(n,v,info=""):
    global ok; ok&=bool(v); print("PASS" if v else "FAIL",n,info,flush=True)
check("ad lists",wait(lambda:win.ads.engine,30) is not None)
check("ai ready",wait(lambda:"พร้อม" in win.msg.text() or "ไม่สำเร็จ" in win.msg.text(),60) and "พร้อม" in win.msg.text(),win.msg.text())
patches=[];dones=[];t0=time.time()
win.bridge.patch.connect(lambda i,j:patches.append((i,time.time()-t0))); win.bridge.done.connect(lambda i,o:dones.append((i,o,round(time.time()-t0,2))))
check("start page, no mode",win.mode()=="off" and js("document.title")=="หน้าแรก")
win.view.load(QUrl("http://reader.test:8791/")); wait(lambda:js("document.images.length")==2,10); wait(lambda:False,1.5)
check("nothing translated before choosing",not patches and win.mode()=="off")
t0=time.time(); win.a_images.trigger()
wait(lambda:len(dones)>=2,40); wait(lambda:False,.6)
check("both images",len(dones)==2 and all(d[1] for d in dones),f"{dones} first bubble {patches and round(patches[0][1],2)}s, {len(patches)} bubbles")
check("ad script blocked",js("adRan")==-1); check("ad box hidden",js("getComputedStyle(ad_top).display")=="none")
check("bridge isolated",js("sawBridge") is False)
win.view.grab().save("tests/app_top.png")
js("scrollTo(0,900)"); wait(lambda:False,.6); win.view.grab().save("tests/app_scroll.png")
Q="JSON.stringify([...document.images].map(i=>{const a=i.getBoundingClientRect(),h=i.nextElementSibling,b=h&&h.getBoundingClientRect();return b?[a.x-b.x,a.y-b.y,a.width-b.width,a.height-b.height].map(Math.round):null}))"
check("overlay aligned",all(r==[0,0,0,0] for r in json.loads(js(Q))),js(Q))
# เว็บสร้างภาพเดิมใหม่ (blob คนละที่อยู่) คำแปลต้องย้ายตามไป ไม่แปลใหม่
n0=(len(patches),len(dones)); js("fetch('/page_en.png').then(r=>r.blob()).then(b=>{const i=new Image;i.src=URL.createObjectURL(b);i.style.width='700px';i.id='again';i.onload=()=>r.replaceChildren(i)})"); wait(lambda:js("!!window.again"),5); wait(lambda:False,1.2)
check("rebuilt image keeps its translation",(len(patches),len(dones))==n0 and js("again.nextElementSibling&&again.nextElementSibling.style.pointerEvents=='none'") and all(r==[0,0,0,0] for r in json.loads(js(Q))),((len(patches),len(dones)),n0,js(Q)))
win.a_original.setChecked(True); wait(lambda:False,.5)
check("original toggle",js("[...document.images].every(i=>getComputedStyle(i.nextElementSibling).display=='none')"))
win.a_original.setChecked(False)
texts=[]; win.bridge.text.connect(lambda *a:texts.append(round(time.time()-t0,2)))
before=js("doc.innerHTML"); check_mix=js("mix.innerHTML"); t0=time.time(); win.a_page.trigger()
check("modes exclusive",win.mode()=="page" and js("[...document.images].every(i=>!i.nextElementSibling||i.nextElementSibling.shadowRoot!==null||!i.nextElementSibling.style.pointerEvents)"))
TH="(s=>/[ก-๙]/.test(s))"
wait(lambda:js(f"['p1','p2','li','ja','mix'].every(i=>{TH}(document.getElementById(i).textContent))"),30); wait(lambda:False,.5)
check("page text translated",js(f"['p1','p2','li','ja','mix'].every(i=>{TH}(document.getElementById(i).textContent))"),texts)
print(js("doc.innerText"))
check("link and code kept",js("p1.querySelector('a').getAttribute('href')=='/x'&&/[ก-๙]/.test(p1.querySelector('a').textContent)&&p1.querySelector('code').textContent=='npm install'"),js("p1.innerHTML"))
M_=js("mix.innerHTML"); check("reordered links kept",js("mix.querySelector('a[href=\"/tokyo\"]')&&mix.querySelector('a[href=\"/tokyo\"]').textContent=='โตเกียว'&&mix.querySelector('sup').textContent=='[1]'&&!/[ぁ-ん]/.test(mix.textContent)"),M_)
check("pre untouched",js("pre.textContent=='const total = add(1, 2);'"))
win.view.grab().save("tests/app_page.png")
js("p2.textContent='The server restarted because of an update.'"); wait(lambda:js(TH+"(p2.textContent)"),15); check("dynamic text",js(TH+"(p2.textContent)"),js("p2.textContent"))
js("p2.textContent='Your settings are saved automatically every five minutes.'"); wait(lambda:js(TH+"(p2.textContent)"),15)
win.a_original.setChecked(True); wait(lambda:False,.4); check("original text shown",js("doc.innerText").startswith("Getting started"))
win.a_original.setChecked(False); wait(lambda:False,.4); check("translation back",js(TH+"(p2.textContent)"))
kept=js("doc.innerHTML"); seen=len(dones); win.a_both.trigger(); wait(lambda:len(dones)>=seen+2,40); wait(lambda:False,.6)
Z="[...document.images].filter(i=>i.nextElementSibling&&i.nextElementSibling.style.pointerEvents=='none').length"
check("both: images and text together",win.mode()=="both" and js(Z)==2 and js(TH+"(p2.textContent)") and js("doc.innerHTML")==kept,(win.mode(),js(Z)))
win.view.grab().save("tests/app_both.png")
win.a_images.trigger(); wait(lambda:False,.5); check("both to images: text back, images stay",js(Z)==2 and js("doc.innerText.includes('release notes')"),(len(dones)-seen,js(Z)))
win.a_page.trigger(); wait(lambda:js(TH+"(p2.textContent)"),20); check("images to page: overlays gone",js(Z)==0)
win.a_page.trigger(); wait(lambda:False,.5); check("stop restores page",win.mode()=="off" and js("doc.innerText.includes('release notes')&&!/[ก-๙]/.test(p1.textContent+li.textContent)"))
RM=js("mix.innerHTML"); win.saved_series["t"]="note"; check("series matched by title",win.series()==("t","note"))
win.view.load(QUrl("http://other.test:8791/")); wait(lambda:win.host=="other.test",5); check("new site starts off",win.mode()=="off")
check("reordered paragraph restored exactly",RM==check_mix,RM)
s="https://www.google.com/sorry/index?continue=https://www.google.com/search%3Fq%3Druri%2Bdragon%2Braw%26start%3D10&q=EhAB"
check("google check page recognised",M.refused_search(QUrl(s))=="ruri dragon raw" and M.refused_search(QUrl("https://www.google.com/search?q=a")) is None and M.refused_search(QUrl("https://evil.test/sorry/?continue=x")) is None)
went=[]; load=win.view.load; win.view.load=went.append; win._url(QUrl(s)); shown=win.popup.isVisible(); win.popup.click(); win.view.load=load
check("offers duckduckgo",shown and went and went[0].toString()=="https://duckduckgo.com/?q=ruri dragon raw",went)
names=lambda:load_config()["bookmarks"]
from common import load_config
first=dict(names()); wait(lambda:win.view.title()=="t",5)
check("star empty on new page",win.star.text()=="☆"); win.star.click()
check("page saved",win.star.text()=="★" and names().get("t")=="http://other.test:8791/",names())
win.view.load(QUrl("http://reader.test:8791/?a=1&b=2")); wait(lambda:win.view.url().query()=="a=1&b=2" and win.page.title()=="t",8); s1=win.star.text(); win._toggle_mark()
check("same title kept apart",s1=="☆" and names().get("t (2)")=="http://reader.test:8791/?a=1&b=2",names())
win._fill_marks(); check("menu lists all",len(win.marks_menu.actions())==len(first)+2)
win.home(); wait(lambda:js("document.title")=="หน้าแรก",8); check("home shows saved",js("[...document.links].map(a=>a.href).includes('http://reader.test:8791/?a=1&b=2')") and win.star.text()=="☆"); win.grab().save("tests/app_home.png")
win._toggle_mark(); check("home itself not saved",len(names())==len(first)+2)
[a for a in win.marks_menu.actions() if a.text()=="t"][0].trigger(); wait(lambda:win.host=="other.test",8); check("opens from menu, star filled",win.star.text()=="★")
win.star.click(); check("removed",win.star.text()=="☆" and "t" not in names() and "t (2)" in names())
from PySide6.QtWidgets import QMessageBox
E=win.bridge.engine; files=lambda:sorted(p.name for p in E.cache.glob("*.json")); rows=lambda:E.db.execute("select count(*) from t").fetchone()[0]
check("translations saved",len(files())==2 and rows()>5,(len(files()),rows()))
menu={a.text():a for a in win.keep_menu.actions()}; check("default 30 days",menu["30 วัน"].isChecked())
old=time.time()-10*86400; os.utime(E.cache/files()[0],(old,old)); E.db.execute("update t set at=? where rowid=(select min(rowid) from t)",(old,)); E.db.commit(); r0=rows()
from engine import Engine
from common import load_config
menu["ตลอด"].trigger(); Engine(load_config()); check("forever keeps old",load_config()["keep_days"]==0 and len(files())==2 and rows()==r0)
menu["7 วัน"].trigger(); Engine(load_config()); check("7 days drops only old",load_config()["keep_days"]==7 and len(files())==1 and rows()==r0-1)
QMessageBox.question=lambda *a:QMessageBox.StandardButton.No; win._clear_saved(); check("clear cancelled",len(files())==1)
QMessageBox.question=lambda *a:QMessageBox.StandardButton.Yes; win._clear_saved(); check("clear all",files()==[] and rows()==0)
win.grab().save("tests/app_window.png")
(ok or print((M.DATA/"app.log").read_text("utf-8")[-3000:]))
print("RESULT","ok" if ok else "FAILED",flush=True); win.close(); M.finish(app,win,0 if ok else 1)
