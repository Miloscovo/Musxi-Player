# 前端持续打磨计划与接续指南（2026-12-05）

本计划承接 [前端审查交接](frontend-review-handoff-20261205.md)（基线提交 `705fe0e`），把「开源借鉴吸收、浅色底统一、『我的』重构与开源致谢、G2 连续圆角接入、全局温和克制文案润色」拆为 4 批顺序推进，并留作跨模型／跨会话接续的唯一执行单。

> **全局约束（每批必守）**：
> - 仅修改前端层（`app/src/main/kotlin/tech/musxi/player/ui/`、`app/build.gradle.kts`、`app/src/debug/`、`app/src/test/`、`THIRD_PARTY_NOTICES.md`、`docs/`），**不改后端模块**（`:core`、`:accounts`、`:playback`、`:platform-*`、`MusxiApplication.kt`）。
> - 构建与测试一律使用 **PowerShell 7 (`pwsh`)** 串行调用 `build.ps1`、`scripts/record-design-sheets.ps1`、`scripts/check-docs.ps1`，禁止并发 Gradle 任务（Windows PowerShell 5.1 会因 `[IO.Path]::GetFullPath($a, $b)` 报错）。
> - 严禁未经用户明确授权执行 `git commit`、`git push`、`adb install`。
> - 所有动效走 `Motion.kt`、触感走 `Haptics.kt`（`MotionTokensGuardTest` 硬守卫），持续动画必须受 `LocalLiveIndicators` 与 `rememberReducedMotion()` 门控。
> - 任何依赖变更必须同步更新 `THIRD_PARTY_NOTICES.md`、`app/src/main/assets/licenses/`（如有新许可正文）与 `OpenSourceNotices.kt`。

---

## 进度总览

| 批次 | 主题 | 状态 | 验证证据 |
| --- | --- | --- | --- |
| 前置 | 状态栏／灵动岛歌词后端需求单 | **已完成（后端已由 Codex 交付）** | [12-05 需求单](backend-requests-20261205.md) |
| 第 1 批 | 浅色无壁纸方案 A 统一 + 「我的」二级页重构 + 歌词实时预览 + 状态栏歌词接线 + 开源致谢 | **已完成并验收** | `build.ps1 -Test` 全过；8 张 Roborazzi 样张已目检并归档至 `.local/artifacts/batch1-me-theme-20261205/` |
| 第 2 批 | 第 1 批文案微调 + 共享相位骨架微光 + Coil/封面/圆角热路径优化 + 暂停封面呼吸与亮屏防抖 | **已完成并验收** | `build.ps1 -Test` 7 模块 **3,408 项全过**（Debug APK SHA-256 `5751a2d978575a153fe5c4184548d785fc2bd202fe0bc04f5278b5d79ce4ada2`）；`build.ps1 -ReleaseCheck` 通过 |
| 第 3 批 | 接入 `io.github.kyant0:shapes:1.2.0`（G2 连续曲率圆角）并同步玻璃折射与开源许可 | **已完成并验收** | `build.ps1 -Test` 7 模块 **3,409 项全过**（`app` 1,839，Debug APK SHA-256 `4f2d44a74728877f38cf6f55b9b7c079c52c294ed3b77d3b46794b0ff954b95b`）；`build.ps1 -ReleaseCheck` 通过；5 张 G2 圆角样张目检归档至 `.local/artifacts/batch3-g2-shapes-20261205/` |
| 第 4 批 | 全局中文文案温和克制统一润色（词表、开关短标题+副标题、报错与空态去口语化） | **已完成并验收** | `build.ps1 -Test` 7 模块 **3,409 项全过**（`app` 1,839，Debug APK SHA-256 `3a4dae16c746d21084242569408a2c47b50a4cb1bb63f8c92cc124e41d42c450`）；`build.ps1 -ReleaseCheck` 通过；4 张文案与大字号样张目检归档至 `.local/artifacts/batch4-copy-polish-20261206/` |

---

## 第 3 批执行规格：G2 连续曲率圆角（`kyant0:shapes:1.2.0`）

### 1. 兼容性与玻璃折射结论（已字节码实证）
- **为何由 `capsule:2.1.3` 切换为 `shapes:1.2.0`**：经 `javap -v` 实测，Maven Central 上 `io.github.kyant0:capsule` 全部版本（`2.1.1`/`2.1.2`/`2.1.3`）均以 **Java 21（class major version 65）** 编译，会在本项目 JDK 17 宿主单测下触发 `UnsupportedClassVersionError`。而同作者 Kyant 的后继库 `io.github.kyant0:shapes:1.2.0`（`https://github.com/Kyant0/Shapes`，Apache-2.0）编译目标为 **Java 11（class major version 55）**，且已被现有 `backdrop:2.0.0-alpha03` 传递依赖打入包内，显式声明复用零新增体积。
- **封装方式**：在 `ui/theme/ContinuousShape.kt` 定义 `ContinuousRoundedShape` 继承 `androidx.compose.foundation.shape.CornerBasedShape`，内部调用 `com.kyant.shapes.roundedRectangleOutline(..., RoundedCornerStyle.Continuous)`，无缝兼容 Material 3 `Shapes(...)` 与 `PlayerCovers.kt` 的 `Shape.radiusPx(density)`。
- **`backdrop:2.0.0-alpha03` 折射核验**：经 `javap -c` 查验 `com.kyant.backdrop.effects.LensKt.getCornerRadii` 与 `com.kyant.backdrop.highlight.HighlightStyleKt.getCornerRadii`，二者均原生支持 `androidx.compose.foundation.shape.CornerBasedShape`。因此 `GlassRenderer.kt` 的 `Shape.supportsLens()` 可安全扩展为：
  ```kotlin
  internal fun Shape.supportsLens(): Boolean =
      this is RoundedCornerShape ||
          this is AbsoluteRoundedCornerShape ||
          this is ContinuousRoundedShape
  ```
  同时继续对 `CutCornerShape`、`RectangleShape` 返回 `false`，保证 Android 13+ AGSL 折射与高光不抛异常。

### 2. 改造范围与边界
1. **`app/build.gradle.kts`**：显式声明 `implementation("io.github.kyant0:shapes:1.2.0")`。
2. **`ui/theme/ContinuousShape.kt` & `Theme.kt`**：实现 `ContinuousRoundedShape` 并将 `MusxiShapes` 的 5 档圆角（`6/10/14/20/28.dp`）全部升级为 `ContinuousRoundedShape(...)`，自动覆盖所有通过 `MaterialTheme.shapes.*` 渲染的卡片、封面、按钮、弹窗与浮层。
3. **`ui/components/GlassRenderer.kt`**：更新 `supportsLens()` 以包含 `ContinuousRoundedShape`。
4. **核心固定圆角容器与封面升级为 `ContinuousRoundedShape`**（保持常量提升，不在重组/绘制热路径重复分配）：
   - `ui/components/AnchoredMenu.kt`：`MenuSpec.Shape`（16dp）、`MenuItemShape`（10dp）
   - `ui/components/DialogOverlay.kt`：`DialogNoteShape`（13dp）、`DialogFieldShape`（16dp）、`DialogLargeButtonShape`（22dp）
   - `ui/components/Sheet.kt`：`SheetShape`（`topStart = 28.dp, topEnd = 28.dp`）
   - `ui/components/Pressable.kt`：`.clip(ContinuousRoundedShape(corner))`
   - `ui/player/PlayerCovers.kt`：展开/收起封面裁剪使用 `ContinuousRoundedShape(...)`（与 `MusxiShapes` 保持连续曲率一致）
   - `ui/player/QueuePanel.kt`、`ui/player/LyricsMatchSheet.kt`、`ui/player/LyricsBlock.kt`、`ui/library/TrackListContent.kt`、`ui/playlist/PlaylistMembershipSheet.kt`、`ui/lockscreen/LockScreenPage.kt`、`ui/account/NeteaseWebLoginSheet.kt`、`ui/localaudio/LocalAudioCueUi.kt`、`ui/localaudio/LocalAudioRoute.kt`、`ui/localaudio/LocalAudioScreens.kt` 中的静态圆角常量。
   - **刻意保留 `RoundedCornerShape`**：`ui/nav/NavStackHost.kt:133`（页面返回缩放动画逐帧过渡圆角，短暂模拟屏幕圆角，用硬件 `Outline.Rounded` 避免全屏逐帧重算贝塞尔路径）；正圆/胶囊仍保持 `CircleShape`。
5. **许可与致谢同步**：
   - `THIRD_PARTY_NOTICES.md`：在顶部与表格补充 `Shapes 1.2.0`（Kyant，Apache-2.0，复用 `app/src/main/assets/licenses/AndroidX-Apache-2.0.txt`），并顺手修正原 `Haze` / `Backdrop` 两行表格列错位。
   - `ui/me/OpenSourceNotices.kt`：新增 `id = "kyant-shapes"` 条目。
6. **单测补强**：
   - `GlassRendererTest.kt`：验证 `ContinuousRoundedShape` 的 `supportsLens()` 为 `true`、`CutCornerShape` 仍为 `false`，并校验 `MusxiShapes` 5 档均为 `ContinuousRoundedShape`。
   - `OpenSourceNoticesTest.kt`：确认新增 `kyant-shapes` 条目在 `OpenSourceCatalog` 中且许可与主页链接校验通过。

### 3. 验收步骤
1. 若 `app/build/design/` 下存在旧 PNG，先清理避免旧圆角像素基线误报。
2. `pwsh -NoProfile -File build.ps1 -Test`（7 模块全过，0 失败 / 0 错误 / 0 跳过）。
3. `pwsh -NoProfile -File scripts\record-design-sheets.ps1 tech.musxi.player.design.ThemeSheetTest tech.musxi.player.design.MeSheetTest tech.musxi.player.design.ShellMeSheetTest`，目检生成的样张 PNG，确认 G2 连续圆角过渡顺滑、无裁切或描边断裂。
4. `pwsh -NoProfile -File build.ps1 -ReleaseCheck`（Release 编译 + Lint 0 错）。
5. 回填本文件进度表并运行 `pwsh -NoProfile -File scripts\check-docs.ps1`。

---

## 第 4 批执行规格：全局温和克制中文文案润色

### 1. Musxi 安卓文案风格指南（用户已拍板）
- **气质定位**：**温和、克制、平实、说人话**——像顺手的工具在轻声说明，不口语化（「放不了」「读不出来」「没能」）、不堆工程腔（「条目」「异常码」）、不带感叹号催促或自我表扬标语。
- **结构规范**：
  1. **设置项开关标题**：控制在 **2～6 字短标题**，详细解释放入 `subtitle`（避免长句撑爆一行或大字号折行）。
  2. **术语统一词表**：
     - 在线音频统一称 **「歌曲」**，本地文件统一称 **「音频」**（或具体到「本地音频」「文件」），不再向用户露出 **「条目」**。
     - 换源入口统一称 **「切换音源」**（或保留自然短语时全端一致；优先统一为「切换音源」）。
     - 失败与不可用统一用 **「无法…」「未能…」「暂不可用」「请稍后重试」**，淘汰 **「放不了」「读不出来」「搜不了」「没能」「再试一次/再试」** 混用。
     - 空态温和中性：使用 **「暂无…」** 或平实引导，减少生硬的 **「还没有…」「先去…」**。
  3. **标点规范**：
     - 标题、开关名、按钮名、单句短提示（Toast/Notice）**不加句号**；
     - 多句说明、页脚解释（footer）使用完整中文标点并**以句号收尾**；
     - 统一使用中文书名号 `《》` 与中文引号 `「」`，中英文／数字之间保持空格一致。
  4. **诚实原则**：不夸大未验证能力；锁屏权限、Lyricon 接收端连接状态等如实说明系统前提与边界，不承诺自动生效。

### 2. 分模块替换清单（供直接按表执行）

#### A. 「我的」与本地音频（`ui/me/`、`ui/localaudio/`、`ui/shell/MeTab.kt`）
| 文件 | 现有文案 | 建议改为 | 说明 |
| --- | --- | --- | --- |
| `ui/me/MeSubPages.kt:95` | 标题 `"放不了时自动换到其他平台"`（无副标题） | 标题 `"自动切换音源"` + `subtitle = "当前平台无法播放时，自动尝试其他平台"` | 短标题 + 副标题，去口语化 |
| `ui/me/MeSubPages.kt:118` | `"锁定后打开就是这个平台，曲库左右滑直接切换搜索和我的"` | `"锁定后每次打开默认进入该平台，曲库页左右滑动将直接切换「搜索」与「我的」。"` | 平实规范、句号收尾 |
| `ui/me/MeSubPages.kt:291` | `"用文件自带的封面，视频取第一帧"` / `"不读取，只显示你手动设置的封面"` | `"优先读取文件内嵌封面，视频取首帧画面"` / `"仅显示手动设置的封面"` | 更简洁克制 |
| `ui/me/MeSubPages.kt:297` | `"为已导入的条目补取封面"` | `"为已导入音频补取封面"` | 去除「条目」 |
| `ui/localaudio/LocalArtworkFill.kt:44,75` | `"已导入的条目都有封面了"` / `"补取没能完成，请稍后重试"` / `"补到 $found 张封面，其余没能完成"` | `"已导入的本地音频均已有封面"` / `"封面补取未能完成，请稍后重试"` / `"已补取 $found 张封面，其余未能完成"` | 去除「条目」与「没能」 |
| `ui/localaudio/LocalAudioCueUi.kt:347` | `"第 2 步：请点击上方「选择 FLAC 文件」或下方条目，选择同目录对应的整轨 FLAC 文件"` | `"第 2 步：点击上方「选择 FLAC 文件」或下方列表，选择同目录对应的整轨 FLAC 文件"` | 去除「条目」 |
| `ui/localaudio/LocalAudioRoute.kt:108,778` | `"播放服务还没准备好，请稍后再试"` / `"已关联，但刷新没有完成："` | `"播放服务正在准备，请稍后重试"` / `"已关联，但刷新未能完成："` | 温和统一 |
| `ui/localaudio/LocalAudioScreens.kt:391` & `LocalAudioUi.kt:159` | `"还没有本地音频"` / `"还没有音频"` | `"暂无本地音频"` / `"暂无音频"` | 空态统一 |
| `ui/localaudio/CoverCropSheet.kt:198,199,454,465` | `"这张图片读不出来或太大，请换一张"` / `"这张图片读不出来，请换一张"` / `"图片太大，请换一张不超过 3200 万像素的"` | `"无法读取该图片或尺寸过大，请重新选择"` / `"无法读取该图片，请重新选择"` / `"图片尺寸过大，请选择不超过 3200 万像素的图片"` | 去「读不出来」 |
| `ui/shell/MeTab.kt:267` | `"${failed}缓存没能清除，剩余占用$remaining"` | `"${failed}缓存未能清除，剩余占用$remaining"` | 去「没能」 |

#### B. 播放器、歌词、换源与浮层（`ui/player/`、`ui/shell/DockNotice.kt`、`ui/MainShell.kt`）
| 文件 | 现有文案 | 建议改为 | 说明 |
| --- | --- | --- | --- |
| `ui/player/SourcePanelUi.kt:77,184,276` | `"换个音源"` / `"《${original.title}》在${platform.displayName}放不了$why"` / `"还有平台没回应，稍后可以再试一次"` | `"切换音源"` / `"《${original.title}》在${platform.displayName}暂无法播放$why"` / `"部分平台暂无响应，请稍后重试"` | 核心高频文案，去除「放不了」 |
| `ui/player/PlayerMenus.kt:359`、`ui/player/FullPlayer.kt:971`、`ui/shell/DockNotice.kt:69` | `"换个音源"` / `"其他平台可能有能播的版本"` | `"切换音源"` / `"可尝试切换至其他平台播放"` | 与换源面板保持一致 |
| `ui/player/LyricsBlock.kt:951,960-965` | `"歌词读不出来"` / `"检查一下网络，再试一次"` / `"稍等一下再试"` / `"换个时机重试，多半能读到"` / `"换一首，或者到别的平台找这首歌"` | `"无法解析当前歌词"` / `"请检查网络连接后重试"` / `"请求过于频繁，请稍后重试"` / `"歌词格式异常，请稍后重试"` / `"当前平台暂无歌词，可尝试切换音源或手动匹配"` | 去口语化、表述准确 |
| `ui/player/LyricsMatchSheet.kt:167-169,203,212` | `"请求太频繁，稍后再试"` / `"没能读取或保存匹配结果，请重试"` / `"没能完成，请重试"` / `"没有找到相关歌曲，换个关键词试试"` / `"没能取到这份歌词"` | `"请求过于频繁，请稍后重试"` / `"未能保存歌词匹配结果，请重试"` / `"操作未能完成，请重试"` / `"未找到相关歌曲，请更换关键词重试"` / `"未能获取该歌词"` | 统一错误语气 |
| `ui/player/PlayerHost.kt:243,251,497,503` | `"播放速度没能设置，请重试"` / `"已在 ${formatDuration(at)} 加书签"` / `"书签没能保存，请重试"` / `"书签没能删除，请重试"` / `"书签名称没能保存，请重试"` | `"未能设置播放速度，请重试"` / `"已在 ${formatDuration(at)} 添加书签"` / `"未能保存书签，请重试"` / `"未能删除书签，请重试"` / `"未能保存书签名称，请重试"` | 统一「未能…」 |
| `ui/player/FavoriteIntent.kt:65,93,103,104` | `"收藏同步太久，请稍后再试"` / `"没能确认收藏状态，请稍后再试"` / `"操作太频繁，请稍后再试"` / `"平台没有确认这次收藏，请稍后再试"` | `"收藏同步超时，请稍后重试"` / `"未能确认收藏状态，请稍后重试"` / `"操作过于频繁，请稍后重试"` / `"平台未确认本次收藏，请稍后重试"` | 统一简洁 |
| `ui/MainShell.kt:576,655,800,1189-1192` | `"现在不能换源，请稍后再试"` / `"设置没能保存，请稍后重试"` / `"没能加入队列，请稍后重试"` / `"网络异常，没能开始播放"` / `"请求太频繁，稍后再试"` / `"没能开始播放，请重试"` | `"当前暂无法切换音源，请稍后重试"` / `"未能保存设置，请稍后重试"` / `"未能加入播放队列，请稍后重试"` / `"网络异常，未能开始播放"` / `"请求过于频繁，请稍后重试"` / `"未能开始播放，请重试"` | 统一主壳提示 |

#### C. 曲库、歌单、搜索、账号与壁纸（`ui/library/`、`ui/playlist/`、`ui/search/`、`ui/account/`、`ui/wallpaper/`）
| 文件 | 现有文案 | 建议改为 | 说明 |
| --- | --- | --- | --- |
| `ui/library/LibraryContent.kt:426,427` | `"网络异常，没能读取歌单"` / `"这个平台还没有歌单"` | `"网络异常，未能加载歌单"` / `"该平台暂无歌单"` | 统一「未能加载」「暂无」 |
| `ui/library/TrackListContent.kt:674` | `"网络异常，没能读取曲目"` | `"网络异常，未能加载歌曲"` | 「曲目」→「歌曲」 |
| `ui/library/PlaylistSearchUi.kt:62,75-79` | `"暂时搜不了，请稍后再试"` / `"手机空间不足，没能载入全部"` / `"网络异常，没能载入全部"` / `"没能载入全部，请稍后再试"` | `"暂无法搜索，请稍后重试"` / `"存储空间不足，未能加载全部歌曲"` / `"网络异常，未能加载全部歌曲"` / `"未能加载全部歌曲，请稍后重试"` | 去「搜不了」「没能」 |
| `ui/library/RecommendationCard.kt:132,143,148-151,204` | `"刚刷新过，...秒后再试"` / `"没能开始播放，请稍后重试"` / `"网络不太稳，稍后再试"` / `"推荐没能加载"` | `"刷新过于频繁，请 ... 秒后重试"` / `"未能开始播放，请稍后重试"` / `"网络连接不稳定，请稍后重试"` / `"未能加载每日推荐"` | 统一温和语气 |
| `ui/playlist/MembershipEditor.kt:217,425,463,472,481-483` & `PlaylistMembershipSheet.kt:159-160` | `"平台不接受这个名称，请换一个"` / `"没能加入："` / `"没能移出："` / `"没能读取歌单"` / `"还没有自建歌单..."` | `"平台不支持该名称，请修改后重试"` / `"未能加入："` / `"未能移出："` / `"未能加载歌单"` / `"暂无自建歌单，可在上方新建"` 等 | 统一歌单写/读提示 |
| `ui/search/SearchViewModel.kt:192-197` | `"搜索词无效，换个关键词试试"` / `"该平台还没登录，先去「我的」连接"` / `"请求太频繁，稍等一会儿再试"` | `"搜索词无效，请更换关键词重试"` / `"该平台尚未登录，请前往「我的」连接账号"` / `"请求过于频繁，请稍后重试"` | 去生硬口语 |
| `ui/account/AccountViewModel.kt:254` & `UpdateUi.kt:150,231` | `"没能打开发起登录的应用"` / `"请求太频繁，稍后再试"` / `"更新正忙，请稍后再试"` | `"未能打开用于登录的应用"` / `"请求过于频繁，请稍后重试"` / `"更新任务进行中，请稍后重试"` | 统一账号/更新提示 |
| `ui/wallpaper/WallpaperHost.kt:438-445` | `"不支持这种图片格式，请换一张..."` / `"这张图片读不出来，请换一张"` / `"没能读取这张图片，请重新选择"` / `"壁纸没能保存，请稍后重试"` / `"还没有选择图片"` | `"暂不支持该图片格式，请选择 JPEG、PNG 或 WebP 图片"` / `"无法读取该图片，请重新选择"` / `"未能读取该图片，请重新选择"` / `"未能保存壁纸，请稍后重试"` / `"尚未选择图片"` | 与裁图页一致 |

### 3. 第 4 批需同步更新的测试清单（已预检）
执行文案替换时，以下 `app/src/test/kotlin/tech/musxi/player/ui/` 单测存在硬编码中文断言，需同步更新：
- `MainShellTest.kt`（L199, L244, L246）
- `account/AccountViewModelTest.kt`（L232）
- `library/PlaylistSearchUiTest.kt`（L63, L69）
- `library/RecommendationUiTest.kt`（L92）
- `localaudio/CoverCropSheetTest.kt`（L132, L134）
- `localaudio/LocalArtworkFillTest.kt`（L59, L130）
- `localaudio/LocalAudioScreensTest.kt`（L105）
- `me/MePageTest.kt`（L171, L209, L261）
- `player/FavoriteIntentTest.kt`（L145）
- `player/FullPlayerShortWindowTest.kt`（L154）
- `player/LyricsMatchSheetTest.kt`（L118, L129, L130）
- `player/SourcePanelTest.kt`（L90, L99, L105）& `player/SourcePanelUiTest.kt`（L59, L64, L67, L78, L84）
- `playlist/MembershipEditorTest.kt`（L170）& `playlist/PlaylistMembershipSheetTest.kt`（L63, L102）
- `search/SearchReducerTest.kt`（L134）
- `shell/DockNoticeTest.kt`（L91）& `shell/MeTabTest.kt`（L259, L322, L329, L336）

### 4. 第 4 批验收步骤
1. 按 A → B → C 顺序修改文案及对应单测（顺手扫一遍 `app/src/debug/kotlin/tech/musxi/player/ui/design/` 样张是否含旧文案）。
2. `pwsh -NoProfile -File build.ps1 -Test`（7 模块全过）。
3. `pwsh -NoProfile -File build.ps1 -ReleaseCheck`（Release 编译 + Lint 0 错）。
4. 若「我的」或播放器样张文案有视觉可见变化，重录相关 Roborazzi 样张并目检防折行溢出（尤其 `w360dp` 与 `fontScale = 1.5f`）。
5. 回填本文件进度表并运行 `pwsh -NoProfile -File scripts\check-docs.ps1`。
