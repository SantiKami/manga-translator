import json, logging, os
from pathlib import Path

APP = Path(__file__).resolve().parent
VERSION = (APP / "VERSION").read_text().strip()
DATA = Path(os.environ.get("MANGA_TRANSLATOR_DATA") or Path.home() / ".manga-translator")
DATA.mkdir(parents=True, exist_ok=True)

# โมเดลที่เลือกได้ในเมนู: (ชื่อ, คำอธิบาย, จำนวนงานพร้อมกัน, หน้าดาวน์โหลด)
# ตัวใหญ่กินการ์ดจอเกือบเต็ม 12 GB รับทีละงานจึงเร็วกว่ารับพร้อมกัน
MODELS = {
    "gemma-4-e4b-it": ("เร็ว", "Gemma 4 E4B หน้าละราว 1–4 วินาที", "4", "https://huggingface.co/lmstudio-community/gemma-4-E4B-it-GGUF"),
    "gemma-4-12b-it-qat": ("แปลดี", "Gemma 4 12B สำนวนดีกว่า ช้ากว่าราว 2 เท่า", "1", "https://huggingface.co/google/gemma-4-12B-it-qat-q4_0-gguf"),
}

DEFAULTS = {
    "bookmarks": {"Ruri Dragon – MangaDex": "https://mangadex.org/title/141609b6-cf86-4266-904c-6648f389cdc9/ruri-dragon?tab=chapters"},
    "llm_url": "http://127.0.0.1:1234/v1",
    "llm_model": "gemma-4-e4b-it",
    "target_language": "Thai",
    "right_to_left": True,
    "font": "Leelawadee UI",
    "adblock_lists": ["https://easylist.to/easylist/easylist.txt", "https://easylist.to/easylist/easyprivacy.txt"],
    "keep_days": 30,  # เก็บคำแปลกี่วัน; 0 = เก็บตลอด
    "update_repo": "SantiKami/manga-translator",  # "owner/repo" บน GitHub; เว้นว่าง = ปิดการอัปเดตตัวโปรแกรม
}


def load_config():
    path = DATA / "config.json"
    cfg = dict(DEFAULTS)
    if path.exists():
        try:
            cfg.update(json.loads(path.read_text("utf-8")))
        except ValueError:
            logging.exception("config.json อ่านไม่ได้ ใช้ค่าเริ่มต้น")
            return cfg
    else:
        save_config(cfg)
    return cfg


def save_config(cfg):
    tmp = DATA / "config.tmp"
    tmp.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), "utf-8")
    tmp.replace(DATA / "config.json")
