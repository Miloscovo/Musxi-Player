# Musxi PC 前端设计与架构重构规范（v2）

> **状态**：Phase 2（`2A`–`2F`，PR #44）及底座修复（PR-A [#46](https://github.com/Miloscovo/Musxi-Player/pull/46)）已落地；本文已按视觉总 RFC [#47](https://github.com/Miloscovo/Musxi-Player/issues/47) 升级至 **v2**，并作为 **PR-B**（主壳层 + 声明式两级可折叠侧边栏）的评审与实施基线。PR-C、PR-D、PR-E 的布局、默认值和交互方案仍是提案，分别评审后再决定是否实施。
> **关联**：[架构决策](architecture.md) · [液态玻璃](liquid-glass.md) · [UI 迁移记录](ui-migration.md) · [上游讨论 #42](https://github.com/Miloscovo/Musxi-Player/issues/42) · [PR-A #46](https://github.com/Miloscovo/Musxi-Player/pull/46) · [视觉 RFC #47](https://github.com/Miloscovo/Musxi-Player/issues/47)

所有样式 Token、组件原语、壳层与导航模型、文案与反馈、键盘焦点及状态层改动均需先对照本文，保持 CEF `version: 1` 桥接契约、Vite `base: './'`、Classic IIFE `app.js` + `style.css`、严格本地 CSP 及 `@tanstack/react-virtual` 虚拟滚动约束。

---

## 0. PC 端视觉定位与可配置布局矩阵（v2 新增）

### 0.1 五条核心美术原则

整体方向借鉴 Apple Music 的空间呼吸感与层次秩序，同时结合 Windows 桌面端的高效键鼠交互，形成 Musxi PC 克制、耐看、可长期使用的视觉语言：

1. **封面是主角，强调色极度克制**
   - 大面积界面保持中性灰阶打底，主题强调色（`data-tone`）仅作用于导航活跃态、进度/音量填充轨、当前播放标记、焦点环与主操作按钮（整体面积控制在 `≤ 5%` 视口范围内）。
   - 沉浸歌词页背景使用封面取色/雾化氛围，红心收藏状态保持语义红，不铺设大面积高饱和平台色块。
2. **「玻璃只属于控件层，内容层保持安静」与 L1 / L2 防糊规则**
   - **内容层**（歌单表格、歌曲列表、专辑封面、歌词正文）：安静的中性实色底板（开启背景壁纸/流光时强制保留保护底色下限，确保正文对比度 `≥ 4.5:1`）。
   - **L1 控件层**（侧边栏、播控栏、右侧队列抽屉、悬浮菜单、提示条）：按开关启用液态玻璃（边缘微折射 + 1px 斜向细高光边线 + 温和模糊），关闭透明/液态玻璃时无损回退同源精修实色。
   - **L2 二级叠层**（队列抽屉/弹窗之上再打开的确认对话框、嵌套子菜单、系统托盘菜单）：**强制实色底板与细描边，严禁玻璃叠玻璃**导致双重模糊发糊。
3. **深色模式“升亮阶梯”**
   - 深色画布为最暗（`#131313`），层级不再“越降越黑”，而是逐级向亮灰抬升（画布 `#131313` → 侧栏/底栏 `#181818`/`#1C1C1C` → 内容卡/浮层 `#222222`/`#262626` + 细描边）。
4. **“原因优先”的克制信息表达**
   - 播控状态副标题优先回答“为什么没在播”（中断 / 无输出设备 / 已暂停 / 缓冲中 / 失败），正常播放再展示 `歌手 · 来源`。
   - 跨源播放与 #40 队列借源提示统一采用干净的文字标注（如 `QQ · 由网易云提供`），避免过多彩色徽章干扰列表扫读。
5. **严格中轴对齐与统一动效曲线**
   - 双栏沉浸歌词页左侧的封面、曲目信息、进度条与播放控制键严格对齐到同一条垂直中轴线（配合播放三角形视觉重心微调），避免视觉偏移。
   - 全局非手势过渡统一使用 `--ease-standard: cubic-bezier(0.22, 1, 0.36, 1)`，完整响应 `prefers-reduced-motion: reduce`。

### 0.2 用户可配置的布局与材质矩阵（正交开关）

导航骨架只维护一套（统一的可折叠两级侧边栏），所有播控与队列布局共享同一套 `PlayerStore` / `useQueueVm` / `PlayerSeekBar` 逻辑，仅开放少量正交偏好给桌面用户按习惯选择：

| 设置项 | 默认值 | 可选模式 | 行为说明 |
| :--- | :--- | :--- | :--- |
| **播控栏形态** | 悬浮底栏 | `悬浮底栏` / `经典顶栏`（另保留紧凑迷你模式） | 悬浮底栏贴近现代玻璃观感；经典顶栏将底部空间完全让给长歌曲列表。均彻底废除 `zoom: .82` |
| **沉浸歌词排版** | 双栏沉浸 | `双栏沉浸` / `居中纯享` | 宽屏默认左封面+中轴播控、右逐行双语歌词；窄屏（`< 860px`）自动回退居中 |
| **播放队列形态** | 右侧滑出抽屉 | 宽屏支持挤压分栏 / 窄屏自动叠层浮出 | 由独立 `useQueueVm` 驱动，列表配合容器宽度感知切换紧凑列 |
| **背景材质** | 纯净中性灰阶 | `纯净灰阶` / `氛围流光背景（可选）` / `自定义静态壁纸` / `动态壁纸` | 氛围流光背景作为独立可选项，不强制开启；开启后内容卡片仍保留保护底色 |
| **液态玻璃** | 关闭 | `开` / `关` | 独立作用于 L1 控件层，透明仅落背景色，不降低文字/封面/控件 `opacity` |

---

## 1. 桌面空间层级与多窗口协同

### 1.1 五类空间角色

按 [main.tsx](../frontend/src/main.tsx) 的入口分发，PC 端全部界面收敛为 5 类空间角色：

| 空间角色 | 入口与载体 | 核心职责 | 材质与透明度边界 | 交互与焦点权限 |
| :--- | :--- | :--- | :--- | :--- |
| **主窗口（Standard）** | `App`（默认入口） | 核心工作台：两级可折叠侧栏、主内容区、播控栏、无边框标题栏（`.window-bar`）、浮层面板/模态框 | 支持 4 主题（`light` / `dark` / `glass-light` / `glass`）+ 壁纸 + 可选液态玻璃（仅 L1 控件层同页折射） | 完整全局/局部快捷键调度、键盘导航态与设置写权限 |
| **紧凑迷你模式（Compact）** | `App` + `window.setCompact(true, h)` | 桌面常驻轻控条：隐藏侧栏与主内容，保留封面、曲目主副信息、核心播控、进度与展开按钮 | 沿用主窗当前主题与播控栏材质；禁止在紧凑态显示壁纸预览条 | 支持全局快捷键与焦点切换；禁用复杂表单与多列弹窗 |
| **全屏歌词模式（Fullscreen Lyrics）** | `App` 内沉浸视图 | 主窗内沉浸式听歌视图：封面视觉与多行/双语歌词为主体，保留轻控与返回 | 主窗内容底色或受控封面模糊背景 + Scrim 保护，保证歌词对比度 ≥ 4.5:1 | `Escape` 退出；支持空格播控与方向键切歌 |
| **独立桌面浮窗（FullscreenAppOverlay）** | `?fullscreenAppOverlay=lyrics\|track`（兼容 `?desktopLyrics`） | 跨全屏应用置顶组件：`lyrics`（单/多行/透视歌词 + 锁定/编辑胶囊）与 `track`（封面/标题/进度紧凑卡片） | 独立 CEF 窗口，仅用静态玻璃，**禁止**采样桌面/全屏应用画面；`track` 全透明（`0`）时不留残余材质（见 [liquid-glass.md](liquid-glass.md)） | 锁定态穿透点击；编辑态整窗拖拽与边缘拉伸；仅响应控件与放行的 `overlay*` 快捷键 |
| **系统托盘菜单（TrayMenu）** | `?tray`（[TrayMenu.tsx](../frontend/src/TrayMenu.tsx)） | 系统级快捷入口：显隐主窗、歌词浮窗开关/锁定、退出 | 强制实色浮层（`--background-opacity: 1`），无壁纸、无液态玻璃 | 上下键、`Enter/Space` 触发、`Escape` 或失焦关闭 |

### 1.2 桌面响应式断点与容器宽度感知（4 档唯一真值）

收敛 `style.css` 原先分散的 9 档宽度断点为 **4 档唯一真值断点**，所有 CSS `@media` 与 JS 虚拟滚动行高共享同一常量（[breakpoints.ts](../frontend/src/styles/breakpoints.ts) 中的 `TRACK_ROW_COMPACT_BREAKPOINT = 1100`）：

| 档位代号 | 视口宽度范围 | 典型场景 | 侧栏宽度（`--sidebar-width`） | 歌单网格 | 虚拟列表 `estimateSize` | 内容区与播控栏规则 |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`compact`** | `≤ 680px` | 极窄贴边 / 迷你窗 | 折叠收起（`SidebarRail` 全量 offcanvas 收起；展开时紧凑间距） | 1 列 | `70px`（隐藏专辑，歌手并入副行） | 内容边距 `24px 16px 16px`；隐藏音量滑块仅留静音钮 |
| **`narrow`** | `681px ~ 860px` | 半屏分屏 | `168px` | 1 列 | `70px`（5 列：序号/封面/标题歌手/时长/操作） | 内容边距 `32px 20px 20px`；音量滑块 `72px`；播控间距 `10px` |
| **`standard`** | `861px ~ 1100px` | 标准默认窗 | `clamp(200px, 16vw, 224px)` | 2 列 | `70px`（双行容错高度） | 内容边距 `32px 28px 24px`；标准播控间距 `16px` |
| **`wide`** | `≥ 1101px` | 宽屏 / 最大化 | `clamp(210px, 15.5vw, 240px)` | 3 列（`≥ 1480px` 可选限宽 `auto-fill`） | `61px`（完整 7 列：`34px 52px 1.7fr 1fr 1fr 62px 42px`） | 内容边距 `32px 34px 30px`；标准播控间距 `20px` |

- **容器宽度感知预留（PR-A 已铺设，PR-C 启用 `@container`）**：[trackListVm.ts](../frontend/src/viewmodels/trackListVm.ts) 已支持 `widthSource: 'viewport' | 'container'` 与 `ResizeObserver` 容器宽度采样；默认保持 `'viewport'` 与现有 `@media (max-width: 1100px)` 及烟测夹具对齐，待 PR-C 启用右侧队列挤压分栏时切换为 `'container'` 并配合 CSS `@container`。

### 1.3 跨窗口外观与焦点同步协议

- 抽离共享外观应用器 `applyAppearanceToDocument(doc, snapshot, mode)`，主窗、`FullscreenAppOverlay`、`TrayMenu` 全部通过同一套 `readAppearance` + `resolveTheme` 解析 `musxi-*` 偏好，禁止各窗口自行解析 `musxi-theme`。
- 所有窗口根挂载期统一监听 `storage`（过滤 `musxi-*`）与 `matchMedia('(prefers-color-scheme: dark)')` 变化；未应用壁纸预览前绝不覆盖持久化偏好。
- 抽离 `useKeyboardNavigationMode()`，在三大宿主窗口统一维护 `:root[data-keyboard-navigation="true|false"]`。

### 1.4 主壳层路由模型、PageHeader 与声明式两级可折叠侧边栏（PR-B）

- **壳层共享上下文与独立通知层**：`App.tsx` 通过 [AppShellContext.tsx](../frontend/src/contexts/AppShellContext.tsx) 向 `LibraryView`、`SettingsWorkspace` 提供外观、更新、快捷键、壁纸与媒体库控制器（同时保留可选 props 回退，兼容 `smoke.ts` 独立挂载）；`<FloatingNoticeStack>` 位于独立 `.floating-notice-layer`，脱离播控栏堆叠上下文。
- **判别联合路由模型（`frontend/src/viewmodels/shellNavigation.ts`）**：以单一 `ShellRoute` 判别联合取代原先分散的 `view` / `showTracks` / `librarySection` / `settingsSection` / `requestedPlaylist` / `discoveryPlaylist` 多重状态：
  - `discovery-home` / `discovery-search` / `discovery-detail`
  - `library-collections` / `library-playlist`
  - `recent` / `extensions` / `settings`
  - 通过纯函数 `projectShellRoute(route)`、`goBackFromRoute(route)`、`routeNavigationKey(route)` 与 `resolvePageHeaderSpec(route, options)` 集中派生视图与页头规格。
- **独立页头组件（`frontend/src/components/shell/PageHeader.tsx`）**：消费 `PageHeaderSpec`，消除 `LibraryView` 中与业务视图耦合的多重三元 Header 逻辑；保留 `.library-content > header`、`h1` 标题类名、`.back-button`、`.header-actions`、`.collection-search` 及动态壁纸管理器隐藏页头等全部既有契约。
- **声明式两级可折叠侧边栏（`frontend/src/viewmodels/sidebarNavigation.ts` + `LibrarySidebar.tsx`）**：
  - 按 3 个语义分组组织：`探索`（发现）、`我的音乐`（音乐库 + 可折叠二级列表 + 最近播放）、`系统`（置底：扩展、设置）。
  - 二级列表聚合 3 个音乐库分类（`自建歌单` / `收藏歌单` / `本地音乐`）与快捷歌单入口（已连接时前置 `云端收藏整合`，其余按置顶收藏优先排序并限流展示）；折叠态持久化至 `localStorage`（`musxi-sidebar-sublist-open`，受限环境静默降级）。
  - **`smoke.ts` 与 CEF 兼容铁律**：
    1. 5 个一级导航按钮（`发现` / `音乐库` / `最近播放` / `扩展` / `设置`）必须保持为 `<aside className="sidebar">` 的**直接子元素**，且按钮 `textContent.trim()` 与既有选择器完全一致（禁止在按钮内混入数字徽章）。
    2. 全量按钮均使用 shadcn `<Button>`（`data-slot="button"`）或 `<SidebarRail>`（`data-slot="sidebar-rail"`），严禁在 `.page-heading` 放回侧栏切换按钮或使用 Sheet 实现侧栏。
    3. `<SidebarRail>` 始终保留全量 offcanvas 收起行为（`.sidebar-frame` 宽度归零、`.sidebar` `visibility: hidden`、`aria-label="收起侧栏"/"展开侧栏"`）；二级分组内部使用独立的 `aria-expanded` 折叠按钮，不与整栏收起语义冲突。
    4. `<LiquidGlassSurface />` 保持为 `.sidebar` 的直接子元素；`.sidebar` 自身 `overflow: hidden`，长二级列表通过内部 flex 容器（`min-height: 0; overflow-y: auto`）滚动，保证 `800×560` 小窗下 `扩展` 与 `设置` 始终可见可达。

---

## 2. Surface 材质、层级阶梯与对比度

### 2.1 四级 Surface 阶梯与深色“升亮”原则

深色模式下禁止“越降越黑”导致边界糊成一片，底层画布为最暗（`#131313`），逐级向更亮的中性灰抬升并辅以细微描边：

| Surface 层级 | 语义角色 | 典型载体 | `light`（浅色实底） | `dark`（深色实底） | `glass-light` / `glass`（透明壁纸模式） |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **L0 画布层** | 底层背景 / 壁纸承载 | `.library-shell`、页面底板 | `#FFFFFF` | `#131313` | `color-mix(in srgb, var(--app-surface) calc(α * 70%/65%), transparent)` |
| **L1 壳体层** | 常驻结构容器 | `.sidebar`、`.player`、`.track-table-head` | `#F1F3F4` / `#FDFEFE` | `#181818` / `#161616` | `color-mix` 受控半透（可选同页液态玻璃） |
| **L2 内容卡片与输入** | 可读内容容器 | `.playlist`、`.collection-search`、`.welcome`、`FullscreenAppOverlay(track)` | `#FFFFFF` / `#F0F4F6` | `#1E1E1E` / `#252525` | **强制最小保护底色**（浅底 `≥ 0.72` 白 / 深底 `≥ 0.72` `#141414` + `blur(8px)`） |
| **L3 模态与菜单层（防糊实底）** | 强交互阻断层、二级叠层、浮层菜单 | `DialogContent`、`.song-context-menu`、`TrayMenu` | `#FFFFFF` + `#E2E8EC` 描边 | `#242424` + `#383838` 描边 | **强制实底不透明**，严禁玻璃叠玻璃干扰文字阅读 |

### 2.2 材质与对比度铁律

1. **透明度只用于背景色**：禁止降低承载文字、图标、按钮或封面的容器 `opacity`（禁用态除外）。
2. **WCAG 2.1 底线**：正文 `≥ 4.5:1`；次要文本、控件边框、开关轨道、焦点环 `≥ 3.0:1`。
3. **悬停态统一（`--hover-surface`）**：`dark` / `glass` 统一为 `rgba(255, 255, 255, 0.08)`（禁止绿色悬停）；`light` 为中性浅灰；`glass-light` 为 `rgba(21, 29, 34, 0.07)`（PR-A 已修复 `style.css` 对 `glass-light` 的错覆写）。
4. **克制强调色（`≤ 5%` 视口面积）**：95% 以上保持中性灰阶；强调色仅用于主播控钮/状态环、进度与音量已填充轨、当前播放行标记、侧栏活跃指示、键盘焦点环及主确认按钮。
5. **液态玻璃边界**：沿用 [liquid-glass.md](liquid-glass.md)（默认关闭、保留 `--opaque-side` 语义、禁止玻璃层无限旋转动画、严禁玻璃叠玻璃）。

---

## 3. Design Token 与样式架构

### 3.1 单一 Token 来源（`frontend/src/styles/tokens.css`）

清除 `style.css` 中历史多代重复的 `:root` 声明，在 `tokens.css` 收口以下 7 域 Token：

1. **Surface / 文字 / 状态色**：`--surface-canvas`（别名 `--app-surface`）、`--surface-shell`（`--side`）、`--surface-dock`（`--dock`）、`--surface-elevated`（`--surface`）、`--surface-input`（`--search`）、`--surface-modal`、`--opaque-side`、`--hover-surface`、`--ink-primary`（`--ink`）、`--ink-muted`（`--muted`，浅色确保 `≥ 4.5:1`）、`--border-subtle`（`--line`）、`--state-danger`、`--state-warning`、`--state-info`。
2. **强调色映射（`data-tone`）**：支持 `green`（默认）、`blue`、`pink`、`red`。**保持原十六进制用于装饰填充（`--accent-fill`），同时为文本/细图标提供提深后的 `--accent-text`**，兼顾品牌色调与浅底 `≥ 4.5:1` 可读性：

| `data-tone` | 浅色装饰 `--accent-fill` | 浅色文本 `--accent-text` | 深色 `--accent` | 浅色柔和底 `--accent-soft` / 深色 |
| :--- | :--- | :--- | :--- | :--- |
| `green`（默认） | `#0a7c67` | `#0a7c67` | `#68c9a9` | `#e6f6f0` / `#20382f` |
| `blue` | `#3171c4` | `#2459a3` | `#9dc6f7` | `#f1f6fd` / `#283c56` |
| `pink` | `#ff69b4` | `#c23379` | `#ff8fc7` | `#ffe8f3` / `#4b263b` |
| `red` | `#c23e43` | `#b32d33` | `#ef7a7f` | `#fbe8e9` / `#452b2e` |

3. **圆角阶梯**：`--radius-xs: 4px`、`--radius-sm: 6px`、`--radius-md: 10px`、`--radius-lg: 14px`、`--radius-xl: 16px`、`--radius-pill: 9999px`。
4. **阴影阶梯**：`--shadow-none`、`--shadow-sm`、`--shadow-md`、`--shadow-lg`。
5. **Z-Index 层级（修复现状播放栏层级倒挂）**：
   `--z-base: 0` → `--z-sticky: 10`（表头）→ `--z-page-header: 20` → `--z-shell: 30`（侧栏与标题栏）→ **`--z-player: 40`**（高于页头 20 与侧栏 30）→ `--z-drawer: 50`（队列/预览条）→ `--z-modal: 60`（Dialog）→ `--z-popover: 70`（ContextMenu/Select/Popover/Tooltip）→ `--z-toast: 80`。
6. **排版与数字**：本地系统字体栈（满足严格 CSP）；播放时间、总时长、列表时长、倒计时、曲目序号强制 `font-variant-numeric: tabular-nums`。
7. **动效与减动（v2 对齐 Issue #47）**：统一 `--ease-standard: cubic-bezier(0.22, 1, 0.36, 1)`、`--dur-fast: 120ms`、`--dur-normal: 200ms`；全局 `@media (prefers-reduced-motion: reduce)` 统一归零动效变量并停用非必要位移动画。

### 3.2 CSS `@layer` 优先级与 `tw:` 共存准则

- 声明统一层序：`@layer theme, tokens, legacy, components, utilities;`（保持 `shadcn.css` `prefix(tw)` + 零 Preflight）。
- `liquid-glass.css` 与 `fullscreen-app-overlay.css` 已统一封入 `@layer legacy`（PR-A 完成），避免 unlayered 规则反超工具类。
- 消除 `style.css` 对 `[data-variant=default|secondary|outline|ghost|destructive]` 的全局强覆盖；按钮变体、悬停与聚焦态统一由 `components/ui/button.tsx` 消费语义 Token 决定。

---

## 4. 全端文字、文案与反馈规范

### 4.1 统一术语表

| 概念 | 标准全称（正文/详细状态） | 紧凑简称（窄徽章） | 避免混用 |
| :--- | :--- | :--- | :--- |
| 音乐平台 | `QQ音乐`、`网易云音乐`、`酷狗音乐`、`酷我音乐`、`哔哩哔哩` | `QQ`、`网易云`、`酷狗`、`酷我`、`B站` | `qqmusic`、`netease`、`ncm`、大小写混杂 |
| 本地音频 / CUE | `本地音乐` / `CUE 分轨` | `本地` / `CUE` | `硬盘曲库`、`cue轨道` |
| 扩展音源 | `外部扩展音源`（具体写作 `由 <扩展名> 提供`） | `扩展音源` | `第三方脚本` |
| 跨源播放标注 | `<原平台> · 由<实际平台/扩展名>提供` | `由<简称>提供` | `替补源`、`fallback` |
| 队列 vs 音源 | `播放队列`（待播序列）/ `播放源`（实际音源） | `队列` / `音源` | 把队列称作“当前歌单” |

### 4.2 状态展示与「原因优先」原则

- **播放状态副标题（原因优先）**：优先回答“为什么没在播”（音频中断 / 无可用输出设备 / 已暂停 / 正在缓冲 / 播放失败），正常播放再展示 `歌手 · <来源标注>`；「自动换源中」属中性信息态（`--state-info`），**绝不用红色错误态**。
- **「无结果」≠「失败」**：无结果采用中性两层提示（标题 + 调整建议，不标红、无重试）；只有请求失败才进错误态（`role="alert"` + 脱敏原因 + 「重试」）。
- **「无译文」≠「译文失败」**：无译文保持静默或弱提示；译文失败保持原文可读并提供「重试翻译」。
- **标题与正文不重复**：标题定性状态，正文说明原因或引导，严禁两处复读同一句话。
- **时长与关键槽位防挤压**：时长（支持 `h:mm:ss`）与倒计时设 `flex: none; white-space: nowrap; tabular-nums`，空间不足优先截断歌名/专辑名；所有状态必须配图标/字形/文字，不得仅靠颜色区分。
- **错误脱敏与截断**：UI 展示错误经统一 `formatUserError(err, fallback)` 剥离绝对路径、Token/Cookie、原始响应体与调用栈，单行 `≤ 48` 字、弹窗 `≤ 120` 字。

---

## 5. 桌面交互、键盘焦点与性能隔离规范

1. **快捷键与焦点修复**：
   - 将 `useShortcuts.ts` 的 `editingControl()` 收窄为文本输入与组合框控件（**移出普通 `button`**），Tab 聚焦普通按钮时不再暂停全局快捷键；普通按钮仅在无修饰键 `Enter/Space` 时局部放行。
   - `ShortcutSettings` 录制态捕获监听器**放行 `Tab / Shift+Tab`**，使键盘用户能移焦到“取消录制”；`Escape` 取消后焦点归还触发录制按钮。
2. **全端焦点环与 `-webkit-app-region`**：常规容器 `outline-offset: 2px`，裁剪容器统一 `.focus-ring-inset`（`-2px`）；任何打开的 `ContextMenu` / `Popover` / `Select` / `Dialog` 显式设 `-webkit-app-region: no-drag`。
3. **滚轮预览与提交**：范围控件统一接入 `wheelRange`（`80ms` 防抖提交 + `160ms` 平滑预览 + 确认/超时退出）。
4. **高频重绘隔离与虚拟滚动**：`positionMs` 与拖拽草稿严禁停留在 `App` 顶层；`@tanstack/react-virtual` 仅用于歌曲列表，固定 `61px / 70px` 行高、`overscan: 8`、`overflow-anchor: none`，跨断点同步触发 `virtualSongs.measure()`。

---

## 6. 前后端解耦架构与分阶段实施路线

### 6.1 五层单向依赖

`Views & UI Primitives` → `Feature ViewModels (ShellNavigation / SidebarNavigation / QueueVM / TrackListVM / SearchVM / TrackActionMenuVM / LyricsVM)` → `Domain Stores (PlayerStore / LibraryStore / AppearanceStore / WindowShellService / UpdatesStore / ShortcutsStore)` → `Capability & Normalization Adapter (capabilities.ts / identity.ts / platformRegistry.ts)` → `Transport & Contract (native/)`。

- `Views` / `components` 严禁直接 `import src/native/*` 或解析 `local:`/`ext:` 前缀及固定分页 `50`。
- `identity.ts` 统一产出正交的「队列选中条目（`queueSelection: { id, index } | null`）」与「实际播放音源（`sourceTrackId`）」，旧宿主（无原生字段时）自动由现有字段兼容合成：队列面板消费队列条目身份，歌曲列表/元数据/歌词/动作菜单消费实际音源身份。

### 6.2 已完成阶段与后续 4-PR 路线（对齐 Issue #47）

**已完成基座（Phase 2 + PR-A）**：
- **Phase 2（`2A`–`2F`，PR #44）**：`tokens.css` & `@layer` 基座、`PlayerStore` 高频/低频分离、`capabilities.ts` / `identity.ts` / `platformRegistry.ts`、`LibraryStore` 三通道解耦、`AppearanceStore` + `WindowShellService`、`App.tsx` / `LibraryView.tsx` 初步拆解与 4 档断点收敛。
- **PR-A（[#46](https://github.com/Miloscovo/Musxi-Player/pull/46)）**：修复 `trackActionMenuVm` 平台推断与 `libraryStore` `'playlist-open'` 锁/重扫重置；Tailwind `@source` 扫描扩容、独立 CSS 封层、`glass-light` `--hover-surface` 修复；抽离 `useQueueVm`、容器宽度感知 `trackListVm`、`AppShellContext` 与独立 `.floating-notice-layer`。

**视觉与信息架构分阶段 PR（PR-B → PR-E）**：
1. **PR-B（已合入 [#48](https://github.com/Miloscovo/Musxi-Player/pull/48)）**：主壳层与声明式两级可折叠侧边栏（引入 `ShellRoute` / `PageHeader` / `sidebarNavigation.ts`，消除 `LibraryView` 多重三元状态与 Header 耦合，更新本文至 v2 并对齐 `--ease-standard`）。
2. **PR-C（已按 #47 拆分）**：**PR-C1（[#49](https://github.com/Miloscovo/Musxi-Player/pull/49)）** 双布局播控栏（悬浮底栏 / 经典顶栏可选、彻底废除 `zoom: .82`、对齐 `15ee99b` 通知堆叠）；**PR-C2（[#50](https://github.com/Miloscovo/Musxi-Player/pull/50)）** 右侧队列抽屉（启用 `useQueueVm` 与 `@container` 容器宽度断点）。
3. **PR-D（本地已完成，待推送/开 PR）**：双模式沉浸式全屏歌词页（移除 `App.tsx` ↔ `LyricsView.tsx` 的帧级 `clipPath` 命令式耦合，严格中轴对齐，封面氛围底 + Scrim 保护）。
4. **PR-E（本地已完成，待推送/开 PR）**：分组卡片设置页（`SettingsCard`）、剩余原生控件与原语收口（`Tabs` / `Input` / `Checkbox` / `Toast` / `EmptyState` / `Skeleton`）、清理 `style.css` 阶段 1 零引用遗留死代码并补齐静态回归断言；真机 CEF CTest 与多主题多断点回归截图待环境可用后补验。

每批均需通过 `npm run typecheck`、`npm test`（含新增纯 TS Store/VM 单测）、`npm run build` 及对应 CEF 烟测验证，且全程保持向后兼容，可按单批独立回退。
