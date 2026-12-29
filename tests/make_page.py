"""สร้างหน้าการ์ตูนจำลอง (บทพูดแต่งเอง) สำหรับทดสอบ"""
import sys, cv2, numpy as np
from PIL import Image, ImageDraw, ImageFont
F="C:/Windows/Fonts/"
def page(lang="en"):
    im=Image.new("RGB",(900,1300),"white"); d=ImageDraw.Draw(im)
    rng=np.random.default_rng(1)
    for box,g in [((20,20,880,420),200),((20,440,440,860),225),((460,440,880,860),120),((20,880,880,1280),185)]:
        a=np.full((box[3]-box[1],box[2]-box[0]),g,np.uint8); a[::6,::6]=max(0,g-90); a[1::6,::6]=max(0,g-90)
        im.paste(Image.fromarray(a).convert("RGB"),box[:2]); d.rectangle(box,outline="black",width=4)
    d.ellipse((560,120,760,400),fill="#777",outline="black",width=4); d.ellipse((150,600,330,850),fill="#999",outline="black",width=4)
    en=[((60,50,380,240),["GOOD MORNING!","DID YOU SLEEP","WELL LAST NIGHT?"]),((560,40,860,150),["NOT REALLY..."]),
        ((50,460,410,620),["MOM, SOMETHING IS","GROWING OUT OF","MY HEAD."]),((490,470,850,640),["WAIT, WHAT?!","LET ME SEE IT","RIGHT NOW!"]),
        ((60,910,430,1100),["I'M GOING TO BE","LATE FOR SCHOOL","AGAIN."]),((500,1040,850,1240),["DON'T WORRY.","I'LL DRIVE YOU","THERE TODAY."])]
    ja=[((60,50,380,240),["おはよう！","昨日はよく眠れた？"]),((560,40,860,150),["あんまり…"]),
        ((50,460,410,620),["お母さん、頭から","何か生えてきた。"]),((490,470,850,640),["ちょっと待って、","今すぐ見せて！"]),
        ((60,910,430,1100),["また学校に","遅刻しちゃう。"]),((500,1040,850,1240),["心配しないで。","今日は車で送るよ。"])]
    f=ImageFont.truetype(F+("comicbd.ttf" if lang=="en" else "msgothic.ttc"),25)
    for b,ls in (en if lang=="en" else ja):
        d.ellipse(b,fill="white",outline="black",width=3); h=32; y=(b[1]+b[3])/2-h*len(ls)/2+h/2
        for l in ls: d.text(((b[0]+b[2])/2,y),l,fill="black",font=f,anchor="mm"); y+=h
    return im
if __name__=="__main__":
    for l in("en","ja"): page(l).save(f"tests/page_{l}.png")
