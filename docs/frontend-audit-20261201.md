# 前端现状审查（2026-12-01 基线）

状态：2026-12-01 CC 审查，用作前端优化的起点。审查时的源码是提交 `bb337c3` 加上当时工作区的未提交改动（本地文件夹长按、全局播放模式记忆等），快照在 `.local/checkpoints/cc-frontend-base-20261201/`。改动计划和进度见 [前端优化路线图](frontend-roadmap-20261201.md)；每一项修好后在路线图里打勾，本文的行号保持审查当时的值，不随修改更新。

范围：`app/src/main/kotlin/tech/musxi/player/ui/`（下文简写 `ui/`），约 180 个文件、4 万行。后端模块不在范围内。性能判断来自读代码，没有 gfxinfo 实测；标"推测"的要上机确认。

## 一、总体判断

底子是好的，下面这些已经做对了，后续改动不要破坏：

- 动画规格只从 `ui/theme/Motion.kt` 取，触感只从 `ui/theme/Haptics.kt` 取，[MotionTokensGuardTest](../app/src/test/kotlin/tech/musxi/player/ui/theme/MotionTokensGuardTest.kt) 守着。
- 居中对话框统一走 `ui/components/DialogOverlay.kt`，没有直接调用 Material 3 `AlertDialog`；底部面板统一走 `MusxiSheet`（13 个文件）。
- 播放进度已经和外壳分离：`MainShell` 只读去掉位置的播放状态，进度通过 State 或 lambda 交给叶子组件，`MiniPlayerLiveProgressTest`、`FullPlayerLiveProgressTest` 守着"进度更新不重组"。
- 逐字扫光的时钟只在绘制阶段读取（`player/LyricsBlock.kt` 的 `SweptLine`）。
- 自动分页已有统一组件 `ui/components/AutoLoadMore.kt`，曲库和歌单页在用。
- 96 个界面测试文件，其中 11 个 Roborazzi 截图测试，10 个测了大字号，12 个涉及深色。

问题集中在四类：外壳的重组范围太大；按压和触感的细节不统一；触控区和无障碍有缺口；没有横屏和分屏适配。

## 二、问题清单

编号沿用审查时的编号（H 高、M 中、L 低），路线图按这些编号引用。

### 高

| 编号 | 位置（审查时行号） | 现象 | 后果 |
| --- | --- | --- | --- |
| H1 | `MainShell.kt:557-558` | 歌词状态在外壳层收集，播放器收起时也收 | 每换一句歌词，整个 `MainShell` 函数（含全部页面 lambda）重跑一遍 |
| H2 | `MainShell.kt:1104`、`1113-1114`、`1430-1433`、`2010` | 底栏高度在 `onSizeChanged` 里写入，又在组合阶段读取（页面底部留白、提示条位置） | 底栏折叠或展开、提示条出现时，整个外壳每帧重组，列表 `contentPadding` 每帧变化 |
| H3 | `MainShell.kt:1138` | 组合阶段直接读 `WindowInsets.ime.getBottom()` | 键盘弹出和收起的动画里每帧重组 |
| H4 | `components/PlayingBars.kt`、`MainShell.kt:1094` | 正在播放的音柱每帧都画；全屏播放器盖住页面时也照样跑 | 页面是 `GlassHost` 录制的内容，推测会带着底栏和顶栏的玻璃每帧重新采样 |
| H5 | `components/Pressable.kt:65-74` 等 | 没有自定义 `Indication`。按压反馈有三种做法并存：Material 水波纹（`clickable` 39 处、`IconButton` 32 处）、`indication = null`（9 处）、显式 `ripple()`（2 处）；`FullPlayer.kt:910-919` 的工具按钮水波纹加缩放双重反馈 | 和 11-11 定下的"iOS 式按下变灰"不一致；规范里还没写成条文 |
| H6 | `player/MiniPlayer.kt:216`、`300`、`311`、`328` | 迷你条播放键 36dp、上一首和下一首 32dp、整行固定 64dp | 最常用的控件小于 44dp；200% 字号时文字盒约 62dp，贴着 64dp 上限 |

另有一项在 `MainActivity.kt:45`：每次 `settings` 变化都重新创建 `ColorScheme`。`ColorScheme` 按实例比较，`LocalColorScheme` 是 static 局部变量，所以任何设置变化都会让整棵界面树失效。

### 中

| 编号 | 位置 | 现象 | 建议 |
| --- | --- | --- | --- |
| M1 | `QueuePanel.kt:566`+`233`、`WallpaperRow.kt:129`+`134`；`LocalAudioScreens.kt:471`、`FullPlayer.kt:935`、`LocalBookmarkSheet.kt:159`、`TranslationButton.kt:72` | 前两处长按震两次（系统自带一次，`Haptic.LONG_PRESS` 一次）；后四处只用系统震动，绕开 `Haptics.kt` | 所有带 `onLongClick` 的 `combinedClickable` 设 `hapticFeedbackEnabled = false` 并调用 `Haptic.LONG_PRESS` |
| M2 | `MainShell.kt:834` `MeTabActions`、`876` `AccountPageActions`、`1538` `CoverActions`、`1560` `LocalPlayerActions`、`1894` `QueueRowActions` | 普通类，每次重组都新建，子树无法跳过 | `remember` 包起来，内部用 `rememberUpdatedState` 取最新值 |
| M3 | `QueuePanel.kt:219-230`、`520`、`542`、`167` | 拖动偏移和横滑值在组合阶段读取；每次重组都 `toList()` 复制列表 | 偏移改成 lambda 在 `graphicsLayer` 里读；横滑效果放进绘制层 |
| M4 | `LyricsBlock.kt:254`、`268`、`218`、`420`、`434-446` | 歌词列表没有 key 和 contentType；列表一层离屏缓冲加当前行一层；扫光每帧新建 Brush 和 List | 加 key；扫光改 `drawText(layout, brush)` 去掉内层离屏；缓存每行宽度 |
| M5 | `FullPlayer.kt:990-996`、`PlayerSurface.kt:88`、`189` | 换歌时 4 个取色动画在组合阶段读取，`PlayerSurfaceLink` 每帧重建 | 约 220ms 的换色期间播放页整体逐帧重组；改成 State 往下传、绘制阶段读取 |
| M6 | `FullPlayer.kt:564-571`、`610-624` | 进度条每 0.5 秒重组并重新布局；只有 `pointerInput`，没有进度语义 | 填充和拖动点改到绘制阶段；补 `progressBarRangeInfo`/`setProgress`，让 TalkBack 能调进度 |
| M7 | `MainShell.kt:1107`、`1139-1155`；`PlayerSurface.kt:101-111`；`FullPlayer.kt:239-241`、`LocalAudioRoute.kt:761-763`、`MainShell.kt:1031-1032`、`2068` | 组合阶段给对象字段赋值；用 `arrayOfNulls` 记上一个值；文件级全局可变状态 | 赋值放 `SideEffect`；写共用的 `rememberLastNonNull()`。`SwipeSwitchState` 的字段是普通 var，不是快照状态，目前不构成反向写入 |
| M8 | 全工程 | 没有 `WindowSizeClass`，没读屏幕方向；播放页高度写死（封面 296dp、顶栏 56dp、进度 48dp、按钮行 80dp、工具行 48dp）；测试全是 `w360dp` 竖屏 | 按代码推算，横屏或分屏窗口高约 360dp 时封面会压住顶栏。见路线图第四阶段 |
| M9 | `LocalAudioRoute.kt:129-131`、`208-257`、`395`、`761-872` | 本地音频首页和文件夹页各有一套文件夹改名和删除对话框，文案几乎一样 | 统一成一套 |
| M10 | 全 `ui/` | 功能代码字面 dp 约 740 处（不含 theme、design）；功能代码 `RoundedCornerShape(` 28 处，其中不少等于现有 token；危险红重复定义 3 处（`DialogOverlay.kt:175`、`690`，`NeteaseWebLoginSheet.kt:335`）；动效缩放字面量散落（0.86、0.88、1.12、1.02、0.85、0.92） | 先补 token，再分批替换。规范 §15 要求"功能代码不新增裸 dp" |
| M11 | `TrackListContent:615`、`SongRow:82`、`LibraryContent:575`、`LocalAudioScreens:210/544`（更多 40dp）；`QueuePanel:640`（把手 40dp）；`SearchScreen:245`（清除 32dp）、`547/616`（记录 34dp）；`Pressable:93`（加载更多 36dp） | 触控区小于 44dp；队列排序没有无障碍替代操作；迷你条整行没有 onClickLabel，播放键没有 Role，歌词行没有"跳到这句"标签 | 补 48dp 热区和语义 |
| M12 | `FullPlayer` 的 `surface == null` 分支、`MiniPlayer` 的 `ProgressStyle.BAND/FLUSH`、`TrackListContent` 的 COVER/ZERO_PAD；`ui/design/` 在 `src/main` | 样张专用分支留在正式组件里，`isMinifyEnabled = false`，会打进 release 包 | 样张移到 `src/debug`，正式组件去掉这些分支 |

### 低

- L1：`SourcePanel.kt:200`、`LibraryHome.kt:195` 列表没有 key；全工程没有 `contentType`。
- L2：`TrackListContent.kt:234` 搜索时每次重组重建映射；`461` 在组合阶段读 `System.currentTimeMillis()`，"刚刷新"文字不会自己更新。
- L3：`NavStackHost.kt:132` 在 `graphicsLayer` 里每帧新建 `RoundedCornerShape`。
- L4：深色判断有三种来源（`LocalMusxi.dark`、一路传下去的 `dark` 参数、按背景亮度现算）。
- L5：按钮实现混用（M3 `Button`、`TextButton`、自有胶囊按钮）。
- L6：实色 `MenuCard` 和玻璃 `GlassMenuCard` 重复定义 16dp 圆角和宽度规则。
- L7：`LyricsBlock.kt:240` 的 `pointerInput(Unit)`、`FullPlayer.kt:578/585` 以 durationMs 为 key，捕获了可能过期的回调。

## 三、大文件拆分建议

| 文件 | 行数 | 职责 | 拆分边界 |
| --- | --- | --- | --- |
| `ui/MainShell.kt` | 2117 | 一个函数占 178–2038 行：约 28 处状态收集、收藏意图状态机、音质、定时、"更多"菜单动作、网易云网页登录会话、设置写入、歌单接线、推荐、锁定平台、更新、返回键链、左右滑、四层布局 lambda，文件末尾还有本地封面补取 | 先抽纯逻辑类（`FavoriteIntentController`、`PlayerMenusState`、`SleepTimerUi`）；再拆 `PlayerHost.kt`（playerLayer + overPlayer）、`LibraryTabHost.kt`、`ShellChrome.kt`；`fillLocalArtwork` 移到 localaudio 控制器。先补外壳测试 |
| `ui/player/FullPlayer.kt` | 996 | 50 多个参数；顶栏、标题、进度、按钮行、歌词标题栏、工具行、取色动画 | 进度条成 `PlayerSeekBar.kt`；按钮行成 `PlayerControls.kt`；菜单参数收成一个 `@Stable` 状态对象 |
| `ui/localaudio/LocalAudioRoute.kt` | 1059 | 首页和文件夹两个路由，各自混了状态、SAF 选择器、命令和错误文案、菜单、对话框 | 抽 `LocalFolderActions`（非 Composable，可单测）、`LocalFolderDialogs.kt`、`LocalAudioMenus.kt` |
| `ui/player/QueuePanel.kt` | 740 | 拖动、撤销、菜单状态都在 `QueueSheetBody`；`QueueLine` 同时管横滑删除、拖动、点击 | 抽 `QueueDragState`，`QueueLine` 单独成文件 |
| `ui/library/TrackListContent.kt` | 689 | 页面框架、下拉刷新、搜索栏、头部、行、页脚，另带样张变体 | 搜索栏并入 `PlaylistSearchUi.kt`，样张变体移走 |
| `ui/player/LyricsBlock.kt` | 673 | 阶段分派、跟随滚动、行、逐字扫光、空态 | 扫光拆 `LyricsSweep.kt`，跟随逻辑抽 `rememberLyricsFollow` |
| `ui/components/DialogOverlay.kt` | 830 | 职责内聚 | 只把输入框拆成 `DialogTextField.kt` |

## 四、测试空白

- 没有 `MainShell` 测试：返回键链、浮层叠放顺序、H1–H3 都没有回归保护。
- 按文件名看，`SearchScreen`、`TrackListContent` 没有界面测试；`QueuePanel` 只有纯函数和手势测试。
- 没有横屏或平板 qualifier；没有触控区尺寸断言；外壳层和列表层没有重组计数测试。

## 五、截图里看到、暂不处理的

用户 12-01 确认以后再说：

- 界面壁纸上，列表的灰色副标题（如"上次：第 1 条 · 0:00"）在复杂插画上很难读。可能的方向：副标题在壁纸模式下提高不透明度，或给壁纸加按亮度自适应的遮罩。

用户 12-01 确认无需处理：歌词页播放键和进度条是主题色、当前歌词行是封面取色，是有意的分工。

## 六、来源

- 本文由 CC 在 12-01 整理。原始子代理报告和 MeiloX 调研笔记在 `.local/tmp/frontend-review-20261201/`（不提交）。
- 11-11 的交互审计在 `.local/tmp/cc-interaction-audit.md`，其中队列删除入口、队列长按、歌曲行长按菜单、滚动联动等项已在之后完成；迷你条横滑切歌仍未做。
- MeiloX 借鉴见 [MeiloX 27d8267 前端借鉴](reference-meilox-20261201.md)。
