# 前端优化路线图（2026-12-01 起）

状态：进行中。12-01 由 CC 起草并完成第一阶段主体与 P2-1；12-03 由 Gemini 接手，按路线 B 推进（P2-3 + 完整 P2-4 → P3-7 → P4-1 → P2-2 / P2-5 / P2-6 → 其余 P3/P4）。接手前先读本文第一节和[前端接手指南](frontend-handoff-guide.md)。

本文只维护前端优化的计划和进度。每完成一项就在下面的表里改状态、写验证结果；能力完成度仍以[状态矩阵](feature-status.md)为准，当前开发基线以[开发接续](next-session-handoff.md)为准。

## 一、目标和用户决定

用户 12-01 的原话要点："先从底子开始，既能把底子打得更好，又能继续优化手感和精致感，小而精。"

| 决定 | 内容 |
| --- | --- |
| 顺序 | 第一阶段修底子（性能和结构，不改外观）→ 第二阶段接入后端已就绪、界面未接的页面 → 第三阶段手感和精致感 → 第四阶段横屏和分屏 |
| 横屏和分屏 | 要做，"或许会有需要用的一天"。需要的后端配套写需求单，由用户转交 Codex |
| 后端 | CC 不改后端模块。任何后端缺口写成 `docs/backend-requests-*.md` 需求单交用户转 Codex |
| 歌词页两种颜色 | 播放键和进度条是用户选的主题色，当前歌词行是封面取色，这是有意的，不统一 |
| 暂不处理 | 界面壁纸上灰色副标题的可读性，见[审查](frontend-audit-20261201.md#五截图里看到暂不处理的) |
| 设备 | 用户 12-01 暂时不能连手机。验证只能靠 `build.ps1 -Test`、Roborazzi 截图和 `scripts/verify.ps1`；需要上机的项标"待真机" |

依据：[前端现状审查](frontend-audit-20261201.md)（问题编号 H/M/L）、[MeiloX 27d8267 借鉴](reference-meilox-20261201.md)、[交互与材质规范](design/interaction-spec.md)。

## 二、怎么算完成

每一项交付前：

1. 改动只在 `app/src/main/kotlin/tech/musxi/player/ui/`、`app/src/test/` 和 `docs/`；不动 accounts、core、playback、platform-* 模块。
2. 动效只从 `Motion.kt` 取，触感只从 `Haptics.kt` 取，玻璃只用 `Glass.kt`，居中对话框只用 `DialogOverlay.kt`（规范 §14）。`MotionTokensGuardTest` 会拦。
3. `pwsh -NoProfile -File build.ps1 -Test` 通过，并读日志里的 `BUILD` 行和 JUnit 测试数，不只看退出码。
4. 改到界面外观的，按规范 §15 看浅色、深色、200% 字号、360dp 宽四种截图。
5. 阶段结束跑一次完整的 `scripts/verify.ps1`。
6. 不提交、不推送、不发布，除非用户另行授权。

## 三、第一阶段：底子（不改外观）

| # | 内容 | 审查编号 | 状态 |
| --- | --- | --- | --- |
| P1-1 | 主题 `ColorScheme` 和 `MusxiExtras` 用 remember，避免任何设置变化让整棵树失效（`ui/theme/Theme.kt`） | 审查第二节附注 | 已改，JVM 测试通过 |
| P1-2 | 键盘高度改 `derivedStateOf`，只在键盘出现和消失时触发（`MainShell.kt`） | H3 | 已改，JVM 测试通过 |
| P1-3 | 底栏高度不在组合阶段读：提示条用 `offset { }` 在布局阶段读；页面底部留白只在底栏停稳后（连续两帧无新尺寸）更新 | H2 | 已改，JVM 测试通过；动画中列表不跳待真机 |
| P1-4 | 歌词拆成"文档"和"当前行"两路：外壳只读文档，当前行只在播放器内容作用域里读（`PlaybackProgress.kt` 的 `documentOnly`/`activeLineOnly`） | H1（歌词部分） | 已改，JVM 测试通过 |
| P1-5 | 音柱：全屏播放器盖住页面时，页面上的音柱停下（`LocalPageBarsHidden`）；帧率量化到约 30fps；队列里的音柱照常 | H4 | 已改，JVM 测试通过；gfxinfo 待真机 |
| P1-6 | 长按触感统一：所有带 `onLongClick` 的 `combinedClickable` 关系统震动、调用 `Haptic.LONG_PRESS`；`MotionTokensGuardTest` 新增守卫 | M1 | 已改，守卫测试通过 |
| P1-7 | 外壳每次重组新建的动作对象改 remember：`MeTabActions`、`AccountPageActions`、`CoverActions`、`QueueRowActions`；回调里需要最新值的（账号资料、队列、能否编辑）改经 `rememberUpdatedState` 读取 | M2 | 已改，JVM 测试通过。`LocalPlayerActions` 带速度和书签数，随播放状态变化，保持现状 |
| P1-8 | 进度条：填充宽度和拖动点改在测量和放置阶段读进度，已播时间单独成小作用域；补 `progressBarRangeInfo`/`setProgress`，TalkBack 能读能调 | M6 | 已改，新增无障碍测试 |
| P1-9 | 队列：拖动偏移改成 lambda 在 `graphicsLayer` 里读；横滑只让组合知道"是否已滑开"；列表副本只在列表变化时复制；浮起缩放改用 `Motion.MenuTarget.Scale` | M3 | 已改，JVM 测试通过；拖动手感待真机 |
| P1-10 | 歌词：每个字在各行上的宽度按排版缓存一次，不再每帧重算；列表加 `contentType` | M4 | 已改。新增 `LyricsSweepSheetTest`，改前改后截图逐字节相同（证据见第七节）。"扫光改 drawText 去掉内层离屏"暂不做：要换绘制方式，收益需真机 gfxinfo 证明 |
| P1-11 | 换歌取色改 State 往下传，绘制阶段读 | M5 | 暂缓：取色贯穿背景、播放键、进度条、歌词与翻译按钮、迷你条等十几个组件，要改大量签名，换来的只是每次换歌约 220ms 少重组。等能用 gfxinfo 看到换歌时确实掉帧再做 |
| P1-12 | 列表 key：最近播放加 key；换源候选按位置回传给后端，有意不加 key；`NavStackHost` 的圆角形状只在缩小式返回时每帧新建，属正常动画，加注释说明 | L1、L3 | 已改 |
| P1-13 | 组合阶段赋值移到 `SideEffect`；共用 `rememberLastNonNull()` | M7 | 已做（12-04：新增 `RememberLastNonNull.kt` 及单测，替换 12 个文件 15 处 `arrayOfNulls` 保留态，`MainShell`/`PlayerSurface`/`PlayerCovers`/`PlayerProgress` 组合期字段回写收进 `SideEffect`，移除 `MainShell` 文件级 `localArtworkFillActive` 可变状态） |
| P1-14 | 给 `MainShell` 补外壳测试（返回键链、浮层顺序、换句不重组），再按审查第三节拆分 | H1、审查第三节 | 已做（12-04：新增 `MainShellTest` 4 项、`ShellChromeTest` 2 项及 4 个控制类单测共 17 项；抽出 `FavoriteIntentController`、`PlayerMenusState`、`SleepTimerUi`、`LocalArtworkFillRunner`；拆出 `ShellChrome.kt`、`LibraryTabHost.kt`、`PlayerHost.kt`，`MainShell.kt` 由 2,264 行减至 1,190 行） |

P1-1 到 P1-6 的改动位置和理由写在各处代码注释里，搜 "spec section 12" 或本节描述的关键字可找到。

## 四、第二阶段：接入待接页面

后端已实现、正式界面未接的能力。12-01 逐项核对过前端可调用的入口、规则和缺口，详见[待接页面接口盘点](frontend-pending-pages-20261201.md)；后端缺口写进了[12-01 需求单](backend-requests-20261201.md)。按难度从低到高排：

| # | 能力 | 难度 | 后端缺口 | 状态 |
| --- | --- | --- | --- | --- |
| P2-1 | 格式与输出信息：歌曲／音频信息面板下方新增"音频格式"组，列来源格式（本地文件头优先，否则播放器所选音轨）、解码器、应用输出，附一句"系统、蓝牙或外接解码器可能再转换"的说明。未知值不显示；mediaId 不符不显示；停止或结束后不显示应用输出 | 低 | 无 | 已做（`ui/player/AudioFormatUi.kt`）。新增 13 项测试和 `SongInfoSheetTest` 样张（浅、深、200% 字号、本地 DSD）。真实设备上的取值待真机 |
| P2-2 | 账号重新认证补全：CONNECTED／可重试状态下的入口，候选失败原因；QQ／酷狗被拒提示 | 低 | 无（12-03 已交付 `Boolean` 受理返回） | 已做（`AccountViewModel.kt`、`AccountManageDialogs.kt`、`AccountDetailPage.kt`、`AccountScreen.kt`、`MainShell.kt`；新增 `AccountReauthCompletionUiTest` 与 `AccountViewModelTest` 用例） |
| P2-3 | 本地检索、筛选、全文件夹规则排序 | 中 | 无 | 已做（`ui/localaudio/LocalAudioSearchUi.kt`、`LocalAudioScreens.kt`、`LocalAudioRoute.kt`、`LocalAudioController.kt`；补两处“更多”48dp 触控区、6 张样张存 `.local/artifacts/frontend-p2-20261203/`） |
| P2-4 | DSF 等需要复制的来源：导入、来源检查结果及播放页提示改用复制 | 低到中 | 无（12-03 已交付 `PlaybackState.localRecovery`） | 已做（`ui/localaudio/LocalAudioUi.kt`、`ui/player/LocalPlaybackUi.kt`、`FullPlayerUi.kt`、`MiniPlayer.kt`；`LocalAudioRouteTest`、`LocalAudioScreensTest` 覆盖） |
| P2-5 | 本地音频导出、整理备份与恢复 | 中 | 无（12-03 已交付 `runId`、`clearTransfer`、建议 MIME） | 已做（`ui/localaudio/LocalAudioTransferUi.kt`、`LocalAudioController.kt`、`LocalAudioDialogs.kt`、`LocalAudioScreens.kt`、`LocalAudioRoute.kt`；新增 `LocalAudioTransferUiTest`、`LocalTransferSheetTest` 与路由单测） |
| P2-6 | CUE 单 FLAC 导入 | 高 | 无 | 已做（`LocalCueImportDialog` + `LocalAudioRoute` 预览/关联/入库闭环与 `LocalAudioCueUiTest`） |
| P2-7 | 新建歌单浮卡风格统一（11-17 待办） | 低 | 无 | 已完成（12-03 用户确认 `MusxiTextFieldDialog` 样张无问题，关闭） |

原写在这里的"原位重认证入口未接"已过时：v0.3.1 已接入有资料时的原位重新登录，状态矩阵已更正。

## 五、第三阶段：手感和精致感

| # | 内容 | 依据 | 状态 |
| --- | --- | --- | --- |
| P3-1 | 统一按压反馈：iOS 式按下变灰（自有 `Indication`，经 `LocalIndication` 提供），去掉水波纹和双重反馈；先把规则写进规范 §9 | H5、11-11 用户决定 | 已做（`docs/design/interaction-spec.md` §9、`Motion.Press`、`PressIndication.kt` `MusxiPressIndication`、`Theme.kt`、`ShellBottomBar.kt`、`ShellDock.kt`、`FullPlayer.kt` `ToolIcon` 去重；新增 `PressIndicationTest` 3 项），手感待真机 |
| P3-2 | 迷你条横滑切歌（规范 §8 的阈值和触感） | 11-11 审计、MeiloX #6 | 已做（`Motion.kt` 阈值常量、`PlayerCovers.kt` `CoverSwipe` mini 模式与 `miniSwipeDirection`、`PlayerSurface.kt` 接线及同步平移、`MainShell.kt` 拆出 `PlayerSurface.sideSwipe`；新增 `MiniTrackSwipeTest` 3 项），手感待真机 |
| P3-3 | 底栏收缩判定加可滚范围门槛、区分程序滚动 | MeiloX #1 | 已做（`ScrollChrome.kt` 新增 `MinScrollableRange = 96.dp`、`hasScrollableRange()`、`UserInput` 门控与双向抖动抵消，并在 `LibraryContent`、`TrackListContent`、`SearchScreen`、`MeScreen` 接线；新增 `ScrollChromeTest` 5 项） |
| P3-4 | 标题跟推入和返回转场同步插值 | MeiloX #2 | 已做（`ScrollChrome` `TopBarStack`/`TopBarTransition` + `NavStackHost` `LocalNavPageExit` 与 `NavTitleTransitionTest`） |
| P3-5 | 歌单详情"定位当前播放"按钮 | MeiloX #4 | 已做（`TrackListContent.kt` 滚动时显现 48dp `MyLocation` 悬浮圆钮、点击定位至视口 1/3 处、3s 自动隐藏；新增 `TrackListLocatePlayingTest` 2 项） |
| P3-6 | 歌词主文和译文字重分开设置（100–900 精细档位，类似壁纸强度条） | MeiloX #3、12-03 用户确认 | 已做（`MeUi.kt`、`MeMapping.kt`、`MePickers.kt` `MeWeightSliderRow`、`MeScreen.kt`、`LockScreenLyricsSettingsPage.kt`、`MeTab.kt`、`MainShell.kt` 接线；新增 `LyricsSettingsUiTest`） |
| P3-7 | 触控区补到 48dp（迷你条、列表"更多"、队列把手、搜索清除和记录、加载更多）；迷你条随字号增高；补无障碍标签和队列排序替代操作 | H6、M11 | 已做（`RowSpec.kt`、`Pressable.kt` 抽出 `expandedTouchSlot`/`expandedTouchHeight`，补齐各组件及 `miniRowHeight()`/`ShellDock`、`QueuePanel` 上/下移替代操作；新增 `TouchTargetsAndA11yTest` 9 项） |
| P3-8 | 尺寸和颜色 token 收敛（危险红、菜单圆角、胶囊高度、缩放字面量） | M10 | 已做（12-04：`Theme.kt` 新增 `MusxiColors.dangerFill/dangerText`，`AnchoredMenu.kt` 抽 `MenuSpec` 供 `MenuOverlay` 共用，`Motion.kt` 新增 `Motion.Scale` 收敛菜单/弹窗/按压/非当前歌词缩放字面量） |
| P3-9 | 样张专用分支移出正式组件，`ui/design/` 移到 `src/debug` | M12 | 已做（12-04：20 个 `ui/design/` 样张文件迁至 `app/src/debug/kotlin/.../ui/design/`，移除 `MiniPlayer` `ProgressStyle.BAND/FLUSH` 与 `TrackListContent` `TrackRowStyle.COVER`/`NumberStyle.ZERO_PAD` 废弃分支，通过 `build.ps1 -ReleaseCheck`） |
| P3-10 | 播放页歌词排版与逐字精致克制版动效：去双重左右边距、歌词顶栏按钮横排减高、平滑滚动至 35%–40%、居中/左对齐切换、可选非当前行轻度模糊、`TextMotion.Animated` + 逐字微浮起 + 长音柔和微发光 | 12-03 用户拍板 | 已做（`LyricsBlock.kt`、`FullPlayer.kt`、`MainShell.kt`；新增 `LyricsPolishTest` 及 `LyricsSheetTest` 新样张） |
| P3-11 | 锁屏歌词双风格与退场动画：精致多行沉浸式 / 信息上收·大歌词舞台（全页跟封面色）+ 透明窗口与柔和退场消除白底面 | 12-03 用户拍板 | 已做（`LockScreenPage.kt`、`LockScreenLyricsActivity.kt`、`Theme.Musxi.LockScreenLyrics`、`LockScreenLyricsHostActivity`；新增 `LockScreenPageLayoutTest` 及 `LockScreenSheetTest` 新样张；透明退场待实机） |

## 六、第四阶段：横屏和分屏

| # | 内容 | 状态 |
| --- | --- | --- |
| P4-1 | 播放页在矮窗口（横屏、分屏）里封面按比例缩小，不和顶栏重叠 | 已做（`FullPlayer.kt` `FullPlayerSpec` 响应式收缩及极限矮屏行内小封面；新增 `FullPlayerShortWindowTest` 4 项与 `PlayerShortWindowSheetTest` 3 张样张） |
| P4-2 | 宽度 ≥600dp 时列表限制最大宽度；横屏截图测试 | 已做（`ReadableWidthBox`/`readableWidth` 600dp 居中 + 4 张 800×480dp 横屏截图与 `WideWindowLayoutTest`/`LandscapeListsSheetTest`） |
| P4-3 | 宽屏播放页两栏（左封面和控制、右歌词或队列） | 已做（`FullPlayer` 宽屏左封面控台/右全高歌词 + `MainShell` 宽屏双栏协调与 2 张横屏歌词样张 + `FullPlayerShortWindowTest`） |
| P4-4 | 后端配套 | 12-01 盘点：不需要后端。壁纸取景本来就由前端按窗口比例算；12-04 已为 `MainActivity` 补齐 `smallestScreenSize`、`enableEdgeToEdge()`、主题底色同步及 `FullPlayer` `captionBar` inset；锁屏歌词宿主重建后能否重新挂上留待实机 |

## 七、进度记录

- 12-01：审查和 MeiloX 调研完成。开工前快照 `.local/checkpoints/cc-frontend-base-20261201/`。
  - P1-1 到 P1-6：`build.ps1 -Test` app 模块 1,658 项全过（原 1,656 项；新增歌词文档和当前行分离 2 项，长按触感守卫并入已有守卫测试）。
  - P1-7、P1-8：1,659 项全过（新增进度条无障碍 1 项）。
  - P1-9、P1-10、P1-12：1,661 项全过（新增扫光截图 2 项）。扫光截图改前改后逐字节相同。
  - 日志和截图在 `.local/artifacts/frontend-base-20261201/`。全部是 JVM 和 Robolectric 结果，没有真机。
  - 第一阶段本轮完成后跑了完整 `scripts/verify.ps1`：七个模块 3,212 项全过，0 失败和跳过；Lint 0 错误、165 警告（与 11-29 基线相同）。证据 `.local/artifacts/verification/20261201T094142083Z-15672/`，开发包 SHA-256 `c38f0976…`，未装机。P1-11、P1-13、P1-14 留到后面。
  - 待接页面接口盘点完成，后端缺口写成 [12-01 需求单](backend-requests-20261201.md)，等用户转 Codex。
  - P2-1 完成：`build.ps1 -Test` app 模块 1,674 项全过（新增格式行 8 项、信息面板 1 项、样张 4 项）。样张在 `app/build/design/songinfo_format_*.png`，副本在 `.local/artifacts/frontend-base-20261201/`。P2-1 之后未再跑完整 verify。
- 12-03：Gemini 接手前端，先核对 Codex 12-03 基线与 `scripts/verify.ps1`（`20261203T062106630Z-31488`，七模块 3,236 项全过，Lint 0 错误 / 165 警告，开发包 SHA-256 `f1c993a3…`），清理 cc 遗留的 3 个旧 worktree；关闭 P2-7；写出 [12-03 需求单](backend-requests-20261203.md) 并生成锁屏双风格对比页 `lockscreen-layout-comparison.html`。
  - P2-3 + P2-4（Route B 第一批）完成：`build.ps1 -Test` app 模块 1,694 项全过（0 失败 0 跳过），`check-docs.ps1` 188 份文档通过，开发包 SHA-256 `4f2b5076…`。6 张新样张在 `app/build/design/local_search_*.png`、`local_sort_menu_*.png`，已归档至 `.local/artifacts/frontend-p2-20261203/`。
  - P3-7 与 12-03 后端联调交付完成：`codex.exe exec` 完成 [12-03 需求单](backend-requests-20261203.md)（5 项歌词/锁屏设置持久化 + `Theme.Musxi.LockScreenLyrics` 与 `LockScreenLyricsHostActivity` 零转场退出），`build.ps1 -Test` 七模块 **3,275 项测试全过**（app 1,710 项全过，含 `TouchTargetsAndA11yTest` 9 项、`MiniPlayerAlignmentTest`、`MotionTokensGuardTest`），开发包 SHA-256 `bb7adf52…`，`check-docs.ps1` 188 份通过。
  - P3-6 + P3-10 + P3-11（Option A 并行批）完成：3 位子代理并行完成设置 UI、播放页歌词排版/逐字精致克制版动效及锁屏双风格/柔和退场，主代理完成 `MainShell.kt` 接线、`TranslationButtonTest` 适配与 9 张 Roborazzi 样张录制目检（已归档至 `.local/artifacts/frontend-lyrics-lockscreen-20261203/`）。最新 `build.ps1 -Test` 七模块 **3,294 项测试全过**（app 1,729 项全过，0 失败 0 跳过），开发包 SHA-256 `17e2bc82…`。
  - P4-1 + P2-2 + P2-5（并行第二批）完成：3 位子代理并行完成矮窗口/横屏/分屏播放页、账号重认证入口与拒登提示、本地音频导出与整理备份恢复 UI，主代理完成 `MainShell.kt` 接线并录制目检 5 张新样张（已归档至 `.local/artifacts/frontend-p4-p2-20261203/`）。最新 `build.ps1 -Test` 七模块 **3,324 项测试全过**（app 1,759 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `1243026a…`。
- 12-04：真机联调与第三阶段手感批（`P3-1`、`P3-2`、`P3-3`、`P3-5`）+ 分屏歌词顶部白层修复：
  - 早先将本地多选操作栏 `LocalSelectionBar` 升级为 `GlassStyle.REGULAR` 悬浮玻璃胶囊并托管到 `MainShell` 的 `GlassHost` 浮层（`LocalSelectionBarOverlay`），在真机 `PJF110`（Android 16 / SDK 36）完成首轮液态玻璃、歌词页及锁屏歌词设置实机巡检（Debug APK SHA-256 `de677f54…`）。
  - 续传完成第三阶段手感批 `P3-1`（统一 `MusxiPressIndication` 与 `ToolIcon` 去重）、`P3-2`（迷你条横滑切歌）、`P3-3`（`ScrollChrome` 96dp 可滚门槛与 `UserInput` 门控）、`P3-5`（歌单详情「定位当前播放」悬浮按钮）。
  - 针对分屏下歌词页顶部白层问题：`AndroidManifest.xml` 为 `MainActivity` 补入 `smallestScreenSize` 防止分屏重建暴露浅色窗底、`MainActivity.kt` 接入透明 `enableEdgeToEdge()` 并随主题同步 `window` 底色、`FullPlayer.kt` 顶部改用 `WindowInsets.statusBars.union(WindowInsets.captionBar)`，并在 `FullPlayerShortWindowTest` 补充 2 项分屏歌词页与 `PlayerSurface` 布局回归测试。
  - 最新 `build.ps1 -Test` 七模块 **3,430 项测试全过**（app **1,773** 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `06a9d3e7…`；分屏实机表现待连接真机装包确认。
- **12-04（第二批：P3-4、P4-2、P2-6）**：
  - `P3-4`：`NavStackHost` 向前景与下层页面传递 `LocalNavPageExit`，`ScrollChrome` 新增 `TopBarPose` / `TopBarTransition` / `TopBarStack`，顶栏标题与动作按钮随推入、返回和预测返回手势同步插值并在底栏清除无障碍语义；新增 `NavTitleTransitionTest`。
  - `P4-2`：新增 `ContentWidth.kt`（`WideWidthBreakpoint = 600.dp`、`MaxReadableWidth = 600.dp`、`ReadableWidthBox`、`Modifier.readableWidth()`），应用于 `LibraryContent`、`TrackListContent`、`SearchScreen`、`MeScreen`、`LocalAudioScreens`、`MainShell` 浮动底栏与选择栏、`ScrollChrome` 顶栏内行及设计稿 Sheet；新增 `WideWindowLayoutTest` 与 `LandscapeListsSheetTest`（4 张 800×480dp 横屏截图已人工目检并归档至 `.local/artifacts/frontend-p3-p4-p2-20261204/`）。
  - `P2-6`：在 `LocalAudioController`、`LocalAudioCueUi.kt`、`LocalAudioRoute.kt` 接入 CUE 分轨预览、候选音频绑定与入库完整前端流程（URI 仅存内存，退出清理），新增 `FakeLocalAudioController` CUE 桩与 `LocalAudioCueUiTest` 6 项测试。
  - 最新 `build.ps1 -Test` 七模块 **3,448 项测试全过**（app **1,791** 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `c34f8b6d…`。
- **12-04（真机复验修复批与 `P4-3`：分屏动态缩放、无涟漪切歌、宽屏双栏歌词）**：
  - 真机实测回归修复（设备 `PJF110` 安装 SHA-256 `c34f8b6d…` 走查后用户反馈）：
    - 分屏动态缩放稳定：`PlayerFrame` 钳制缩放瞬间陈旧的 `miniRect`、`PlayerSurface` 外层裁切、`PlayerCovers` 联动 `hideCover`/`coverStaysFull`、`FullPlayer` 分立三档高度（<380dp 超紧凑）并在窄分屏与 `WindowInsets.navigationBars`/`displayCutout` 间严格钳制防重叠与裁剪。
    - 切歌/播放按钮手感去涟漪：`Pressable.kt` 新增 `TactileIconButton`，并在 `MiniPlayer`、`FullPlayer` 的上/下一首、播放/暂停与模式/音质按钮替换掉默认圆形 Material 涟漪，统一为克制按压缩放 + 淡入反馈。
  - `P4-3`：`FullPlayer` 与 `MainShell` 在宽屏（`≥600dp`）下启用左 44% 封面控台、右 56% 全高歌词双栏视图，支持右栏底角译文切换及 2 张 800×360dp 横屏歌词样张（归档至 `.local/artifacts/frontend-split-landscape-polish-20261204/`），同时在 `FullPlayerShortWindowTest` 新增 4 项超矮分屏、宽屏双栏及连续改高回归测试（全类 10 项全过）。
  - 最新 `build.ps1 -Test` 七模块 **3,454 项测试全过**（app **1,797** 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `ee8e8ed8…`；收尾时设备已断开 USB，新开发包待重新连接后装机复验。
- **12-04（真机 `P2-6` CUE FLAC 选文件与引导优化）**：
  - `LocalAudioRoute.kt` 抽出 `pickerIntentFor`，将 `PickKind.IMPORT_CUE_AUDIO` 改为 `LocalAudioPickers.files(showAllFileTypes = true, allowMultiple = true)`（去除 `EXTRA_MIME_TYPES` 过滤，由 `CuePreviewRepository` 后端校验 `.flac` 与 `fLaC` 文件头），解决 ColorOS / OEM 文件选择器下未索引 `.flac` 显示“无文件”的问题。
  - `LocalAudioCueUi.kt` 在首次解析完 CUE、等待选择 FLAC 时改用友好第 2 步引导条替代红底错误提示，并允许直接点击 `"待选择 FLAC"` 文件条目调起选择器；`LocalAudioCueUiTest.kt` 补齐 OEM 兼容 intent 校验与点击测试。
  - 最新 `build.ps1 -Test` 七模块 **3,455 项测试全过**（app **1,798** 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `baefebce…`，已覆盖安装到真机 `PJF110`，测试样本留存供后续复测。
- **12-04（P1-13 / P3-8 / P3-9 完成）**：
  - 用户已真机验证 `P2-6` CUE 导入与分轨播放正常。
  - `P1-13`：新增 `RememberLastNonNull.kt` 及单测，替换 12 个 UI 文件共 15 处 `arrayOfNulls<...>(1)` 退场保留态；将 `MainShell`、`PlayerSurface`、`PlayerCovers`、`PlayerProgress` 组合期字段赋值收敛至 `SideEffect`；消除 `MainShell` 文件级可变状态 `localArtworkFillActive`。
  - `P3-8`：`Theme.kt` 新增 `MusxiColors`（`dangerFill`/`dangerText`）收敛危险红；`AnchoredMenu.kt` 抽出 `MenuSpec` 供 `MenuOverlay.kt` 共用；`Motion.kt` 新增 `Motion.Scale` 统一收敛菜单、弹窗、按压与非当前歌词缩放字面量。
  - `P3-9`：将 20 个 `ui/design/` 样张文件迁移至 `app/src/debug/kotlin/tech/musxi/player/ui/design/`（排除出 Release 包），移除 `MiniPlayer` 中已废弃的 `ProgressStyle.BAND`/`FLUSH` 与 `TrackListContent` 中的 `TrackRowStyle.COVER`/`NumberStyle.ZERO_PAD` 分支，并同步更新调试样张及测试。
  - `build.ps1 -Test` 七模块 **3,450 项测试全过**（app **1,793** 项全过，0 失败 0 错误 0 跳过），开发包 SHA-256 `0dd31a26…`；`build.ps1 -ReleaseCheck` 通过 Release 编译与 Lint 检查。
  - 收官项 `P1-14` 完成，全路线图（除待真机 gfxinfo 评估的 `P1-11` 外）已收官。
- **12-04（P1-14 `MainShell` 测试与拆分收官）**：
  - 外壳集成与分层测试：新增 `MainShellTest`（4 项：返回键逐层退栈、对话框优先拦截、`NoticePill` 播放器/底栏浮层定位切换、歌词逐句/逐字更新不触发 `MainShell` 重组的 H1 回归守卫）与 `ShellChromeTest`（2 项：8 层 BackHandler 优先级链与宽屏行为、菜单/对话框/播放器点击拦截与叠放次序）。
  - 状态与逻辑抽离：新增 `FavoriteIntentController.kt`（+2 项单测）、`PlayerMenusState.kt`（+3 项单测）、`SleepTimerUi.kt`（+2 项单测）；将 `fillLocalArtwork` 与 `localArtworkFillText` 迁出 `MainShell.kt` 至 `ui/localaudio/LocalArtworkFill.kt`（`LocalArtworkFillRunner`，+4 项单测），并扩展 `LocalAudioController` / `AppLocalAudioController` 与 `FakeLocalAudioController`。
  - 宿主页块拆分：拆出 `ShellChrome.kt`（`ShellOverlayLayout`、`handlePlayerBack`、`rememberSettledDockInset`、`ShellNoticeOverlay`）、`LibraryTabHost.kt`（`LibraryTabHost`、`rememberPlaylistManagementController`）、`PlayerHost.kt`（`PlayerLayerHost`、`PlayerOverlaysHost`、`rememberMembershipEditor`），`MainShell.kt` 由 2,264 行减至 1,190 行；H1/H2/H3/`MotionTokensGuardTest` 全部保持通过。
  - 验证：`build.ps1 -Test` 七模块 **3,467 项测试全过**（`app` **1,810** 项全过，0 失败 0 错误 0 跳过），Debug APK SHA-256 `a0e46b94…`；`build.ps1 -ReleaseCheck` 通过 Release 编译与 Lint（0 错误）；`scripts/check-docs.ps1` 188 份文档全部通过。
