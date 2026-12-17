# 后端需求单 · 2026-12-08：应用内更新通道、超时与取消安装复用（前端 → Codex）

> **状态：后端三项与前端全部接线（「接收预发布版本」开关、主动更新弹窗、无缝安装及取消续装）均已落地主工作区，待联合跑通全量测试与后续实机联调。**

读者：负责 `core` / `accounts` / `playback` / `app` 宿主层的 Codex。约定同前几批：不改 `app/src/main/kotlin/tech/musxi/player/ui/`；涉及状态字段变更时须向后兼容既有构造器与 `copy(...)`；同步更新 [更新合同](android-app-updates.md)。路径与行号以当前 `release/v0.3.2`（`7b7369e`）为基础核对，开工前请复核。本批不需要新增第三方依赖，JVM 单测与全量校验遵循 [验证工作流](validation-workflow.md)。

---

## 1 · APK 下载连接 / 读取超时放宽（P1）

### 现状
- `accounts/src/main/kotlin/tech/musxi/accounts/UpdateHttpClient.kt:15-17,37` 对所有请求共用固定超时 `connection.connectTimeout = 10_000; connection.readTimeout = 10_000`。
- `accounts/src/main/kotlin/tech/musxi/accounts/AppUpdateRepository.kt:29` 分别实例化 `checkHttp = UpdateHttpClient()` 与 `downloadHttp = UpdateHttpClient()`，目前两者超时一致。

### 前端为什么需要
`10s / 10s` 对 GitHub Release API 与小体积 `update-manifest.json`（≤ 4096 B）检查足够轻快；但几十 MB 的 APK 在国内网络或跨境 CDN（`objects.githubusercontent.com`）抖动时，`10s` 读取超时容易中途断流触发 `UpdateFailure.TIMEOUT`。

### 需求
1. `UpdateHttpClient` 支持通过构造参数传入 `connectTimeoutMs` 与 `readTimeoutMs`（默认维持 `10_000 / 10_000` 以保持检查链路轻量）。
2. `AppUpdateRepository` 中：
   - `checkHttp` 维持 `connectTimeout = 10_000`、`readTimeout = 10_000`；
   - `downloadHttp` 放宽至 `connectTimeout = 20_000`、`readTimeout = 45_000`。
3. 取消控制（`cancelled: AtomicBoolean` 与 `disconnect()`）及安全校验边界不变。

---

## 2 · 系统安装器取消后保留已校验 APK，免重复下载（P1）

### 现状
- `accounts/src/main/kotlin/tech/musxi/accounts/AppUpdateRepository.kt:229-235` 的 `onInstallResult(failure: UpdateFailure?)` 在收到系统安装回调时，无论 `failure` 是否为 `UpdateFailure.CANCELLED`，都会无条件执行 `readyFile?.delete(); readyFile = null; readyRelease = null`，并把 `download.phase` 置为 `FAILED`。
- 用户在系统安装确认弹窗误触返回或临时取消后，再想安装只能重新下载完整 APK。

### 前端为什么需要
前端已针对 `download.phase == READY && installOutcome == CANCELLED` 接入「继续安装」按钮、`安装包已校验保留，可随时继续安装` 提示文案以及设置列表副标题 `已下载 · 继续安装`；需要后端在用户取消系统安装器后保留这份已完成验证的安装包（显式点击「删除安装包」/ `cancelDownload()` 时仍按原合同清理）。

### 需求
1. 在 `AppUpdateRepository.onInstallResult(failure: UpdateFailure?)` 中，当 `failure == UpdateFailure.CANCELLED` 且 `readyFile?.isFile == true`、同时 `readyRelease?.identity == selected?.identity` 时：
   - **不要删除** `readyFile`（也不清空 `readyRelease`）；
   - 将 `download` 恢复为 `UpdateDownloadState(phase = UpdateDownloadPhase.READY, version = readyRelease!!.version, receivedBytes = readyRelease!!.manifest!!.bytes, totalBytes = readyRelease!!.manifest!!.bytes, reason = null)`；
   - 同时保留 `installOutcome = UpdateInstallOutcome.CANCELLED`，供前端据此区分「刚下好待装」与「上次取消安装、可随时继续安装」。
2. 若版本已变更（`readyRelease?.identity != selected?.identity`）或文件损坏/丢失，则按原逻辑清理并置失败。
3. **显式放弃仍删除**：用户调用 `cancelDownload()`（对应前端「删除安装包」）仍立即清理 `readyFile` 并将状态回到未下载。
4. **冷启动复用（建议一并支持）**：`AppUpdateRepository.init`（第 `57` 行）目前冷启动清空 `app-updates/` 整个目录。如保留 `verified-*.apk` 供同进程外跨次启动复用，必须做到：
   - 冷启动仍立即删除所有 `*.part` 临时文件与非最新已验证残留；
   - **绝不绕过校验**：仅当随后的 `check()` 拿回官方当前最新版本的 `manifest` 后，对留存文件重新完整执行大小、SHA-256 与 `verifyApkUpdate`（包名 / `versionCode` / 当前应用签名比对）全部通过，才可复用为 `READY`；任何一项不匹配立即删除，不暴露给未校验的 `install()`。若本轮选择暂只做热进程保留、冷启动仍清理，请在交付说明与 [更新合同](android-app-updates.md) 中明确标注范围。

---

## 3 · 正式版默认过滤 `prerelease`，并支持「接收预发布版本」偏好（P1）

### 现状
- `accounts/src/main/kotlin/tech/musxi/accounts/AppUpdateRepository.kt:82,85` 的 `start()` 与 `check()` 均固定传入 `checkInternal(includePrerelease = true, null)`，导致正式发布版也会向普通用户推送测试版（`prerelease = true`）。
- 仅历史兼容接口 `check(includePrerelease: Boolean = true, ...)` 允许外部传入布尔值，尚无持久化的更新通道偏好。

### 前端为什么需要
对标清晰稳定的更新策略：正式版默认只接收稳定正式版（`prerelease == false`），避免把仅作验证用途的预发布 tag 推给全量用户；同时保留用户按需切入测试通道的能力（前端后续在「关于」提供开关或留存入口）。

### 需求
1. **`UpdateState` 新增字段（向后兼容）**：
   - 在 `core/src/main/kotlin/tech/musxi/core/update/UpdateState.kt` 的 `UpdateState` 末尾新增带默认值字段：`val includePrerelease: Boolean = false`，确保所有现有测试与构造调用零破坏。
2. **默认 `stable` 通道 + 持久化设置**：
   - 在 `AppUpdateRepository` 使用 `SharedPreferences("release-check-v1")` 新增键 `"include-prerelease"`（默认 `false`）；
   - `start()` 定时检查与无参 `check()` 均改为读取当前持久化 `state.value.includePrerelease`（即正式版默认 `false`，过滤 `prerelease == true`）。
   - 保留旧签名 `check(includePrerelease: Boolean = ..., result: (UpdateCheckResult) -> Unit)` 兼容（未显式传参时同样默认读取当前设置，或明确文档说明兼容行为）。
3. **新增命令 `setIncludePrerelease(enabled: Boolean)`**：
   - 持久化 `"include-prerelease"` 并更新 `state.value.includePrerelease`；
   - 若内存已有 `cached` Releases 列表，可就地按新通道重算 `selected` 与 `latest`（注意若 `selected?.identity` 变化且当前正在下载或已就绪非目标版本安装包，按现有合同 `discardDownload(UpdateFailure.RELEASE_CHANGED)` 清理）。
   - 开发包（`developmentBuild == true`）下行为保持受控且不开放下载/安装。

---

## 4 · 必须保持的安全边界

- 不放宽 [更新合同](android-app-updates.md) 约定的安全边界：仍仅允许仓库官方 Release 页面与资产 URL、`OfficialUpdateSource` 白名单校验、最多 3 次官方域名重定向、清单 ≤ 4096 字节与防字段篡改、APK 大小与 SHA-256 流式校验、`PackageManager` 包名 / 签名 / 降级校验、安装前 `beforeInstall` 播放状态写盘检查点，以及 `developmentBuild` 只读保护。
- 不替换或引入未审查的第三方分发明文通道（CDN 镜像 / 远端强制更新公告不在本轮范围）。

---

## 5 · 前端先行约定（本轮已完成且可独立通过编译与单测）

前端已在不改动 `core` / `accounts` 的前提下先行完成并保留向后兼容默认值：
- `UpdateUi.kt`：`ReleaseUi.installCancelled: Boolean = false`（在 `download.phase == READY && installOutcome == CANCELLED` 时为 `true`）、`UpdateActions.onRefreshNetwork`、`shouldAutoPromptUpdate(...)`。一旦后端在第 2 项中于安装取消后恢复 `READY + installOutcome == CANCELLED`，设置页摘要自动切换为「已下载 · 继续安装」，`UpdateSheet` 自动展示「继续安装」。
- `UpdateSheet.kt`：点击「下载并安装」后停留当前页会自动衔接 `VERIFYING -> READY -> onInstall()`；Idle / 取消恢复态提供「稍后再说」关闭浮层而不忽略版本；3 个次要操作使用自适应换行布局；弹窗打开时刷新 `meteredNetwork`。
- `MainShell.kt`：正式版自动检查发现未忽略新版本且处于非阻塞前景（非全屏播放、无其他弹窗/配对/裁图/壁纸态）时，每个新版本主动弹出 `UpdateSheet` 一次（退出重进不重复轰炸，用户可点「稍后再说」或「忽略此版本」）。
- 第 3 项后端交付 `state.includePrerelease` 与 `setIncludePrerelease` 后，前端按需要决定是否在「关于」页露出通道开关。

---

## 6 · 验证与文档同步建议

1. `UpdateHttpClient` / `AppUpdateRepository` 单测补充：
   - 验证 `checkHttp`（`10s / 10s`）与 `downloadHttp`（`20s / 45s`）超时配置分离；
   - 验证 `onInstallResult(UpdateFailure.CANCELLED)` 后 `readyFile` 仍存在、`download.phase == READY`、`installOutcome == CANCELLED`，且紧接着二次调用 `install()` 无需重新下载即可重新进入系统安装；同时验证随后调用 `cancelDownload()` 仍能物理删除文件；
   - 验证正式版 `start()` / `check()` 默认忽略 `prerelease` 版本，仅当存在稳定新版本时触发 `latest.newer == true`；验证 `setIncludePrerelease(true/false)` 切换重算与旧安装包安全丢弃。
2. 同步更新 [更新合同](android-app-updates.md)（补充 `includePrerelease`、`setIncludePrerelease` 及 `CANCELLED` 后保留 `READY` 安装包的行为描述）。
3. 串行跑通 [验证工作流](validation-workflow.md)（`pwsh -NoProfile -File build.ps1 -Test`、`scripts/check-docs.ps1`；涉及开发构建核对可配合 `build.ps1 -ReleaseCheck`）。

## 后端实现记录

- 检查使用 10 秒连接／10 秒读取，下载使用 20 秒连接／45 秒读取。重定向继续使用同一路客户端的超时配置。
- 系统取消后复用同一进程内、版本仍匹配且复核通过的 APK。继续安装重做播放检查点和安装校验；显式删除立即丢弃，重启清理缓存。发布目标改变时撤销旧会话归属并清理缓存，旧回执不干扰新安装。
- 正式版默认选稳定发布，`setIncludePrerelease(Boolean)` 持久化并重选当前版本。并行检查完成时使用最新设置；兼容 API 的显式参数只筛选该次回调。

独立后端快照以 `7b7369e` 为基线，`build.ps1 -Test` 与 `scripts/verify.ps1` 各有 3,490 项通过，失败、错误和跳过均为 0。Debug Lint 0 错误、199 警告；`build.ps1 -ReleaseCheck` 0 错误、82 警告；195 份 Markdown 链接检查通过。报告见 `.local/artifacts/backend-updates-20261208/`。这轮校验使用发布版前端基线，前端并行改动与真机更新链路另验。
