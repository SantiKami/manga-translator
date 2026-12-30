"""โมเดลต้องออกจากการ์ดจอเมื่อปิดโปรแกรม และกลับมาเองถ้าถูกเอาออกระหว่างใช้ (ใช้ LM Studio จริง ห้ามรันพร้อม test_app)"""
import json,os,subprocess,sys,tempfile,time
sys.path[:0]=["app"]
if len(sys.argv)>1:  # โปรเซสลูก: เปิดโปรแกรมจริงแล้วปิดตามสถานการณ์
    how=sys.argv[1]; sys.argv=["x"]
    import main as M
    from PySide6.QtCore import QTimer
    app,win=M.main(); t0=time.time()
    def tick():
        ready="พร้อม" in win.msg.text()
        if how=="loading" and time.time()-t0>4.5 or how=="ready" and ready: win.close()
    t=QTimer(); t.timeout.connect(tick); t.start(100); code=app.exec(); print("closed after",round(time.time()-t0,1),flush=True); M.finish(app,win,code)
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); os.environ["PYTHONIOENCODING"]="utf-8"
from engine import Translator,lms_exe,IDLE
from common import load_config
def lms(*a): return subprocess.run([lms_exe(),*a],capture_output=True,text=True,encoding="utf-8",errors="replace")
def ps(): s=lms("ps","--json").stdout; return json.loads(s[s.index("["):])
ok=True
def check(n,v,info=""):
    global ok; ok&=bool(v); print("PASS" if v else "FAIL",n,info,flush=True)
if ps(): sys.exit("มีโมเดลโหลดอยู่แล้ว เอาออกก่อนทดสอบ")
for how in("ready","loading"):
    t=time.time(); r=subprocess.run([sys.executable,__file__,how],capture_output=True,text=True,encoding="utf-8",timeout=60); time.sleep(1)
    check(f"freed when closed while {how}",r.returncode==0 and ps()==[],(r.stdout.strip(),f"exit after {time.time()-t:.1f}s",[m["identifier"] for m in ps()]))
cfg=load_config(); T=Translator(cfg); T.ensure_ready(); m=ps()
check("idle limit set",m and m[0]["ttlMs"]==IDLE*1000,m and m[0]["ttlMs"])
lms("unload",cfg["llm_model"]); got={}; t=time.time(); T.web(["Good morning"],got.__setitem__); m=ps()
check("comes back after idle unload",got and len(m)==1 and m[0]["contextLength"]==8192 and m[0]["ttlMs"]==IDLE*1000,(got,f"{time.time()-t:.1f}s",m and (m[0]["identifier"],m[0]["contextLength"],m[0]["parallel"],m[0]["ttlMs"])))
U=Translator(cfg); U.ensure_ready(); U.release(); check("model loaded by someone else is left alone",len(ps())==1)
T.release(); check("released",ps()==[]); print("RESULT","ok" if ok else "FAILED"); sys.exit(not ok)
