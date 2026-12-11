# 远程控制面（v4 起，不重装 APP）

改仓库里的 JSON → push → 手机下次启动 / 读完一句 / 点「同步一次」就生效。
**包名、证书、`v0.1.0` 同名直链三件固定，覆盖安装一次即可，之后永不重装。**

> **边界要说清**：**布局 / 控件结构**这类改动编译在 APK 里，只能覆盖安装一次（例如 v4.1 修真机布局塌缩）。
> 但**配色、语料、打分模型、功能开关、调试指令、界面提示**全部走仓库，装完这一版之后就再也不用重装。
> 用户要的「不重装也能操控语料、调试 APP」，指的就是后面这一层。

## 两层

| 层 | 位置 | 谁读 | 管什么 |
| --- | --- | --- | --- |
| 公开配置 | 本仓 `app_config.json` | APP 启动，raw，无需令牌 | 配色、打分模型、功能开关、临时注入语料、界面提示 |
| 私密指令 | `speech-coach-relay/commands/pending.json` | APP 带本机令牌 | 调试指令、ACK 回执、诊断快照 |

APP 在**启动 / 每读完一句 / 上传日志后 / 切到「我的」/ 手动点同步**时拉指令，60 秒节流；指令带唯一 `id`，本机记已执行集合，**幂等**，`CLEAR_RECORDS` 这类不会被重复跑。

## 公开配置字段

```
palette     六个白名单 key：paper / ink / accent / haze / apricot / quiet，#RRGGBB
score       voiceOn / minThr / 四维权重 / 三个闸门，越界自动回退安全值
features    tts / skip / fav / detail / autoReloadCards
injectCards 临时语料数组，不写本机，重启由本文件重新注入；留空则不注入
notice      界面顶部一行中文提示，空字符串=不显示
version     配置版本号，「我的」页可见
```

> 配色一旦被私密指令 `SET_PALETTE` 覆盖，会打 `manual` 锁，公开配置不再冲掉；用 `RESET_PALETTE` 解锁。

## 私密指令白名单（16 条）

往 `commands/pending.json` 的 `commands` 数组加对象即可，每条必须有唯一 `id` 和 `action`：

| action | args | 效果 |
| --- | --- | --- |
| `PING` | — | 回版本/当前页/当前卡/卡组数 |
| `SNAPSHOT` | — | 上传诊断快照到 `snapshots/` |
| `SET_LINE` | `{"value":72}` | 改通过分数线（40–95） |
| `SET_SENSITIVITY` | `{"value":1}` | 0 宽松 / 1 标准 / 2 严格 |
| `SET_PALETTE` | `{"accent":"#..."}` | 覆盖任意色值并立即重绘，加 manual 锁 |
| `RESET_PALETTE` | — | 清指令配色，回到公开配置 |
| `SET_FEATURE` | `{"tts":false}` | 开关键 |
| `SET_SCORE_PARAM` | `{"voiceOn":2.5,...}` | 改 VAD / 权重 / 闸门 |
| `GOTO` | `{"cardId":"C-12443f43"}` | 跳到指定卡 |
| `INJECT` | `{"text":"...","kind":"..."}` | 塞一句临时语料（不进公开仓） |
| `RELOAD_CARDS` | — | 强制重拉语料 |
| `RELOAD_CONFIG` | — | 强制重拉公开配置 |
| `UPLOAD_LOGS` | — | 主动上传运行日志 |
| `SELF_TEST` | — | 合成 PCM 本机跑一次打分，回传四维与参数 |
| `CLEAR_RECORDS` | — | 静默清本机记录（幂等） |
| `SET_NOTICE` | `{"text":"..."}` | 改界面顶部提示 |

不在白名单的 `action` 会被拒绝并写一条 `ok:false` 的回执。

## 回执与快照

- `ack/{id}_{device}.json`：每条指令一个文件，含 `ok / detail / device / app / ts`。
- `snapshots/{时间}_{device}.json`：版本、设备、深浅/大字号、通过线、灵敏度、卡组数、已过数、连过、均分、待传日志数、最近 20 条日志、当前卡、功能开关、打分参数、当前色值、已执行指令数。

**快照里没有**：令牌、任何音频字节、任何声纹、任何录音文件。令牌只存在手机本机私有存储，公开仓 CI 全仓扫 `ghp_` 明文，出现就构建失败。

## 一句话

以后我调配色改 `app_config.json`，换语料改 `drill_cards.json`，改打分改 `score`，要调试就在 `commands/pending.json` 加一行看 `ack/`——你那边什么都不用动。


---

## v5 远程链路修复（2026-12-12）

之前 `AUDIT.md` 抓到的实锤 bug，本版已修：

- `putFile` 收到 `409 / 422` 会**重取 sha 重试 3 次**（250ms / 500ms 退避）；快照文件名加毫秒 + 随机后缀，避免同一秒两个 `SNAPSHOT` 撞同一个 sha。
- `ack.ok` 改为 `realOk = ok && !looksFailed(detail)`，**不再硬编码 true**；`looksFailed` 识别 `HTTP 4xx/5xx`、`失败`、`执行出错`、`还没填令牌`。
- ACK 文件本身写失败时，回执不再是静默的 `ok=true`，而是记一条 `ERROR` 日志（会随日志批次上传）。
- 指令执行失败时**不 `markDone`**，下次同步会重试；只有真正成功的才标记已执行。
- `DUMP_LAYOUT` 已随 v5 发版：`snapshots/layout_*.json` 回传 18 个关键 View 的 `l/t/r/b/w/h/mw/mh/vis/text/color/size` 与四段 `measuredSummary()`。以后界面再出问题，不用靠截图猜。

> 装好 v5 后请在「我的」点一次「同步一次」，中转仓 `snapshots/` 出现 `layout_*.json` 即闭环打通；`ack/` 里 `ok` 字段现在会如实反映每条指令的真实结果。
