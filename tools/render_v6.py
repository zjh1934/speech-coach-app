#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v6 出图：把原型诊断后的三处改动按真实 dp / 色值画出来。

只报实测数值，不做「PASS / 达标 / 允许发版」判定 —— 那个自评闭环已作废。
验收仍是：真机截图 + DUMP_LAYOUT 坐标 + 真人试用。
"""
import json, pathlib
from PIL import Image, ImageDraw, ImageFont

OUT = pathlib.Path("/data/workspace/design"); OUT.mkdir(exist_ok=True)
SANS="/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
BOLD="/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
SERIF="/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc"
def F(sz,k="r"):
    try: return ImageFont.truetype(BOLD if k=="b" else (SERIF if k=="s" else SANS),sz,index=0)
    except Exception: return ImageFont.load_default()

PAPER=(250,250,247); INK=(26,37,48); ACC=(31,94,140)
HAZE=(220,227,231); WARN=(194,65,12); QUIET=(86,100,111)
LINE=(196,205,211); WHITE=(255,255,255); BG=(238,241,242)
S=3
def dp(v): return int(v*S)
def t(d,x,y,s,sp,col=INK,k="r",anchor=None):
    d.text((x,y),s,font=F(int(sp*S),k),fill=col,anchor=anchor)
def contrast(a,b):
    def lum(c):
        v=[x/255 for x in c]; v=[x/12.92 if x<=.04045 else ((x+.055)/1.055)**2.4 for x in v]
        return .2126*v[0]+.7152*v[1]+.0722*v[2]
    l1,l2=sorted([lum(a),lum(b)],reverse=True); return (l1+.05)/(l2+.05)

W=dp(360)
def new(title,h=dp(780)):
    im=Image.new("RGB",(W,h),PAPER); d=ImageDraw.Draw(im)
    t(d,dp(20),dp(20),title,24,INK,"b")
    return im,d
def group(d,y,name):
    t(d,dp(20),y,name,14,QUIET,"b"); return y+dp(28)
def card(d,y,h):
    d.rounded_rectangle((dp(20),y,W-dp(20),y+h),radius=dp(16),fill=HAZE); return y
def row(d,y,name,value=""):
    t(d,dp(20),y,name,16,INK); 
    if value: t(d,W-dp(20),y,value,15,QUIET,anchor="ra")
    d.line((dp(20),y+dp(40),W-dp(20),y+dp(40)),fill=LINE,width=dp(1))
    return y+dp(48)

def tabs(d,sel,h):
    th=dp(48); d.line((0,h-th,W,h-th),fill=LINE,width=dp(1))
    for i,n in enumerate(["练习","语料","我的"]):
        t(d,W*(2*i+1)//6,h-th//2,n,16,ACC if i==sel else QUIET,"b" if i==sel else "r",anchor="mm")
    d.rectangle((W*(2*sel+1)//6-dp(20),h-dp(2),W*(2*sel+1)//6+dp(20),h),fill=ACC)

# ── ① 我的页四组 ──────────────────────────────────────────────
MYH=dp(1180)   # 我的页是 ScrollView，出图画全高内容
im,d=new("我的",MYH); y=dp(70)
t(d,dp(20),y,"已过 12 / 60 句     平均 71 分     连过 3 天",19,INK,"b"); y+=dp(34)
t(d,dp(20),y,"最近七天  ■ ■ ■ □ □ □ □",15,QUIET); y+=dp(26)
t(d,dp(20),y,"最常卡住  「近朱者赤，近你者强。」  没过 4 次",15,QUIET); y+=dp(30)

y=group(d,y,"数据同步")
cy=y; card(d,y,dp(126))
t(d,dp(36),cy+dp(14),"同步有一次没成功",16,WARN,"b")
t(d,dp(36),cy+dp(42),"配置 v5 · 已执行指令 6 条 · 设备 f6574adf",14,QUIET)
t(d,dp(36),cy+dp(66),"配色 #1F5E8C / #C2410C · 通过线 70 分",14,QUIET)
t(d,dp(36),cy+dp(90),"22:37 SNAPSHOT 没成功（HTTP 409）",14,WARN)
t(d,dp(36),cy+dp(112),"下次同步会自动重试，不用手动处理",14,WARN)
y+=dp(126)+dp(12)
d.rectangle((dp(20),y,W-dp(20),y+dp(56)),fill=ACC)
t(d,W//2,y+dp(28),"同步一次（拉配置和调试指令）",17,WHITE,"b",anchor="mm"); y+=dp(64)
d.rectangle((dp(20),y,W-dp(20),y+dp(52)),fill=HAZE)
t(d,W//2,y+dp(26),"上传运行日志（143 条）",16,INK,"b",anchor="mm"); y+=dp(60)
t(d,dp(20),y,"上传只包含文字和数字，不含录音",14,QUIET); y+=dp(26)

y=group(d,y,"打分")
t(d,dp(20),y+dp(12),"通过分数线",16,INK)
d.rounded_rectangle((W-dp(180),y,W-dp(124),y+dp(48)),radius=dp(8),fill=HAZE)
t(d,W-dp(152),y+dp(24),"−",20,INK,"b",anchor="mm")
t(d,W-dp(100),y+dp(24),"70",18,ACC,"b",anchor="mm")
d.rounded_rectangle((W-dp(80),y,W-dp(20),y+dp(48)),radius=dp(8),fill=HAZE)
t(d,W-dp(50),y+dp(24),"+",20,INK,"b",anchor="mm")
y+=dp(60)
t(d,dp(20),y,"打分灵敏度",14,QUIET); y+=dp(24)
segw=(W-dp(40))//3
for i,n in enumerate(["宽松","标准","严格"]):
    on=(i==1); x=dp(20)+i*segw
    d.rounded_rectangle((x,y,x+segw-dp(6),y+dp(48)),radius=dp(24),fill=ACC if on else HAZE)
    t(d,x+(segw-dp(6))//2,y+dp(24),n,15,WHITE if on else QUIET,"b",anchor="mm")
y+=dp(58)

y=group(d,y,"显示")
for name,on in [("深色模式",False),("大字号",False)]:
    t(d,dp(20),y+dp(12),name,16,INK)
    sx=W-dp(76); d.rounded_rectangle((sx,y+dp(6),sx+dp(56),y+dp(42)),radius=dp(18),fill=HAZE)
    d.ellipse((sx+dp(4),y+dp(10),sx+dp(30),y+dp(38)),fill=QUIET)
    y+=dp(48)

y=group(d,y,"账号与数据")
for name,val in [("GitHub 令牌","已保存在本机"),("清除本机记录",""),("关于这个软件","")]:
    y=row(d,y,name,val)
tabs(d,2,MYH); im.save(OUT/"v6_我的页_四组与同步状态卡.png")

# ── ② 语料页层级 ──────────────────────────────────────────────
im,d=new("语料库"); y=dp(62)
t(d,dp(20),y,"共 60 句，当前显示 60 句",15,QUIET); y+=dp(30)
for i,k in enumerate(["全部","幽默 接梗","高情商 职场","化解"]):
    x=dp(20)+i*dp(96); on=(i==0)
    w=dp(88)
    d.rounded_rectangle((x,y,x+w,y+dp(36)),radius=dp(18),fill=ACC if on else HAZE)
    t(d,x+w//2,y+dp(18),k,13,WHITE if on else ACC,"b",anchor="mm")
y+=dp(52)
cards=[("近朱者赤，近你者强。","幽默 接梗","有梗日记《高情商万能接话术》"),
       ("从从容容，连滚带爬","幽默 接梗","胖虎和拖拖《2026怼人指南》"),
       ("已严肃品鉴，不烧心","幽默 接梗","《语言文字周报》2026十大网络流行语"),
       ("收到，这个任务我梳理一下……","高情商 职场","嘴替SOS（成都锦囊妙语）")]
for text,kind,src in cards:
    h=dp(104)
    d.rounded_rectangle((dp(20),y,W-dp(20),y+h),radius=dp(16),fill=HAZE)
    t(d,dp(36),y+dp(14),"「"+text+"」",19,INK,"s")
    t(d,dp(36),y+dp(52),kind,13,ACC,"b")
    t(d,dp(36),y+dp(74),src,12,QUIET)
    y+=h+dp(10)
tabs(d,1,dp(780)); im.save(OUT/"v6_语料页_三层信息层级.png")

# ── ③ 练习页：守住 v5 台词纸 + 脉冲 ──────────────────────────
im,d=new(""); y=dp(20)
t(d,dp(20),y,"今日练习",16,QUIET); t(d,W-dp(20),y,"3 / 60   连过 3 天",16,QUIET,anchor="ra")
y=dp(64)
t(d,dp(20),y,"高情商 职场",14,QUIET); y+=dp(24)
for ln in ["「收到，这个任务我梳理一下。", "  目前我手上有 A、B、C 三项在推进，", "  预计本周交付。这个新任务我大概", "  需要 X 天，您看优先级怎么排？」"]:
    t(d,dp(20),y,ln,24,INK,"s"); y+=dp(40)
t(d,dp(20),y,"这句好在哪  专业理性。拒绝得体，不硬扛也不甩锅。",16,QUIET); y+=dp(28)
t(d,dp(20),y,"出处  嘴替SOS（成都锦囊妙语，微信小程序）",14,QUIET); y+=dp(26)
t(d,dp(20),y,"这一句练的是  拒绝得体，不硬扛也不甩锅",15,QUIET); y+=dp(40)
d.rectangle((dp(20),y,W-dp(20),y+dp(4)),fill=WARN); y+=dp(18)
t(d,dp(20),y,"00:03  正在听，读完再点一下",15,QUIET); y+=dp(26)
d.rounded_rectangle((dp(20),y,W-dp(20),y+dp(56)),radius=dp(28),fill=HAZE)
for i,hh in enumerate([8,20,34,46,26,14,40,52,30,18,44,24,10]):
    bx=dp(36)+i*((W-dp(80))//13)
    d.rounded_rectangle((bx,y+dp(28)-hh*S//2,bx+dp(6),y+dp(28)+hh*S//2),radius=dp(3),fill=WARN)
y+=dp(80)
d.rectangle((dp(20),y,W-dp(20),y+dp(56)),fill=WARN)
t(d,W//2,y+dp(28),"读完了",20,WHITE,"b",anchor="mm")
y+=dp(68)
t(d,dp(20),y,"不用一直按着，说完再点一下就行",16,INK); y+=dp(30)
for i,n in enumerate(["示范","跳过","收藏","详情"]):
    t(d,dp(20)+(W-dp(40))*(2*i+1)//8,y,n,15,(176,186,192),anchor="ma")
tabs(d,0,dp(780)); im.save(OUT/"v6_练习页_守住台词纸加脉冲.png")

# 实测数值（不是通关表）
data={
 "note":"只报实测值，不做达标判定；验收靠真机截图 / DUMP_LAYOUT / 真人试用",
 "my_page":{"groups":["数据同步","打分","显示","账号与数据"],
            "sync_card_h_dp":126,"scroll_view":True,"primary_btn_h_dp":56,"secondary_btn_h_dp":52,
            "stepper_btn_dp":48,"segment_h_dp":48,"switch_row_h_dp":48,
            "error_inline_no_truncation":True},
 "library":{"text_sp":19,"kind_sp":13,"source_sp":12,"card_radius_dp":16},
 "practice":{"baseline":"v5 四段台词纸 / 五态单按钮 / 点击说",
             "pulse_ms":600,"button_label_in_rec":"读完了"},
 "contrast":{"ink":round(contrast(INK,PAPER),2),"quiet":round(contrast(QUIET,PAPER),2),
             "accent":round(contrast(ACC,PAPER),2),"warn":round(contrast(WARN,PAPER),2),
             "white_on_accent":round(contrast(WHITE,ACC),2),
             "ink_on_haze":round(contrast(INK,HAZE),2)}
}
(OUT/"v6_render_measurements.json").write_text(json.dumps(data,ensure_ascii=False,indent=2),encoding="utf-8")
print("[v6 出图] 三屏 + 实测数值（不判达标）")
print("  主操作白字/主色 %.2f:1 · 次操作深字/灰底 %.2f:1"%(contrast(WHITE,ACC),contrast(INK,HAZE)))
