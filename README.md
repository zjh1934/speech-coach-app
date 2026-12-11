# 开口练习 · 交题（Android 回答软件）

[![构建 APK 并发布固定直链](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml/badge.svg)](https://github.com/zjh1934/speech-coach-app/actions/workflows/build-apk.yml)

**我的活只有两步：录音 → 交题。** 软件把音频原件传进私密中转仓，AI 那边拿同一个令牌去取新增录音，算指标、检索人写示范句、出点评报告。

## APK 下载直链（永久不变）

```
https://github.com/zjh1934/speech-coach-app/releases/download/v0.1.0/speech-coach.apk
```

[Release 页（含 SHA256SUMS.txt）](https://github.com/zjh1934/speech-coach-app/releases/tag/v0.1.0) · [CI 构建记录](https://github.com/zjh1934/speech-coach-app/actions)

> **固定三件事，所以以后更新直接覆盖安装，不用卸载：**
> 1. 包名 `com.yuanbao.speechcoach`（CI 里 `PACKAGE_NAME` 强制校验）
> 2. 签名证书 `android/debug.keystore`，SHA-256 `6E7C94304114E2F5CDE4C9DCFB65C0166AA3C0108EDF1BD0A4E9DF88D687A165`（构建前后各验一次）
> 3. Release tag `v0.1.0` + 同名 asset `speech-coach.apk`（`gh release upload --clobber` 覆盖），**直链永远不变**
>
> `versionCode` 用 `github.run_number` 递增，保证 Android 允许覆盖升级。仓库里这把是公开的 debug 证书，只用于「同一更新身份」，不代表发布者真实性。

## 怎么用

1. 装 APK（Android 7.0+）。**首次打开填一次 GitHub Personal Access Token**，之后存在本机私有存储，不再问，也不用再填。
2. 顶部题目列表已预设好（启动时从本仓库公开 `questions.json` 拉最新，离线用内置兜底），点选一题。
3. 点 **「● 开始录音」** → 说完点 **「■ 停止录音」**（最长 90 秒自动停）。
4. 点 **「↑ 交题（上传录音）」** → 显示「已交题 Q-xxx」。
5. 回到 AI 对话说一句 **「点评」**，报告会发到腾讯文档 `02_点评报告`。

底部「重填 GitHub 令牌」只在换令牌时用。

## 令牌安全（软件仓是公开的，所以这事很重要）

- 令牌**只在运行时由你输入**，存 `SharedPreferences(MODE_PRIVATE)`；仓库里没有任何令牌、密钥、口令。
- `tools/check_contract.py` 在 CI 里扫全仓源码，凡是 `ghp_/gho_/ghu_/ghs_/ghr_` 开头的串直接让构建失败。
- 上传只往**私密仓** `zjh1934/speech-coach-relay` 的 `answers/` 写；软件仓只读公开的 `questions.json`。
- 错误回显会先把令牌替换成 `***` 再显示，不进日志。
- 面板提示用 `Bearer <token>`；令牌不出现在 URL、commit message 或文件名里。

## 音频怎么传（中转协议）

```
APP ──PUT /repos/zjh1934/speech-coach-relay/contents/answers/<name>.m4a──► 私密中转仓
                                                                            │
AI ◄──GET /contents/answers + download_url（带 Authorization: Bearer）───────┘
```

**文件名即元数据**（不另发 json，避免并发 409）：

```
yyyyMMdd_HHmmss_<qid>_<ms>.m4a
例：20261212_093512_Q-516cce425b_1797006912000.m4a
```

- `qid` 绑定题目（工程侧 D19）；`ms` 是文件时间戳，只做唯一化，避免同名冲突。
- 音频编码：AAC / MPEG-4（.m4a），16 kHz 单声道 64 kbps，30–90 秒一段，便于本地算 RMS / 静音段 / 语速。
- 新建文件不需要 sha，所以 APP 端是**单次 PUT**，没有「先 GET 取 sha」的竞态。
- 中转仓 `state/processed.json` 由 AI 侧维护，记录已处理的文件 sha，保证不重复点评。
- 完整协议见中转仓 README（私密，需登录查看）。

## 代码来源与改动（拿现成代码微调，不手搓）

| 来源 | 搬了什么 | 改动 |
| --- | --- | --- |
| `treynetcodes/Audio-Recorder-App`（公开仓库，Kotlin 录音 App） | Gradle 骨架（AGP 8.4.0 / Gradle 8.6 / wrapper）、mipmap 图标资源、`MediaRecorder` 录音与权限处理写法 | 去掉 SQLite / MediaPlayer / Spinner 列表 / Kotlin 插件与全部第三方依赖；录音配置改 `MPEG_4 + AAC`、输出到 app 私有目录 |
| `zjh1934/avatar-dressup-android-demo`（本人已有仓库） | 固定 `android/debug.keystore` 证书、「CI 校验漂移就失败」的做法、固定 Release 直链发布模式 | 包名换成 `com.yuanbao.speechcoach`，CI 改成 Gradle 构建 + `apksigner verify` + `gh release upload --clobber` |
| GitHub 官方 REST 模式（`PUT /repos/{owner}/{repo}/contents/{path}`） | 上传链路：`message` + `content`(base64 NO_WRAP) + `branch` | 落到 `MainActivity` 的 `submitAnswer()`，用平台自带 `HttpURLConnection`，不加 OkHttp/Retrofit |
| Android Studio 标准工程模板 | 目录结构、`AndroidManifest.xml`、资源分目录 | 主题改系统 `Theme.Material.Light.NoActionBar`，零 androidx 依赖 |

**为什么零外部依赖**：CI 云端打包最怕依赖解析与版本冲突；只用 Android 平台 API，`gradle/actions/setup-gradle` 缓存后构建很快，也更容易复现。

## CI 打包（本地不需要 Android SDK）

`push` 到 `main` 或手动 `workflow_dispatch` 即触发 `.github/workflows/build-apk.yml`：

```
检出 → JDK 17 → setup-gradle → sdkmanager 补 android-35/build-tools 35.0.0
→ 契约校验（包名/证书/题库/无令牌明文）
→ ./gradlew assembleRelease -PciVersionCode=<run_number>
→ apksigner verify + aapt 验包名 → cp 成 speech-coach.apk + SHA256SUMS.txt
→ gh release upload --clobber（覆盖同名 asset，直链不变）
```

改代码只要 push，几分钟后**同一个直链**就是新版本；手机上直接覆盖安装。

## 与工程本体 / 腾讯文档的关系

- 软件仓（本仓，**公开**）：APP 源码、预设题目 `questions.json`、CI、固定 APK 直链。
- 中转仓 `zjh1934/speech-coach-relay`（**私密**）：只放音频原件与处理状态。
- 腾讯文档「开口练习 · speech-coach」：题目、点评报告、工程镜像照旧；多一个看文件的地方不冲突。
- 沙盒工程 `/data/workspace/speech-coach`：`scripts/gh_relay.py` 拉新增录音，接入原有 `analyze.py → review.py → publish.py` 链路。

> 骨架来源仓库未声明许可，本仓仅用于个人学习练习，不做分发承诺。
