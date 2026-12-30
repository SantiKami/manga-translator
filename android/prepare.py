"""เตรียมไฟล์โมเดล OCR ให้แอพ (ไฟล์ใหญ่จึงไม่เก็บใน git) รันด้วย Python ที่มี rapidocr ติดตั้งอยู่"""
import shutil
from pathlib import Path
import rapidocr
src, dst = Path(rapidocr.__file__).parent / "models", Path(__file__).parent / "app/src/main/assets"
for name in ("det", "rec"):
    shutil.copyfile(src / f"PP-OCRv6_{name}_small.onnx", dst / f"{name}.onnx")
    print(dst / f"{name}.onnx")
