"""ทดสอบบนเครื่องจริงที่เสียบ USB: เทียบ OCR กับโปรแกรมบนคอม แล้วแปลภาพจริง
ใช้: python android/tests/device.py ภาพ...  (ลงแอพ แอพทดสอบ และโมเดลไว้ก่อน; --ocr = ไม่ต้องแปล)
     python android/tests/device.py --app  เปิดแอพจริงกับเว็บจำลอง (เติม --e4b เพื่อใช้ตัวใหญ่ หรือ --quick เพื่อข้ามส่วนที่ต้องแปล หรือ --update เพื่อลองอัปเดตจนถึงหน้าต่างของระบบ)"""
import hashlib, json, subprocess, sys, threading, time
from difflib import SequenceMatcher
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import cv2, numpy as np
ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "app"))
from engine import Ocr, group
APP = "io.github.santikami.manga"; DIR = "/data/local/tmp/manga"; OUT = ROOT / "android/build/device"; OUT.mkdir(parents=True, exist_ok=True)
def adb(*a, ok=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if ok and r.returncode: sys.exit(r.stdout + r.stderr)
    return r.stdout
MODEL = "E4B" if "--e4b" in sys.argv else "E2B"
def pull(name):  # ผลลัพธ์อยู่ในพื้นที่ส่วนตัวของแอพ
    (OUT / name).write_bytes(subprocess.run(["adb", "exec-out", "run-as", APP, "cat", f"files/test/{name}"], capture_output=True).stdout)
def run(test):
    t = time.time(); r = adb("shell", "am", "instrument", "-w", "-e", "model", MODEL, "-e", "class", f"{APP}.PipelineTest#{test}", f"{APP}.test/androidx.test.runner.AndroidJUnitRunner")
    print(f"{test}: {'ok' if 'OK (1 test)' in r else 'FAILED'} {time.time() - t:.0f}s", flush=True)
    if "OK (1 test)" not in r: print(r[-2500:]); return None
    f = {"ocr": "ocr.json", "translate": "translate.json"}[test]; pull(f); return json.loads((OUT / f).read_text("utf-8"))
if "--app" in sys.argv:
    pages = {n: (ROOT / f"tests/page_{n}.png").read_bytes() for n in ("en", "ja")}
    HEAD = "<!doctype html><title>t</title><meta name=viewport content='width=device-width'><style>img{max-width:100%;display:block;margin:auto}</style><script>drawn=0;const d=CanvasRenderingContext2D.prototype.drawImage;CanvasRenderingContext2D.prototype.drawImage=function(...a){if(a[0] instanceof ImageBitmap)drawn++;return d.apply(this,a)}</script>"
    BOTH = """<div class=x id=ad_top style="height:60px;background:red">AD</div><script>adRan=0</script><script src="https://securepubads.g.doubleclick.net/tag/js/gpt.js" onload="adRan=1" onerror="adRan=-1"></script>
<div id=doc><h2>Getting started</h2><p id=p1>Before you install the package, read the <a href="/x">release notes</a> and run <code>npm install</code> in your project folder.</p><p id=p2>Your settings are saved automatically every five minutes.</p></div>
<p id=out><a href="http://localhost:8795/text" target=_blank style="font-size:30px">open other site</a></p><img src=/en.png>"""
    UPDATE = "--update" in sys.argv; FAKE = (ROOT / "android/app/build/outputs/apk/debug/app-debug.apk").read_bytes() if UPDATE else b"not a real apk" * 50000
    class H(BaseHTTPRequestHandler):
        def log_message(s, *a): pass
        def do_GET(s):
            s.path = s.path.split("?")[0]; other = s.server.server_port == 8796; code, kind, extra = 200, "text/html; charset=utf-8", []
            if other or s.path.endswith(".png"):
                kind = "image/png"; body = pages["ja" if "ja" in s.path else "en"]
                if other and (s.headers.get("Referer") != "http://manga.localhost:8795/" or "Mozilla" not in s.headers.get("User-Agent", "")): code, body = 403, b""
            elif s.path == "/both": body = (HEAD.replace("width=device-width", "width=device-width,user-scalable=no,maximum-scale=1") + BOTH).encode()
            elif s.path == "/reader": body = (HEAD + """<div id=r></div><script>made=0;const make=()=>fetch('/en.png').then(r=>r.blob()).then(b=>{const i=new Image;i.src=URL.createObjectURL(b);i.onload=()=>{made++;r.replaceChildren(i)}});make();addEventListener('resize',make)</script>""").encode()
            elif s.path == "/two": body = (HEAD + "<body style='margin:0'><img src=/en.png><div style='height:calc(140vh - 144.4vw)'></div><img src=/ja.png>").encode()
            elif s.path == "/cross": body = (HEAD + "<img src=http://127.0.0.1:8796/en.png><img src=http://127.0.0.1:8796/ja.png>").encode()
            elif s.path == "/text": body = (HEAD + "<p>hello").encode()
            elif s.path == "/app.apk": kind, body = "application/octet-stream", FAKE
            elif s.path.endswith("/releases/latest"): kind, body = "application/json", json.dumps({"tag_name": "v9.9.9", "assets": [{"name": "manga-translator.apk", "digest": "sha256:" + hashlib.sha256(FAKE).hexdigest(), "browser_download_url": "http://127.0.0.1:8795/app.apk"}]}).encode()
            else: code, body = 404, b""
            s.send_response(code); s.send_header("Content-Type", kind); s.send_header("Content-Length", str(len(body))); s.end_headers(); s.wfile.write(body)
    for port in (8795, 8796):
        threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", port), H).serve_forever, daemon=True).start(); adb("reverse", f"tcp:{port}", f"tcp:{port}")
    try:
        t = time.time(); r = adb("shell", "am", "instrument", "-w", "-e", "model", MODEL, *(["-e", "update", "1"] if UPDATE else []), "-e", "class", f"{APP}.AppTest#updates" if UPDATE else f"{APP}.AppTest#zooming" if "--zoom" in sys.argv else f"{APP}.AppTest#browses,{APP}.PartsTest" if "--quick" in sys.argv else f"{APP}.AppTest,{APP}.PartsTest", f"{APP}.test/androidx.test.runner.AndroidJUnitRunner"); good = "\nOK (" in r
        print("PASS" if good else "FAIL", f"app {time.time() - t:.0f}s"); good or print(r[:2500])
        for n in ("offer", "install") if UPDATE else () if "--zoom" in sys.argv else ("zoom",) if "--quick" in sys.argv else ("home", "images", "both", "zoom"): pull(f"app_{n}.png")
    finally:
        for port in (8795, 8796): adb("reverse", "--remove", f"tcp:{port}", ok=False)
    sys.exit(not good)
if "--site" in sys.argv:
    r = adb("shell", "am", "instrument", "-w", "-e", "model", MODEL, "-e", "url", sys.argv[sys.argv.index("--site") + 1], "-e", "class", f"{APP}.AppTest#site", f"{APP}.test/androidx.test.runner.AndroidJUnitRunner")
    print("PASS site" if "\nOK (" in r else r[:1500]); [pull(f"app_{n}.png") for n in ("site0", "site")]; sys.exit()
images = [Path(p) for p in sys.argv[1:] if not p.startswith("--")]
adb("shell", "rm", "-rf", DIR); adb("shell", "mkdir", "-p", DIR)
for i, p in enumerate(images): adb("push", str(p), f"{DIR}/in_{i:02d}{p.suffix}")
got = run("ocr"); bad = got is None
pc = Ocr()
for i, p in enumerate(images if got else []):
    img = cv2.imdecode(np.fromfile(p, np.uint8), 1); lines = pc.read(img); want = [b.text for b in group(lines, img.shape)]
    g = got[f"in_{i:02d}{p.suffix}"]; same = SequenceMatcher(None, "\n".join(want), "\n".join(g["bubbles"]), False).ratio()
    bad |= same < 0.95
    print("PASS" if same >= 0.95 else "FAIL", p.name, f"{img.shape[1]}x{img.shape[0]} {g['ms']} ms, {len(g['bubbles'])}/{len(want)} bubbles, text match {same:.3f}")
    if same < 0.95: print("  pc    ", want, "\n  device", g["bubbles"])
if "--ocr" in sys.argv: sys.exit(bad)
got = run("translate"); bad |= got is None
if got:
    print("model", got["backend"], "load", got["load_ms"], "ms")
    for i, p in enumerate(images):
        k = f"in_{i:02d}{p.suffix}"; g = got[k]; bad |= g["done"] < g["all"]; n = k.replace("in_", "out_") + ".png"
        print("PASS" if g["done"] == g["all"] else "FAIL", p.name, f"{g['done']}/{g['all']} in {g['ms'] / 1000:.1f}s, first bubble {g['first_ms'] / 1000:.1f}s")
        for s, d in g["lines"]: print("   ", s, "=>", d)
        pull(n)
adb("shell", "rm", "-rf", DIR); adb("shell", "run-as", APP, "rm", "-rf", "files/test")
print("RESULT", "FAILED" if bad else "ok"); sys.exit(bad)
