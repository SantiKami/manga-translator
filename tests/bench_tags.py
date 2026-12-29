"""วัดว่าแท็กลิงก์ครอบคำที่ถูกต้องหรือไม่ เทียบคำสั่งแบบไม่มี/มีตัวอย่าง"""
import os,sys,re,tempfile
os.environ["MANGA_TRANSLATOR_DATA"]=tempfile.mkdtemp(); sys.path[:0]=["app"]
from common import load_config
from engine import Translator
C=[("昨日、<1>友達</1>と<2>東京</2>で<3>映画</3>を見ました。",{1:"เพื่อน",2:"โตเกียว",3:"หนัง|ภาพยนตร์"}),
("<1>猫</1>は<2>机</2>の上で<3>魚</3>を食べた。",{1:"แมว",2:"โต๊ะ",3:"ปลา"}),
("<1>田中さん</1>は<2>大阪</2>から<3>電車</3>で来ました。",{1:"ทานากะ",2:"โอซาก้า|โอซากา",3:"รถไฟ"}),
("<1>母</1>が<2>台所</2>で<3>夕食</3>を作っている。",{1:"แม่",2:"ครัว",3:"อาหารเย็น|มื้อเย็น|ข้าวเย็น"}),
("The <1>red</1> <2>car</2> belongs to my <3>teacher</3>.",{1:"แดง",2:"รถ",3:"ครู|อาจารย์"}),
("Open the <1>settings menu</1> and choose a <2>new language</2>.",{1:"ตั้งค่า",2:"ภาษา"}),
("<1>日本</1>の<2>歴史</2>について<3>本</3>を書いた。",{1:"ญี่ปุ่น",2:"ประวัติ",3:"หนังสือ"}),
("Click the <1>blue button</1> to download the <2>latest version</2>.",{1:"น้ำเงิน|ฟ้า",2:"ล่าสุด"})]
t=Translator(load_config()); t.ensure_ready(); real=t._ask
ok=n=0; miss=[]
for rnd in range(3):
    out={}; t.web([c[0] for c in C],out.__setitem__)
    for i,(src,want) in enumerate(C):
        f=dict((int(a),b) for a,b in re.findall(r"<(\d+)>(.*?)</\1>",out.get(i,"")))
        for k,w in want.items():
            n+=1; g=bool(re.search(w,f.get(k,""))); ok+=g
            if not g: miss.append((k,out.get(i)))
print(f"{ok}/{n}",miss[:6]); [print(" ",v) for v in out.values()]
