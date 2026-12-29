"""ทดสอบอัปเดต + ย้อนกลับ ด้วยโปรแกรมจำลองและ GitHub API จำลอง ในโฟลเดอร์ชั่วคราว"""
import hashlib,http.server,io,json,os,shutil,subprocess,sys,tempfile,threading,zipfile
from pathlib import Path
R=Path(tempfile.mkdtemp()); D=R/"data"; D.mkdir()
os.environ.update(MANGA_TRANSLATOR_DATA=str(D),MANGA_TRANSLATOR_VENV=str(R/"venv"),MANGA_TRANSLATOR_QUIET="1")
GOOD="import os,pathlib;d=pathlib.Path(os.environ['MANGA_TRANSLATOR_DATA']);v=(pathlib.Path(__file__).parent/'VERSION').read_text();(d/'healthy').write_text(v);(d/'ran').open('a').write(v+' ')"
PY='[project]\nname="t"\nversion="0"\nrequires-python=">=3.12,<3.13"\ndependencies=[]\n'
(R/"p").mkdir(); (R/"p/pyproject.toml").write_text(PY); subprocess.run(["uv","lock","--project",str(R/"p")],check=True,capture_output=True)
LOCK=(R/"p/uv.lock").read_text()
def files(v,main): return {"main.py":main,"engine.py":"","VERSION":v,"pyproject.toml":PY,"uv.lock":LOCK}
(R/"root/app").mkdir(parents=True); shutil.copy("launcher.py",R/"root")
for n,t in files("0.1.0",GOOD).items(): (R/"root/app"/n).write_text(t)
rel={}
def publish(v,main,tamper=False,extra=None):
    b=io.BytesIO()
    with zipfile.ZipFile(b,"w") as z:
        for n,t in {**files(v,main),**(extra or {})}.items(): z.writestr(n,t)
    rel.update(data=b.getvalue(),json={"tag_name":"v"+v,"assets":[{"name":"manga-translator-app.zip","digest":"sha256:"+("0"*64 if tamper else hashlib.sha256(b.getvalue()).hexdigest()),"browser_download_url":URL+"/z"}]})
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(s): s.send_response(200); s.end_headers(); s.wfile.write(rel["data"] if s.path=="/z" else json.dumps(rel["json"]).encode())
    def log_message(*a): pass
srv=http.server.ThreadingHTTPServer(("127.0.0.1",0),H); URL=f"http://127.0.0.1:{srv.server_port}"; threading.Thread(target=srv.serve_forever,daemon=True).start()
sys.path.insert(0,"app"); import updater
ok=True
def check(n,v):
    global ok; ok&=bool(v); print("PASS" if v else "FAIL",n,flush=True)
def refused():
    try: updater.check("a/b",URL); return False
    except ValueError: return not (D/"update-ready").exists()
def launch(): return subprocess.run([sys.executable,str(R/"root/launcher.py")]).returncode
cur=lambda:(R/"root/app/VERSION").read_text()
updater.VERSION="0.1.0"
publish("0.2.0",GOOD,tamper=True); check("wrong sha256 refused",refused())
publish("0.2.0",GOOD,extra={"../evil.py":"x"}); check("path traversal refused",refused())
publish("0.1.0",GOOD); check("same version ignored",updater.check("a/b",URL) is None)
check("no repo = off",updater.check("",URL) is None)
publish("0.2.0",GOOD); check("0.2.0 staged",updater.check("a/b",URL)=="0.2.0")
check("0.2.0 installed and ran",launch()==0 and cur()=="0.2.0" and (D/"ran").read_text().split()==["0.2.0"])
updater.VERSION="0.2.0"
publish("0.3.0","raise SystemExit(1)"); updater.check("a/b",URL)
check("broken 0.3.0 rolled back",launch()==0 and cur()=="0.2.0" and (D/"ran").read_text().split()==["0.2.0","0.2.0"])
check("0.3.0 not retried",updater.check("a/b",URL) is None)
publish("0.3.1",GOOD); check("0.3.1 accepted",updater.check("a/b",URL)=="0.3.1" and launch()==0 and cur()=="0.3.1")
print("RESULT","ok" if ok else "FAILED"); shutil.rmtree(R,ignore_errors=True); sys.exit(not ok)
