#!/usr/bin/env python3
"""check_contract.py — v2 契约：语料卡、音频不出机、日志仓、固定三件事。

不依赖第三方库。CI 里跑；任一漂移直接失败，不发「看起来正常但不对」的包。
"""
import hashlib, json, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PKG = "com.yuanbao.speechcoach"
RELAY = "speech-coach-relay"
errs = []
cs = []
def chk(cond, msg):
    if not cond: errs.append(msg)

g = (ROOT/"app"/"build.gradle.kts").read_text(encoding="utf-8")
chk(f'applicationId = "{PKG}"' in g, "applicationId 漂移")
chk(f'namespace = "{PKG}"' in g, "namespace 漂移")
chk("ciVersionCode" in g and "buildConfig = true" in g, "CI 版本注入 / BuildConfig 缺失")
chk('storeFile = file("../android/debug.keystore")' in g, "固定签名证书路径漂移")

m = (ROOT/"app"/"src"/"main"/"AndroidManifest.xml").read_text(encoding="utf-8")
chk("RECORD_AUDIO" in m and "INTERNET" in m, "权限缺失")
chk('android:name=".MainActivity"' in m, "入口 Activity 漂移")

# 语料卡（我维护的资产）
a = ROOT/"drill_cards.json"; b = ROOT/"app"/"src"/"main"/"assets"/"drill_cards.json"
chk(a.exists() and b.exists(), "语料卡缺失（根或 assets）")
if a.exists() and b.exists():
    chk(hashlib.sha256(a.read_bytes()).digest() == hashlib.sha256(b.read_bytes()).digest(),
        "根 drill_cards.json 与 assets 内置卡组不一致（离线会拿到旧语料）")
    d = json.loads(a.read_text(encoding="utf-8"))
    cs = d.get("cards", [])
    chk(len(cs) >= 30, "精品语料卡过少")
    chk(all(re.fullmatch(r"C-[0-9a-f]{8}", c.get("id", "")) for c in cs), "卡号格式不对")
    chk(all(8 <= c.get("chars", 0) <= 80 and c.get("targetMs", 0) > 0 for c in cs), "卡面字数/目标时长异常")
    chk(all(c.get("text") and c.get("kind") and c.get("source") for c in cs), "卡面缺文本/分类/出处")
    chk(len({c["text"] for c in cs}) == len(cs), "语料卡有重复句")
    chk(0 < d.get("passScore", 0) <= 100, "通过分数线异常")
    w = d.get("weights", {})
    chk(abs(sum(w.values()) - 1.0) < 1e-6, "四维权重不归一")

java_dir = ROOT/"app"/"src"/"main"/"java"/"com"/"yuanbao"/"speechcoach"
main = (java_dir/"MainActivity.java").read_text(encoding="utf-8")
engine = (java_dir/"ScoreEngine.java").read_text(encoding="utf-8")
capture = (java_dir/"AudioCapture.java").read_text(encoding="utf-8")
logs = (java_dir/"DrillLog.java").read_text(encoding="utf-8")
remote = (java_dir/"Remote.java").read_text(encoding="utf-8")
ui = (java_dir/"Ui.java").read_text(encoding="utf-8")
chk((java_dir/"Remote.java").exists(), "v4 远程控制面 Remote.java 缺失")
chk("ACTIONS" in remote and "allowed(" in remote, "指令白名单缺失")
for act in ["PING","SNAPSHOT","SET_PALETTE","SET_SCORE_PARAM","SELF_TEST","CLEAR_RECORDS","RESET_PALETTE"]:
    chk('"'+act+'"' in remote, "指令白名单缺 "+act)
chk("doneIds" in remote and "markDone" in remote, "指令幂等机制缺失")
chk("ackAsync" in remote and "snapshot(" in remote, "ACK / 快照回写缺失")
chk("commands/pending.json" in remote and "ack/" in remote and "snapshots/" in remote,
    "中转仓远程路径漂移")
chk("syncCommands" in main and "applyConfig" in main and "buildSnapshot" in main,
    "v4 远程控制面未接进主界面")
chk("setAutoStopListener" in main and "stopAndScore()" in remote+main,
    "B1 自动结束回调缺失")
# v4.1 真机截图反馈：布局塌缩 + 两处 review 抓到的反模式，全部防回归
chk("private View buildPractice()" in main, "B8 练习页根布局未改成 FrameLayout")
chk("new LinearLayout.LayoutParams(dp(5), -1)" not in main, "B8 旧竖线脆写法回归")
chk("inner.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1f))" not in main,
    "B8 中间 spacer 反模式回归")
chk("col.addView(head" not in main and "col.addView(dock" not in main,
    "B8 旧 col weight 结构回归（v4.2 起改用 FrameLayout 绝对定位）")
chk("LinearLayout.LayoutParams(-1, dp(88), 1f)" not in main, "B9 重读键 width=-1 反模式回归")
chk("i == p ? Ui.ACCENT : Ui.INK" in main, "B10 底部 tab 对比度修复被改坏")

# v4.2 第二张真机截图：句子区仍不可见 → 练习页彻底零垂直 weight
blk = main[main.index("private View buildPractice()"):
           main.index("// ── 语料页（这页允许滚动）")]
chk("new LinearLayout.LayoutParams(-1, 0, 1f)" not in blk,
    "B11 练习页垂直 weight 回归（会再次把句子区挤没）")
chk("col.addView(head" not in blk and "col.addView(dock" not in blk,
    "B11 旧 col weight 结构回归")
chk("Gravity.TOP);" in blk and "Gravity.BOTTOM);" in blk,
    "B11 顶栏/句子区/ dock 的绝对定位缺失")
chk("hp.topMargin" in blk and "dk.bottomMargin" in blk,
    "B11 句子区 TOP margin / dock BOTTOM margin 缺失")
chk("leftMargin = dp(20)" in blk and "rp.topMargin" not in blk,
    "B11 竖线 margin 写法回归（top/bottom 与 MATCH_PARENT 高冲突会让线消失）")
chk("语料还没装好" in main, "B11 空态兜底文案缺失")
chk("setOnApplyWindowInsetsListener" in main, "B12 系统导航栏 inset 处理缺失")
chk("getStableInsetBottom" in main, "B12 navigationBar inset 取值缺失")
wave_src = (java_dir/"WaveView.java").read_text(encoding="utf-8")
chk("Ui.QUIET);   // 静默态" in wave_src, "波形静默态又变回与底同色")
chk("setMaxLines(4)" in main, "B3 长句行数修复被改坏")
chk("HorizontalScrollView.LayoutParams" in main, "B5 布局参数修复被改坏")
chk("KEY_PAGE" in main, "B4 页面恢复被改坏")
chk("applyRemotePalette" in ui and "reapply" in ui, "B6 远程配色覆盖缺失")

# 公开配置层
cfg = ROOT/"app_config.json"
chk(cfg.exists(), "v4 公开配置 app_config.json 缺失")
if cfg.exists():
    try:
        d = json.loads(cfg.read_text(encoding="utf-8"))
        chk(d.get("version",0) >= 4, "公开配置版本过低")
        pal = d.get("palette", {})
        chk(all(k in pal for k in ["paper","ink","accent","haze","apricot","quiet"]),
            "配色 token 不齐")
        chk(all(isinstance(v,str) and v.startswith("#") and len(v)==7 for v in pal.values()),
            "色值格式不对")
        chk(isinstance(d.get("injectCards"), list), "injectCards 不是数组")
        chk("score" in d and "features" in d, "打分/功能开关配置缺失")
    except Exception as e:
        errs.append("app_config.json 解析失败: "+str(e))

chk(f'RELAY_REPO = "{RELAY}"' in logs, "日志仓名漂移")
chk('DIR = "logs"' in logs, "上传目录不是 logs/")
chk("Base64.NO_WRAP" in logs, "base64 换行会让 API 400")
chk("pendingCount" in main and "上传运行日志" in main, "手动上传日志入口缺失")
chk("ScoreEngine.score" in main and "showResult" in main, "本地打分链路缺失")
chk("nextBtn.setVisibility(r.pass" in main, "过/不过卡关逻辑被改坏")

# 音频不出机：源码里不许有落盘/编码/上传音频的痕迹
alljava = main + engine + capture + logs + remote + ui
for bad, why in [("setOutputFile", "发现写音频文件"),
                 ("OutputFormat.MPEG_4", "发现音频编码"),
                 ("answers/", "发现旧版音频中转目录"),
                 (".m4a", "发现音频文件名后缀"),
                 ("MediaRecorder(", "发现 MediaRecorder 录音类（应只用 AudioRecord）")]:
    chk(bad not in alljava, why)
chk("AudioRecord" in capture and "pcm()" in capture, "录音层不是 AudioRecord PCM16")
chk("不上传" in logs or "没有音频" in logs, "日志层未声明无音频")

w = (ROOT/".github"/"workflows"/"build-apk.yml").read_text(encoding="utf-8")
chk(f"PACKAGE_NAME: {PKG}" in w, "CI 包名声明漂移")
chk("RELEASE_TAG: v0.1.0" in w and "--clobber" in w, "固定直链 tag / 覆盖上传漂移")
chk("CERT_SHA256:" in w and "verify --verbose --print-certs" in w, "固定证书校验缺失")

# 公开仓零令牌明文
for f in ROOT.rglob("*"):
    if f.is_file() and ".git" not in str(f) and f.suffix in (".java",".kt",".kts",".xml",".yml",".json",".md",".properties"):
        t = f.read_text(encoding="utf-8", errors="ignore")
        chk(not re.search(r"gh[pousr]_[A-Za-z0-9]{30,}", t), f"疑似令牌明文：{f.relative_to(ROOT)}")

if errs:
    for e in errs: print("FAIL", e)
    sys.exit(1)
print(f"[CONTRACT] OK · 包名 {PKG} · {len(cs)} 张精品语料卡 · v4 远程控制面 · 音频不出机 · 仅日志与文字回执")
