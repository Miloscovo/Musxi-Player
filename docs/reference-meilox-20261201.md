# MeiloX 27d8267 前端借鉴（2026-12-01）

状态：2026-12-01 整理。MeiloX 参考快照从 `bc038c9`（11-03）更新到 `27d8267`（11-30），两者相隔 226 个提交。11-03 的旧结论（歌词时间轴、系统歌词桥、歌词缓存）见 [reference-review-20261103.md](reference-review-20261103.md)，本文不重复。

详细机制（文件路径、参数、提交号）见附录 [MeiloX 前端调研笔记](reference/meilox-27d8267-frontend-notes.md)。本文只写结论和与 Musxi 的对照。用户 12-01 说明：许可问题和"不建议借"的部分不用管，按思路重写即可。

## 一、Musxi 已经有的

| MeiloX 做法 | Musxi 现状 |
| --- | --- |
| 自动分页 `AutomaticPagination` | `ui/components/AutoLoadMore.kt` 已统一，曲库和歌单页在用 |
| 复制名称弹窗集中托管 | 菜单 `MenuOverlay`、对话框 `DialogOverlay` 已在外壳根部集中绘制 |
| 加歌单 Sheet，"我喜欢"置顶 | 11-13 的长按爱心"收藏到"已验收 |
| 退出动画保留内容 | 规范 §9 已要求对话框退场保留快照 |
| 系统性大字号适配 | MeiloX 没有；Musxi 有 `LARGE_FONT_SCALE` 和 10 个大字号测试，领先 |
| 帧时间测量 | MeiloX 没有 JankStats 或 Macrobenchmark；Musxi 规范 §12 要求 gfxinfo |

## 二、借鉴清单

按收益和代价排序。"对应"列是路线图里的条目编号。

| # | 做法 | MeiloX 机制要点 | Musxi 怎么用 | 对应 |
| --- | --- | --- | --- | --- |
| 1 | 底栏收缩判定 | `MeiloXNavigationScrollState.kt`：可滚范围 ≥96dp 才参与；已滚 >64dp 收；反向累计 64dp 才展开，小幅来回抖动互相抵消；只认用户手势和紧随的惯性，程序滚动不算 | 对照 `ui/shell/ScrollChrome.kt`（现在是 48dp 收、8dp 展开，没有可滚范围门槛，没有区分程序滚动）调参。注意 Musxi 用户 11-12 要的是"往上滚一点就展开"，展开阈值不能照搬 64dp | P3-3 |
| 2 | 标题跟转场同步 | 页面在 `SideEffect` 里把标题登记到根部，根部和页面转场共用同一个进度插值；大标题折叠只改 graphicsLayer（透明度 1−c、缩放 1−0.04c），触发有回差 | Musxi 的 `ShellTopBar` 已在外壳层绘制，`TopBarEntry` 已按页登记。缺的是推入和返回时标题跟着 `NavStackState` 的进度插值 | P3-4 |
| 3 | 歌词渲染 | `drawWithCache` 里先 clipRect 再 DstIn 渐隐；可视区上下各多保留一屏行；模糊按 0.5px 量化预建；主歌词和译文字重分开 100–900 | 先做 key、扫光改 `drawText(brush)`、行宽缓存（审查 M4）；字重分开设置可放进歌词设置；保活区和模糊视情况 | P1-6、P3-6 |
| 4 | 定位当前播放 | 滚动时显示、停 3 秒隐藏；等列表布局完成后把当前曲滚到视口约 1/3；按钮位置在 layout 阶段算；登记对象切歌不重建 | 歌单详情（"我喜欢"942 首）加定位按钮，浮在迷你条右上方，不顶掉底栏 | P3-5 |
| 5 | 省重组手段 | 主题里 remember ColorScheme；Shape 提常量；隐藏页不放置并清语义；队列页延迟组合；常亮标志等动画停稳再切 | ColorScheme 已在 P1-1 做；其余按审查清单分批 | P1 |
| 6 | 迷你条横滑切歌 | `MiniPlayerTrackSwipe.kt`：速度阈值 500px/s，越过阈值 `GestureThresholdActivate` 触感，甩动 `GestureEnd` | Musxi 规范 §8 已定"越过封面宽 30% 或速度 >1000dp/s"，只在全屏可用；迷你条补上 | P3-2 |
| 7 | 逐行菜单锚点 | 每行自己 remember 锚点源，打开时登记，弹窗按来源找回 | Musxi 的 `AnchoredMenu` 已按行锚定，出现"菜单从别的行弹出"时再参考 | 按需 |
| 8 | 骨架屏共享相位 | `ShimmerHost`：全局一个相位，有骨架才推进；周期 1050ms，含 250ms 静止 | Musxi 加载态目前是转圈和文字；要做骨架时用这个思路 | 按需 |
| 9 | 横屏布局 | 平板播放页左封面右歌词；横屏顶部玻璃标签栏 | Musxi 先做矮窗口不重叠，再考虑宽屏两栏 | P4 |

## 三、不借的

用户 12-01 确认不用再讨论：AGSL 网格渐变背景（900 多行、需 API 33）、专辑页整页按封面取色（和规范 §11 冲突）、整套 Glasmio（minSdk 31、JDK 21、SDK 37）。

## 四、截图要点

`source/screenshot/2026-11-16/` 下 22 张截图的逐张描述见附录第 8 节。和 Musxi 最相关的几张：

- `ui/phone/…11-53-11-793`：首页滚动后，标题收进顶栏，底栏收成"首页圆钮 + 内嵌迷你条 + 搜索圆钮"。
- `ui/phone/…11-55-37-127`：媒体库里定位按钮浮在迷你条右上方，底栏仍显示。
- `player/…12-25-00-174`：队列页，行尾拖动柄，列表底部渐隐进控制区。
- `ui/pad/…13-36-58-88`：平板播放页左封面和控制、右歌词。

---

## 五、开源依赖对比与后续引入评估（2026-12-04 补充）

### 1. 对比基线

- **MeiloX 依赖清单**：`27d8267:gradle/libs.versions.toml`
- **Musxi 现状**（`app/build.gradle.kts`）：已引入 Material 3（`1.5.0-alpha18`）、Coil 3（`3.3.0`）、`dev.chrisbanes.haze:haze:1.6.10`、`io.github.kyant0:backdrop:2.0.0-alpha03`、Media3（`:playback`）。

### 2. 分档评估结论

| 档位 | 库坐标 | 协议 | 用途 | 对 Musxi 的评估与建议时机 |
| --- | --- | --- | --- | --- |
| **近期推荐引入** | `io.github.kyant0:capsule` / `io.github.kyant0:shapes` | Apache-2.0 | 连续曲率圆角（Squircle）与胶囊造型 | 与现已引入的 `kyant0:backdrop` 同源配套，可用于专辑封面、播放按钮、锁屏迷你封面胶囊与浮卡，提升边角精致感。 |
| **近期推荐引入** | `sh.calvin.reorderable:reorderable` | Apache-2.0 | Compose 列表长按拖拽排序 | 可补齐 `QueuePanel`（播放队列）与歌单曲目的手势拖拽排序，与现有无障碍“上移/下移”动作互补。 |
| **近期推荐引入** | `io.github.proify.lyricon:provider` & `com.github.HChenX:SuperLyricApi` | 开源系统桥接协议 | 状态栏 / 灵动岛系统歌词广播 | 高阶播放器高频需求，立项系统级外发歌词能力时可直接复用。 |
| **近期推荐引入** | `com.materialkolor:material-kolor` | MIT | 动态封面取色与 M3 对比度色阶生成 | 若需将动态封面配色扩展到更多页面或加强对比度保底，可按需引入。 |
| **按需引入** | `com.github.skydoves:cloudy` | Apache-2.0 | Android 8–11（API 26–30）兼容模糊 | 若后续需要将目前 API 31+ 的非当前行轻度模糊兼容下放至旧系统版本时接入。 |
| **按需引入** | `com.valentinilk.shimmer:compose-shimmer` | Apache-2.0 | 骨架屏微光动效 | 立项通用骨架屏微光时接入，需联动 `rememberReducedMotion()` 与截图测试关闭开关。 |
| **按需引入** | `net.jthink:jaudiotagger` | LGPL | 本地音频标签 / 内嵌封面读写 | 仅在后续立项“本地音频内嵌标签编辑”时接入。 |
| **按需引入** | `com.google.oboe:oboe` | Apache-2.0 | C++ 低延迟音频引擎 | 仅在后续立项自研低延迟 EQ/DSP 音频管线时接入。 |
| **吸收思路即可** | `com.mocharealm.accompanist:lyrics-ui` | Apache-2.0（锁死 `lyrics-core:0.4.5`） | 逐字歌词与呼吸点控件 | 已将非对称羽化、实字号 `1.0f` 当前行及对比度分层思路融入 `LyricsBlock.kt`，无需更换核心依赖。 |
| **吸收思路即可** | `Glasmio` / `miuix` | Apache-2.0 | 液态玻璃 / MIUI 风格套件 | 与 Musxi 现有的 `haze` + `backdrop` + Material 3 Expressive 体系高度重叠。 |
| **仅作设计参考** | MeiloX 本体源码 | GPLv3 | 整体交互与排版参考 | 仅作设计对照，不直接复制源码。 |

### 3. 开源致谢页排期

- 用户 12-04 确认：**「开源致谢 / 第三方许可」二级页（建议挂在「我的 → 关于」下）暂缓实现**，待原定前端重构计划全部完成后再统一整理现有依赖（Coil 3、Haze、Backdrop、Media3、OkHttp、Kotlinx 等）及新引入库与协议说明。
