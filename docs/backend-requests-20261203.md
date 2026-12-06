# 后端需求单 · 2026-12-03：歌词排版/锁屏双风格设置与锁屏宿主退出转场（前端 → Codex）

> **状态：歌词偏好持久化及锁屏宿主退出策略已交付，并接入当前开发源码。** 下文保留 12-03 提出需求时的状态；当次实现见“交付说明”，后续同包验收见[开发更新记录](android-development-update-20261205.md)。

读者：负责 `core` / `accounts` / `app` 宿主层的 Codex。约定同前几批：不改 `app/src/main/kotlin/tech/musxi/player/ui/`。行号以 2026-12-03 12-03 交付后工作区为准，开工前请复核。本批不需要实机，JVM 测试即可；锁屏透明窗体与退出动画的真机表现留待后续装机验收。

## 1 · `AppSettings` 新增歌词排版／特效与锁屏双风格持久化（P1）

现状（2026-12-03 已核对）：

- `core/src/main/kotlin/tech/musxi/core/settings/AppSettings.kt:34-61` 的 `AppSettings` 目前只持久化 `lyricsFontSize`、`lyricsColorMode`、`lyricsTranslationPreference`、`lockScreenLyricsMode`。
- `core/src/main/kotlin/tech/musxi/core/settings/AppSettingsPersistenceFormat.kt:6-67` 与 `core`/`accounts` 两边的 `AppSettingsRepository.kt` 只有上述字段的编解码与更新接口。

前端为什么需要：用户拍板把以下 5 项偏好做成正式设置，要求应用重启后保留，与现有主题、字号、壁纸强度的持久化一致：
1. 播放页歌词主文与译文字重分开设置，均为 `100..900` 的精细档位（步进 100，类似壁纸强度条）。
2. 播放页歌词「居中 / 左对齐」切换。
3. 可选「非当前行轻度模糊」开关（默认关闭，开启后仅非当前行做轻度量化模糊，浏览时自动取消）。
4. 锁屏歌词布局双风格切换：「精致多行沉浸式」（原骨架精修）与「信息上收·大歌词舞台」（歌名/歌手收到时钟下方）。

需求：

1. 在 `AppSettings`（及 `AppSettingsPersistenceFormat`、`core`/`accounts` `AppSettingsRepository`）新增以下 5 个向后兼容字段及对应 setter，保留旧构造器与旧快照兼容，缺省或损坏值安全回退默认值，不破坏现有 `copy(...)`：
   - `lyricsMainFontWeight: Int = 500`：有效范围 `100..900` 且为 `100` 的整数倍（专用 setter 对非法值拒绝或抛 `IllegalArgumentException`，反序列化遇到非法值回退默认 `500`；可提供常量 `MIN_LYRICS_FONT_WEIGHT = 100`、`MAX_LYRICS_FONT_WEIGHT = 900`、`LYRICS_FONT_WEIGHT_STEP = 100`）。
   - `lyricsTranslationFontWeight: Int = 400`：有效范围 `100..900` 且为 `100` 的整数倍（非法回退默认 `400`）。
   - `lyricsAlignment: LyricsAlignment = LyricsAlignment.CENTER`：新增枚举 `CENTER`（居中）、`START`（左对齐）。
   - `lyricsInactiveBlur: Boolean = false`：可选非当前行轻度模糊开关。
   - `lockScreenLyricsLayout: LockScreenLyricsLayout = LockScreenLyricsLayout.IMMERSIVE_MULTILINE`：新增枚举 `IMMERSIVE_MULTILINE`（精致多行沉浸式）、`TOP_HEADER_STAGE`（信息上收·大歌词舞台）。
2. 说明：逐字歌词「精致克制版」（自适应羽化、`TextMotion.Animated`、逐字微浮起、长音柔和微发光）由前端直接基于现有 `LyricLine.words` 实现，无需后端新增字段或解析改动。

## 2 · 锁屏歌词宿主退出禁用系统默认转场动画（P1）

现状（2026-12-03 已核对）：

- `app/src/main/kotlin/tech/musxi/player/lockscreen/LockScreenLyricsController.kt:179-185` 的 `closeHost()` 直接调用 `host.get()?.finishAndRemoveTask()`。
- `app/src/main/kotlin/tech/musxi/player/lockscreen/LockScreenLyricsHostActivity.kt:49` 的 `dismissToSystemLockScreen()` 转发 `controller.dismiss(requestId)`，未禁掉系统默认的 Activity 关闭转场动画。
- `app/src/main/AndroidManifest.xml:37-44` 的 `LockScreenLyricsActivity` 继承了应用级不透明白色主题 `Theme.Material.Light.NoActionBar`，四向拖动滑开时会先露出白底面，再硬切关闭。

前端为什么需要：前端后续会为 `LockScreenLyricsActivity` 配专门的透明无动画窗口主题（`windowIsTranslucent = true`、`windowBackground = @android:color/transparent`），让手指滑开时底下系统锁屏实时透出、点击短横条或返回键先自绘柔和淡出位移再关闭。如果宿主 `finishAndRemoveTask()` 仍触发系统默认的 Activity 关闭动画，收尾瞬间会闪一下或卡顿。

需求：

1. 在宿主关闭路径（`LockScreenLyricsHostActivity` / `LockScreenLyricsController.closeHost()`）关闭系统默认退出转场动画：API 34+ 使用 `overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)`，低版本使用 `@Suppress("DEPRECATION") overridePendingTransition(0, 0)`。
2. 请 Codex 顺带复核 `LockScreenLyricsHostActivity` 在透明主题 + `showWhenLocked` 下的生命周期、`attach` / `displayed` 焦点确认与 `finishAndRemoveTask()` 契约，避免影响现有的 `LockScreenLyricsHostActivity` / `LockScreenPageProbeActivity` 行为。真机表现（尤其是 ColorOS 16）留待后续实机验证。

## 验证建议

1. `AppSettingsPersistenceFormat` 与 `AppSettingsRepository` 的编码、解码、默认值回退、旧快照兼容和非法字重拦截/回退单测。
2. `LockScreenLyricsController` / `LockScreenLyricsHostActivity` 原有 JVM 测试继续通过，新增关闭转场调用或宿主关闭路径不破坏焦点/超时状态机的单测。
3. 跑通 `scripts/verify.ps1`。

## 交付说明

### 歌词设置

- 保留上一轮已写入的 `core/settings/AppSettings.kt`、`AppSettingsPersistenceFormat.kt`、`AppSettingsRepository.kt` 和 `accounts/AppSettingsRepository.kt`。五个偏好随完整设置快照同步保存，保存成功后发布状态。旧快照缺字段、字段损坏或类型错误时使用默认值，非法字重经 setter 抛出 `IllegalArgumentException`，磁盘和当前设置保持原值。锁屏布局与 `effectiveLockScreenLyricsMode` 独立。
- 本轮补齐 `AppSettingsPersistenceFormatTest.kt`、`AppSettingsRepositoryTest.kt` 和 `accounts/LyricsAppearanceSettingsTest.kt`。覆盖五字段非默认值写回和重读、旧快照、损坏值回退、字重边界、类型错误和非法 setter 的无写入行为。应用设置存于 SharedPreferences，Android 云备份及设备迁移规则排除该域。本地音频导出和整理备份各自处理音频和库整理数据，因此验证在实际设置存储入口完成。

### 锁屏歌词宿主

- `LockScreenLyricsHostActivity.kt` 在 API 34+ 创建时注册 `OVERRIDE_TRANSITION_CLOSE` 的零动画。API 26–33 在 `finish()` 或 `finishAndRemoveTask()` 后立即调用 `overridePendingTransition(0, 0)`。控制器关闭当前宿主时仍移除锁屏任务，替换宿主时只结束旧实例。正式页和 debug 机制探针共用这套关闭策略。
- `AndroidManifest.xml` 和 `res/values/lockscreen_lyrics.xml` 将正式锁屏歌词页切到 `Theme.Musxi.LockScreenLyrics`。窗口允许透出下层，背景透明，窗口主题的动画样式设为 `@null`。`showWhenLocked`、独立任务、任务从最近列表隐藏及焦点确认、3 秒未确认超时沿用现有契约。
- `LockScreenLyricsHostActivityTest.kt` 和 `LockScreenLyricsControllerTest.kt` 验证主题及任务声明、两个系统版本分支、获得焦点后才确认显示、返回关闭、超时后迟到焦点、宿主替换与系统解锁。

### 验证结果

- `pwsh -NoProfile -File build.ps1 -Test` 最终通过，包含 `:app:assembleDebug` 和 `:verifyUnitTests`。Gradle 用时 4 分 37 秒，190 项任务中执行 2 项、188 项为最新。七模块报告共 3,275 项 JVM 测试，失败、错误和跳过均为 0。新增 13 项全过，其中 `core` 4 项、`accounts` 2 项、宿主 4 项、控制器 3 项。既有锁屏会话 11 项通过。
- `pwsh -NoProfile -File scripts/check-docs.ps1` 通过，检查 188 份 Markdown。构建日志和专项 XML 位于 `.local/artifacts/backend-lyrics-host-20261203/`。前两次尝试分别修正了转场断言的可空类型和控制器测试的 Robolectric／Media3 模拟绑定，最终以 `build-test-attempt-3.log` 为准。

### P3-11 接线

- 两种锁屏布局直接读 `settings.lockScreenLyricsLayout`，由 `setLockScreenLyricsLayout(...)` 保存。拖动时让页面绘制的背景随内容一起移开，短横条和返回手势在前端动画结束后调用 `dismissToSystemLockScreen()`。宿主自带返回回调，前端接管返回动画时要让页面回调先处理。逐字效果继续使用 `LyricLine.words`。
- 透明主题与转场覆盖调用由 JVM 测试核对。透明窗体在 ColorOS 16 上的实际显示、跨任务关闭效果和拖动露底待 P3-11 接线后实机验收。
