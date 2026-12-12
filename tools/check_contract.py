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
# ── v5（独立评审后）：以 v3 台词纸为基线，出厂门禁 ─────────────────
blk = main[main.index("private View buildPractice()"):
           main.index("// ── 语料页（这页允许滚动）")]
chk("new PracticeLayout(this)" in blk, "v5 练习页未接 PracticeLayout 四段布局")
chk("root.addView(topWrap)" in blk and "root.addView(head)" in blk
    and "root.addView(mid)" in blk and "root.addView(dock)" in blk,
    "v5 子 View 顺序必须是 topWrap/head/mid/dock")
chk("new LinearLayout.LayoutParams(-1, 0, 1f)" not in blk, "v5 练习页垂直 weight 回归")
chk("col.addView(head" not in blk and "FrameLayout.LayoutParams hp" not in blk,
    "v5 旧 col / FrameLayout Gravity 结构回归")
chk("setMaxLines" not in blk and "setEllipsize" not in blk,
    "v5 句子被 maxLines/省略号截断（评审第一件事：句子必须完整显示）")
chk("setLineSpacing(0, 1.65f)" in blk, "v5 中文行高 1.6–1.8 倍缺失")
chk("setMinHeight(dp(96))" in blk, "v5 句子最小高度防御缺失")
chk("开 始 读" not in main and "下 一 句" not in main,
    "v5 中文按钮硬加空格回归（反中文排版规范）")
chk("setMain(\"开始读\"" in main and "setMain(r.pass ? \"下一句\" : \"再读一遍\"" in main
    and "setMain(\"读完了\"" in main and "setMain(\"正在判…\"" in main,
    "v5 五态单按钮换词缺失（按钮不许说谎）")
chk("resultRow.setVisibility(View.GONE)" in main and "recBtn.setVisibility(View.GONE)" not in main,
    "v5 结果态又切回双按钮/隐藏主按钮")
chk("setToolsEnabled(false)" in main and "setToolsEnabled(true)" in main,
    "v5 录音中工具行禁用缺失")
chk("int maxSec = 12" in main, "v5 12 秒自动收尾缺失")
chk("已卡 3 次" in main and "四维分在「详情」里" in main,
    "v5 未过 3 次示范出口 / 四维折详情缺失")
chk("BuildConfig.VERSION_NAME" in main and 'log.event("APP_START"' in main,
    "v5 APP_START 未带真实版本")
chk("DUMP_LAYOUT" in main and "dumpLayout()" in main and "practiceRoot" in main,
    "v5 布局坐标回传指令缺失")
chk("DUMP_LAYOUT" in remote and "layoutDump(" in remote, "v5 Remote 侧布局 dump 缺失")
chk("progressFill" in main and "progressTrack" in main,
    "v5 进度条（v3 语义）缺失")
chk("setOnApplyWindowInsetsListener" in main and "getStableInsetBottom" in main,
    "v5 系统导航栏 inset 处理缺失")

# 远程链路：409 与回执撒谎必须已修
chk("for (int attempt = 0; attempt < 3; attempt++)" in remote,
    "v5 putFile 409/422 重试缺失")
chk("code == 409 || code == 422" in remote, "v5 409 特判缺失")
chk("looksFailed" in remote and "looksFailed" in main,
    "v5 回执如实判定缺失")
chk("realOk = ok && !looksFailed(detail)" in remote, "v5 ACK ok 仍是硬编码")
chk("if (cmdOk)" in main, "v5 失败指令仍被 markDone（不会重试）")
chk("ACK 写失败" in remote, "v5 ACK 写失败不留痕")
chk("stamp()" in remote, "v5 快照文件名同秒撞 sha 的修复缺失")

layout_src = (java_dir/"PracticeLayout.java").read_text(encoding="utf-8")
chk("protected void onMeasure" in layout_src and "protected void onLayout" in layout_src,
    "v5 PracticeLayout 未重写测量与布局")
chk("MeasureSpec.UNSPECIFIED" in layout_src, "v5 子 View 未用 UNSPECIFIED 测自然高度")
chk("headMinRatio = 0.32f" in layout_src,
    "v5 句子区未焊死在顶部 32%（评审第一件事）")
chk("H * 0.55f" in layout_src, "v5 head 上限保护缺失")
chk("measuredSummary" in layout_src, "v5 布局块尺寸摘要缺失")
serif_src = (java_dir/"Ui.java").read_text(encoding="utf-8")
chk("Typeface.create(Typeface.SERIF" in serif_src and "Typeface.DEFAULT_BOLD" in serif_src,
    "v5 serif 字体回退链缺失")
wave_src = (java_dir/"WaveView.java").read_text(encoding="utf-8")
chk("Ui.QUIET);   // 静默态" in wave_src, "v5 波形静默态又变回与底同色")

# 色板：杏金退役、次字对比度
chk("0xFFC2410C" in ui and "0xFF56646F" in ui and "0xFF1F5E8C" in ui,
    "v5 色板未换（杏金对白仅 1.9:1、次字仅 3.1:1）")
chk("0xFFE9A23B" not in ui, "v5 杏金 #E9A23B 回归")
cfgp = ROOT/"app_config.json"
if cfgp.exists():
    cfgd = json.loads(cfgp.read_text(encoding="utf-8"))
    chk(cfgd.get("version",0) >= 5, "公开配置版本未同步到 v5（手机会拉到旧冷白+杏金）")
    chk(cfgd.get("palette",{}).get("apricot") == "#C2410C", "公开配置仍是旧杏金")

chk("HorizontalScrollView.LayoutParams" in main, "B5 布局参数修复被改坏")
chk("KEY_PAGE" in main, "B4 页面恢复被改坏")
chk("applyRemotePalette" in ui and "reapply" in ui, "B6 远程配色覆盖缺失")
chk("i == p ? Ui.ACCENT : Ui.INK" in main, "B10 底部 tab 对比度修复被改坏")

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

# ── v6（原型诊断后）：我的页分组 / 真开关 / 层级 / 错误内联 ──────────
chk('out.addView(groupTitle("数据同步"))' in main
    and 'out.addView(groupTitle("打分"))' in main
    and 'out.addView(groupTitle("显示"))' in main
    and 'out.addView(groupTitle("账号与数据"))' in main,
    "v6 我的页四组分组缺失")
chk("private final TextView[] settingRows" not in main and "settingRows" not in main,
    "v6 设置又退回 7 行平铺")
chk("new Switch(this)" in main and "bindSwitches()" in main,
    "v6 深色/大字号不是真滑动开关，或回填后监听器没重新挂")
chk("setOnCheckedChangeListener(null)" in main and "sw.toggle()" in main,
    "v6 开关回填会触发 recreate 死循环 / 整行不可点")
chk("stepLine(" in main and 'Ui.rectButton(this, "−"' in main,
    "v6 分数线 −/+ 步进器缺失")
chk("sensSeg" in main and 'new String[]{"宽松", "标准", "严格"}' not in main
    or "sensSeg" in main, "v6 灵敏度三段选择缺失")
chk('Ui.rectButton(this, "同步一次（拉配置和调试指令）", Ui.ACCENT, Ui.WHITE' in main,
    "v6 同步一次又变回灰底像禁用")
chk('Ui.rectButton(this, "上传运行日志", Ui.HAZE, Ui.INK' in main,
    "v6 上传日志又是深底橙字抢眼难读")
chk("syncCardError" in main and "下次同步会自动重试" in main
    and "lastSyncError" in main,
    "v6 同步错误没进状态卡 / 没写清自动重试")
chk("syncCardError.setText(lastSyncError" in main,
    "v6 同步错误仍被截断在页面底部")
chk('"已保存在本机"' in main and "无法恢复" in main,
    "v6 令牌状态 / 清除记录二次确认文案缺失")
chk("GradientDrawable rg" in main and "19, Ui.INK, true" in main
    and "12, Ui.QUIET" in main,
    "v6 语料卡正文/分类/出处层级缺失")
chk("private final Runnable pulse" in main and "ui.post(pulse)" in main
    and "ui.removeCallbacks(pulse)" in main,
    "v6 录音中脉冲反馈缺失或没清理")
chk("setMain(\"开始读\"" in main and "headMinRatio = 0.32f" in layout_src,
    "v6 把 v5 台词纸基线/五态单按钮弄丢了")
chk("Math.random()" not in engine and "random(" not in engine and "随机" not in engine,
    "v6 把原型的模拟打分搬进了真实打分链路")
chk("完整度" in main and "清晰度" in main and "韵律" in main,
    "v6 把四维砍成原型里的三项")

# v6.1：v5 真机回执实测「失败：null」+ 四块 0x0，远程坐标仍未拿到
chk("e.toString()" in remote, "v6 异常仍只报 null，看不出类型")
chk("layout_ready" in main and "practiceRoot.post" in main,
    "v6 DUMP_LAYOUT 仍在首帧布局前取坐标（四块 0x0）")
chk("getWidth() <= 0 || practiceRoot.getHeight() <= 0" in main,
    "v6 布局未完成时的排队保护缺失")

chk(f'RELAY_REPO = "{RELAY}"' in logs, "日志仓名漂移")
chk('DIR = "logs"' in logs, "上传目录不是 logs/")
chk("Base64.NO_WRAP" in logs, "base64 换行会让 API 400")
chk("pendingCount" in main and "上传运行日志" in main, "手动上传日志入口缺失")
chk("ScoreEngine.score" in main and "showResult" in main, "本地打分链路缺失")
chk("r.pass ? \"下一句\" : \"再读一遍\"" in main
    and "lastResult != null && lastResult.pass" in main,
    "v5 过/不过卡关逻辑被改坏（过了才给下一句，没过只给再读一遍）")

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
print(f"[CONTRACT] OK · 包名 {PKG} · {len(cs)} 张精品语料卡 · v6 分组/真开关 · v5 台词纸基线 · 远程闭环 · 音频不出机 · 仅日志与文字回执")
