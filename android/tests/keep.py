"""ใช้แอพจริงบนเครื่องที่ปลดล็อกอยู่: แปล สลับไปแอพอื่น กลับมาแปลต่อโดยไม่เปิดโมเดลใหม่ แล้วปัดแอพทิ้ง (ต้องลง APK แบบ debug)
ใช้: python android/tests/keep.py  การตั้งค่าของแอพถูกคืนหลังจบ"""
import re, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import cv2, numpy as np
APP = "io.github.santikami.manga"; IMG = {}
for n in ("en", "ja"):  # มุมภาพต่างกันทุกครั้ง จะได้ไม่มาจากคำแปลที่เก็บไว้
    img = cv2.imread(str(Path(__file__).resolve().parents[2] / f"tests/page_{n}.png")); img[:16, :16] = np.random.randint(0, 256, 3); IMG[n] = cv2.imencode(".png", img)[1].tobytes()
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
class H(BaseHTTPRequestHandler):
    def log_message(s, *a): pass
    def do_GET(s):
        n = s.path[1:3]; body = IMG.get(n) if s.path.endswith(".png") else f"<!doctype html><title>k</title><meta name=viewport content='width=device-width'><img src=/{n}.png?{time.time()}.png style='width:100%'><script>document.addEventListener('visibilitychange',()=>{{if(document.hidden)document.images[0].src='/ja.png'}})</script>".encode()  # กลับมาแล้วเจอภาพใหม่
        s.send_response(200); s.send_header("Content-Type", "image/png" if s.path.endswith(".png") else "text/html"); s.end_headers(); s.wfile.write(body or b"")
ok = True
def check(n, v, info=""):
    global ok; ok &= bool(v); print("PASS" if v else "FAIL", n, info, flush=True)
def until(f, sec):
    end = time.time() + sec
    while time.time() < end:
        if v := f(): return v
        time.sleep(.5)
def tap(text):
    def find():
        m = re.search(rf'text="{re.escape(text)}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sh("uiautomator dump /sdcard/manga-ui.xml >/dev/null; cat /sdcard/manga-ui.xml; rm /sdcard/manga-ui.xml")); return m and [int(x) for x in m.groups()]
    b = until(find, 12); check("button " + text, b); b and sh(f"input tap {(b[0] + b[2]) // 2} {(b[1] + b[3]) // 2}")
pages = lambda: re.findall(r"page \S+ ocr.*", sh("logcat -d -s manga"))
state = lambda: (sh(f"pidof {APP}").strip(), int(sh(f"cat /proc/$(pidof {APP})/oom_score_adj").strip() or 9999))
memory = lambda: int((re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {APP}")) or [0, 0])[1]) // 1024
service = lambda: "isForeground=true" in sh(f"dumpsys activity services {APP}")
if "isKeyguardShowing=true" in sh("dumpsys window"): sys.exit("ปลดล็อกมือถือก่อน")
saved = lambda: set(sh(f"run-as {APP} ls files/pages 2>/dev/null").split()); before = saved(); prefs = sh(f"run-as {APP} cat shared_prefs/app.xml"); allowed = "POST_NOTIFICATIONS: granted=true" in sh(f"dumpsys package {APP}")
threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", 8795), H).serve_forever, daemon=True).start(); subprocess.run(["adb", "reverse", "tcp:8795", "tcp:8795"], capture_output=True)
def put(xml): subprocess.run(["adb", "shell", f"run-as {APP} sh -c 'mkdir -p shared_prefs; cat > shared_prefs/app.xml'"], input=xml.encode())
try:
    sh(f"am force-stop {APP}"); base = [l for l in prefs.splitlines() if "<" in l and 'name="url"' not in l and "</map>" not in l and "<map />" not in l] or ["<?xml version='1.0' encoding='utf-8' standalone='yes' ?>"]
    if not any("<map>" in l for l in base): base.append("<map>")
    put("\n".join(base + ['<string name="url">http://keep.localhost:8795/en</string>', "</map>"]))
    sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS; logcat -c; am start -W -n {APP}/.MainActivity"); time.sleep(3)
    tap("แปลรูป"); check("first page", until(lambda: len(pages()) == 1, 90), pages()); check("notification service", service()); note = sh("dumpsys notification --noredact")
    check("notification shown", "พร้อมแปลต่อ" in note); pid, adj = state(); full = memory(); print("  in front", pid, adj, full, "MB")
    sh("input keyevent KEYCODE_HOME"); time.sleep(4); print("  at home", *state()); check("ranked above cached apps", state()[1] <= 250, state())
    for a in ("com.android.settings", "com.sec.android.app.camera", "com.android.vending", "com.google.android.apps.maps"):
        sh(f"monkey -p {a} -c android.intent.category.LAUNCHER 1"); time.sleep(5); print("  after", a, *state(), memory(), "MB")
    check("same process, model kept", state()[0] == pid and memory() > full * .7); sh("input keyevent KEYCODE_HOME; logcat -c"); time.sleep(1)
    sh(f"am start -W -n {APP}/.MainActivity"); back = time.time()
    check("translates again at once", until(pages, 60), f"{time.time() - back:.0f}s {pages()}"); check("no model reload", pages() and all("load 0 ms" in p for p in pages()))
    task = re.search(rf"taskId=(\d+): {re.escape(APP)}", sh("am stack list")); sh("input keyevent KEYCODE_HOME"); time.sleep(1); sh(f"am stack remove {task[1]}"); time.sleep(6)
    left = memory(); check("swiped away: service gone, memory back", not service() and left < 1000, f"{left} MB, notification {'พร้อมแปลต่อ' in sh('dumpsys notification --noredact')}")
finally:
    sh(f"am force-stop {APP}"); put(prefs); new = saved() - before; new and sh(f"run-as {APP} rm " + " ".join("files/pages/" + f for f in new)); subprocess.run(["adb", "reverse", "--remove", "tcp:8795"], capture_output=True)
    if not allowed: sh(f"pm revoke {APP} android.permission.POST_NOTIFICATIONS; pm clear-permission-flags {APP} android.permission.POST_NOTIFICATIONS user-set user-fixed")
print("RESULT", "ok" if ok else "FAILED"); sys.exit(not ok)
