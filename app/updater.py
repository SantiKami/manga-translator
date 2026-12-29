"""อัปเดตตัวโปรแกรมจาก GitHub Releases: ดาวน์โหลด ตรวจ SHA-256 แล้วเตรียมไว้ให้ launcher สลับตอนเปิดครั้งหน้า"""
import hashlib, io, re, shutil, zipfile
from pathlib import PurePosixPath
import requests

from common import DATA, VERSION

ASSET = "manga-translator-app.zip"
REQUIRED = {"main.py", "engine.py", "VERSION", "pyproject.toml", "uv.lock"}


def parse(v):
    m = re.fullmatch(r"v?(\d+)\.(\d+)\.(\d+)", v.strip())
    if not m:
        raise ValueError(f"เลขเวอร์ชันผิดรูปแบบ: {v!r}")
    return tuple(map(int, m.groups()))


def check(repo, api="https://api.github.com"):
    """คืนเวอร์ชันใหม่ที่เตรียมไว้แล้ว หรือ None ถ้าไม่มีอะไรใหม่"""
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo or ""):
        return None
    r = requests.get(f"{api}/repos/{repo}/releases/latest", timeout=15, headers={"Accept": "application/vnd.github+json"})
    if r.status_code == 404:
        return None
    r.raise_for_status()
    rel = r.json()
    tag = rel["tag_name"]
    bad = DATA / "bad-version"
    if parse(tag) <= parse(VERSION) or (bad.exists() and bad.read_text().strip() == tag.lstrip("v")):
        return None
    ready = DATA / "update-ready"
    if ready.exists() and (ready / "VERSION").read_text().strip() == tag.lstrip("v"):
        return tag.lstrip("v")
    asset = next((a for a in rel["assets"] if a["name"] == ASSET), None)
    if not asset or not (asset.get("digest") or "").startswith("sha256:"):
        raise ValueError("release ไม่มีไฟล์อัปเดตหรือไม่มีค่า SHA-256")
    data = requests.get(asset["browser_download_url"], timeout=60).content
    if hashlib.sha256(data).hexdigest() != asset["digest"][7:]:
        raise ValueError("SHA-256 ของไฟล์อัปเดตไม่ตรง")
    staging = DATA / "update-staging"
    shutil.rmtree(staging, ignore_errors=True)
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        names = [n for n in z.namelist() if not n.endswith("/")]
        for n in names:
            p = PurePosixPath(n)
            if p.is_absolute() or ".." in p.parts or "\\" in n or ":" in n:
                raise ValueError(f"พาธในไฟล์อัปเดตไม่ปลอดภัย: {n}")
        if not REQUIRED <= set(names):
            raise ValueError("ไฟล์อัปเดตไม่ครบ")
        z.extractall(staging)
    if parse((staging / "VERSION").read_text()) != parse(tag):
        raise ValueError("เลขเวอร์ชันในไฟล์ไม่ตรงกับ release")
    shutil.rmtree(ready, ignore_errors=True)
    staging.rename(ready)
    return tag.lstrip("v")
