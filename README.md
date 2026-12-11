# 开口练习 · 跟读（Android）

[![构建 APK 并发布固定直链](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml/badge.svg)](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml)

**不是问答题，是跟读机**：给你一句精品语料（幽默接梗 / 高情商 / 化解尴尬 / 守边界…），你照着读出来，APP **在本机把音频算成分**，过线才解锁下一句，不过就卡住重读。

**音频不落盘、不上传。** 传到 GitHub 的只有「哪天练了哪句、过没过、多少分、四维分项、设备与异常栈」——也就是学习记录 + 运行日志，用来给我修 bug。

## APK 下载直链（永久不变）

```
https://github.com/zjh1934/speech-coach-app/releases/download/v0.1.0/speech-coach.apk
```

[Release 页（含 SHA256SUMS.txt）](https://github.com/zjh1934/speech-coach-app/releases/tag/v0.1.0) · [CI 构建记录](https://github.com/zjh1934/speech-coach-app/actions)

> 包名 `com.yuanbao.speechcoach`、签名证书、Release tag + 同名 asset 三件固定，`versionCode` 随 run_number 递增 → **以后更新直接覆盖安装，不用卸载**。CI 构建前后各验一次证书指纹、aapt 验包名。

## 怎么用

1. 装 APK（Android 7.0+）。**首次打开填一次 GitHub PAT**，之后存在本机，不再问。
2. 顶部一张大卡就是今天要读的句子，60 句已预设好；启动时自动拉本仓库 `drill_cards.json` 的最新版，离线用内置卡组。
3. 点 **「● 开始跟读」** → 照着读 → 点 **「■ 停止并打分」**（也可到时自动停）。
4. APP 本地出分：环形分数盘 + 完整度 / 流畅度 / 清晰度 / 韵律 四条分项 + 一句最短建议。
   - **≥70 分且读完、声音清楚 → 通过 ✓**，出现「下一句 →」，连过 +1。
   - **没过 → 卡住**，只给「再读一遍」，不给下一句。
5. 底部 **「↑ 上传运行日志」手动提交**：把待传日志一次 PUT 到私密日志仓 `logs/`。不点就不传。

## 语料是谁维护的

**我维护**。卡组在 [`drill_cards.json`](drill_cards.json)，每条登记 `id / text / kind / why / source / license / chars / targetMs / tier`。

- 现状：60 句，六类各 10 句（幽默·接梗 / 高情商·守边界 / 化解 / 职场 / 关系 / 表达），全部来自工程里**人写**的示范句（`gaoqingshang_pairs` / `hot_pairs` / `howtogetalong_pairs` / `socialcoach_scenes`），出处与许可逐条登记。
- 你遇到好句子，直接丢给我（对话里发一句文本即可），我追加到卡组、`push` 一下，**APP 下次启动就拿到新句子，不用重新发版**。
- 不生成、不让模型临场编句子。语料是脚本可预设的资产，中间不需要大模型。
- 维护规则见工程侧 `MAINTAIN.md`（本地 `speech-coach/` / 腾讯文档 `03_工程镜像`）。

## 打分怎么来的（拿成熟方案微调，不手搓）

商用离线跟读 App（**SpeakScore**、**Fluent**）与语音评测厂商（**驰声**、**流利说**）公开的都是「四维 + 加权 + 分档」这一套，我把公开口径搬过来，按中文单句微调：

| 维度 | 测什么 | 本 APP 的算法 |
| --- | --- | --- |
| 完整度 0.30 | 有没有读完整句 | 实测发声跨度 vs 按字数推的 `targetMs`，太短直接压到 35 分以下 |
| 流畅度 0.30 | 卡不卡 | 有声帧比例 − 长停顿次数 − 最长静音惩罚（自适应噪声阈值 + 2 帧滞回 VAD） |
| 清晰度 0.25 | 音量稳不稳 | RMS 适中区间 + `1−std/mean` 稳定度 + 削波率 |
| 韵律 0.15 | 是不是平着念 | 自相关基频 F0 序列的变异系数与跨度，平调扣分；取不到 F0 给中性 62 不误杀 |

`总分 = 0.30 完整 + 0.30 流畅 + 0.25 清晰 + 0.15 韵律`；分档 **<60 红 / 60–79 黄 / ≥80 绿**（沿用评测产品的三档着色）。通过还要过两道闸门：完整度 ≥50、清晰度 ≥45、时长比 ≥0.55，防止「哼一声」混过去。权重与分数线都在 `drill_cards.json` 里，可改。

**界面参照**：商用跟读 App 的「评测前 / 评测后」双态——语料大卡、实时输入电平条、环形分数盘、逐项分数条、连过计数、下一题 / 再试一次。用原生 Canvas 自绘，不引图表库。

**代码来源与改动**（沿用上一版「拿现成代码微调」）：

| 来源 | 搬了什么 | 改动 |
| --- | --- | --- |
| `treynetcodes/Audio-Recorder-App`（开源录音 App） | Gradle 骨架（AGP 8.4.0 / Gradle 8.6 / wrapper）、图标资源、权限处理写法 | 去掉 SQLite / MediaPlayer / Kotlin 插件与全部第三方依赖 |
| 开源 Shadowing Trainer / ZlwAudioRecorder 的公开管线 | `AudioRecord` 16kHz / mono / PCM16 采集与实时电平 | 改成**只进内存 `short[]`**，不写 WAV、不编码；停止后直接喂给打分引擎 |
| `zjh1934/avatar-dressup-android-demo`（本人仓库） | 固定 `debug.keystore`、CI「漂移就失败」、固定 Release 直链 | 包名沿用 `com.yuanbao.speechcoach`，换成 v2 契约检查 |
| 商用离线跟读 App 的公开评分模型（见上） | 四维加权 / 三档着色 / 双闸门 | 用平台 API 实现，无模型、无 ASR、无联网评分 |
| GitHub 官方 Contents REST 模式 | `message + content(NO_WRAP) + branch` 单次 PUT | 落到 `DrillLog.upload()`，只传 JSONL 日志 |

**为什么零第三方依赖**：闭源商用 App 拿不到源码；JitPack/GPL 库会让公开仓的许可与 CI 依赖变脆。这里把「成熟方案」落实为**公开的评分模型 + 开源录音管线写法 + 商用界面规范**，实现只用 Android 平台 API，CI 云端打包最稳。

## 日志协议（上传的到底是什么）

```
APP 本机 logs/local.jsonl ──手动 PUT──► 私密仓 zjh1934/speech-coach-relay / logs/<时间>_<设备>_<N>.jsonl
```

一条 `ATTEMPT` 长这样（**全是数字与文本，没有音频字节**）：

```json
{"ts":...,"event":"ATTEMPT","card_id":"C-12443f43","kind":"幽默·接梗",
 "text":"近朱者赤，近你者强。","attempt":2,"score":83,"pass":true,
 "subs":{"completeness":91,"fluency":86,"clarity":88,"prosody":72},
 "raw":{"speech_ms":2380,"target_ms":2600,"voiced_ratio":0.81,
        "silence_runs":1,"longest_silence_ms":320,"rms_mean":0.074,
        "volume_stability":0.79,"f0_cv":0.21},
 "app":"0.1.N","api":34,"device":"..."}
```

运行事件也记：`APP_START / REC_START / REC_STOP / SCORE_DONE / PASS / FAIL / CARD_NEXT / ERROR`（带堆栈）。`sent.idx` 记已上传行数，不重复传。令牌不打进日志、错误回显先打码。

中转仓（现为**日志仓**）的协议与页面维护见它自己的 README（私密，登录可见）。

## CI 打包（本地不需要 Android SDK）

`push` 到 `main` 或手动 `workflow_dispatch` 触发 `.github/workflows/build-apk.yml`：

```
检出 → JDK 17 → setup-gradle → sdkmanager 补 android-35/build-tools
→ 契约校验（包名/证书/语料卡/音频不出机/仅日志上传/无令牌明文）
→ assembleRelease -PciVersionCode=<run_number>
→ apksigner verify + aapt 验包名 → speech-coach.apk + SHA256SUMS.txt
→ gh release upload --clobber（同名覆盖，直链不变）
```

## 边界（明说）

- **不做转写、不判断「读的字对不对」**：这是纯波形评分（与 SpeakScore 公开口径一致），测的是「读得像不像一句顺的话」，不是发音准确度。要逐字准确度得上 ASR/音素对齐，那是另一套模型，这版故意不做。
- 不打分发音准确度、不做 TTS 示范音、不做云端评分；全部离线在本机算。
- 没有自动更新器；更新就是重新点同一个直链覆盖安装。
- 公开 debug 证书只保证「同一更新身份」，不提供发布者真实性，别从非官方 Release 装同包名 APK。
- 骨架来源仓库未声明许可，本仓仅个人学习使用，不做分发承诺。
