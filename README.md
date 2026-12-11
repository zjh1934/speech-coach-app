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

## v5（独立评审后 · 以 v3 台词纸为基线重做）

用户第四、五次打回后，请了独立研究员逐张看六份图。评审结论：五版里相对最好的是 **v3 台词纸**（按人的阅读顺序排：句子→批注→张嘴→原位出结果），而「自己画稿、自己写检查项、自己判 50/50 达标」的自循环不构成设计评审。v5 按评审最该改的三件事重做：

- **① 句子焊死顶部**：`PracticeLayout` 四段（顶栏 / head / mid / dock）全部手动 `measure` + 绝对坐标 `layout`，head 强制 `minHeight = 32%H`，上限 `55%H`。零 weight、零容器默认测量。句子**不设 maxLines、不加省略号**，按字数降 30→27→24→21sp，行高 1.65 倍。
- **② 单一主按钮，文字随五态换词**：`开始读 → 读完了 → 正在判… → 下一句 / 再读一遍`，同一位置同一尺寸，按钮不再说谎。录音中给 `mm:ss` 秒数、12 秒自动收尾、工具行整体禁用降到 38%。过/不过卡关不变。
- **③ 停掉自评闭环**：`render_v5.py` 只出图、只报实测数值，**不做达标判定**。验收交给真机截图 + `DUMP_LAYOUT` 回传坐标 + 真人试用。
- **配色**：杏金 `#E9A23B` 对暖白仅 1.9:1，**退役**；警示统一 `#C2410C`。次字 `#7C919C`（3.1:1）→ `#56646F`（约 5.4:1）；底改暖白 `#FAFAF7`，动作色 `#1F5E8C`。`defaultPalette` 与 `app_config.json` 同步到 v5，六个 key 名保留以兼容远程配色。
- **结果表达**：只给一句中文结论 + 一句「下次只改这一点」，四维数字折进「详情」；没过 3 次给「可以先点示范听一遍」的出口。
- **远程链路实修**：`putFile` 409/422 重取 sha 重试 3 次、快照文件名加毫秒+随机；`ack.ok` 不再硬编码 `true`（`realOk = ok && !looksFailed(detail)`），ACK 写失败留 ERROR 日志，失败指令不 `markDone`、下次同步重试；`APP_START` 带真实版本号。`DUMP_LAYOUT` 真正发版，可回传 18 个关键 View 的坐标/尺寸/文字/颜色。

`versionName 0.5.0.x`。`tools/check_contract.py` 全量换成 v5 断言（含句子不截断、五态换词、409 重试、回执如实、色板）。

## v4.2（第二张真机截图 · 收尾）

v4.1 只救回了底部：波形、「开 始 读」、状态、工具键都出来了，但**句子区仍是空的**——「高情商 守边界」孤零零飘在屏幕中上部，句子、「这句好在哪」、出处全没画。第二张截图证实是**垂直 `weight` 在国产 ROM 上把 head 里的文本挤成 0 高度**，不是配色问题。

- **彻底放弃 LinearLayout weight**：练习页根 `FrameLayout`，三块全部 `WRAP_CONTENT` + `Gravity` 绝对定位 —— 顶栏 `TOP`、句子区 `TOP+94dp`、dock `BOTTOM`。零 weight、零 `MATCH_PARENT` 子 View 参与垂直测量，任何 ROM 都不会塌。三版对照见工程包 `design/v4.2_三版真机演进对照.png`。
- **B11 空态兜底**：语料没装好时句子区写「语料还没装好 / 去语料页看看，或者到我的点一次同步」，不再静默留白。
- **B12**：底部 tab 被系统三键导航的白色遮罩压淡 → 按 `navigationBar inset` 把文字上移，保底 14dp。截图里的红色半圆是系统录屏/触摸指示悬浮球，不是 APP 控件。
- 波形静默态从「与底同色」改成 `QUIET` 细条，空胶囊也能看出是声纹容器。
- 以上全部写进 `tools/check_contract.py` 防回归。`versionName` 升 `0.4.2.x`。

> 布局结构编译在 APK 里，**这版仍需覆盖安装一次**；装完之后配色、语料、打分、功能、调试指令继续走仓库，永不重装。见 [REMOTE.md](REMOTE.md)。

## v4.1（真机截图反馈修版）

用户装 v4 后发回一张真机截图：整屏空白，只有「高情商 守边界」胶囊飘在屏幕中间，句子、波形、主按钮全不见。定位为**布局塌缩**，不是配色问题：

- `Ui.hbox` 默认带 `CENTER_VERTICAL`，又在横向容器里塞了 `MATCH_PARENT` 竖线，内层再加一个 `weight` 弹性占位 → 长屏测量时内层高度按 wrap 算并被整体垂直居中，其余控件被挤成 0 高度。
- **修法**：练习页根改 `FrameLayout`，竖线绝对定位；内容列改成「句子区 `weight=1` 吃剩余并贴顶 + 底部 dock wrap 贴底」，删掉中间 spacer 和嵌套 weight。长屏短屏都不塌。
- 顺手再修两处：不过时「再读一遍」的 `width=-1` 反模式（会把另一个键挤没）、底部 tab 文字对比度不足（`QUIET`→`INK`，并加底部留白避开手势条）。
- 这三条已写进 `tools/check_contract.py` 防回归。截图里的红色半圆是系统录屏/触摸指示悬浮球，不是 APP 控件。

> 布局结构编译在 APK 里，这版需要**覆盖安装一次**；之后配色、语料、打分、功能、调试指令仍全部走仓库，永不重装。见 [REMOTE.md](REMOTE.md)。

## v4 改了什么

- **配色**：v4 曾用「亮话」六色 token。该方案与所引用的前端 Skill 一并**弃用归档**（`archive/`），不再作为设计依据；当前以 [DESIGN_BASE.md](design/DESIGN_BASE.md) 的硬规范为准。
- **远程控制面（本轮重点）**：**不重装 APP 也能调**。详见 [REMOTE.md](REMOTE.md)。
  - 公开仓 `app_config.json`：改配色、打分模型、功能开关、临时注入语料、界面提示 → push 一下，APP 下次启动生效。
  - 私密中转仓 `commands/pending.json`：16 条调试指令白名单（PING / SNAPSHOT / SET_PALETTE / SET_SCORE_PARAM / GOTO / INJECT / SELF_TEST / CLEAR_RECORDS …）→ 回执写 `ack/`，诊断快照写 `snapshots/`。指令带唯一 id，本机幂等。
  - APP 在启动 / 每读完一句 / 上传日志后 / 切到「我的」/ 点「同步一次」时拉指令。
- **顺手修了 6 个 bug**：录音自动到时不再卡死在「录音中」、不过时重读键铺满整行、长句不再被截断、切深色后回到原来那页、语料筛选布局参数规范化、远程配色不被深浅主题冲掉。
- **功能仍是全的**：练习（点击说 / 实时声纹 / 四维打分 / 过不过卡关 / TTS 示范 / 跳过 / 收藏 / 详情 / 九种状态）、语料（六类筛选 / 按句跳转 / 贴自己收的好话 / 云端拉最新 / 离线内置 60 句）、我的（进度 / 七日格 / 均分 / 最常卡住 / 日志上传 / 远程状态）、设置七项。
- **不变的底层**：AudioRecord 16k PCM 只在内存；固定包名 / 固定证书 / 固定直链；日志与快照里没有令牌、没有音频、没有声纹。`versionName` 升 `0.4.1.x`（v4.2 再升 `0.4.2.x`）。

## 怎么用

1. 装 APK（Android 7.0+）。首次打开填一次 GitHub PAT，之后存在本机。
2. 练习页看一句，**点一下「开 始 读」**，照着读完，**再点一下「读 完 了」**。
3. 立刻出结果：「这句过了 87」或「差一点 62」+ 一句具体建议。过了点「下 一 句」，没过只给「再读一遍」。
4. 「语料」页挑分类、收新句；「我的」页看进度、点「上传运行日志」、点「同步一次」拉远程配置与调试指令。

## 语料是谁维护的

`drill_cards.json` 里 60 句全部来自公开话术合集、商用小程序露出的例句、流行语榜单等**人写内容**，逐条登记出处；AI 不生产句子。你遇到好句子发我，我追加后 push，APP 下次启动自动拿到，不用发版。也可以直接写进 `app_config.json` 的 `injectCards` 临时注入。

## 工程契约

`tools/check_contract.py` 在 CI 里强制校验：包名、证书、直链 tag、语料卡完整性、**音频不出机**、日志仓名、公开配置合法性、指令白名单与幂等、公开仓零令牌明文、过/不过卡关逻辑、v4 六处 bug 修复。任一漂移直接构建失败。
