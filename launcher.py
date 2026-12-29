"""เปิดโปรแกรม: สลับเวอร์ชันที่ดาวน์โหลดไว้ ติดตั้งไลบรารีให้ตรง และย้อนกลับเองถ้าเวอร์ชันใหม่เปิดไม่ขึ้น
ใช้เฉพาะไลบรารีมาตรฐาน เพราะรันก่อนที่ environment ของโปรแกรมจะพร้อม"""
import ctypes, os, shutil, subprocess, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
APP, OLD = ROOT / "app", ROOT / "app.old"
DATA = Path(os.environ.get("MANGA_TRANSLATOR_DATA") or Path.home() / ".manga-translator")
VENV = Path(os.environ.get("MANGA_TRANSLATOR_VENV") or Path.home() / ".manga-translator-venv")  # พาธสั้น กัน DLL โหลดไม่ได้
READY, HEALTHY = DATA / "update-ready", DATA / "healthy"
NO_WINDOW = 0x08000000


def log(msg):
    DATA.mkdir(parents=True, exist_ok=True)
    with open(DATA / "launcher.log", "a", encoding="utf-8") as f:
        f.write(msg.rstrip() + "\n")


def sync():
    env = {**os.environ, "UV_PROJECT_ENVIRONMENT": str(VENV)}
    env.pop("VIRTUAL_ENV", None)
    r = subprocess.run(["uv", "sync", "--frozen", "--no-dev", "--project", str(APP)], env=env, creationflags=NO_WINDOW,
                       capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode:
        log("uv sync: " + r.stderr)
    return r.returncode == 0


def run():
    HEALTHY.unlink(missing_ok=True)
    py = VENV / "Scripts" / "pythonw.exe"
    code = subprocess.run([str(py), str(APP / "main.py"), *sys.argv[1:]]).returncode
    return HEALTHY.exists() or code == 0


def main():
    updating = READY.exists()
    if updating:
        new = (READY / "VERSION").read_text().strip()
        shutil.rmtree(OLD, ignore_errors=True)
        APP.rename(OLD)
        shutil.copytree(READY, APP)
        shutil.rmtree(READY)
        log(f"ติดตั้งเวอร์ชัน {new}")
    if sync() and run():
        return 0
    if updating:
        (DATA / "bad-version").write_text(new)
        log(f"เวอร์ชัน {new} เปิดไม่ขึ้น ย้อนกลับเวอร์ชันเดิม")
        shutil.rmtree(APP)
        OLD.rename(APP)
        if sync() and run():
            return 0
    if not os.environ.get("MANGA_TRANSLATOR_QUIET"):
        ctypes.windll.user32.MessageBoxW(0, f"เปิดโปรแกรมไม่สำเร็จ ดูรายละเอียดที่\n{DATA}", "Manga Translator", 0x10)
    return 1


if __name__ == "__main__":
    sys.exit(main())
