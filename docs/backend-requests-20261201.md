# 后端需求单 · 2026-12-01：待接页面配套（前端 → Codex）

> **状态：12-03 四项后端接口已补齐，当前开发源码已接入正式页面。** 下文保留需求提出时的现状；接口见末尾“交付说明”，页面和真机范围见[开发更新记录](android-development-update-20261205.md)。

读者：负责 accounts / core / playback / app 后端层的 Codex。约定同前几批：不改 `app/src/main/kotlin/tech/musxi/player/ui/`（CC 负责）。行号以 2026-12-01 工作区为准，开工前复核。用户 12-01 暂时不能连手机，本批不需要实机。

## 1 · 本地传输状态补 runId 和清除（P1）

现状（CC 已核对）：

- `core/.../localaudio/LocalAudioTransfer.kt:6` 的 `LocalAudioTransferState` 字段只有 running / kind / completedBytes / expectedBytes / completed / cancelled / error / cleanupFailed，没有运行编号，也没有清除方法。
- 导入和来源检查在 11-17 已经补了 runId、完成与清除生命周期（[目录刷新与任务生命周期](backend-local-lifecycle-20261117.md)），传输（导出音频、备份整理、恢复整理）还没补。

前端为什么需要：导出页打开时，`transfers` 里可能还留着上一次的 completed 或 error。没有 runId，界面分不清"这是我刚发起的那次"还是"上次留下的"，只能要么误报完成，要么吞掉真实错误。

需求：

1. `LocalAudioTransferState` 加 `runId`（每次 `exportAudio` / `backupOrganization` / `restoreOrganization` 开始时换新值）。
2. 加 `clearTransfer(runId)`：只清除对应 runId 的终态（completed / cancelled / error / cleanupFailed），运行中或 runId 不符时不做任何事。语义与导入、来源检查的清除一致。
3. 三个入口的 result 回调里能拿到本次 runId，或者开始时就能读到。具体形式由 Codex 按现有导入的做法定。

## 2 · 官方 App 原位重新认证返回是否已受理（P1）

现状（CC 已核对）：

- `accounts/.../AccountRepository.kt:239` 的 `reauthenticateOfficial(platform, launch)` 返回 Unit。
- 内部 `connectOfficial` 在 `begin(platform, reauthenticate)` 返回 null 时直接 return（第 245 行），不调用 launch，也没有任何回调。
- 网易云对应的 `NeteaseWebLogin.startSession(...)` 被拒绝时返回 null，前端已经提示"网易云登录正在进行，请先完成或取消"。

前端为什么需要：QQ 或酷狗点"重新登录"时，如果后端拒绝（例如同平台已有一次进行中），现在界面完全没有反应，用户会以为按钮坏了。

需求：`reauthenticateOfficial` 和 `connectOfficial` 公开入口返回是否已受理（例如 Boolean，或带原因的结果）。拒绝时不调用 launch、不改变现有账号状态，与现在一致；前端据此提示"已有一次登录正在进行"之类的话。`connect` 是否同样返回由 Codex 决定，保持两者一致更好。

## 3 · 播放状态带上本地恢复动作（P1）

现状（CC 已核对）：

- `LocalAudioFailure`、`LocalAudioImportResult`、`LocalAudioSourceCheckResult` 都有 `recoveryAction`（`core/.../localaudio/LocalAudioModels.kt` 第 54、55、172 行），DSF 等需要复制才能播放的来源会给出 `COPY_REQUIRED`。
- 但 `PlaybackState`（`playback/.../PlaybackConnection.kt:100`）只有 `localError: LocalAudioError?`，没有恢复动作。

前端为什么需要：引用方式（REFERENCE）导入的 DSF 在播放时失败，播放页只知道"读取失败"，现在显示成"云端文件可能仍在加载"，对 DSF 是误导。应该提示"这个文件需要复制到 Musxi 里才能播放"。

需求：`PlaybackState` 增加本地失败的恢复动作（字段名由 Codex 定，例如 `localRecovery: LocalAudioRecoveryAction?`），和 `localError` 一起设置、一起清除；只在本地播放失败时非空。

## 4 · 导出建议 MIME（P2，可选）

现状：`LocalAudioMetadata`（`core/.../localaudio/LocalAudioModels.kt:57`）只有 fileName，没有 MIME。导出时前端要给系统"创建文档"界面传 MIME，只能按扩展名猜。

需求（可选）：给本地条目一个建议的导出 MIME，或给 `exportAudio` 一个查询入口。没有这一项前端也能做，按扩展名推断、未知时用 `application/octet-stream`。

## 不需要改的

- 横屏、分屏、平板：盘点没有发现需要后端配合的地方。壁纸取景矩形本来就由前端按窗口比例计算（[壁纸合同](frontend-backend-contract-wallpaper.md)）。`configChanges` 不含 `smallestScreenSize`，分屏或折叠屏切换时 Activity 可能重建，这属于前端状态保存，CC 处理；锁屏歌词宿主重建后按 requestId 重新 attach 是否可靠，留待实机。
- 本地检索、筛选、规则排序、CUE 导入、格式与输出信息：接口齐全，前端直接接。

## 顺带的文档修正（CC 已改）

- `docs/feature-status.md` 原写"原位重认证新入口未接，重新登录仍先退出"：v0.3.1（ff251af）已接入有资料时的原位重新登录，已更新为准确状态。
- `docs/frontend-backend-contract-local-audio.md` 写备份格式是 v1，CUE 文档写的是 v2。CC 没有核对哪个对，请 Codex 交付时顺手确认并改正。

## 验证建议

1：两次连续导出，第二次开始后读不到第一次的终态；清除只对匹配 runId 生效。2：同平台进行中时再次调用返回未受理，且不调用 launch。3：REFERENCE DSF 播放失败时状态带 COPY_REQUIRED，换曲或成功播放后清空。JVM 测试即可。

## 交付说明

2026-12-03：保持已有未提交改动，未修改 `app/src/main/kotlin/tech/musxi/player/ui/`，未提交、推送、发布或安装到手机。

1. **传输生命周期**：`LocalAudioTransferState.runId: Long` 初始为 0，每次受理导出、备份、预览或恢复时单调增加；调用入口返回前同步替换旧状态，直接读取 `localAudio.transfers.value.runId` 即可关联本次订阅。原入口仍返回 `Job`，原 callback 签名不变。并发拒绝沿用 callback 的 `LIMIT_REACHED`，不产生新 runId、不覆盖当前任务。所有进度、终态及取消回写均核对 runId，启动前被取消也会结束 running。
2. **确认结果**：`localAudio.clearTransfer(runId)` 仅清除编号匹配且 `running == false` 的 completed／cancelled／error／cleanupFailed；清除后保留该 runId，其他字段回到默认值。错号、空闲或运行中无副作用。先保存本次编号，观察 `!running` 后处理结果，再用该编号清除；不要在重新打开页面时把旧终态当成本次结果。
3. **账号受理**：`accounts.connectOfficial(platform, launch): Boolean` 与 `reauthenticateOfficial(platform, launch): Boolean` 均同步返回是否受理。`false` 表示 begin 门禁拒绝，不调用 launch，不改变既有账号；`true` 表示已进入异步流程，创建、启动或授权后的错误仍观察账号状态。前端可以在 false 时显示登录正在进行等提示；不要把 true 当成登录成功。
4. **本地播放恢复**：`PlaybackState.localRecovery: LocalAudioRecoveryAction?` 从服务 extras 传递，嵌套 `LocalAudioFailure.recoveryAction` 为 COPY_REQUIRED 时保留；随 localError 在换曲、重新播放、成功播放、清空队列或切换平台时清除。普通本地错误不继承旧动作，未知枚举安全回退 null。前端优先按 COPY_REQUIRED 显示“这个文件需要复制到 Musxi 里才能播放”。
5. **建议 MIME（可选项已实现）**：读取 `item.metadata.suggestedExportMimeType`，传给 `LocalAudioPickers.exportAudio(item.metadata.fileName, mimeType)`；也可使用纯函数 `LocalAudioExport.suggestedMimeType(fileName)`。按原始容器扩展名集中推断，不另存提供方 MIME、不读取来源；DSF 为 audio/dsf，M4B 为 audio/mp4，MP4／MKV 仍为视频容器 MIME，未知扩展名用 application/octet-stream。它仅建议系统保存类型，导出仍写原始字节，不转码；CUE 分曲仍不可独立导出。
6. **备份格式核对**：`LocalAudioBackupCodec` 当前固定写 v2，兼容读 v1；v2 比 v1 多可选 CUE segment。两版均不含音频本体、封面资源、媒体 kind、倍速或系统授权。已修正本地合同的 v1 描述，无需迁移数据库或改变备份格式。

新增 JVM 回归覆盖连续任务编号／立即重置旧结果、错号和运行中清除、并发拒绝、成功／失败含清理失败／取消终态、启动前取消、预览及两个恢复重载；QQ／酷狗首次受理与重复拒绝；REFERENCE DSF 嵌套恢复动作至 PlaybackConnection，以及换曲／重试／成功／切换平台／清空和未知动作；导出 MIME 的原始视频容器与未知类型回退。统一验证 [scripts/verify.ps1](../scripts/verify.ps1) 已通过：`20261203T062106630Z-31488`，七模块 3,236 项 JVM 测试全部通过（零失败／错误／跳过），Lint 0 错误／165 警告，debug 主包与 androidTest 包编译成功，源码冻结核对通过。证据 `.local/artifacts/verification/20261203T062106630Z-31488/summary.json`；APK SHA-256 为 `f1c993a37f8ca803f4a6b81a5c96ac0a9e0f59f310c9416eb2e55f8ead861809`。结果回填仅更新本文和交接文档，业务源码未再修改。

本批无实机验证，不将异常注入的 JVM 用例等同于真实提供方读取或实际 DSF 解码；正式页面提示、系统保存界面和手机上的取消流程留待接入后验收。
