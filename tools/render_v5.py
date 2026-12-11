#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""v5 出图：按 PracticeLayout.java 的四段坐标与 v5 色板渲染六屏。

注意（独立评审结论）：本脚本**只出图、只报实测数值**，不做「PASS / 达标 / 允许发版」判定。
以前那套「自己画、自己写检查项、自己判 50/50」已作废。
真正的验收是：用户装到真机 → DUMP_LAYOUT 回传坐标 → 用户截图 → 5 个人各读 3 句。
"""
import json, math, pathlib
from PIL import Image, ImageDraw, ImageFont

OUT = pathlib.Path("/data/workspace/design"); OUT.mkdir(exist_ok=True)
SANS="/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
BOLD="/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
SERIF="/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc"
MONO="/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"
def F(sz,k="r"):
    p={"b":BOLD,"s":SERIF,"m":MONO}.get(k,SANS)
    try: return ImageFont.truetype(p,sz,index=0)
    except Exception: return ImageFont.load_default()

# v5 色板（与 Ui.java / app_config.json 完全一致）
PAPER=(250,250,247); INK=(26,37,48); ACC=(31,94,140)
HAZE=(220,227,231); WARN=(194,65,12); QUIET=(86,100,111)
LINE=(196,205,211); WHITE=(255,255,255); BAD=(178,58,48); BG=(238,241,242)
S=2
def dp(v): return int(v*S)
def t(d,x,y,s,sp,col=INK,k="r",anchor=None):
    d.text((x,y),s,font=F(int(sp*S),k),fill=col,anchor=anchor)
def contrast(a,b):
    def lum(c):
        v=[x/255 for x in c]
        v=[x/12.92 if x<=.04045 else ((x+.055)/1.055)**2.4 for x in v]
        return .2126*v[0]+.7152*v[1]+.0722*v[2]
    l1,l2=sorted([lum(a),lum(b)],reverse=True); return (l1+.05)/(l2+.05)

TEXT="我这边排期满了，今天做不完。你急的话我可以教你公式，十分钟能搞定。"
WHY="先说困难，再给替代方案，不硬扛也不甩锅"
SRC="嘴替SOS 公开例句 · 高情商守边界"

def wrap_cn(text,per):
    pun=set("，。！？；：、,.!?;:")
    ls=[text[i:i+per] for i in range(0,len(text),per)] or [""]
    for i in range(1,len(ls)):
        while ls[i] and ls[i][0] in pun and len(ls[i-1])<per+2:
            ls[i-1]+=ls[i][0]; ls[i]=ls[i][1:]
    return [x for x in ls if x] or [""]

def geom(W,H,state="idle"):
    """与 PracticeLayout.onMeasure/onLayout 同构的可落地坐标（单位 dp）。"""
    side=right=20; topGap=16; headTop=64; dockBottom=8
    avail=min(W-2*side,480)
    sp=30 if len(TEXT)<=20 else (27 if len(TEXT)<=38 else (24 if len(TEXT)<=58 else 21))
    per=max(6,int(avail/(sp*1.02)))
    lines=wrap_cn(TEXT,per)
    line_h=sp*1.65
    # head 自然高：分类 + 句子 + 批注 + 出处 + 结果胶囊 + padding
    head_nat=18+14+len(lines)*line_h+24+22+26+40+24
    head_h=max(head_nat,int(H*0.32)); head_h=min(head_h,int(H*0.55))
    head_bottom=headTop+head_h
    dock_h=56+12+24+48+8
    dock_top=H-dockBottom-dock_h
    mid_h=4+1+12+20+6+56
    mid_y=head_bottom+max(0,(dock_top-head_bottom-mid_h)//2)
    if mid_y+mid_h>dock_top: mid_y=max(head_bottom,dock_top-mid_h)
    maxgap=max(mid_y-head_bottom,dock_top-(mid_y+mid_h))
    return dict(W=W,H=H,side=side,topGap=topGap,headTop=headTop,sp=sp,
                lines=lines,line_h=line_h,head_h=head_h,head_bottom=head_bottom,
                dock_h=dock_h,dock_top=dock_top,mid_h=mid_h,mid_y=mid_y,
                maxgap=maxgap,state=state)

BTN={"idle":("开始读",ACC),"rec":("读完了",WARN),"scoring":("正在判…",HAZE),
     "pass":("下一句",ACC),"fail":("再读一遍",WARN)}

def draw(g,title):
    W,H=g["W"]*S,g["H"]*S
    im=Image.new("RGB",(W,H),PAPER); d=ImageDraw.Draw(im)
    P=lambda v:int(v*S); x0=P(g["side"]); x1=W-P(g["side"]); st=g["state"]

    # ① 顶栏
    t(d,x0,P(g["topGap"]),"今日练习",16,QUIET)
    t(d,x1,P(g["topGap"]),"3 / 60   连过 3 天",16,QUIET,anchor="ra")

    # ② head：句子焊死顶部，完整显示
    y=P(g["headTop"])
    t(d,x0,y,"高情商 守边界",14,QUIET); y+=P(18)
    for ln in g["lines"]:
        t(d,x0,y,ln,g["sp"],INK,"s"); y+=P(g["line_h"])
    y+=P(6)
    t(d,x0,y,"这句好在哪  "+WHY,16,QUIET); y+=P(26)
    t(d,x0,y,"出处  "+SRC,14,QUIET); y+=P(26)
    t(d,x0,y,"这一句练的是  把拒绝说得不硬",15,QUIET); y+=P(26)
    if st in ("pass","fail"):
        lab,col=("这句过了  87",ACC) if st=="pass" else ("差一点  64",WARN)
        d.rounded_rectangle((x0,y,x0+P(150),y+P(36)),radius=P(18),fill=HAZE)
        t(d,x0+P(75),y+P(18),lab,15,col,"b",anchor="mm")

    # ③ mid：进度条 + 秒数/引导 + 声纹
    my=P(g["mid_y"])
    bar=HAZE if st=="idle" else (WARN if st in ("rec","fail") else (ACC if st=="pass" else QUIET))
    d.rectangle((x0,my,x1,my+P(4)),fill=bar)
    d.rectangle((x0,my+P(5),x1,my+P(6)),fill=LINE)
    hy=my+P(12)
    if st=="rec":
        t(d,x0,hy,"00:03  正在听，读完再点一下",15,QUIET)
    elif st in ("pass","fail"):
        t(d,x0,hy,"00:04  我这一遍",15,QUIET)
    else:
        t(d,x0,hy,"点一下开始，说完再点一下结束",15,QUIET)
    wy=hy+P(26)
    if st in ("rec","pass","fail","scoring"):
        d.rounded_rectangle((x0,wy,x1,wy+P(56)),radius=P(28),fill=HAZE)
        for i,hh in enumerate([8,20,34,46,26,14,40,52,30,18,44,24,10,32,16,42]):
            bx=x0+P(18)+i*((x1-x0-P(40))//16)
            d.rounded_rectangle((bx,wy+P(28)-hh*S//2,bx+P(6),wy+P(28)+hh*S//2),radius=P(3),fill=bar)

    # ④ dock：单一主按钮
    dy=P(g["dock_top"])
    lab,bg=BTN[st]
    fg=QUIET if st=="scoring" else WHITE
    d.rectangle((x0,dy,x1,dy+P(56)),fill=bg)
    t(d,(x0+x1)//2,dy+P(28),lab,20,fg,"b",anchor="mm")
    sy=dy+P(68)
    msg={"idle":"照着上面这句，读出来",
         "rec":"不用一直按着，说完再点一下就行",
         "scoring":"正在判，稍等一下",
         "pass":"稳，过了  ·  四维分在「详情」里",
         "fail":"慢一点把整句读完再收  ·  已卡 3 次，可以先点「示范」听一遍"}[st]
    t(d,x0,sy,msg,16,INK)
    ty=sy+P(24)
    for i,n in enumerate(["示范","跳过","收藏","详情"]):
        alpha=QUIET if st!="rec" else (176,186,192)
        t(d,x0+(x1-x0)*(2*i+1)//8,ty,n,15,alpha,anchor="ma")

    # tab
    th=P(48); d.line((0,H-th,W,H-th),fill=LINE,width=P(1))
    for i,n in enumerate(["练习","语料","我的"]):
        t(d,W*(2*i+1)//6,H-th//2,n,16,ACC if i==0 else QUIET,"b" if i==0 else "r",anchor="mm")
    d.rectangle((W//6-P(20),H-P(2),W//6+P(20),H),fill=ACC)
    return im

def main():
    specs=[("真机 360×800 · 待读",geom(360,800,"idle"),"句子焊死顶部 32%，按钮在拇指区"),
           ("真机 360×800 · 录音中",geom(360,800,"rec"),"按钮说真话：读完了；有秒数"),
           ("真机 360×800 · 过了",geom(360,800,"pass"),"同一位置换词：下一句"),
           ("真机 360×800 · 差一点",geom(360,800,"fail"),"只给再读一遍；卡 3 次给示范出口"),
           ("常规 360×640 · 待读",geom(360,640,"idle"),"短屏也不重叠"),
           ("折叠 720×640 · 待读",geom(720,640,"idle"),"句子限宽 480dp")]
    imgs=[(n,draw(g,n),sub,g) for n,g,sub in specs]
    cw=max(i.width for _,i,_,_ in imgs)+40; ch=max(i.height for _,i,_,_ in imgs)+190
    canvas=Image.new("RGB",(3*cw+40,2*ch+210),BG); D=ImageDraw.Draw(canvas)
    t(D,32,20,"v5 出图 · 按 PracticeLayout 四段真实坐标渲染",30,INK,"b")
    t(D,32,92,"只报实测数值，不做达标判定 · 验收交给真机截图 / DUMP_LAYOUT / 真人试用",16,QUIET)
    for i,(n,im,sub,g) in enumerate(imgs):
        cx=40+(i%3)*cw; cy=150+(i//3)*ch
        D.rounded_rectangle((cx-8,cy-8,cx+im.width+8,cy+im.height+130),radius=16,
                            fill=(228,233,235),outline=(206,214,218),width=2)
        canvas.paste(im,(cx,cy))
        t(D,cx,cy+im.height+18,n,19,INK,"b")
        t(D,cx,cy+im.height+70,sub,14,QUIET)
    canvas.save(OUT/"v5_六屏_真机360x800.png")

    # 实测数值表（不是 PASS/FAIL 通关表）
    rows=list(specs)
    keys=[("head_h","句子区高 dp"),("head_bottom","句子区底 dp"),("dock_top","dock 顶 dp"),
          ("maxgap","最大连续留白 dp"),("mid_y","mid 顶 dp")]
    TW,TH=1240,190+len(keys)*46+90
    tb=Image.new("RGB",(TW,TH),PAPER); td=ImageDraw.Draw(tb)
    t(td,34,24,"实测数值 · 待真机复核",28,INK,"b")
    t(td,34,68,"数值来自 geom() 与 PracticeLayout 同构的绝对坐标；本表不判达标，只给你和研究员看",15,QUIET)
    colw=(TW-260)//len(rows)
    t(td,34,116,"项",15,INK,"b")
    for j,(n,_,_) in enumerate(rows): t(td,260+colw*j,116,n.replace(" · ","\n"),13,INK,"b")
    yy=158
    for k,label in keys:
        t(td,34,yy,label,15,QUIET)
        for j,(n,g,_) in enumerate(rows): t(td,260+colw*j,yy,str(g[k]),15,INK,"b")
        yy+=46
    t(td,34,yy+10,"对比度：主字 %.1f:1 · 次字 %.1f:1 · 动作色 %.1f:1 · 警示色 %.1f:1"
      %(contrast(INK,PAPER),contrast(QUIET,PAPER),contrast(ACC,PAPER),contrast(WARN,PAPER)),
      15,QUIET)
    t(td,34,yy+42,"旧杏金 #E9A23B 对暖白 %.1f:1 → 已退役；旧次字 #7C919C %.1f:1 → 已替换"
      %(contrast((233,162,59),PAPER),contrast((124,145,156),PAPER)),15,QUIET)
    tb.save(OUT/"v5_实测数值表.png")

    (OUT/"v5_render_measurements.json").write_text(json.dumps({
        "note":"只报实测值，不做达标判定；验收靠真机",
        "screens":[{"name":n,"geom":{k:v for k,v in g.items() if k!="lines"},
                    "lines":g["lines"],"button":BTN[g["state"]][0]} for n,g,_ in specs],
        "contrast":{"ink":round(contrast(INK,PAPER),2),"quiet":round(contrast(QUIET,PAPER),2),
                    "accent":round(contrast(ACC,PAPER),2),"warn":round(contrast(WARN,PAPER),2)}
    },ensure_ascii=False,indent=2),encoding="utf-8")
    print("[v5 出图] 六屏 + 实测数值表")
    for n,g,_ in specs:
        print(f"  {n}: head {g['head_h']}dp (底 {g['head_bottom']}) / dock 顶 {g['dock_top']} "
              f"/ 最大留白 {g['maxgap']}dp / 句子 {len(g['lines'])} 行 / 按钮「{BTN[g['state']][0]}」")

main()
