# 后端需求单 · 2026-12-05：系统状态栏 / 灵动岛歌词外发桥接（前端 → Codex）

> **状态：后端已落地，隔离快照完整验证通过；前端可按文末接口接线。**

读者：负责 `core` / `accounts` / `playback` / `app` 宿主层的 Codex。约定同前几批：不改 `app/src/main/kotlin/tech/musxi/player/ui/`；涉及新增依赖时需核验与 `GPL-3.0-or-later` 兼容并同步 `THIRD_PARTY_NOTICES.md`、`app/src/main/assets/licenses/` 及许可单测。路径与行号以 2026-12-05 `705fe0e` 工作区为准，开工前请复核。本批不需要强迫实机全链路验收，JVM 状态机单测可先行验证，依赖特定系统模块/ROM 的表现留待真机复测。

## 1 · `AppSettings` 新增系统状态栏歌词外发开关（P1）

现状（2026-12-05 已核对）：

- `core/src/main/kotlin/tech/musxi/core/settings/AppSettings.kt:38-89` 的 `AppSettings` 已持久化 `lockScreenLyricsMode`（`OFF` / `CARD` / `PAGE`，与 `mediaCardLyrics` 保持互斥映射），尚无独立于媒体卡片与锁屏页的状态栏/灵动岛歌词外发设置。
- `core/src/main/kotlin/tech/musxi/core/settings/AppSettingsPersistenceFormat.kt:6-80` 与 `core` / `accounts` 的 `AppSettingsRepository` 目前仅编解码既有设置键。

前端为什么需要：用户准备在后续“我的 → 歌词与锁屏”重构中提供「状态栏 / 灵动岛歌词」独立入口。系统状态栏/灵动岛歌词（如 Lyricon / SuperLyric 等系统桥接模块或支持的系统接收端）与「蓝牙/车机/通知栏媒体卡片歌词（`CARD`）」「全屏锁屏歌词页（`PAGE`）」属于正交使用场景，不应互相关闭，需要独立的持久化开关与只读状态。

需求：

1. 在 `AppSettings`、`AppSettingsPersistenceFormat`、`core`/`accounts` `AppSettingsRepository` 新增向后兼容字段及对应 setter：
   - `statusBarLyricsEnabled: Boolean = false`：持久化键建议为 `settings.status-bar-lyrics-enabled`；缺省、类型错误或损坏值安全回退为 `false`；不破坏现有构造器兼容与 `copy(...)`，且不影响 `effectiveLockScreenLyricsMode`（`OFF` / `CARD` / `PAGE`）的三态互斥契约。
2. 译文控制约定：前端建议默认直接复用现有 `lyricsTranslationPreference`（或由后端在交付说明中明确是否/如何附带译文），避免给设置项引入多余开关。

## 2 · 播放服务新增系统状态栏歌词外发发布器（P1）

现状（2026-12-05 已核对）：

- `app/src/main/kotlin/tech/musxi/player/MusxiApplication.kt:33-41` 通过 `MediaCardLyricsState.from(...)` 聚合播放状态、歌词时间轴与换源等待状态，并经 `playback/src/main/kotlin/tech/musxi/playback/QueueSources.kt:20-21`（`PlaybackHost.mediaCardLyrics` Flow）送到播放服务。
- `playback/src/main/kotlin/tech/musxi/playback/MusxiPlaybackService.kt:800-805` 创建并驱动 `MediaCardLyricsPublisher`，并在 `MusxiPlaybackService.kt:1823` 的 `onDestroy()` 中关闭清理。
- `playback/src/main/kotlin/tech/musxi/playback/MediaCardLyricsPublisher.kt:13-80` 专职负责媒体会话标题覆写，且不修改 Media3 `MediaItem`、队列或原有媒体元数据语义。

需求：

1. 在 `:playback` 或 `app` 宿主层（由 Codex 按模块边界决定，避免将第三方系统/Xposed 桥接库直接引入 `:core`）新增**独立于 `MediaCardLyricsPublisher` 的状态栏歌词发布器**，优先评估并接入 [开源依赖对比](reference-meilox-20261201.md#五开源依赖对比与后续引入评估2026-12-04-补充) 中记录的：
   - `io.github.proify.lyricon:provider`
   - `com.github.HChenX:SuperLyricApi`
   - 若评估过程中发现其中任一库存在许可证不兼容、远程仓库不可达、与 `minSdk 26` / `compileSdk 36` 冲突或运行期不可控问题，请先回报并按抽象接口支持降级/仅接可用通道，不强行引入高风险依赖。
2. 外发与清理契约：
   - 仅当 `statusBarLyricsEnabled == true`、播放器处于有效播放态（非暂停/错误/停止）、存在匹配当前曲目的有效歌词（`mediaId` 与 `sourceId` 一致）时才向外推送当前句；
   - 若桥接协议支持逐字进度（`LyricLine.words`）则按实时播放进度与倍速推进，否则按逐行时间点精确定时推进；
   - 在**开关关闭、暂停、切歌（含本地/跨源切歌）、换源等待/失败、服务销毁（`onDestroy`）**时立即清除已发送的状态栏残留歌词；
   - 绝不修改 Media3 `MediaItem`、播放队列或系统媒体会话原有标题，不与 `MediaCardLyricsPublisher` 互相覆写或抢占；
   - 未安装接收端、系统无权限或厂商拦截时静默安全降级，不崩溃、不刷屏打印异常日志、不阻塞主线程与正常播放链路。
3. 提供给前端的轻量只读状态（例如通过 `MusxiApplication` 或设置/播放宿主只读属性暴露）：
   - 至少标明当前构建支持的桥接协议通道以及可判定的运行状态（如是否已注册/连接）；若某协议本身在 Android 上无法可靠探测接收端是否激活，请在交付说明与状态字段中明确区分“无可靠探测，仅展示开关与支持协议说明”，前端据此展示诚实文案，不虚报“已连接”。

## 3 · 依赖协议与开源合规检查

1. 核验新引入依赖及其传递依赖的开源协议（须与仓库 `GPL-3.0-or-later` 兼容）。
2. 同步更新仓库根目录 `THIRD_PARTY_NOTICES.md`、`app/src/main/assets/licenses/`（如需随包许可证全文）及既有许可证校验单测，方便前端后续“关于 → 开源致谢”页与真实依赖同源对齐。

## 4 · 验证建议

1. `AppSettingsPersistenceFormat` 与 `AppSettingsRepository` 的 `statusBarLyricsEnabled` 编解码、默认值回退、旧快照兼容和损坏值回退单测。
2. 状态栏歌词发布器状态机单测：开关启停、切歌防串词、倍速定时推进、暂停/错误/服务关闭即时清词、无接收端/异常静默降级、以及与 `MediaCardLyricsPublisher` 并存互不干扰的回归验证。
3. 跑通 `scripts/verify.ps1` 与 `scripts/check-docs.ps1`；依赖特定系统模块/ROM（如 Lyricon / SuperLyric 接收端）的实机联动效果明确标注范围与环境前提，留待实机复测。

## 前端接线

- 读 `app.settings` 的 `statusBarLyricsEnabled`，通过 `app.settingsRepository.setStatusBarLyricsEnabled(Boolean)` 保存。默认关闭，`OFF` / `CARD` / `PAGE` 可独立切换。前端可沿用现有设置写入异常提示。
- `app.statusBarLyricsStatus` 是 `StateFlow<StatusBarLyricsStatus>`，`supportedProtocols` 当前只含 `LYRICON`。`connection` 有 `IDLE`（关闭或尚无可外发歌词）、`UNSUPPORTED`（系统版本低于 Android 9）、`CONNECTING`、`CONNECTED`（仅确认桥接握手，无法确认已显示）、`NOT_CONNECTED`（无可用连接，不能断言未安装）、`UNAVAILABLE`（本次服务会话的初始化或发送失败）。开关照常显示，以实测状态作为辅助说明，未连接不阻止正常播放。
- 许可证页面可给 Lyricon Provider / Model 增加条目：版本 `0.1.70`，作者 `Proify, Tomakino`，许可 `Apache-2.0`，`licenses/Lyricon-Apache-2.0.txt`，主页 `https://github.com/tomakino/lyricon-api`。

## 协议与显示范围

- 固定 [Lyricon Provider 0.1.70](https://repo.maven.apache.org/maven2/io/github/proify/lyricon/provider/0.1.70/)，支持现有 SDK 36 和 Kotlin 2.3.x。最新版 0.1.85 要求 SDK 37，并使用 Kotlin 2.4，暂不升级。当前集成依赖系统侧已有 Lyricon 接收端，应用不安装模块、不请求额外系统权限。
- [SuperLyricApi 4.0](https://github.com/HChenX/SuperLyricApi/tree/4.0) 的 JitPack AAR 为 Java 21 字节码，且源码头、根许可证和发布元数据不一致；后续 5.0 文档没有可用的固定发行物。本轮不打包该 SDK，不增加 JitPack 或非公开 Binder 实现。
- 只外发当前行和播放时钟，匹配播放条目及实际音源，不发送歌曲标题、账号、链接或完整歌词文档。有可信字级时间时附带字级数据和位置、倍速；普通行按下一行边界更新。只有全局译文为 `SHOW` 才附带当前行译文；`AUTO`/`HIDE` 只外发原文，歌词页的单曲临时选择保持在页面内。应用内歌词和媒体卡片行为不受影响。
- 暂停、缓冲、停止、失败、换源等待、切歌和退出会撤销当前行；关闭开关还会退出桥接。真实系统接收端是否展示逐字、译文及状态栏图层效果待配套环境实测。

## 交付验证

基于 `705fe0e` 的隔离工作树只叠加本轮后端、宿主、依赖、许可和测试，未带入同时编辑的前端页面。`scripts/verify.ps1` 轮次 `20261205T105007302Z-21128`：七模块 **3,391 项全过**，Lint **0 错误／173 警告**，debug 主包与设备测试包构建完成，1,161 条路径一致性通过。主目录本轮文件核对相同，之后仅回填文档。证据及未安装的开发包在 `.local/artifacts/status-bar-lyrics-20261205/`，APK SHA-256 `04916fd0eef55d83da64abe330819082241e34e0e648b34811c8b0e92c137f77`。未验证配套系统接收端，未提交或发布。
