# 前端接手指南

写给接手 Musxi 安卓前端任务的代理（例如 Gemini）。读完本文就能开始做路线图里的某一项。状态：2026-12-01 起草，规则变化时更新本文。

## 一、先读这些（按顺序）

1. [工程规则](../AGENTS.md)：构建锁、不覆盖他人改动、提交授权。
2. [前端优化路线图](frontend-roadmap-20261201.md)：当前做到哪、下一项是什么、每项怎么算完成。**只做路线图里分给你的项。**
3. [交互与材质规范](design/interaction-spec.md)：动效、触感、玻璃、弹出层、尺寸的唯一来源。新写的数值先进规范和 token 文件。
4. [前端现状审查](frontend-audit-20261201.md)：问题编号（H/M/L）和位置。
5. 做待接页面时：[待接页面接口盘点](frontend-pending-pages-20261201.md) 和对应的后端合同。
6. 做手感和精致感时：[MeiloX 借鉴](reference-meilox-20261201.md)。

当前能力状态看[状态矩阵](feature-status.md)，当前开发基线看[开发接续](next-session-handoff.md)。

## 二、代码在哪

前端全部在 `app/src/main/kotlin/tech/musxi/player/ui/`：

| 目录 | 内容 |
| --- | --- |
| `MainShell.kt` | 外壳：收集各状态、四层布局（页面、底栏、播放器、播放器之上）、返回键链。2100 多行，改之前先读顶部注释和相关段落 |
| `theme/` | `Motion.kt`（弹簧和曲线）、`Haptics.kt`（触感）、`Theme.kt`（`Space` 间距、`MusxiShapes` 圆角、配色）、`Color.kt`、`Type.kt` |
| `components/` | 共享组件：`Glass.kt`（玻璃）、`Sheet.kt`（`MusxiSheet`）、`DialogOverlay.kt`（居中对话框）、`AnchoredMenu.kt`/`MenuOverlay.kt`（浮动菜单）、`Rows.kt`/`RowSpec.kt`/`Sections.kt`（行和分组）、`Pressable.kt`（按压底板）、`AutoLoadMore.kt`（自动分页） |
| `shell/` | 底栏、顶栏、滚动联动（`ScrollChrome.kt`）、左右滑切换（`SwipeSwitch.kt`）、提示条 |
| `player/` | 迷你条和全屏播放器（`PlayerSurface.kt` 驱动两者共用的进度 p）、歌词、队列、换源、菜单 |
| `library/`、`search/`、`me/`、`account/`、`localaudio/`、`playlist/`、`lockscreen/`、`wallpaper/` | 各页面 |
| `nav/` | 页面栈和预测性返回 |
| `design/` | debug 样张，用正式组件拼出各种状态，供截图测试使用 |

后端（`accounts/`、`core/`、`playback/`、`platform-*/` 模块，以及 `app/.../localaudio/` 里的仓库类、`MusxiApplication.kt`）**不要改**。缺接口就写需求单（见第五节）。

## 三、必须遵守的规则

- 动效只从 `Motion.kt` 取，触感只从 `Haptics.kt` 取，玻璃只用 `Glass.kt`，居中对话框只用 `DialogOverlay.kt`。`MotionTokensGuardTest` 会拦截裸 `spring(`、`tween(`、`performHapticFeedback`，以及长按时没关系统震动的 `combinedClickable`。
- 带 `onLongClick` 的 `combinedClickable` 必须写 `hapticFeedbackEnabled = false`，并在回调里调用 `Haptic.LONG_PRESS`。一次用户动作最多一次触感。
- **外壳里不在组合阶段读高频状态**：播放进度、逐字进度、当前歌词行、滚动偏移、底栏高度、键盘高度、动画值。它们要么以 State 或 lambda 交给真正画它们的叶子组件，要么用 `derivedStateOf` 只取"是否越过某个阈值"。`MainShell.kt` 里搜 "spec section 12"、"Never read in a composable body" 可以看到现有做法。
- 被 `remember` 住的回调如果要读会变化的值，经 `rememberUpdatedState` 读，不要直接捕获组合时的局部变量。
- 新数字先加进 `Space`、`MusxiShapes`、`Motion` 或 `RowSpec`，功能代码里不新增裸 dp（规范 §15）。
- 用户的审美决定不要推翻：底栏选中胶囊只包住图标；歌词页播放键和进度条用主题色、当前歌词行用封面色；按压学 iOS（按下变灰），不用水波纹；长按是 iOS 式上下文菜单。不确定时先出截图给用户看。
- 文案用中文，简短直接；平台名写"网易云""QQ音乐""酷狗"。

## 四、怎么验证

| 场景 | 命令 | 说明 |
| --- | --- | --- |
| 日常 | `pwsh -NoProfile -File build.ps1 -Test` | app 模块全部 JVM 测试，约 2–4 分钟。读日志的 `BUILD` 行，再数 `app/build/test-results/testDebugUnitTest/*.xml` 的测试数，不要只看退出码 |
| 截图 | `pwsh -NoProfile -File scripts/record-design-sheets.ps1 <测试类全名> [...]` | 录制 Roborazzi 样张到 `app/build/design/`，持有与 build.ps1 相同的构建锁。例如 `tech.musxi.player.design.LyricsSweepSheetTest`。改了外观要看浅色、深色、200% 字号、360dp 宽 |
| 阶段结束 | `pwsh -NoProfile -File scripts/verify.ps1` | 完整验证：全模块测试、Lint、源码冻结核对，证据写到 `.local/artifacts/verification/` |

- 所有 `build.ps1` 调用共享一把文件锁。**不要直接运行 Gradle**，也不要和别的构建并发；锁被占时等待，不要删锁文件。
- 截图测试不加 `-Proborazzi.test.record=true` 时只跑像素断言，不写图片。
- JVM 通过不等于真机通过。需要手感、帧率（`adb shell dumpsys gfxinfo`）、真实账号或播放的，标"待真机"，交给用户。

## 五、需要后端时

写 `docs/backend-requests-<日期>.md`，格式参照 [12-01 需求单](backend-requests-20261201.md)：现状（带文件和行号）、前端为什么需要、需求、验证建议、末尾留"交付说明"给后端填。写完告诉用户，由用户转交 Codex。

## 六、交付时

1. 在路线图对应行改状态，写验证结果（测试数、截图、待真机项）。
2. 临时文件放 `.local/tmp/`，验收材料放 `.local/artifacts/`，不进 Git，不放工作区根目录。
3. 不提交、不推送、不发布，除非用户另行授权。
4. 工作区里常有别人未提交的改动。修改前先 `git status` 看清楚，不要用 `reset`、`checkout --`、`clean` 丢弃任何东西。
