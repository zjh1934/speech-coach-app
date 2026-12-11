#!/usr/bin/env python3
"""check_contract.py — CI 里跑的轻量契约检查，防包名/题库/中转仓漂移。

不依赖第三方库。只检查文本事实，不碰签名私钥明文以外的内容。
"""
import json, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PKG = "com.yuanbao.speechcoach"
RELAY = "speech-coach-relay"
errs = []

def chk(cond, msg):
    if not cond: errs.append(msg)

g = (ROOT/"app"/"build.gradle.kts").read_text(encoding="utf-8")
chk(f'applicationId = "{PKG}"' in g, "applicationId 漂移")
chk(f'namespace = "{PKG}"' in g, "namespace 漂移")
chk("ciVersionCode" in g, "versionCode 未由 CI 注入")

m = (ROOT/"app"/"src"/"main"/"AndroidManifest.xml").read_text(encoding="utf-8")
chk("RECORD_AUDIO" in m and "INTERNET" in m, "权限缺失")
chk('android:name=".MainActivity"' in m, "入口 Activity 漂移")

java = (ROOT/"app"/"src"/"main"/"java"/"com"/"yuanbao"/"speechcoach"/"MainActivity.java").read_text(encoding="utf-8")
chk(f'RELAY_REPO = "{RELAY}"' in java, "中转仓名漂移")
chk("QUESTIONS_URL" in java and "gh_token" in java, "题库/令牌键漂移")
chk("Base64.NO_WRAP" in java, "上传 base64 换行会导致 400")

w = (ROOT/".github"/"workflows"/"build-apk.yml").read_text(encoding="utf-8")
chk(f"PACKAGE_NAME: {PKG}" in w, "CI 包名声明漂移")
chk("RELEASE_TAG: v0.1.0" in w, "固定直链 tag 漂移")
chk("--clobber" in w, "同名 asset 未覆盖，直链会失效")
chk("CERT_SHA256:" in w, "固定证书指纹未写进 CI 契约")

q = json.loads((ROOT/"questions.json").read_text(encoding="utf-8"))
chk(len(q) >= 3, "预设题目过少")
chk(all(re.fullmatch(r"Q-[0-9a-f]{10}", x["qid"]) for x in q), "题号格式不对")
chk(all(x.get("prompt") for x in q), "题目缺 prompt")

for f in ROOT.rglob("*"):
    if f.is_file() and f.suffix in (".java", ".kt", ".kts", ".xml", ".yml", ".json", ".md"):
        t = f.read_text(encoding="utf-8", errors="ignore")
        chk(not re.search(r"gh[pousr]_[A-Za-z0-9]{30,}", t), f"疑似令牌明文：{f.relative_to(ROOT)}")

if errs:
    for e in errs: print("FAIL", e)
    sys.exit(1)
print(f"[CONTRACT] OK · 包名 {PKG} · 预设 {len(q)} 题 · 无令牌明文")
