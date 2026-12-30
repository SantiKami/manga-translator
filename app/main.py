import base64, ctypes, html, json, logging, re, sys, threading, time
from concurrent.futures import ThreadPoolExecutor
from logging.handlers import RotatingFileHandler

import requests
from PySide6.QtCore import QEvent, QFile, QIODevice, QObject, QPointF, QTimer, QUrl, QUrlQuery, Qt, Signal, Slot
from PySide6.QtGui import QAction, QActionGroup, QIcon, QKeySequence, QNativeGestureEvent, QPointingDevice, QPixmap, QPainter, QColor, QFont, QShortcut
from PySide6.QtWebChannel import QWebChannel
from PySide6.QtWebEngineCore import QWebEnginePage, QWebEngineProfile, QWebEngineScript, QWebEngineSettings
from PySide6.QtWebEngineWidgets import QWebEngineView
from PySide6.QtWidgets import (QApplication, QComboBox, QDialog, QDialogButtonBox, QLabel, QLineEdit, QMainWindow, QMenu, QMessageBox, QPlainTextEdit,
                               QPushButton, QToolBar, QToolButton, QVBoxLayout)

import updater
from adblocker import AdBlocker
from common import APP, DATA, MODELS, VERSION, load_config, save_config
from engine import Engine, ModelMissing

WORLD = QWebEngineScript.ScriptWorldId.ApplicationWorld.value
MAX_IMAGE = 40 * 1024 * 1024
ZOOMS = (.25, .33, .5, .67, .8, .9, 1, 1.1, 1.25, 1.5, 1.75, 2, 2.5, 3, 4, 5)
# [กำลังขยายแบบแว่น, มีภาพใหญ่ในจอไหม]
ZOOM_STATE = """JSON.stringify([visualViewport.scale, [...document.images].some(i => { const r = i.getBoundingClientRect();
  return Math.min(r.right, innerWidth) - Math.max(r.left, 0) >= 250 && Math.min(r.bottom, innerHeight) - Math.max(r.top, 0) >= 250; })])"""


def search_url(words):
    u = QUrl("https://duckduckgo.com/"); u.setQuery("q=" + bytes(QUrl.toPercentEncoding(words)).decode())
    return u


def refused_search(u):
    """คำค้นที่ Google กักไว้ที่หน้ายืนยันว่าเป็นคน หรือ None ถ้าไม่ใช่หน้านั้น"""
    if not re.fullmatch(r"(www\.)?google\.[a-z.]+", u.host()) or not u.path().startswith("/sorry/"):
        return None
    full = QUrl.ComponentFormattingOption.FullyDecoded
    target = QUrl(QUrlQuery(u).queryItemValue("continue", full))
    return QUrlQuery(target).queryItemValue("q", full).replace("+", " ").strip() or None


class Bridge(QObject):
    patch = Signal(int, str)
    done = Signal(int, bool)
    text = Signal(int, int, str)
    textDone = Signal(int, bool)
    status = Signal(str)
    switched = Signal(str, str)  # โมเดลที่ขอ, ข้อผิดพลาด ("" = สำเร็จ, "missing" = ยังไม่ได้ดาวน์โหลด)

    def __init__(self, win):
        super().__init__(win)
        self.win, self.engine, self.gen = win, Engine(win.cfg), 0
        self.pool = ThreadPoolExecutor(2)  # OCR หน้าถัดไปได้ระหว่างที่ LLM แปลหน้าปัจจุบัน
        self.text_pool = ThreadPoolExecutor(3)

    def warm_up(self):
        def go():
            self.status.emit("กำลังโหลด AI…")
            try:
                self.engine.warm_up()
                self.status.emit("AI พร้อมใช้งาน")
            except Exception as e:
                logging.exception("warm up"); self.status.emit(f"โหลด AI ไม่สำเร็จ: {e}")
        self.pool.submit(go)

    def switch(self, model):
        def go():
            try:
                self.engine.tr.switch(model); error = ""
            except ModelMissing:
                error = "missing"
            except Exception as e:
                logging.exception("switch model"); error = str(e) or repr(e)
            self.switched.emit(model, error)
        threading.Thread(target=go, daemon=True).start()

    @Slot(result=str)
    def state(self):
        return json.dumps({"mode": self.win.mode(), "visible": not self.win.a_original.isChecked(),
                           "thai": self.win.cfg["target_language"].lower() == "thai"})

    @Slot(str, "QVariantList", "QVariantList", result=str)
    def hideSelectors(self, url, classes, ids):
        return json.dumps(self.win.ads.hide_selectors(url, classes, ids))

    @Slot(int, str, str)
    def translateImage(self, job, data, url):
        self.pool.submit(self._run, self.gen, job, data, url, self.win.view.url().toString(), self.win.profile.httpUserAgent(),
                         *self.win.series())

    def _run(self, gen, job, data, url, page, agent, series, notes):
        if gen != self.gen:  # เปลี่ยนหน้าไปแล้ว
            return
        def emit(signal, *a):
            if gen == self.gen:
                signal.emit(*a)
        try:
            self.status.emit("กำลังแปล…")
            if data:
                raw = base64.b64decode(data)
            else:
                raw = self._fetch(url, page, agent)
            n = self.engine.process(raw, lambda p: emit(self.patch, job, json.dumps(p)), series, notes)
            emit(self.done, job, True)
            self.status.emit(f"แปลแล้ว {n} บอลลูน" if n else "ไม่พบข้อความในภาพนี้")
        except Exception as e:
            logging.exception("translate"); emit(self.done, job, False)
            self.status.emit(f"แปลไม่สำเร็จ: {e}")

    @Slot(int, str)
    def translateTexts(self, job, texts):
        self.text_pool.submit(self._run_text, self.gen, job, json.loads(texts))

    def _run_text(self, gen, job, texts):
        if gen != self.gen:
            return
        ok = True
        try:
            self.status.emit("กำลังแปลหน้าเว็บ…")
            self.engine.translate_texts(texts, lambda i, t: gen == self.gen and self.text.emit(job, i, t))
            self.status.emit("แปลส่วนที่อยู่ใกล้จอแล้ว เลื่อนลงเพื่อแปลต่อ")
        except Exception as e:
            ok = False
            logging.exception("translate text"); self.status.emit(f"แปลไม่สำเร็จ: {e}")
        if gen == self.gen:
            self.textDone.emit(job, ok)

    @staticmethod
    def _fetch(url, page, agent):
        if not url.startswith(("https://", "http://")):
            raise ValueError("อ่านภาพนี้ไม่ได้")
        origin = QUrl(page)
        with requests.get(url, timeout=20, stream=True, headers={
                "User-Agent": agent, "Referer": f"{origin.scheme()}://{origin.host()}/"}) as r:
            r.raise_for_status()
            raw = b""
            for part in r.iter_content(1 << 16):
                raw += part
                if len(raw) > MAX_IMAGE:
                    raise ValueError("ภาพใหญ่เกินไป")
        return raw


class SeriesDialog(QDialog):
    """ข้อมูลประจำเรื่อง: ใช้เองอัตโนมัติเมื่อชื่อเรื่องอยู่ในชื่อหน้าเว็บ"""
    def __init__(self, win, saved, name):
        super().__init__(win)
        self.saved = saved
        self.setWindowTitle("ข้อมูลเรื่อง"); self.resize(520, 420)
        self.name = QComboBox(editable=True); self.name.addItems(sorted(saved)); self.name.setCurrentText(name)
        self.notes = QPlainTextEdit(saved.get(name, ""))
        self.notes.setPlaceholderText("ตัวอย่าง\nรูริ: เด็กสาว ม.ปลาย แทนตัวเองว่า หนู เวลาคุยกับแม่ และ เรา เวลาคุยกับเพื่อน\n"
                                      "แม่ของรูริ: ใจดี ขี้เล่น แทนตัวเองว่า แม่")
        self.name.currentTextChanged.connect(lambda n: n in saved and self.notes.setPlainText(saved[n]))
        b = QDialogButtonBox(QDialogButtonBox.StandardButton.Save | QDialogButtonBox.StandardButton.Cancel)
        b.accepted.connect(self.accept); b.rejected.connect(self.reject)
        v = QVBoxLayout(self)
        for w in (QLabel("ชื่อเรื่อง (ต้องตรงกับที่ปรากฏในชื่อหน้าเว็บ)"), self.name,
                  QLabel("ตัวละคร ความสัมพันธ์ สรรพนาม และคำที่อยากให้ใช้ (ลบให้ว่างเพื่อลบเรื่องนี้)"), self.notes, b):
            v.addWidget(w)


class Window(QMainWindow):
    updated = Signal(str)

    def __init__(self, cfg, url=None):
        super().__init__()
        self.cfg = cfg
        self.setWindowTitle("Manga Translator"); self.resize(1280, 1000)
        self.profile = QWebEngineProfile("reader", self)
        self.profile.setPersistentStoragePath(str(DATA / "browser")); self.profile.setCachePath(str(DATA / "webcache"))
        self.ads = AdBlocker(cfg["adblock_lists"], self)
        self.profile.setUrlRequestInterceptor(self.ads)
        self.view, self.page = QWebEngineView(self), None
        self.page = QWebEnginePage(self.profile, self.view)
        s = self.page.settings()
        s.setAttribute(QWebEngineSettings.WebAttribute.JavascriptCanOpenWindows, False)
        s.setAttribute(QWebEngineSettings.WebAttribute.FullScreenSupportEnabled, True)
        self.page.fullScreenRequested.connect(self._fullscreen)
        self.page.newWindowRequested.connect(self._new_window)
        self.view.setPage(self.page); self.setCentralWidget(self.view)

        bar = QToolBar(); bar.setMovable(False); self.addToolBar(bar)
        for text, tip, fn in (("←", "ย้อนกลับ", self.view.back), ("→", "ไปหน้า", self.view.forward),
                              ("⟳", "โหลดใหม่ (F5)", self.view.reload), ("⌂", "หน้าแรก", self.home)):
            a = QAction(text, self); a.setToolTip(tip); a.triggered.connect(lambda _=0, f=fn: f()); bar.addAction(a)
        self.addr = QLineEdit(); self.addr.returnPressed.connect(self._go); bar.addWidget(self.addr)
        self.marks_menu = QMenu(self); self.marks_menu.aboutToShow.connect(self._fill_marks)
        self.star = QToolButton(); self.star.setText("☆"); self.star.setMenu(self.marks_menu)
        self.star.setPopupMode(QToolButton.ToolButtonPopupMode.MenuButtonPopup)
        self.star.clicked.connect(self._toggle_mark); bar.addWidget(self.star)
        for text, tip, fn in (("−", "ย่อ (Ctrl+−)", lambda: self._zoom(-1)), ("100%", "กลับเป็น 100% (Ctrl+0)", lambda: self._zoom(0)),
                              ("+", "ขยาย (Ctrl++) หรือ Ctrl+ล้อเมาส์", lambda: self._zoom(1))):
            a = QAction(text, self); a.setToolTip(tip); a.triggered.connect(lambda _=0, f=fn: f()); bar.addAction(a)
            if text == "100%":
                self.a_zoom = a
        self.zooms, self.zoom_last, self.wheel = {}, (0, 1), 0  # {เว็บ: (ซูมหน้า, แว่นขยาย)}, (เวลา, แว่นขยาย) ล่าสุด
        def toggle(text, tip, key, checked, fn):
            a = QAction(text, self, checkable=True, checked=checked); a.setToolTip(f"{tip} ({key})")
            a.setShortcut(QKeySequence(key)); a.toggled.connect(fn); bar.addAction(a); return a
        self.a_images = toggle("แปลรูป", "แปลข้อความในภาพ สำหรับมังงะ กดซ้ำเพื่อหยุด", "F2", False, self._mode_changed)
        self.a_page = toggle("แปลทั้งหน้า", "แปลข้อความบนหน้าเว็บ สำหรับเอกสารและบทความ กดซ้ำเพื่อหยุด", "F3", False, self._mode_changed)
        self.a_both = toggle("ข้อความ+รูป", "แปลทั้งข้อความบนหน้าเว็บและข้อความในภาพพร้อมกัน กดซ้ำเพื่อหยุด", "F7", False, self._mode_changed)
        self.modes = QActionGroup(self); self.modes.setExclusionPolicy(QActionGroup.ExclusionPolicy.ExclusiveOptional)
        for a in (self.a_images, self.a_page, self.a_both):
            self.modes.addAction(a)
        bar.addSeparator()
        a = QAction("ข้อมูลเรื่อง", self); a.setToolTip("บอก AI เรื่องตัวละครและสรรพนาม เพื่อให้แปลเข้าบริบท"); a.triggered.connect(self._edit_series); bar.addAction(a)
        self.a_original = toggle("ดูต้นฉบับ", "สลับดูต้นฉบับ", "F4", False, lambda v: self._js(f"setVisible({json.dumps(not v)})"))
        self.a_ads = toggle("บล็อกโฆษณา", "เปิด/ปิดตัวบล็อกโฆษณา", "F6", True, self._toggle_ads)
        self.keep_menu, days = QMenu(self), QActionGroup(self)
        self.keep_menu.addSection("เก็บคำแปลไว้")
        for text, n in (("7 วัน", 7), ("30 วัน", 30), ("1 ปี", 365), ("ตลอด", 0)):
            a = QAction(text, self, checkable=True, checked=cfg["keep_days"] == n); a.setData(n)
            days.addAction(a); self.keep_menu.addAction(a)
        days.triggered.connect(self._set_keep)
        self.keep_menu.addSeparator(); self.keep_menu.addAction("ล้างคำแปลที่เก็บไว้…", self._clear_saved)
        b = QToolButton(); b.setText("คำแปลที่เก็บไว้"); b.setMenu(self.keep_menu)
        b.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup); bar.addWidget(b)
        self.model_menu, self.models = QMenu(self), QActionGroup(self)
        for model, (text, about, _, _) in MODELS.items():
            a = QAction(f"{text}  –  {about}", self, checkable=True); a.setData(model)
            self.models.addAction(a); self.model_menu.addAction(a)
        self.models.triggered.connect(lambda a: self._set_model(a.data()))
        self.model_button = QToolButton(); self.model_button.setMenu(self.model_menu); self.model_button.setToolTip("เลือกความเร็วหรือคุณภาพการแปล")
        self.model_button.setPopupMode(QToolButton.ToolButtonPopupMode.InstantPopup); bar.addWidget(self.model_button)
        self._show_model()
        bar.setStyleSheet("QToolButton{padding:5px 9px;border-radius:5px} QToolButton:hover{background:rgba(128,128,128,.25)}"
                          "QToolButton:checked{background:#c8401f;color:white}")
        self.bar = bar
        self.host_modes, self.host, self.changing = {}, "", False
        self.series_path = DATA / "series.json"
        try:
            self.saved_series = json.loads(self.series_path.read_text("utf-8"))
        except (OSError, ValueError):
            self.saved_series = {}

        self.msg, self.count = QLabel(""), QLabel("")
        self.popup = QPushButton(); self.popup.hide()
        self.popup.setStyleSheet("QPushButton{background:#c8401f;color:white;padding:4px 12px;border:0;border-radius:5px}")
        self.offer_url = QUrl(); self.popup.clicked.connect(lambda: self.view.load(self.offer_url))
        self.statusBar().addWidget(self.msg, 1)
        for w in (self.popup, self.count, QLabel(f"v{VERSION}")):
            self.statusBar().addPermanentWidget(w)

        self.bridge = Bridge(self); self.bridge.status.connect(self.msg.setText); self.bridge.switched.connect(self._model_switched)
        channel = QWebChannel(self.page); channel.registerObject("bridge", self.bridge)
        self.page.setWebChannel(channel, WORLD)
        f = QFile(":/qtwebchannel/qwebchannel.js")
        if not f.open(QIODevice.OpenModeFlag.ReadOnly):
            raise RuntimeError("ไม่พบ qwebchannel.js")
        sc = QWebEngineScript(); sc.setName("mt"); sc.setWorldId(WORLD)
        sc.setInjectionPoint(QWebEngineScript.InjectionPoint.DocumentReady)
        sc.setSourceCode(bytes(f.readAll()).decode() + (APP / "inject.js").read_text("utf-8"))
        self.page.scripts().insert(sc)
        # การถ่างนิ้วถูกส่งให้เว็บเป็น wheel+ctrl ก่อน ถ้าเว็บยกเลิกจะซูมไม่ได้ จึงหยุดไว้ก่อนถึงสคริปต์ของเว็บ
        keep = QWebEngineScript(); keep.setName("mt-zoom"); keep.setWorldId(WORLD); keep.setRunsOnSubFrames(True)
        keep.setInjectionPoint(QWebEngineScript.InjectionPoint.DocumentCreation)
        keep.setSourceCode("addEventListener('wheel', e => { if (e.ctrlKey) e.stopImmediatePropagation(); }, { capture: true, passive: true });")
        self.page.scripts().insert(keep)

        self.view.urlChanged.connect(self._url)
        self.view.titleChanged.connect(lambda t: self.setWindowTitle(f"{t} – Manga Translator"))
        self.page.loadStarted.connect(self._load_started); self.page.loadFinished.connect(lambda _: self._restore_zoom(self.bridge.gen))
        for key, fn in (("F5", self.view.reload), ("F11", self._toggle_full), ("Ctrl+L", self._focus_addr), ("Ctrl+D", self._toggle_mark),
                        ("Ctrl++", lambda: self._zoom(1)), ("Ctrl+=", lambda: self._zoom(1)), ("Ctrl+-", lambda: self._zoom(-1)), ("Ctrl+0", lambda: self._zoom(0))):
            QShortcut(QKeySequence(key), self, activated=fn)
        t = QTimer(self); t.timeout.connect(lambda: self.count.setText(f"บล็อกแล้ว {self.ads.blocked}")); t.start(1000)
        day = QTimer(self); day.timeout.connect(self._maintain); day.start(6 * 3600 * 1000)
        self.updated.connect(lambda v: self.statusBar().addPermanentWidget(QLabel(f"เวอร์ชัน {v} จะติดตั้งเมื่อเปิดครั้งหน้า")))
        self._maintain(); self.bridge.warm_up()
        self.view.load(QUrl(url)) if url else self.home()

    def mode(self):
        return "images" if self.a_images.isChecked() else "page" if self.a_page.isChecked() else "both" if self.a_both.isChecked() else "off"

    def _mode_changed(self, _=None):
        if self.changing:
            return
        self.host_modes[self.host] = self.mode()
        self._js(f"setMode({json.dumps(self.mode())})")
        if self.mode() == "off":
            self.msg.setText("หยุดแปลแล้ว")

    def _set_mode(self, mode):
        self.changing = True
        self.a_images.setChecked(mode == "images"); self.a_page.setChecked(mode == "page"); self.a_both.setChecked(mode == "both")
        self.changing = False

    def _set_keep(self, action):
        n = self.cfg["keep_days"] = action.data()
        save_config(self.cfg)
        self.msg.setText(f"จะลบคำแปลที่เก่ากว่า {action.text()} ทุกครั้งที่เปิดโปรแกรม" if n else "จะเก็บคำแปลไว้ตลอด")

    def _show_model(self):
        now = self.cfg["llm_model"]
        for a in self.models.actions():
            a.setChecked(a.data() == now)
        self.model_button.setText(f"AI: {MODELS[now][0] if now in MODELS else now}")

    def _set_model(self, model):
        if model == self.cfg["llm_model"]:
            return
        self.bridge.gen += 1  # งานที่ยังรอคิวของโมเดลเดิมไม่ต้องทำต่อ แปลใหม่ทั้งหมดหลังสลับเสร็จ
        self.model_button.setEnabled(False)
        self.msg.setText(f"กำลังสลับไปแบบ {MODELS[model][0]}… ราว 10–20 วินาที")
        self.bridge.switch(model)

    def _model_switched(self, model, error):
        name, page = MODELS[model][0], MODELS[model][3]
        self.model_button.setEnabled(True); self._show_model()
        if not error:
            save_config(self.cfg); self.popup.hide(); self.msg.setText(f"ใช้แบบ {name} แล้ว")
        elif error == "missing":
            # บอกบนปุ่ม เพราะแถบสถานะถูกเขียนทับทันทีเมื่อหน้านี้แปลต่อ
            self._offer(f"ยังไม่มีโมเดลแบบ {name} ใน LM Studio – เปิดหน้าดาวน์โหลด", QUrl(page))
        self._js("redo()")
        if error and error != "missing":
            QMessageBox.warning(self, "สลับโมเดลไม่สำเร็จ", f"ยังใช้แบบเดิมอยู่\n{error}")

    def _clear_saved(self):
        if QMessageBox.question(self, "ล้างคำแปลที่เก็บไว้", "ลบคำแปลที่เก็บไว้ทั้งหมดหรือไม่\nครั้งหน้าที่เปิดอ่าน AI จะต้องแปลใหม่ "
                                "ข้อมูลเรื่องที่คุณเขียนไว้จะไม่ถูกลบ") == QMessageBox.StandardButton.Yes:
            self.bridge.engine.forget(time.time() + 1)
            self.msg.setText("ล้างคำแปลที่เก็บไว้แล้ว")

    def series(self):
        """(คีย์ของประวัติบทพูด, ข้อมูลเรื่อง) ของหน้าที่เปิดอยู่"""
        title = self.page.title().casefold()
        for name in sorted(self.saved_series, key=len, reverse=True):
            if name.casefold() in title:
                return name, self.saved_series[name]
        return self.host, ""

    def _edit_series(self):
        name = self.series()[0]
        if name not in self.saved_series:  # เดาชื่อเรื่องจากชื่อหน้า โดยตัดชื่อเว็บและเลขตอนออก
            parts = [p.strip() for p in re.split(r"\s+[-–—|]\s+", self.page.title())]
            parts = [p for p in parts if p and p.casefold().replace(" ", "") not in self.host and not re.match(r"(vol|ch|chapter|page|\d)", p, re.I)]
            name = parts[-1] if parts else ""
        d = SeriesDialog(self, self.saved_series, name)
        if d.exec() and (name := d.name.currentText().strip()):
            notes = d.notes.toPlainText().strip()
            if notes:
                self.saved_series[name] = notes
            else:
                self.saved_series.pop(name, None)
            self.series_path.write_text(json.dumps(self.saved_series, ensure_ascii=False, indent=2), "utf-8")
            self._js("redo()")

    def _js(self, call):
        self.page.runJavaScript(f"window.__mt && __mt.{call}", WORLD)

    def _maintain(self):
        self.ads.refresh()
        def go():
            try:
                if v := updater.check(self.cfg["update_repo"]):
                    self.updated.emit(v)
            except Exception:
                logging.exception("ตรวจอัปเดตไม่สำเร็จ")
        threading.Thread(target=go, daemon=True).start()

    def _toggle_ads(self, on):
        self.ads.enabled = on; self.view.reload()

    def _load_started(self):
        self.bridge.gen += 1; self.popup.hide()

    def _url(self, u):
        web = u.scheme() in ("http", "https")
        self.addr.setText(u.toString() if web else ""); self.addr.setCursorPosition(0)
        self._show_star()
        if u.host() != self.host:  # แต่ละเว็บจำโหมดของตัวเอง เว็บใหม่เริ่มที่ยังไม่แปล
            self.host = u.host(); self._set_mode(self.host_modes.get(self.host, "off"))
            self.msg.setText("เลือก แปลรูป แปลทั้งหน้า หรือ ข้อความ+รูป เมื่อพร้อม" if web and self.mode() == "off" else "")
        if words := refused_search(u):
            self.msg.setText("Google ขอให้ยืนยันว่าเป็นคน ถ้ากดแล้วไม่ผ่าน ให้ค้นต่อใน DuckDuckGo")
            self._offer("ค้นคำนี้ใน DuckDuckGo", search_url(words))

    def _zoom(self, step, at=None):
        """step 1 ขยาย, -1 ย่อ, 0 กลับ 100%; at = จุดที่ให้อยู่กับที่
        เว็บมังงะมักย่อภาพกลับให้พอดีจอ ซูมหน้าเว็บแล้วภาพเท่าเดิม หน้าที่มีภาพใหญ่จึงขยายแบบแว่น (ถ่างนิ้ว) ซึ่งเว็บห้ามไม่ได้"""
        def go(state):
            mag, image = json.loads(state or "[1, false]")
            if time.monotonic() - self.zoom_last[0] < 0.6:  # กดรัว: ค่าที่หน้าเว็บบอกยังตามไม่ทัน
                mag = self.zoom_last[1]
            page, was = self.view.zoomFactor(), mag
            def near(v):
                rest = [z for z in ZOOMS if (z > v + .01 if step > 0 else z < v - .01)]
                return (min(rest) if step > 0 else max(rest)) if rest else v
            if step == 0:
                page = mag = 1
            elif mag > 1.01 or (step > 0 and image and page > .99):
                mag = min(4, max(1, near(mag)))  # เบราว์เซอร์ขยายแบบแว่นได้ไม่เกิน 4 เท่า
            else:
                page = near(page)
            self._apply_zoom(page, mag, was, at)
        self.page.runJavaScript(ZOOM_STATE, WORLD, go)

    def _apply_zoom(self, page, mag, was, at=None):
        if abs(page - self.view.zoomFactor()) > .001:
            self.view.setZoomFactor(page)
        w = self.view.focusProxy()
        if w and abs(mag / was - 1) > .001:
            at = at or QPointF(w.width() / 2, w.height() / 2)
            for kind, v in ((Qt.NativeGestureType.BeginNativeGesture, 0), (Qt.NativeGestureType.ZoomNativeGesture, mag / was - 1),
                            (Qt.NativeGestureType.EndNativeGesture, 0)):
                QApplication.sendEvent(w, QNativeGestureEvent(kind, QPointingDevice.primaryPointingDevice(), 2, at, at, QPointF(w.mapToGlobal(at)), v, QPointF()))
        self.zoom_last = time.monotonic(), mag
        self.zooms[self.host] = page, mag
        self.a_zoom.setText(f"{round(page * mag * 100)}%")

    def _restore_zoom(self, gen, tries=5):
        """เปลี่ยนตอนแล้วเบราว์เซอร์คืนเป็น 100% จึงใส่ค่าที่ตั้งไว้ของเว็บนี้กลับ เช็กซ้ำเพราะบางครั้งถูกคืนหลังโหลดเสร็จ"""
        if gen != self.bridge.gen:  # ไปหน้าอื่นแล้ว
            return
        if w := self.view.focusProxy():
            w.installEventFilter(self)
        page, mag = self.zooms.get(self.host, (1, 1))
        self.page.runJavaScript(ZOOM_STATE, WORLD, lambda s: self._apply_zoom(page, mag, json.loads(s)[0] if s else 1, QPointF(self.view.width() / 2, 0)))
        if tries:
            QTimer.singleShot(300, lambda: self._restore_zoom(gen, tries - 1))

    def eventFilter(self, o, e):
        if e.type() == QEvent.Type.Wheel and e.modifiers() & Qt.KeyboardModifier.ControlModifier:
            self.wheel += e.angleDelta().y()
            if abs(self.wheel) >= 120:
                self._zoom(1 if self.wheel > 0 else -1, e.position()); self.wheel = 0
            return True  # ไม่ส่งต่อให้เว็บ บางเว็บดักไว้ไม่ให้ซูม
        return super().eventFilter(o, e)

    def _saved_name(self):
        """ชื่อที่บันทึกไว้ของหน้าที่เปิดอยู่ หรือ None"""
        url = self.view.url().toString()
        return next((n for n, u in self.cfg["bookmarks"].items() if u == url), None)

    def _show_star(self):
        web, saved = self.view.url().scheme() in ("http", "https"), self._saved_name() is not None
        self.star.setText("★" if saved else "☆")
        self.star.setToolTip("ลบหน้านี้ออกจากที่บันทึกไว้ (Ctrl+D)" if saved else "บันทึกหน้านี้ (Ctrl+D)" if web else "รายการที่บันทึกไว้")

    def _toggle_mark(self):
        url, name, marks = self.view.url(), self._saved_name(), dict(self.cfg["bookmarks"])
        if url.scheme() not in ("http", "https"):
            return
        if name is not None:
            del marks[name]
            self.msg.setText(f"ลบออกแล้ว: {name}")
        else:
            base = name = self.page.title().strip() or url.host()
            n = 2
            while name in marks:  # คนละหน้าแต่ชื่อซ้ำกัน
                name = f"{base} ({n})"; n += 1
            marks[name] = url.toString()
            self.msg.setText(f"บันทึกแล้ว: {name}")
        self.cfg["bookmarks"] = marks
        save_config(self.cfg); self._show_star()

    def _fill_marks(self):
        self.marks_menu.clear()
        for name, url in self.cfg["bookmarks"].items():
            text = name if len(name) <= 60 else name[:59] + "…"
            self.marks_menu.addAction(text.replace("&", "&&"), lambda u=url: self.view.load(QUrl(u)))
        if self.marks_menu.isEmpty():
            self.marks_menu.addAction("ยังไม่มีหน้าที่บันทึกไว้").setEnabled(False)

    def home(self):
        links = "".join(f'<a href="{html.escape(u, True)}">{html.escape(n)}</a>' for n, u in self.cfg["bookmarks"].items()
                        if u.startswith(("https://", "http://")))
        self.view.setHtml("""<!doctype html><meta charset=utf-8><title>หน้าแรก</title><style>
body{font:17px/1.7 'Leelawadee UI',sans-serif;max-width:620px;margin:14vh auto;padding:0 24px;color:#222;background:#faf8f5}
h1{font-size:26px;margin:0 0 4px} a{display:block;padding:12px 16px;margin:8px 0;border:1px solid #d8d2c8;border-radius:6px;color:#a8330f;text-decoration:none;background:#fff}
a:hover,a:focus{border-color:#a8330f} dt{font-weight:600;margin-top:10px} dd{margin:0;color:#555}
@media(prefers-color-scheme:dark){body{background:#1d1c1a;color:#eee}a{background:#282623;border-color:#45413b;color:#ff9b78}dd{color:#b5afa5}}</style>
<h1>อยากอ่านอะไรดี</h1><p>พิมพ์ที่อยู่เว็บหรือคำค้นที่ช่องด้านบน กดดาวเพื่อบันทึกหน้าที่เปิดอยู่ แล้วจะขึ้นที่นี่</p>""" + links + """
<dl><dt>แปลรูป (F2)</dt><dd>สำหรับมังงะ แปลบทพูดแล้ววางทับบนภาพ</dd><dt>แปลทั้งหน้า (F3)</dt><dd>สำหรับเอกสารและบทความภาษาอื่น</dd><dt>ข้อความ+รูป (F7)</dt><dd>แปลทั้งตัวหนังสือบนเว็บและในภาพพร้อมกัน</dd></dl>""")
        self._focus_addr()

    def _go(self):
        t = self.addr.text().strip()
        if not t:
            return
        if " " in t or ("." not in t and "localhost" not in t):
            self.view.load(search_url(t))
        else:
            self.view.load(QUrl.fromUserInput(t))

    def _new_window(self, req):
        """ลิงก์ในเว็บเดียวกันเปิดต่อในหน้าเดิม ป๊อปอัปข้ามเว็บไม่เปิดเอง ต้องกดยืนยันที่แถบล่าง"""
        url, here = req.requestedUrl(), self.view.url()
        if not req.isUserInitiated() or url.scheme() not in ("http", "https"):
            return
        if url.host() == here.host():
            self.view.load(url)
        elif self.ads.matches(url.toString(), here.toString(), "popup") or self.ads.matches(url.toString(), here.toString(), "sub_frame"):
            self.ads.blocked += 1
        else:
            self._offer(f"เปิดลิงก์ไป {url.host()}", url)

    def _offer(self, text, url):
        """ปุ่มที่แถบล่าง กดแล้วเปิด url"""
        self.offer_url = url; self.popup.setText(text); self.popup.show()

    def _focus_addr(self):
        self.addr.setFocus(); self.addr.selectAll()

    def _chrome(self, show):
        self.bar.setVisible(show); self.statusBar().setVisible(show)

    def _fullscreen(self, req):
        req.accept(); self._chrome(not req.toggleOn())
        self.showFullScreen() if req.toggleOn() else self.showNormal()

    def _toggle_full(self):
        full = self.isFullScreen(); self._chrome(full); self.showNormal() if full else self.showFullScreen()

    def closeEvent(self, e):
        self.bridge.gen += 1
        for p in (self.bridge.pool, self.bridge.text_pool):
            p.shutdown(wait=False, cancel_futures=True)
        self.view.setPage(None); self.page.deleteLater()  # หน้าเว็บต้องปิดก่อน profile
        super().closeEvent(e)


def icon():
    p = QPixmap(64, 64); p.fill(QColor("#e4572e")); q = QPainter(p); q.setPen(QColor("white"))
    f = QFont("Leelawadee UI"); f.setPixelSize(46); f.setBold(True); q.setFont(f)
    q.drawText(p.rect(), Qt.AlignmentFlag.AlignCenter, "ท"); q.end(); return QIcon(p)


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s",
                        handlers=[RotatingFileHandler(DATA / "app.log", maxBytes=500_000, backupCount=1, encoding="utf-8")])
    sys.excepthook = lambda *a: logging.error("uncaught", exc_info=a)
    app = QApplication(sys.argv[:1]); app.setWindowIcon(icon())
    win = Window(load_config(), sys.argv[1] if len(sys.argv) > 1 else None); win.show()
    # เปิดได้ครบและทำงานเกิน 5 วินาที = เวอร์ชันนี้ใช้ได้ launcher จะไม่ย้อนกลับ
    QTimer.singleShot(5000, lambda: (DATA / "healthy").write_text(VERSION))
    return app, win


def finish(app, win, code):
    """ปิดหน้าเว็บและ profile ให้บันทึกคุกกี้ก่อน แล้วจบโปรเซสทันที ไม่รอเธรด AI ที่อาจค้างอยู่"""
    win.view.deleteLater(); app.sendPostedEvents(None, QEvent.Type.DeferredDelete)
    win.profile.deleteLater(); app.sendPostedEvents(None, QEvent.Type.DeferredDelete); app.processEvents()
    try:
        win.bridge.engine.tr.release()
    except Exception:
        logging.exception("release model")
    logging.shutdown()
    k = ctypes.windll.kernel32
    k.GetCurrentProcess.restype = ctypes.c_void_p; k.TerminateProcess.argtypes = [ctypes.c_void_p, ctypes.c_uint]
    k.TerminateProcess(k.GetCurrentProcess(), code)


if __name__ == "__main__":
    app, win = main()
    finish(app, win, app.exec())
