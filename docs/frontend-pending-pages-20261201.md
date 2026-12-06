# 待接页面接口盘点（2026-12-01）

状态：2026-12-01 盘点，Sonnet 子代理只读核对、CC 抽查（`search`、`sortFolder`、`exportAudio`、`inspectFormat` 的签名，`LocalAudioTransferState` 的字段，`reauthenticateOfficial` 的拒绝路径）。用途：前端接入这些能力前先读本文，确定该调哪个入口、要守哪些规则；接入时仍以对应合同和源码为准，行号是 12-01 的值。计划和进度见[前端优化路线图](frontend-roadmap-20261201.md)第四节；后端缺口已写进[12-01 需求单](backend-requests-20261201.md)。

文件路径缩写：Repo 指 `app/src/main/kotlin/tech/musxi/player/localaudio/AppLocalAudioRepository.kt`；`core/...` 指 `core/src/main/kotlin/tech/musxi/core/...`；`ui/` 指 `app/src/main/kotlin/tech/musxi/player/ui/`。

先说结论：
- **原位重认证的主体已经接进正式界面**（HEAD ff251af，2026-11-27 v0.3.1 提交）。`docs/feature-status.md` 原写的“未接”已过时，CC 12-01 已更正。
- 其余五项在 `ui/` 里都查不到调用。
- 横屏和分屏没找到必须由后端配合的改动。

下文行号除特别注明外，都是 `app/src/main/kotlin/tech/musxi/player/localaudio/AppLocalAudioRepository.kt`（简称 Repo）里的位置。实例都从 `MusxiApplication.localAudio` 获取（`MusxiApplication.kt:47`）。

## 1. 本地检索、筛选与规则排序
- **合同**：`frontend-backend-contract-local-audio.md` 的“检索、筛选与分页”“整理与进度版本（2026-11-17）”“批量整理与文件夹规则排序”三节。另有 `backend-local-organization-delivery-20261109.md`。
- **入口**：
  - `search(request: LocalAudioQuery, result: (Result<LocalAudioSearchPage>)->Unit): Job`（Repo:189）
  - `clearSearch()`（Repo:231）
  - `searchState: StateFlow<LocalAudioSearchState>`，字段 loading/page/error（Repo:70）
  - `sortFolder(folderId, sort, descending=false, expectedVersion: LocalAudioVersionToken, result: (Result<LocalAudioSortResult>)->Unit)`（Repo:177）；旧的 Long 重载在 Repo:154
  - 模型都在 `core/.../LocalAudioOrganization.kt`：Query :7（字段 text/folderId/unfiledOnly/mode/availability/progress/bookmarkedOnly/sort/descending/offset/limit/expectedToken），QueryToken :41，Page :58（revision/total/offset/items/nextOffset/token），SortResult :78（folderId/members/changed）
- **接线情况**：`LocalAudioController` 接口（`ui/localaudio/LocalAudioController.kt:37-100`）没有 search、clearSearch、searchState、sortFolder。多选加入、移出、移动和来源检查已接，用的是 `LocalAudioVersionToken(organizationRevision)`（:133-142）。
- **规则**：
  - text 不超过 256 字，limit 在 1～200，offset 在 0～20000；参数越界时构造 Query 会直接抛 `IllegalArgumentException`，前端要先约束。
  - 后续页必须带上一页的 token，裸 offset 续页会得到 INVALID_TARGET。
  - 页面过期时保留已显示内容并标 STALE_STATE，不要自动反复重搜。
  - 离开页面时调用 `clearSearch()`。
  - `sortFolder` 用 LAST_PROGRESS 时必须传 `state.fullToken`；现有 `withFreshRevision`（:226）只给组织版本，需要另写辅助函数。
  - 传 MANUAL 会得到 INVALID_ORDER；人工拖动仍走 `reorder`。
- **系统能力**：不需要。
- **后端缺口**：没发现。

## 2. 本地导出与整理备份
- **合同**：本地合同的“音频导出与整理备份／恢复”一节，以及“整理与进度版本”里关于 previewOrganization expectedVersion 的说明。另有 `backend-local-transfer-delivery-20261108.md`。
- **入口**：
  - `exportAudio(audioId, target: Uri, grantedFlags: Int, result: (Result<LocalAudioExportResult>)->Unit): Job`（Repo:702）
  - `backupOrganization(target, grantedFlags, result: (Result<LocalAudioBackupResult>)->Unit)`（:752）
  - `previewOrganization(source: Uri, result: (Result<LocalAudioRestorePreview>)->Unit)`（:776）
  - `restoreOrganization(backupId, expectedVersion: LocalAudioVersionToken, result)`（:803，旧 Long 版在 :789）
  - `cancelTransfer()`（:699）
  - `transfers: StateFlow<LocalAudioTransferState>`（:66），字段 running/kind/completedBytes/expectedBytes/completed/cancelled/error/cleanupFailed（`core/.../LocalAudioTransfer.kt:6`）
  - 结果类型：RestorePreview（`LocalAudioBackup.kt:97`，含 matched/unmatched/folders/bookmarks/expectedVersion），RestoreResult（:107）
- **接线情况**：完全没接。
- **规则**：
  - 同一时间只跑一项传输，和导入互斥，冲突返回 LIMIT_REACHED。
  - 必须传系统实际返回的 flags。
  - `cleanupFailed=true` 时要提示用户到所选位置检查残留。
  - 恢复必须用预览返回的 `expectedVersion`；遇到 STALE_STATE 要重新预览。
  - 界面要写明“音频另行保存”，并显示未匹配数量。
  - CUE 分曲条目导出返回 INVALID_TARGET（Repo:709），界面应隐藏这个入口。
  - 错误文案在 `LocalAudioUi.kt:222-225` 已有。
- **系统能力**：
  - `LocalAudioPickers.exportAudio(fileName, mimeType)` :15、`exportOrganization()` :17、`restoreOrganization()` :19 已封装。
  - 目标校验在 `AndroidLocalAudioTransfers.kt:23`，要求有写授权且新文件大小为 0。
  - 但 `LocalAudioRoute.kt:281` 的 PickKind 没有导出和恢复类型，而且现有统一 launcher 只处理打开文档，要扩展。
- **后端缺口**：
  - a）`LocalAudioTransferState` 没有 runId，也没有 clear 方法。导入和来源检查在 11-17 已经补了这两样，传输没补，前端分不清上一次的完成或错误状态。
  - b）`LocalAudioMetadata` 只有 fileName，没有 MIME（`LocalAudioModels.kt:57`）。导出时前端只能按扩展名推断 MIME，可以请后端提供建议 MIME。这条是可选的。

## 3. CUE 单 FLAC 导入
- **合同**：`backend-cue-preview-20261114.md` 全文，以及 `backend-cue-import-playback-20261114.md` 的“导入入口”“身份与持久化”两节。
- **入口**：
  - `localAudio.cuePreview`（Repo:54），类型 `CuePreviewRepository`
  - `preview(cue, audioUris, bindings: Map<Int,Int>, result: (Result<CueImportPreview>)->Unit): Job`（`CuePreviewRepository.kt:33`），`cancel()` :73，`clear()` :79，`state` :23
  - `importCue(folderId, cue, audioUris, expectedPreviewRevision: Long, expectedVersion: LocalAudioVersionToken, bindings, mode=COPY, grantedFlags, result: (Result<List<LocalAudioItem>>)->Unit)`（Repo:513）；进度走 `imports`，取消用 `cancelImport()`
  - 模型在 `core/.../CuePreview.kt`：CuePreviewState :67，CueImportPreview :48（candidates/files/tracks/parseIssues/issues/canProceed），CuePreviewError :5
- **接线情况**：没接。
- **规则**：
  - 候选音频最多 100 个。
  - 改关联要带原选择重新 preview，index 不能跨 revision 复用。
  - `canProceed` 只表示可以继续，不表示已入库。
  - URI 只留在内存，不进页面状态或日志。
  - 预览被清掉或曲库变化时 importCue 返回 STALE_STATE，输入改变返回 SOURCE_CHANGED。
  - 用 REFERENCE 时音频必须有持久授权。
- **系统能力**：`LocalAudioPickers.cue()` :8（单选、临时读取）已有，音频复用 `files()`。但现在一个 PickTarget 只承载一次选择，CUE 加音频两次选择要另做。`CuePreviewError` 和 issue code 在 ui 里没有任何中文文案。
- **后端缺口**：没发现。

## 4. 格式与输出信息
- **合同**：`backend-audio-format-info-20261114.md` 全文；本地合同的“本地播放入口与状态”一节。
- **入口**：
  - `inspectFormat(audioId, result: (Result<LocalAudioFormatInfo>)->Unit): Job`（Repo:947），取消 Job 即可；字段 codec/sampleRateHz/bitsPerSample/channelCount（`LocalAudioFormatInfo.kt:4`）
  - `app.playback.audioInfo: StateFlow<PlaybackAudioInfo>`（`PlaybackConnection.kt:124`），字段 mediaId/source/decoderName/decoded/appOutput/deviceOutput；`AudioTrackFacts` 带 mode（PCM/OFFLOAD/ENCODED/TUNNELING），见 `PlaybackAudioInfo.kt:6-19`
  - 音质偏好：`accounts.setDefaultAudioQuality` / `clearPreferredQuality(platform)` / `preferredQuality(platform)`（`AccountRepository.kt:80-88`）
- **接线情况**：只接了默认音质设置（`MainShell.kt:850`）；inspectFormat 和 audioInfo 都没接。
- **规则**：
  - null 显示“未知”，不能显示 0kHz。
  - 先核对 mediaId 再展示。
  - 停止后不能显示成仍在输出。
  - `decoded` 和 `deviceOutput` 现在永远是 null。
  - `qualityName` 是平台档位标签，不是编码格式。
- **系统能力**：不需要。
- **后端缺口**：没有。只有一个限制：文件头查询只支持 FLAC 和 WAV（源码另外对 DSF 返回 "dsd"，见 `LocalAudioFormatInspector.kt:25`），MP3、AAC 来源会全部显示未知，交互设计要考虑这一点。

## 5. 账号原位重认证
- **合同**：`backend-account-reauth-web-20261124.md` 的“后续前端接线”一节。
- **入口**：
  - `accounts.reauthenticateOfficial(platform, launch: (Intent)->Unit)`（`AccountRepository.kt:239`）
  - `reauthenticateNeteaseScanner(launch)`（:283）
  - `NeteaseWebLogin.startSession(accounts, reauthenticate=true)`（`NeteaseWebLogin.kt:147`）
  - `restore` :159，`disconnect` :349，`verification: StateFlow<Map<Platform, AccountVerification>>` :62
- **已接部分**：`MainShell.kt:885-898` 的 onRelogin 在 profile 存在时，网易云打开网页重认证，QQ 和酷狗走官方 App 重认证；扫码重认证在 `MainShell.kt:1937-1943`；没有 profile 时才走 `reconnectAfterClear`（先退出再连接）。
- **未接部分**：
  - CONNECTED 和 RETRYABLE_ERROR 状态下没有“原位重新登录”入口，管理菜单只有重新验证和退出（`AccountManageDialogs.kt:66,74`），而后端允许在这两种状态下发起重认证。
  - `accounts.verification` 在 ui 里没有使用，候选失败的原因不会显示给用户。
  - REAUTH_REQUIRED 时 profile 一定非空，这一点我没有核实（推测）。
- **规则**：授权状态只看 `accounts.states`；不能改变 `disconnect` 的含义去兼容旧接线。
- **后端缺口**：`reauthenticateOfficial` 返回 Unit。`begin()` 拒绝时直接 return（`AccountRepository.kt:243-245`），QQ 和酷狗点了没反应，用户得不到任何反馈；网易云 `startSession` 拒绝时返回 null，前端已经提示。建议后端返回是否已受理。

## 6. DSF 恢复提示
- **合同**：本地合同的“DSF只读预览与本地播放边界”一节（:201-209）；`backend-dsf-enablement-20261117.md`。
- **入口**：
  - `localAudio.dsfPreview`（Repo:56）：`preview(uri, result: (Result<DsfPreviewInfo>)->Unit): Job`（`DsfPreviewRepository.kt:19`），`cancel()` :44，`clear()` :48
  - `DsfPreviewInfo` 含 sampleRateHz/channelCount/durationMs/dsdMultiplier/tags/playbackSupported（`core/.../DsfPreview.kt:9`）
  - 恢复动作 `recoveryAction = COPY_REQUIRED` 出现在 `LocalAudioFailure`、`LocalAudioImportResult`、`LocalAudioSourceCheckResult` 三处（`LocalAudioModels.kt:54,55,172`）
- **接线情况**：ui 里查不到任何 recoveryAction 或 dsfPreview。`localError()`（`LocalAudioController.kt:196`）会丢掉 recoveryAction；现在 READ_FAILED 显示成“云端文件可能仍在加载”，对 DSF 来说是误导。
- **规则**：遇到 COPY_REQUIRED 时引导用户改用复制，后端不会自动复制；`playbackSupported` 不能写死。
- **后端缺口**：`PlaybackState` 只有 `localError: LocalAudioError?`，没有恢复动作（`PlaybackConnection.kt:100`）。REFERENCE 来源的 DSF 在播放时失败，播放页拿不到 COPY_REQUIRED。

## 横屏、分屏与平板
- **证据**：
  - MainActivity 和 LockScreenLyricsActivity 的 configChanges 都是 `orientation|screenSize|screenLayout|uiMode`，都没有 screenOrientation，也没有 resizeableActivity（`AndroidManifest.xml:23-44`）。
  - 全工程没有 requestedOrientation，没有方向锁定。
  - targetSdk 36。
- **壁纸**：合同写明后端不接收屏幕尺寸，取景矩形由前端按窗口比例计算（`frontend-backend-contract-wallpaper.md:50`），前端 `ui/player/Wallpaper.kt:87-105` 已经这样实现。
- **后端影响**：没找到需要后端配合的地方。
- **推测**：configChanges 里没有 smallestScreenSize，分屏或折叠屏切换时 Activity 可能重建，这属于前端状态保存问题。锁屏宿主在重建后能否按 requestId 重新 attach（`LockScreenLyricsController.kt:145`）没有验证，建议实机看一次。

## 需求单汇总（给后端）
1. 传输状态补 runId 和 clearTransfer。
2. `reauthenticateOfficial` 返回是否已受理。
3. `PlaybackState` 补本地恢复动作。
4. 可选：导出建议 MIME。

另有两处文档要修：`feature-status.md` 的重认证状态（CC 12-01 已改）；本地合同 :126 写备份是 v1，CUE 文档写的是 v2（已请 Codex 确认）。

## 接入难度与建议顺序
| 顺序 | 能力 | 难度 | 前提 |
|---|---|---|---|
| 1 | 重认证补全（失败原因、CONNECTED 入口） | 低 | 最好先拿到需求 2 |
| 2 | 格式与输出信息 | 低 | 无 |
| 3 | 检索、筛选、规则排序 | 中 | 无 |
| 4 | DSF 恢复提示（导入和检查结果处） | 低到中 | 播放页提示要等需求 3 |
| 5 | 导出与整理备份 | 中 | 扩展 PickKind 和 CREATE_DOCUMENT；最好先拿到需求 1 |
| 6 | CUE 导入 | 高 | 两步选择、关联编辑、两套错误文案 |