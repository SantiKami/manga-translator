"""คำตอบของโมเดลที่ไม่มีเลขข้อต้องไม่ทำให้ทั้งหน้าไม่ถูกแปล (ไม่ใช้ LLM จริง)"""
import json,os,sys,tempfile
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); sys.path.insert(0,"app")
from engine import Translator
from common import load_config
class Reply:
    status_code=200
    def __init__(s,text): s.text=text
    def __enter__(s): return s
    def __exit__(s,*a): pass
    def iter_lines(s):
        for c in s.text: yield b"data: "+json.dumps({"choices":[{"delta":{"content":c}}]}).encode()
sent=[]
class Http:
    def post(s,url,json=None,**k):
        sys_,n=json["messages"][0]["content"],json["messages"][1]["content"][1]["text"].count("\n")+1; sent.append(sys_)
        return Reply("\n".join((f"ก{i+1}" if "Earlier dialogue" in sys_ else f"{i+1}. ก{i+1}") for i in range(n)))
t=Translator(load_config()); t.ready,t.model,t.http=True,"m",Http(); got={}
t.history("s").append(("a","b")); t.comic(["x"]*6,got.__setitem__,"img","s","")
ok=got=={i:f"ก{i+1}" for i in range(6)} and len(sent)==2 and sent[0].rstrip().endswith('like "1. ...".')
print("PASS" if ok else "FAIL","unnumbered reply is asked again",got); print("RESULT","ok" if ok else "FAILED"); sys.exit(not ok)
