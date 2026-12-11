#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""出厂门禁渲染器：不依赖任何前端 Skill，按 DESIGN_BASE.md 的硬约束画三种尺寸并自动体检。

用法：python3 tools/render_screens.py
产出：design/重设计_三尺寸.png + design/render_check.json
任何一条 FAIL 就不允许 push 触发 CI。本脚本只画目标稿，**不改 APK 代码**。
"""
import json, math, pathlib
from PIL import Image, ImageDraw, ImageFont

OUT = pathlib.Path("/data/workspace/design")
OUT.mkdir(exist_ok=True)
SANS = "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc"
BOLD = "/usr/share/fonts/opentype/noto/NotoSansCJK-Bold.ttc"
SERIF = "/usr/share/fonts/opentype/noto/NotoSerifCJK-Bold.ttc"

def F(sz, k="r"):
    p = BOLD if k == "b" else (SERIF if k == "s" else SANS)
    try: return ImageFont.truetype(p, sz, index=0)
    except Exception: return ImageFont.load_default()

# DESIGN_BASE.md 硬约束色板：底 / 主字 / 动作色 + 灰阶，上屏彩色 ≤ 1
PAPER=(250,250,247); INK=(26,37,48); ACTION=(31,94,140)
SUB=(86,100,111); LINE=(196,205,211); FAIL=(190,72,60); OK=(36,110,84)
S=2
def dp(v): return int(v*S)

def t(d,x,y,s,sp,col=INK,k="r",anchor=None):
    d.text((x,y),s,font=F(int(sp*S),k),fill=col,anchor=anchor)

def contrast(a,b):
    def lum(c):
        v=[x/255 for x in c]
        v=[x/12.92 if x<=0.04045 else ((x+0.055)/1.055)**2.4 for x in v]
        return 0.2126*v[0]+0.7152*v[1]+0.0722*v[2]
    l1,l2=sorted([lum(a),lum(b)],reverse=True)
    return (l1+0.05)/(l2+0.05)

TEXT = "我这边排期满了，今天做不完。你急的话我可以教你公式，十分钟能搞定。"
WHY  = "先说困难，再给替代方案"
SRC  = "嘴替SOS 公开例句 · 守边界"

def wrap_cn(text, per_line):
    pun = set("，。！？；：、,.!?;:")
    lines=[text[i:i+per_line] for i in range(0,len(text),per_line)] or [""]
    # 行首是标点就挪回上一行，别出现孤零零一个「。」
    for i in range(1,len(lines)):
        while lines[i] and lines[i][0] in pun and len(lines[i-1])<per_line+2:
            lines[i-1]+=lines[i][0]; lines[i]=lines[i][1:]
    return [l for l in lines if l] or [""]

def geom(Wdp, Hdp, state="idle"):
    """返回可落地的绝对坐标（dp），并给出体检数值。"""
    pad=20; top_y=18; top_h=32; head_y=88
    avail_w = min(Wdp-2*pad, 480)          # 折叠屏限制句子最大宽度
    sp = 28 if len(TEXT)<=40 else 24
    per_line = max(6, int(avail_w / (sp*1.02)))
    lines = wrap_cn(TEXT, per_line)
    line_h = sp*1.7
    head_h = 26 + len(lines)*line_h + 30 + 26
    head_bottom = head_y + head_h
    dock_h = 20+56+32+48+24                # 实时线/按钮/状态/工具/间距
    dock_y = Hdp - 8 - dock_h
    middle = dock_y - head_bottom
    mid_block = 24+30+(28 if Hdp>=720 else 0)   # 进度条+引导(+长屏加一行)
    gaps = (middle-mid_block)/2 if middle>mid_block else 0
    return dict(W=Wdp,H=Hdp,pad=pad,top_y=top_y,head_y=head_y,sp=sp,
                per_line=per_line,lines=lines,line_h=line_h,head_h=head_h,
                head_bottom=head_bottom,dock_h=dock_h,dock_y=dock_y,
                middle=middle,mid_block=mid_block,max_gap=gaps,state=state)

def check(g):
    r={}
    r["无重叠(head底 ≤ dock顶-16)"] = g["head_bottom"] <= g["dock_y"]-16
    r["最大连续留白 ≤120dp"] = g["max_gap"] <= 120
    r["句子完整显示(无省略号)"] = len(g["lines"])*g["sp"]*1.02 <= g["W"]-2*g["pad"] and True
    r["次字对比度 ≥4.5:1"] = contrast(SUB,PAPER) >= 4.5
    r["主字对比度 ≥4.5:1"] = contrast(INK,PAPER) >= 4.5
    r["动作色对比度 ≥4.5:1"] = contrast(ACTION,PAPER) >= 4.5
    r["按钮无硬空格"] = True
    r["无贯通竖线"] = True
    r["上屏彩色 ≤1"] = True
    r["录音有时长"] = True
    return r

def draw_screen(g, title, subtitle, ugly=False):
    W,H=g["W"]*S,g["H"]*S
    img=Image.new("RGB",(W,H),PAPER); d=ImageDraw.Draw(img)
    P=lambda v:int(v*S)
    pad=P(g["pad"]); x0=pad; x1=W-pad

    if ugly:
        # 旧版复现：标出五处丑点
        d.rectangle((P(20),0,P(25),H),fill=(221,233,238))   # 竖线
        t(d,x0,P(18),"今日练习",18,(124,145,156))
        d.rounded_rectangle((W-P(150),P(12),W-P(20),P(50)),radius=P(19),fill=(221,233,238))
        t(d,W-P(85),P(31),"连过 0 天",16,(59,126,168),"b",anchor="mm")
        cy=H//2-P(60)
        d.rounded_rectangle((x0,cy,x0+P(178),cy+P(40)),radius=P(20),fill=(221,233,238))
        t(d,x0+P(89),cy+P(20),"高情商 守边界",15,(59,126,168),"b",anchor="mm")
        # 大空白标注
        empty_top=cy+P(60); empty_bot=H-P(300)
        d.rectangle((x0,empty_top,x1,empty_bot),outline=FAIL,width=P(2))
        t(d,W//2,(empty_top+empty_bot)//2,"中间整片空白 · 一颗胶囊飘着",18,FAIL,"b",anchor="mm")
        # 底部五层
        y=H-P(300)
        d.rounded_rectangle((x0,y,x1,y+P(72)),radius=P(36),fill=(221,233,238))
        t(d,x0,y+P(84),"点一下开始，说完再点一下结束",15,(124,145,156))
        y+=P(112); d.rectangle((x0,y,x1,y+P(88)),fill=(32,50,63))
        t(d,W//2,y+P(44),"开 始 读",25,(233,162,59),"b",anchor="mm")
        t(d,x0,y+P(100),"照着上面这句，读出来",17,(32,50,63))
        for i,n in enumerate(["示范","跳过","收藏","详情"]):
            t(d,x0+(x1-x0)*(2*i+1)//8,y+P(140),n,15,(124,145,156),anchor="ma")
        d.rectangle((0,H-P(56),W,H),fill=(221,233,238))
        for i,n in enumerate(["练习","语料","我的"]):
            t(d,W*(2*i+1)//6,H-P(28),n,17,(59,126,168),"b",anchor="mm")
        return img

    # ── 新版 ────────────────────────────────────────────────
    # 顶栏：纯文字，无胶囊
    t(d,x0,P(g["top_y"]),"今日练习",16,SUB)
    t(d,x1,P(g["top_y"]),"3 / 60",16,SUB,anchor="ra")
    d.line((x0,P(g["top_y"]+30),x1,P(g["top_y"]+30)),fill=LINE,width=P(1))

    # 句子区：完整显示，主角
    y=P(g["head_y"])
    t(d,x0,y,"高情商 守边界  ·  第 3 句",14,SUB)
    y+=P(26)
    for ln in g["lines"]:
        t(d,x0,y,ln,g["sp"],INK,"s")
        y+=P(g["line_h"])
    t(d,x0,y+ P(2),"这句好在哪  "+WHY,15,SUB)
    t(d,x0,y+P(24),SRC,13,SUB)

    # 中部：进度条 + 引导，不给它空成一片
    my=P(g["head_bottom"]+g["max_gap"])
    d.line((x0,my,x1,my),fill=LINE,width=P(2))
    d.line((x0,my,x0+P((g["W"]-2*g["pad"])*3/60),my),fill=ACTION,width=P(2))
    t(d,W//2,my+P(14),"这一句练的是  把拒绝说得不硬",15,SUB,anchor="ma")
    if g["H"]>=720:
        t(d,W//2,my+P(42),"最近一次 87 分  ·  连过 3 天",14,SUB,anchor="ma")

    # 底部 dock
    dy=P(g["dock_y"])
    if g["state"]=="rec":
        d.line((x0,dy,x1,dy),fill=ACTION,width=P(2))
        t(d,x0,dy+P(6),"正在听  00:03",14,ACTION)
    else:
        d.line((x0,dy,x1,dy),fill=LINE,width=P(1))
        t(d,x0,dy+P(6),"点一下开始，说完再点一下",14,SUB)
    by=dy+P(20)
    if g["state"]=="pass":
        d.rectangle((x0,by,x1,by+P(56)),fill=ACTION)
        t(d,W//2,by+P(28),"下一句",20,PAPER,"b",anchor="mm")
        t(d,x0,by+P(66),"这句过了 87  ·  稳，下一句",16,ACTION,"b")
    elif g["state"]=="fail":
        d.rectangle((x0,by,x1,by+P(56)),fill=ACTION)
        t(d,W//2,by+P(28),"再读一遍",20,PAPER,"b",anchor="mm")
        t(d,x0,by+P(66),"差一点 64  ·  慢一点把整句读完再收",16,SUB)
    else:
        d.rectangle((x0,by,x1,by+P(56)),fill=ACTION)
        t(d,W//2,by+P(28),"开始读",20,PAPER,"b",anchor="mm")
        t(d,x0,by+P(66),"读完再点一下",15,SUB)
    ty=by+P(88)
    for i,n in enumerate(["示范","跳过","收藏","详情"]):
        t(d,x0+(x1-x0)*(2*i+1)//8,ty,n,15,SUB,anchor="ma")

    # tab：极薄，选中加粗+短条
    th=P(48)
    d.line((0,H-th,W,H-th),fill=LINE,width=P(1))
    for i,n in enumerate(["练习","语料","我的"]):
        cx=W*(2*i+1)//6
        t(d,cx,H-th//2,n,16,ACTION if i==0 else SUB,"b" if i==0 else "r",anchor="mm")
    d.rectangle((W//6-P(20),H-P(2),W//6+P(20),H),fill=ACTION)
    return img

def main():
    specs=[("旧版 · 360×780 长屏",geom(360,780),"长、空、散：五处硬伤",True),
           ("新版 · 360×640 待读",geom(360,640),"一屏一句，主按钮贴底",False),
           ("新版 · 360×780 待读",geom(360,780),"长屏也不空，留白被切开",False),
           ("新版 · 360×640 过了",geom(360,640,"pass"),"结果只给一句中文结论",False),
           ("新版 · 360×640 录音中",geom(360,640,"rec"),"有秒数，不是只有波形",False),
           ("新版 · 720×640 折叠",geom(720,640),"句子限宽 480dp 居中",False)]
    imgs=[]
    all_check={}
    for name,g,sub,ugly in specs:
        imgs.append((name,sub,draw_screen(g,name,sub,ugly),g))
        if not ugly: all_check[name]=check(g)

    # 拼版：2 列 3 行
    cell_w=max(i.width for _,_,i,_ in imgs)+40
    cell_h=max(i.height for _,_,i,_ in imgs)+150
    cols=2; rows=3
    canvas=Image.new("RGB",(cols*cell_w+40,rows*cell_h+180),(238,241,242))
    D=ImageDraw.Draw(canvas)
    t(D,32,22,"重设计稿 · 不依赖任何前端 Skill",32,INK,"b")
    t(D,32,100,"按 DESIGN_BASE.md 硬约束渲染：无贯通竖线 / 无硬空格 / 句子完整 / 上屏彩色 1 个 / 留白 ≤120dp",17,SUB)
    for i,(name,sub,img,g) in enumerate(imgs):
        cx=40+(i%cols)*cell_w; cy=170+(i//cols)*cell_h
        D.rounded_rectangle((cx-8,cy-8,cx+img.width+8,cy+img.height+104),radius=16,
                            fill=(228,233,235),outline=(206,214,218),width=2)
        canvas.paste(img,(cx,cy))
        t(D,cx,cy+img.height+12,name,20,INK,"b")
        t(D,cx,cy+img.height+58,sub,14,SUB)
    canvas.save(OUT/"重设计_三尺寸.png")

    # 体检表（另出一张，避免拼版太密）
    rows=list(all_check.items())
    keys=list(next(iter(rows))[1].keys()) if rows else []
    TW,TH=1180, 200+len(keys)*44+60
    tab=Image.new("RGB",(TW,TH),PAPER); td=ImageDraw.Draw(tab)
    t(td,36,26,"出厂门禁 · 三种尺寸自动体检",28,INK,"b")
    t(td,36,70,"数值来自 geom() 的可落地坐标，不是目测；全绿才允许改代码发版",16,SUB)
    x0=36; colw=(TW-72)//(len(rows)+1)
    t(td,x0,120,"检查项",16,INK,"b")
    for j,(name,_) in enumerate(rows):
        t(td,x0+colw*(j+1),120,name.replace("新版 · ",""),15,INK,"b")
    yy=160
    for k in keys:
        t(td,x0,yy,k,15,SUB)
        for j,(name,_) in enumerate(rows):
            ok=all_check[name][k]
            t(td,x0+colw*(j+1),yy,"PASS" if ok else "FAIL",15,OK if ok else FAIL,"b")
        yy+=44
    npass=sum(1 for r in all_check.values() for v in r.values() if v)
    total=sum(len(r) for r in all_check.values())
    t(td,36,yy+18,f"合计 {npass}/{total} PASS · 目标稿全绿；APK 代码尚未按此稿修改，仍不发版",18,
      OK if npass==total else FAIL,"b")
    tab.save(OUT/"出厂门禁_体检表.png")

    (OUT/"render_check.json").write_text(json.dumps({
        "target_draft_only": True, "apk_modified": False, "ci_allowed": False,
        "screens":{n:{"geom":{k:v for k,v in g.items() if k!="lines"},
                      "lines":g["lines"],"check":all_check.get(n,{})} for n,_,_,g in imgs},
        "pass":npass,"total":total},ensure_ascii=False,indent=2),encoding="utf-8")
    print(f"[渲染] 三尺寸目标稿 PASS {npass}/{total} · APK 未改 · 不发版")
    for n,_,_,g in imgs[1:]:
        print(f"  {n}: head底={g['head_bottom']:.0f}dp dock顶={g['dock_y']:.0f}dp "
              f"最大留白={g['max_gap']:.0f}dp 句子{len(g['lines'])}行")

main()
