# 开口练习 · 跟读（Android）

[![构建 APK 并发布固定直链](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml/badge.svg)](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml)

**不是问答题，是跟读机**：给你一句别人写好的精品中文（幽默接梗 / 高情商 / 化解尴尬 / 守边界…），你照着读出来，APP 本机打分，过了才走下一句，不过就卡住重读。

**点一下开始说，说完再点一下。不按住。**

**音频不落盘、不上传。** 传出去的只有学习记录、运行日志、调试回执与诊断快照，全是文字与数字。

## APK 下载直链（永久不变）

```
https://github.com/zjh1934/speech-coach-app/releases/download/v0.1.0/speech-coach.apk
```

[Release 页（含 SHA256SUMS.txt）](https://github.com/zjh1934/speech-coach-app/releases/tag/v0.1.0) · [CI 构建记录](https://github.com/zjh1934/speech-coach-app/actions)

> 包名 `com.yuanbao.speechcoach`、签名证书、Release tag + 同名 asset 三件固定，`versionCode` 随 run_number 递增 → **更新直接覆盖安装，不用卸载**。CI 构建前后各验一次证书指纹、aapt 验包名。

## v4 改了什么

- **配色重做**：上一版墨红墨绿太沉闷。按 Anthropic 官方 [frontend-design Skill](design/SKILL.md) 再走一遍两遍法，出 [DESIGN_PLAN_v4.md](design/DESIGN_PLAN_v4.md)——**「亮话 · Clear Reply」**：冷亮晴白底、靛字、晴蓝辅助线、杏色状态；主按钮是**靛底杏字**，不是学习类 App 的蓝底白字。自查推翻了「蓝色主按钮」这个更隐蔽的默认。
- **远程控制面（本轮重点）**：**不重装 APP 也能调**。详见 [REMOTE.md](REMOTE.md)。
  - 公开仓 `app_config.json`：改配色、打分模型、功能开关、临时注入语料、界面提示 → push 一下，APP 下次启动生效。
  - 私密中转仓 `commands/pending.json`：16 条调试指令白名单（PING / SNAPSHOT / SET_PALETTE / SET_SCORE_PARAM / GOTO / INJECT / SELF_TEST / CLEAR_RECORDS …）→ 回执写 `ack/`，诊断快照写 `snapshots/`。指令带唯一 id，本机幂等。
  - APP 在启动 / 每读完一句 / 上传日志后 / 切到「我的」/ 点「同步一次」时拉指令。
- **顺手修了 6 个 bug**：录音自动到时不再卡死在「录音中」、不过时重读键铺满整行、长句不再被截断、切深色后回到原来那页、语料筛选布局参数规范化、远程配色不被深浅主题冲掉。
- **功能仍是全的**：练习（点击说 / 实时声纹 / 四维打分 / 过不过卡关 / TTS 示范 / 跳过 / 收藏 / 详情 / 九种状态）、语料（六类筛选 / 按句跳转 / 贴自己收的好话 / 云端拉最新 / 离线内置 60 句）、我的（进度 / 七日格 / 均分 / 最常卡住 / 日志上传 / 远程状态）、设置七项。
- **不变的底层**：AudioRecord 16k PCM 只在内存；固定包名 / 固定证书 / 固定直链；日志与快照里没有令牌、没有音频、没有声纹。`versionName` 升 `0.4.x`。

## 怎么用

1. 装 APK（Android 7.0+）。首次打开填一次 GitHub PAT，之后存在本机。
2. 练习页看一句，**点一下「开 始 读」**，照着读完，**再点一下「读 完 了」**。
3. 立刻出结果：「这句过了 87」或「差一点 62」+ 一句具体建议。过了点「下 一 句」，没过只给「再读一遍」。
4. 「语料」页挑分类、收新句；「我的」页看进度、点「上传运行日志」、点「同步一次」拉远程配置与调试指令。

## 语料是谁维护的

`drill_cards.json` 里 60 句全部来自公开话术合集、商用小程序露出的例句、流行语榜单等**人写内容**，逐条登记出处；AI 不生产句子。你遇到好句子发我，我追加后 push，APP 下次启动自动拿到，不用发版。也可以直接写进 `app_config.json` 的 `injectCards` 临时注入。

## 工程契约

`tools/check_contract.py` 在 CI 里强制校验：包名、证书、直链 tag、语料卡完整性、**音频不出机**、日志仓名、公开配置合法性、指令白名单与幂等、公开仓零令牌明文、过/不过卡关逻辑、v4 六处 bug 修复。任一漂移直接构建失败。
