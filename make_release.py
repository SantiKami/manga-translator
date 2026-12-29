"""สร้าง dist/manga-translator-app.zip สำหรับแนบใน GitHub Release (tag ต้องตรงกับ app/VERSION เช่น v0.1.1)"""
import zipfile
from pathlib import Path
app = Path(__file__).parent / "app"
out = Path(__file__).parent / "dist/manga-translator-app.zip"
out.parent.mkdir(exist_ok=True)
with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
    for f in sorted(app.iterdir()):
        if f.is_file():
            z.write(f, f.name)
print(out, "v" + (app / "VERSION").read_text().strip())
