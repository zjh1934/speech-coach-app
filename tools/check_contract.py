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

chk(f'RELAY_REPO = "{RELAY}"' in logs, "日志仓名漂移")
chk('DIR = "logs"' in logs, "上传目录不是 logs/")
chk("Base64.NO_WRAP" in logs, "base64 换行会让 API 400")
chk("pendingCount" in main and "上传运行日志" in main, "手动上传日志入口缺失")
chk("ScoreEngine.score" in main and "showResult" in main, "本地打分链路缺失")
chk("nextBtn.setVisibility(r.pass" in main, "过/不过卡关逻辑被改坏")

# 音频不出机：源码里不许有落盘/编码/上传音频的痕迹
alljava = main + engine + capture + logs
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
print(f"[CONTRACT] OK · 包名 {PKG} · {len(cs)} 张精品语料卡 · 音频不出机 · 仅日志上传")
