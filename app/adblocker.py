"""บล็อกโฆษณาด้วยเอนจินโอเพนซอร์สของ Brave (adblock-rust) รายการกรองอัปเดตเองทุก 24 ชม."""
import hashlib, logging, threading, time
import adblock, requests
from PySide6.QtWebEngineCore import QWebEngineUrlRequestInfo as Info, QWebEngineUrlRequestInterceptor

from common import DATA

T = Info.ResourceType
TYPES = {T.ResourceTypeSubFrame: "sub_frame", T.ResourceTypeStylesheet: "stylesheet", T.ResourceTypeScript: "script",
         T.ResourceTypeImage: "image", T.ResourceTypeFontResource: "font", T.ResourceTypeMedia: "media",
         T.ResourceTypeObject: "object", T.ResourceTypeXhr: "xmlhttprequest", T.ResourceTypePing: "ping",
         T.ResourceTypeFavicon: "image", T.ResourceTypeWebSocket: "websocket"}
MAX_AGE = 24 * 3600


class AdBlocker(QWebEngineUrlRequestInterceptor):
    def __init__(self, urls, parent=None):
        super().__init__(parent)
        self.engine, self.enabled, self.blocked, self.urls = None, True, 0, urls
        self.dir = DATA / "filters"; self.dir.mkdir(exist_ok=True)
        self.lock = threading.Lock()
        self._build()  # ใช้รายการที่เก็บไว้ทันที หน้าต่างหลักจะเรียก refresh() เพื่อเช็กของใหม่เบื้องหลัง

    def _path(self, url):
        return self.dir / (hashlib.sha256(url.encode()).hexdigest()[:16] + ".txt")

    def _build(self):
        texts = [p.read_text("utf-8") for u in self.urls if (p := self._path(u)).exists()]
        if texts:
            fs = adblock.FilterSet()
            for t in texts:
                fs.add_filter_list(t)
            self.engine = adblock.Engine(fs)

    def refresh(self):
        threading.Thread(target=self._refresh, daemon=True).start()

    def _refresh(self):
        with self.lock:
            self._update_lists()

    def _update_lists(self):
        changed = False
        for url in self.urls:
            p = self._path(url)
            if p.exists() and time.time() - p.stat().st_mtime < MAX_AGE:
                continue
            try:
                r = requests.get(url, timeout=30)
                r.raise_for_status()
                r.encoding = "utf-8"
                if "[adblock" not in r.text[:200].lower() or len(r.text) < 1000:
                    raise ValueError("ไฟล์ที่ได้ไม่ใช่รายการกรอง")
                tmp = p.with_suffix(".tmp"); tmp.write_text(r.text, "utf-8"); tmp.replace(p)
                changed = True
            except (requests.RequestException, ValueError, OSError) as e:
                logging.warning("อัปเดตรายการกรอง %s ไม่สำเร็จ ใช้ของเดิม: %s", url, e)
        if changed:
            self._build()

    def matches(self, url, source, kind):
        try:
            return bool(self.enabled and self.engine and self.engine.check_network_urls(url, source, kind).matched)
        except Exception:  # URL แปลกๆ ทำให้เอนจินโยน error ได้ ปล่อยผ่านดีกว่าทำหน้าเว็บพัง
            return False

    def interceptRequest(self, info):
        url = info.requestUrl()
        if url.scheme() not in ("http", "https", "ws", "wss"):
            return
        kind = TYPES.get(info.resourceType())
        if kind and self.matches(url.toString(), info.firstPartyUrl().toString(), kind):
            self.blocked += 1
            info.block(True)

    def hide_selectors(self, url, classes=(), ids=()):
        if not (self.enabled and self.engine):
            return []
        try:
            r = self.engine.url_cosmetic_resources(url)
            out = list(r.hide_selectors) if not classes and not ids else []
            if not r.generichide:
                out += self.engine.hidden_class_id_selectors(list(classes), list(ids), r.exceptions)
            return out
        except Exception:
            return []
