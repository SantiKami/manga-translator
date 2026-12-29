import sys,time,os,tempfile
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp()
sys.path[:0]=["app","tests"]
from pathlib import Path
from PySide6.QtGui import QGuiApplication,QImage,QPainter
app=QGuiApplication([])
import base64
from common import load_config
from engine import Engine
e=Engine(load_config()); t=time.perf_counter(); e.warm_up(); print("warm",round(time.perf_counter()-t,2))
for l in sys.argv[1:] or("en","ja"):
    data=Path(f"tests/page_{l}.png").read_bytes()
    for run in("new",):
        t=time.perf_counter(); ps=[]; first=[]
        n=e.process(data,lambda p:(ps.append(p),first.append(time.perf_counter()-t)))
        print(l,run,n,"first",round(first[0],2),"all",round(time.perf_counter()-t,2))
    im=QImage.fromData(data).convertToFormat(QImage.Format.Format_RGB32); q=QPainter(im)
    for p in ps: q.drawImage(p["x"],p["y"],QImage.fromData(base64.b64decode(p["png"]))); print("  ",p["src"],"=>",p["dst"])
    q.end(); im.save(f"tests/out_{l}.png")
