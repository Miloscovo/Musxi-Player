# MeiloX 前端做法调研笔记（快照 27d82677，2026-11-30）

> 附录：2026-12-01 的调研记录。结论与 Musxi 对照见 [MeiloX 27d8267 前端借鉴](../reference-meilox-20261201.md)。文中 `mei/` 指该提交中的 `app/src/main/java/com/ljyh/mei/`。

**标注说明**
- 路径缩写：`mei/` 指 `app/src/main/java/com/ljyh/mei/`。
- 【源码】表示读当前快照源码确认。
- 【补丁】表示用 `gh api --method GET` 读了该提交的 patch 确认。
- 【推断】表示只看了提交标题或说明，没有读到对应代码。
- 许可提醒：MeiloX 是 GPLv3。直接复制它的代码，要求 Musxi 的许可与 GPLv3 兼容；只照着思路自己重写不受这个限制。Glasmio 是 Apache 2.0。

---

## 1. 导航

**1.1 独立标签页栈**【源码】`mei/ui/navigation/MeiNavigation.kt`、`mei/MainActivity.kt` 约 405–440 行、1415–1690 行
- 机制：全应用只有一个 Navigation3 `NavBackStack`（`rememberNavBackStack`）。每个条目是可序列化的 `MeiRoute(route, tab, occurrence, level)`，用 `tab` 字段区分属于哪个标签页。
- `MeiNavigator` 按 `selectedTab` 过滤出当前栈。`selectedTab` 和 `searchReturnTab` 都用 `rememberSaveable` 保存，所以进程恢复后各栈完整还原。
- 点另一个标签只切换 `selectedTab`，根条目不在栈里时才补加。重复点当前标签分两种情况：栈里有二级页就弹回根页；已在根页就向 `savedStateHandle` 写 `"scrollToTop"`。
- 在根页返回时回到首页；从搜索页返回时回到进入搜索前的标签。
- 标签根页的 `NavEntry` 缓存在 `retainedNavEntries`，并作为 `retainedTabKeys` 传给 `GlasmioNavDisplay`，切走后组合不被销毁。
- 每个条目有自己的 `MeiNavEntryViewModelStoreOwner`，Hilt ViewModel 按条目隔离。
- 转场：`usesTabMotion()` 判断跨标签或同级切换时用淡入淡出（`homeAlphaTransition`，并关掉圆角裁切、压暗和输入拦截），其余情况用 iOS push/pop 和预测性返回。
- 借鉴价值【高】。代价【中】：要用 Navigation3；如果继续用 NavHost，可以改用 saveState/restoreState 多栈方案，思路相同。

**1.2 页面标题转场同步**【补丁 a6e63f1ff + 源码】`mei/ui/navigation/MeiloXPage.kt`
- 机制：页面不自己画顶栏。`MeiloXPinnedPage` 在 `SideEffect` 里把 `GlasmioHeaderSpec`（标题、按钮组、折叠进度 lambda、颜色）登记到 `MeiloXPageHeaders`，按 contentKey 索引。
- 根部的 `GlasmioNavigationScaffold(header = { pageHeaders.entry(it).spec })` 和 NavDisplay 共用同一个 `headerMotion`，按转场的 from/to 两端插值标题，所以标题和页面切换逐帧同步。
- 根部用 `pageHeaders.retain(栈内 key + 转场两端)` 清理不再需要的登记。
- 大标题折叠用 `meiloxLargeTitleMotion`，只在 graphicsLayer 里改属性：透明度 1−c，缩放 1−0.04c，API 31 以上叠加 6dp×c 的模糊。折叠触发有进入和退出两个断点（回差），避免在临界点来回跳。
- 详情页用 `onLayoutRectChanged(throttle 0, debounce 0)` 记录标题的实际 Y 坐标，再用 `derivedStateOf` 判断标题是否已顶到状态栏加工具栏的高度，结果交给 spring 动画。
- 借鉴价值【高】，对应 Musxi 的"大标题收顶栏"。代价【中】：要把顶栏收到根部集中绘制。

**1.3 底栏在二级页的保留与隐藏**【补丁 e1b03e10b + 源码】`MainActivity.kt` 中的 `allowsBottomNavigation`、`playerAwareWindowInsetsForRoute`；`docs/glasmio-integration.md`
- 机制：只有搜索、搜索结果、评论、私信、网页登录这几个页面隐藏底栏，其余二级页都保留。
- 旧版在出现"定位当前播放"按钮时会隐藏底栏，e1b03e10b 改成按钮浮在 MiniPlayer 上方，不再顶掉底栏。
- 每个页面的底部留白由 `playerAwareWindowInsetsForRoute` 统一算出：底栏边距，加底栏高度（底栏可见时），再加 MiniPlayer 高度（播放器未关闭时）。
- 借鉴价值【中高】。代价【低】。

**1.4 导航外框随滚动变化**【源码】`mei/ui/navigation/MeiloXNavigationScrollState.kt`（285 行，可独立拿出来用）
- 机制：一个只观察、不消费滚动量的 `NestedScrollConnection`。
- 每个页面用 `registerMeiloXNavigationViewport(listState/gridState)` 登记自己的视口指标（可滚范围、离顶部距离、是否在顶部或底部、是否正在滚动）。根部通过 `viewportProvider` lambda 读当前页的视口。
- 收缩条件：可滚范围至少 96dp，且已消费的滚动距离超过 64dp。
- 展开条件（满足其一）：
  - 滚回顶部；
  - 到底部回弹；
  - 页内累计反向滚动 64dp。小幅来回抖动会互相抵消，不会误触发。
- 只响应用户手势和紧接其后的惯性滑动，程序触发的滚动不算。
- 动画参数：目标 spring 阻尼 0.8、响应 0.3s；另有一个独立的"提示"时钟，滚动时最多缩小 5%。
- 状态用 Saver 保存。27d82677b 起，底栏和横屏顶部标签栏的颜色跟随当前页的 `spec.colors`（例如歌手页的深色头图）。
- 借鉴价值【高】，对应"底栏收胶囊"。代价【低至中】。

## 2. 播放页

**2.1 封面、歌词、队列切换**【源码】`mei/ui/component/player/component/applemusic/AppleMusicPlayer.kt`、`AppleMusicArtworkMotion.kt`
- 机制：三个页面状态用 `enum AppleMusicPlayerPage {Artwork, Lyrics, Queue}` 表示。
- 封面页和详情页之间的过渡只由一个 `Animatable` 驱动：spring 阻尼 1.2、刚度 800、`visibilityThreshold` 0.0001。默认阈值 0.01 在几百像素的位移上会看得出跳变。
- 封面框位置在 `placeWithLayer` 里按插值帧设置平移和缩放，大封面缩成左上角小封面。
- 封面区的歌曲信息透明度为 1−p，顶部小信息为 p，歌词为 (p−0.08)/0.82。`appleMusicInfoOffset` 对两端原点做插值，所以字号不同的两行标题也能连续移动。
- 歌词和队列之间切换由 `AppleMusicDetailPages` 处理：淡出 250ms，淡入 250ms 并延迟 50ms，有重叠；缩放随透明度变化，为 0.92+0.08α。
- 隐藏的页面通过 `layout{}` 不放置（unplace），同时 `clearAndSetSemantics`，淡出期间吞掉触摸。
- 切歌时封面做 fadeIn 加 scaleIn(0.92)，时长 400ms；暂停时封面缩到 0.75。
- 借鉴价值【高】。代价【中】。

**2.2 网格渐变背景**【源码】`.../player/component/mesh/`、`FluidBackground.kt`、`AmbientBackground.kt`
- 是 AGSL。`ShaderSource.MESH_SHADER` 是一个 RuntimeShader（需要 API 33），做这些事：
  - 按轨道旋转采样封面；
  - 双纹理混合，用于切歌交叉淡化；
  - 调对比度和饱和度，压高光；
  - 加抖动噪声，做暗角。
- 几何用 `drawVertices` 绘制：
  - 封面页没有形变，只画 2 个三角形，作为快速路径；
  - 歌词页的折叠形变在 API 34 以上用 `RetainedPlayerMesh`，即 `android.graphics.Mesh` 加 vertex shader，网格只上传一次；低于 API 34 在 CPU 上算顶点。
- 降本措施：
  - 先画进一个 GraphicsLayer。渲染比例默认 0.75，短边不超过 720px、长边不超过 1440px。只有内容版本变化时才重新录制。
  - `runMeshFrames` 按绝对截止时间控制帧率：平时 30Hz，只有在歌词页且开启音频律动时才 60Hz。
  - 歌词形变动画每 15ms 以上才推一帧，避免 120Hz 屏幕把背景和玻璃的 GPU 成本翻倍。
  - 不播放或不可见时停表，并清掉停下期间的时间。
  - 封面纹理和 shader 编译放在 `Dispatchers.Default`。加载中用灰色占位，走同一条管线。
  - 预热下一首的封面。
- 回退：`isRuntimeShaderSupported()` 为 false 时改用 `AmbientBackground`，即 Palette 取 4 色插值，再加 RenderEffect 模糊（minSdk 31，所以模糊一定可用）。
- 借鉴价值【中】：Musxi 对模糊背景本来就谨慎，适合只借降本手段。代价【高】：渲染器加几何代码超过 900 行。

**2.3 歌词排版**【补丁 de2d5972b、d57474788 + 源码】`PlayerLyricsView.kt`、`LyricScreen.kt`
- 字重：原来的"加粗"开关改成两个 100–900 的整数偏好，主歌词 `NormalLyricTextWeightKey` 和译文 `TranslationLyricTextWeightKey`，默认都是 700。DataStore 里有从旧布尔键迁移的逻辑。SF Pro 字体注册了全部 9 档字重。
- 渐隐边界：在 `drawWithCache` 里一次性建好上 20dp、下 100dp 的渐变 brush。`onDrawWithContent` 中先 `clipRect`，再 drawContent，再用 DstIn 画渐变，控件区域另加一层 DstIn 渐隐。
  - d57474788 补上 clipRect 的原因：保活行被平移到 y<0，在和祖先层共用 offscreen 缓冲时会以满透明度漏出来。
- 保活（keep-alive）：LazyColumn 测量时高度增加 2×keepAliveZone，放置时上移 keepAliveZone，contentPadding 也加上 keepAliveZone。keepAliveZone 设为一整屏高度，所以可视区上下各多保留一屏的行，屏内跳转时有现成的位置可以做动画。
- 行效果：
  - 非当前行缩放 0.98；
  - 亮度通过分档的 colorFilter 实现；
  - 模糊用预建的 `BlurEffect` 数组，半径按 0.5px 量化，最大 24px；
  - 手动浏览或拖动时关闭模糊。
- 借鉴价值【高】。代价：渐隐和模糊缓存【低】，保活【中】。

**2.4 标题导航菜单动画**【补丁 c2917094b + 源码】`PlayerNavigationMenu.kt`
- 点标题弹出 `GlasmioCascadingMenu`，项目是歌手、专辑、来源歌单。多位歌手时歌手项展开二级列表。
- 菜单外包一层 `PlayerTitleMenuMotion`：源码构建时提供补丁新增的 `LocalMenuPopoverMotion=true`，改用 popover 弹簧（展开 0.8/332，收起 0.85/284，缩放 0.02→1，无模糊）；Maven 构建时是空实现。
- 借鉴价值【中】：交互本身成本很低。

**2.5 队列菜单 morph**【补丁 6865aa314】
- `PlayerQueuePage` 里 ⋯ 按钮去掉水波纹，统一用 30% 白作图标色。
- 同时给 Glasmio 的 `LiquidMenuMorphSurface` 打补丁：非玻璃按钮也能用"双瓣"轮廓变形成菜单，弹出过程中圆角被限制在菜单尺寸以内。
- 借鉴价值【低】，强依赖 Glasmio，复刻成本高。

**2.6 玻璃与封面裁切缝**【补丁 737dfef1b】
- 原来 `clipGlassShape` 把圆角拆成多块分别裁切，目的是避免大面积软件路径遮罩。但各块分别光栅化，拼接处出现缝。
- 现在改成单个 `clipPath(连续圆角轮廓)`。Path 只在尺寸、半径或布局方向变化时重建。阴影另用解析的 `RoundedCornerShape`，clip=false。
- 借鉴价值【中】，前提是 Musxi 用 squircle 封面加阴影。代价【低】。

## 3. 菜单与 Sheet

**3.1 歌曲行菜单锚点**【补丁 12886fdd5】`mei/ui/component/item/ThreeRowSongList.kt`
- 问题：旧版所有行共用一个 anchor state，每行都会重新绑定，结果菜单可能从错误的行弹出。
- 机制：每行的 `TrackMenuTrigger` 自己 remember 一个锚点源，用 onGloballyPositioned 记录位置。打开时调用 `TrackMenuAnchorState.select(bounds, source)`，弹窗用 `sourceFor(bounds)` 找回发起的那一行。
- 借鉴价值【中高】。代价【低】。

**3.2 歌单选择 Sheet（含收藏）**【源码】`mei/ui/screen/source/SourceContentScreen.kt` 中的 `SourcePlaylistPicker`、`SourceTrackActions.kt`
- 打开时请求"创建的歌单"并带上 `includeLikedPlaylist=true`。"我喜欢"排在第一，其余只列出允许加歌的歌单。平台支持时有"新建歌单"行。
- 平台或账号版本对不上时显示 loading，不显示旧数据。
- 加歌成功后通过 `rememberMeiloXSheetDismissal` 关闭，保留系统的退出动画。
- 歌曲菜单里新增收藏星标：用 produceState 按账号版本查询是否已收藏，查到之前按钮置灰。还新增了歌手（多位时级联）和专辑跳转。复制名称和 ID 从菜单里移走了。
- 借鉴价值【高】，对应"长按爱心选收藏位置"。代价【低至中】。

**3.3 复制名称 popover 集中托管**【源码 + 57292f44e 说明】`mei/ui/component/CopyNamePopover.kt`
- 全局只有一个 `CopyNamePopoverHost` 浮层，挂在 MainActivity 和播放页上。
- 触发器是 `Modifier.Node`（`CopyNameGestureNode`）：在 Initial 阶段检测长按（触摸容差、系统长按时长），触发 LongPress 触感，弹窗位置实时读取文本布局的边界。
- 节点 onDetach 时自动关闭弹窗；关闭后保留请求 600ms，让退出动画播完。
- 另有 `copyNameActions` 语义节点，给无障碍服务提供"复制歌名、歌手、专辑"三个自定义操作。
- 这样替换掉了每一行各自的 Popover、Transition 和 onGloballyPositioned。
- 借鉴价值【高】：任何"每行一个弹窗"都适用这个模式。代价【低至中】。

**3.4 替代版本 Sheet**【源码】`mei/ui/component/item/TrackAlternateVersion.kt`
- `TrackAlternateVersionPicker` 通过 CompositionLocal 提供。行内显示一个细边框的"版本"小标。
- `shouldInterceptClick` 决定交互：歌曲无法直接播放且没有可用回退时，点整行就打开 Sheet；否则只有点小标才打开。
- Sheet 有四种状态：加载中、失败可重试、无结果、单条结果点播。路由变化时自动关闭；播放前调用 `ensureCurrent()` 防止用到过期结果。
- 借鉴价值【中】：适合"QQ 灰色歌曲找网易云版本"。代价【中】：依赖跨平台匹配能力。

## 4. 列表

**4.1 自动分页**【源码】`mei/ui/component/AutomaticPagination.kt`（13 行）
- 机制：`LaunchedEffect(pageKey) { onLoadMore() }`，放在列表的 footer item 里。footer 一进入组合（包括预取）就请求下一页。
- pageKey 里包含平台版本、账号版本和 offset/cursor，所以每一页只触发一次。加载中或出错时不放这个组件，改显示带"重试"的 footer。
- 约 10 个页面统一使用。
- 借鉴价值【高】。代价【极低】。

**4.2 封面缓存**【源码 + 补丁 ddcce5159】`mei/AppContext.kt`、`mei/ui/component/item/ThreeRowSongList.kt`、`mei/ui/component/home/PlaylistCard.kt`
- Coil3 单例：开 crossfade，内存缓存占 10%，有磁盘缓存，另有一个封面拦截器。
- `PlayingImageView` 按 (url, trackRef) remember 请求对象。
- 首页行的封面块先加 `graphicsLayer{Offscreen}` 再做 squircle 裁切，把静态封面缓存成 GPU 层，避免滚动时每帧上传软件路径遮罩。
- 占位图标始终保留在组合里，只在绘制阶段决定画不画，所以封面加载完成不会触发重组。
- 借鉴价值【中高】。代价【低】。

**4.3 行形状提升**【补丁 af9cfc600】`mei/ui/component/item/LandscapeMediaRow.kt`
- 把 `ContinuousRoundedRectangle` 提成顶层常量。每次新建 Shape 实例都会让裁切和轮廓失效。
- 副标题只有歌手名时，跳过 list/filter/join 的拼接。
- 借鉴价值【中】。代价【几乎为零】。

**4.4 定位当前播放按钮防闪烁**【补丁 b50d2faf5 + 源码】`mei/ui/screen/playlist/component/PlaylistLocateButton.kt`
- 登记对象按 (owner, listState) remember，切歌时不重建，只在 SideEffect 里更新字段。
- host 给每个路由一个独立的 MutableState 槽位，一个标签页登记时不会让保留中的其他标签页失效。
- 显隐：滚动时显示，停止 3 秒后隐藏。
- 定位流程：
  1. 异步求出歌曲下标；
  2. 等列表的 `layoutInfo.totalItemsCount` 超过该下标，最多等 10 秒；
  3. 用 `animateScrollToItem` 把这一行滚到视口约 1/3 处；
  4. 失败时弹 Toast。
- 按钮坐标在 `Modifier.layout` 里一次算完，不经过 state。出现动画只在 graphicsLayer 和绘制阶段读进度：缩放 .24+.92p−.16p²，透明度 p²，模糊 10dp×(1−p)。
- 退出时机挂在顶栏转场的阶段上，经 snapshotFlow 读取，根部不需要订阅每帧时钟。
- 借鉴价值【高】。代价【低至中】。

## 5. 性能

| 提交 | 解决什么 | 手段 | 确认方式 |
|---|---|---|---|
| 07ad139ad | 全树重组 | `MusicTheme` 里 remember ColorScheme（M3 的 ColorScheme 按引用比较，且 LocalColorScheme 是 static，新建一次就让整棵树失效）；视口改为 lambda provider；根部组合不再读路由和易变的 DataStore 键；缓存标签根页的 NavEntry；定位按钮每路由一个槽位 | 补丁 |
| 20c1a746c | 切标签时保留页重组；收藏星标的额外图层 | 条目内的滚动复位从 `LaunchedEffect(currentRoute)` 改为 `rememberUpdatedState` 加 snapshotFlow；中性背景上的收藏星标不再开 Luminosity offscreen 层 | 补丁 |
| af9cfc600 | 动画中途改窗口属性 | 常亮标志只在 sheet 停稳后切换（转场中 derivedStateOf 返回 null）；提升形状常量 | 补丁 |
| 54bd579e8 | 隐藏的底栏仍参与渲染；展开时卡顿 | 底栏滑出从 `offset{}` 改为 `layout{}`，完全滑出后不放置，脱离 HWUI prepareTree；隐藏的队列页延迟 750ms 再组合 | 补丁 |
| c2dc8b94f | 着色器初始化成本 | 玻璃 morph 渲染器里的 RuntimeShader 和 RenderEffect 改为 `lazy(NONE)`，只释放已创建的对象；打开 `supportsTwoRateNativeOpticalStage=true` | 补丁。"双刷新率"具体含义【推断】：光学阶段降频或降分辨率，代码只翻了 Glasmio 的一个开关 |
| ddcce5159 | 首页滚动开销 | 卡片的 lambda、派生列表和 extInfo 全部 remember，保证参数稳定可跳过；封面 Offscreen 缓存；统一用 Glasmio 的模糊工厂（是否带缓存【推断】） | 补丁 |
| 57292f44e | 每行弹窗开销；HDR 多余图层 | 复制弹窗集中托管加 Modifier.Node；`playerAdditiveLayer` 改为 ModifierNodeElement：API 36 HDR 下把平移和透明度放到 saveLayer 外的 RenderNode 上，不重录子树，其余情况用 BlendMode.Plus offscreen；去掉一层重复的全屏歌词 offscreen | 源码 `PlayerForegroundBlend.kt` + 说明 |

- 其他常用手法【源码】：
  - `AppleMusicPlayer` 大量用 `derivedStateOf` 读 Animatable，只在越过阈值时重组；
  - 折叠、模糊、偏移都以 `() -> Float` 传递，在 graphicsLayer 或 layout 阶段才读取；
  - 隐藏内容一律不放置（unplace）。
- FPS 和帧时间工具：没有。全仓 grep 找不到 JankStats、FrameMetrics、Macrobenchmark、baseline profile。`docs/` 下只有 glasmio-integration、multi-source-architecture、music-sources、source-plugin-spec、source-validation 五篇，都和测帧无关。性能回归靠 androidTest 渲染测试（如 `MeshStaticFrameTest`、`PlayerLyricsRenderingTest`、`CopyNameAndHdrBlendInstrumentedTest`、`PlaylistLocateButtonTest`）和代码注释。

## 6. 玻璃材质与构建版本【源码】

- 玻璃库是 Glasmio（NEORUAA/Glasmio，同一作者，Apache 2.0）。
- 默认走源码依赖：`gradle.properties` 设 `glasmio.source=true`。`settings.gradle.kts` 的流程：
  1. 把同级目录 `../Glasmio`（排除 .git、build 等）复制到 `.gradle/glasmio-player-menu/source`；
  2. 用 `git apply` 打上 `gradle/patches/glasmio-player-menu-motion.patch`（288 行，菜单 popover 动画和 morph 双瓣轮廓）；
  3. 按输入生成戳记，没变化就不重做；
  4. 用 `includeBuild` 做复合构建，替换掉 Maven 坐标。
- Maven 回退：传 `-Pglasmio.source=false`，使用 `io.github.neoruaa.glasmio:glasmio-scaffold` 和 `glasmio-preference`，版本 0.1.3。docs 要求源码版本不低于 `7a2ef85`。
- 两个 source set：`app/build.gradle.kts` 按上面的属性把 `src/glasmioSource/kotlin` 或 `src/glasmioMaven/kotlin` 加进 main。里面只有两个兼容垫片：
  - `PlayerTitleMenuMotion`：源码版提供补丁 API，Maven 版是空实现；
  - `LibraryShareBackdrop`：源码版用 detached backdrop，Maven 版用 live backdrop。
- 其他图形库：kyant0 `capsule` 2.1.3（ContinuousRoundedRectangle）、`shapes` 1.2.1、cloudy 0.7.1。
- 运行时开关：
  - `isRuntimeShaderSupported()` 决定能否开液态玻璃；
  - 有"降低透明度"设置；
  - HDR 玻璃需要手动开启，默认关；
  - 设备不支持时弹兼容提示。
- 版本：AGP 9.4.1，Kotlin 2.4.21，KSP 2.3.12，Compose BOM 2026.09.00，material3 1.4.0，navigation3 1.2.0，media3 1.11.1，coil 3.6.3，compileSdk 37，minSdk 31，targetSdk 37，JDK 21。
- 借鉴价值【低】：Glasmio 自带 SF Symbols、SF Pro 和整套 iOS 导航外壳，Musxi 已有自己的玻璃层，建议只借思路。

## 7. 其他值得借鉴的细节

- **骨架屏**【源码】`mei/ui/component/shimmer/ShimmerHost.kt`：全局共用一个闪烁相位，只要还有一个骨架在组合里就推进，没有就停。周期 1050ms，其中静止 250ms。价值【中】，代价【低】。
- **触感**【源码】使用语义化的 `HapticFeedbackType`：
  - 滑动越过阈值时 `GestureThresholdActivate`（`MiniPlayerTrackSwipe.kt`，速度阈值 500px/s；队列拖拽也用）；
  - 快速甩动切歌或放下时 `GestureEnd`；
  - 排序每跨一格 `SegmentFrequentTick`；
  - 收藏用 `ToggleOn`/`ToggleOff`，同时放大到 1.3 再弹回（`PlayerFavoriteMotion.kt`）；
  - 失败时 `Reject`。
  - 价值【高】，代价【低】。
- **退出动画保留内容**【源码 + docs】：Sheet 统一由 dismissal controller 关闭；Alert 在 visible=false 后仍保留内容；popover 保留请求 600ms。这样内容不会在退出动画中途消失。价值【高】，代价【低】。
- **页面配色跟随封面**：从截图看，专辑和歌单页整页按封面取色，MiniPlayer 和导航外框也跟着变（代码对应 `pageChromeColors`、`LocalPageAppearance`）。价值【中】。
- **无障碍**【源码】：隐藏页面 `clearAndSetSemantics`；复制操作以 CustomAccessibilityAction 提供；菜单带展开和收起描述。价值【中】。
- **大字号**：没有找到系统性的 fontScale 适配，只有歌词字号限制在 16–48sp。这方面没有可借鉴的。
- **平板**【源码】：`GlasmioAdaptiveNavigationScaffold` 负责顶部标签和侧栏之间的切换；`AppleMusicTabletLayout` 是左封面右歌词的布局。对手机优先的 Musxi 价值【低】。

## 8. 截图 `screenshot/2026-11-16/`（共 22 张）

截图和文件名的对应按文件名时间排序。依据：pad 截图的状态栏时间与文件名吻合；手机截图状态栏统一显示 8:16，无法逐张核对。

**player/**
- `…12-17-40-602`：歌词页上弹出音质下拉玻璃菜单（标准到超清母带，当前项打勾），背景是 mesh 渐变。
- `…12-20-04-075`：全屏歌词，控件已隐藏。对唱行右对齐，译文在主句下方，非当前行模糊变暗，当前词逐字填充。
- `…12-20-48-527`：封面页。大方形封面带阴影；歌名下的歌手名跑马灯滚动；星标和 ⋯；进度条中间有"无损"徽标；底部是歌词、随机、队列三个按钮。
- `…12-22-45-066`：播放页上的"更多操作"玻璃 Sheet（加歌单、队列、评论、下载、分享、百科、悬浮歌词），背后歌词带罗马音注音。
- `…12-25-00-174`：队列页。四个胶囊模式按钮（随机、循环、∞ 自动续播、AutoMix），"继续播放 来自 收藏歌曲"，行尾有拖动柄，列表底部渐隐进控制区。

**ui/phone/**
- `…11-52-19-696`：首页顶部。大标题，右上角有队列和头像组成的胶囊，"早上好"大卡片；MiniPlayer 浮在玻璃底栏上方，搜索是底栏旁单独的圆按钮。
- `…11-53-11-793`：首页滚动后。标题收进顶栏，内容在顶栏下模糊；底栏收成"首页圆钮、内嵌 MiniPlayer、搜索圆钮"；三行横向分页歌曲列表，收藏星标在行外左侧。
- `…11-55-37-127`：媒体库。搜索框，分段控件（歌曲到历史），"播放全部/心动模式"卡片；当前歌曲红字；定位按钮浮在 MiniPlayer 右上方，底栏仍然显示。
- `…12-00-51-927`：歌手页。全宽头图渐隐到页面底色，有 i、播放、星标三个圆钮，最新发行卡片，热门单曲；截图中看不到底栏。
- `…12-02-20-868`：搜索标签页。平台切换下拉（本地、QQ、网易云）；"浏览类别"是渐变色块配淡化大图标；底部是搜索框加 ×，替代了底栏。
- `…12-04-02-421`：私信页。iMessage 式气泡，长按的气泡浮起并显示"复制内容"胶囊，其余内容压暗。
- `…12-07-37-859`：歌单页的歌曲菜单。顶部一排（加歌单、分享）加列表项，"下载歌曲"展开成级联的音质子菜单。
- `…12-09-58-456`：分享歌曲 Sheet。歌曲卡片，下面是私信、动态、系统分享的分组行。
- `…12-11-54-815`：听歌足迹（深色）。周/月/年分段控件、月份柱状图（最高一天标红）、说明弹窗。
- `…12-13-27-264`：音源管理（深色）。插件版本与启用状态、默认浏览源下拉、自动切换音源开关、可拖动排序的切换顺序列表。
- `…12-13-58-153`：外观设置。播放器样式弹出选择（Apple Music/经典），还有进度条样式、平板切换动画"3D 翻转"等项。
- `…12-16-08-010`：专辑页。整页按封面取深红色，有曲目号，正在播放的那首用音柱图标替代曲目号，MiniPlayer 同色。

**ui/pad/**
- `…13-35-15-01`：横屏歌单页。左侧封面和信息，右侧曲目；顶部居中是玻璃标签栏；底部是宽版 MiniPlayer，带完整播放控制。
- `…13-36-58-88`：平板播放页。左侧封面和控制，右侧歌词（含译文和罗马音），间奏处显示三点指示。
- `…13-37-33-42`：横屏专辑页。横向头部，曲目行带时长。
- `…13-42-08-96`：侧栏模式。侧栏里有可折叠的媒体库分组，右侧是三列专辑网格。
- `…13-45-46-10`：侧栏加首页。侧栏玻璃透出底下内容的颜色。

---

## 最值得借鉴的前 8 项（按收益/代价排序）

1. **`AutomaticPagination`**：footer 里放 `LaunchedEffect(pageKey)`，key 含账号和平台版本。13 行就统一了所有列表的分页。
2. **全局防重组的小改动**：主题里 remember ColorScheme；Shape、Shadow 提成常量；占位图在绘制阶段切换显隐；封面块加 Offscreen 缓存。几乎零成本，覆盖全应用。
3. **底栏随滚动收缩的状态机**（`MeiloXNavigationScrollState`）：96dp 范围、64dp 激活、64dp 反向展开，忽略程序滚动，各页登记视口。直接对应"底栏收胶囊"。
4. **弹窗集中托管加逐行锚点**（`CopyNamePopoverHost` 的 Modifier.Node、`TrackMenuAnchorState`）：去掉每行一个弹窗的开销，并修好菜单从错误行弹出的问题，顺带获得无障碍操作。
5. **歌词渲染要点**：`drawWithCache` 加 clipRect 加 DstIn 渐隐；预建量化的 BlurEffect 缓存；一屏高的保活区；主歌词和译文各自 100–900 字重。
6. **定位当前播放按钮**：登记对象稳定不随切歌重建；停 3 秒隐藏；等布局完成后滚到 1/3 处；位置在 layout 阶段计算。
7. **播放页单一进度时钟**：隐藏页不放置并清除语义；队列延迟 750ms 组合；屏幕常亮等动画停稳再切；底栏滑出后不放置。
8. **加歌单 Sheet 与收藏动作**："我喜欢"置顶，按账号版本防止显示旧数据，收藏状态查到前置灰，由 dismissal 控制器关闭以保留退出动画。对应"长按爱心选收藏位置"。

次一档：共享顶栏登记表实现标题转场同步（收益高，但要把顶栏改到根部集中绘制）；mesh 背景的降本手段（30/60Hz 分档、限制渲染分辨率、停表、shader 后台准备）可以单独借用，不必移植整套 shader。
