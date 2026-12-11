# 开口练习 · 跟读（Android）

[![构建 APK 并发布固定直链](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml/badge.svg)](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml)

**不是问答题，是跟读机**：给你一句别人写好的精品中文（幽默接梗 / 高情商 / 化解尴尬 / 守边界…），你照着读出来，APP 本机打分，过了才走下一句，不过就卡住重读。

**点一下开始说，说完再点一下。不按住。**

**音频不落盘、不上传。** 传到私密仓的只有「哪天练了哪句、过没过、多少分、四维分项、设备与异常栈」，也就是学习记录和修 bug 用的运行日志。

## APK 下载直链（永久不变）

```
https://github.com/zjh1934/speech-coach-app/releases/download/v0.1.0/speech-coach.apk
```

[Release 页（含 SHA256SUMS.txt）](https://github.com/zjh1934/speech-coach-app/releases/tag/v0.1.0) · [CI 构建记录](https://github.com/zjh1934/speech-coach-app/actions)

> 包名 `com.yuanbao.speechcoach`、签名证书、Release tag + 同名 asset 三件固定，`versionCode` 随 run_number 递增 → **更新直接覆盖安装，不用卸载**。CI 构建前后各验一次证书指纹、aapt 验包名。

## v3 改了什么

- **交互**：彻底取消「按住说」。按钮两态：「开 始 读」→「读 完 了」，算完分变成「下 一 句」或「再读一遍」。
- **界面**：按 Anthropic 官方 [frontend-design Skill](design/SKILL.md)（Apache-2.0，原文与许可证随仓保留）的两遍法重做，设计计划见 [design/DESIGN_PLAN_v3.md](design/DESIGN_PLAN_v3.md)。一张宣纸、一条竖刻度、一句宋体中文好话；没有卡片、没有环形分数盘、没有渐变、没有 `→` 和编号。结果写成句子旁边的批注，原位出现，练习主屏零滚动。
- **功能做全，不是空壳**：
  - 练习：点击说、实时声纹、本机四维打分、过/不过卡关、系统 TTS 示范、跳过、收藏、详情、下一句 / 再读一遍、九种状态（无权限、太吵、太短、算分中、离线、日志上传三态等）。
  - 语料：六类胶囊筛选、按句跳转、收藏、**贴一句自己收的好话**（存本机，重启还在）、启动拉云端最新卡组、离线用内置 60 句。
  - 我的：已过句数、连过七天格、平均分、最常卡住的一句、上传运行日志（含待传条数）、报告详情。
  - 设置：令牌（仅本机）、通过分数线、打分灵敏度、深色、大字号、清除本机记录、关于。
- **不变的底层**：AudioRecord 16k PCM 只在内存；固定包名 / 固定证书 / 固定直链；日志只含文字与数字。

## 怎么用

1. 装 APK（Android 7.0+）。首次打开填一次 GitHub PAT，之后存在本机。
2. 练习页看一句，**点一下「开 始 读」**，照着读完，**再点一下「读 完 了」**。
3. 立刻出结果：「这句过了 87」或「差一点 62」+ 一句具体建议。过了点「下 一 句」，没过只给「再读一遍」。
4. 「语料」页挑分类、收新句；「我的」页看进度、点「上传运行日志」把日志交给我修 bug。

## 语料是谁维护的

`drill_cards.json` 里 60 句全部来自公开话术合集、商用小程序露出的例句、流行语榜单等**人写内容**，逐条登记出处；AI 不生产句子。你遇到好句子发我，我追加后 push，APP 下次启动自动拿到，不用发版。

## 工程契约

`tools/check_contract.py` 在 CI 里强制校验：包名、证书、直链 tag、语料卡完整性、**音频不出机**、日志仓名、公开仓零令牌明文、过/不过卡关逻辑。任一漂移直接构建失败。
