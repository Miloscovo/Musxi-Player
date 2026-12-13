# Phase 8 兼容层与运行时清点

2026-12-13，基线 [c639a37](https://github.com/Miloscovo/Musxi-Player/commit/c639a37db326854a52465822c69aaf10e8aa8ce5)。现有路径仍有调用方或承担回退职责，本轮不删除。清理前需要确认兼容期已结束，检查运行入口、脚本、测试和外部契约，记录最后可恢复提交及数据转换方式。

## 兼容项

| 项目 | 调用证据与保留理由 | 回退与后续判断 |
| --- | --- | --- |
| React 构建的 Vue 旧名称 | [CEF 构建](../src/cef/CMakeLists.txt)仍使用 MUSXI_BUILD_VUE_UI 和 vue_ui，[宿主](../src/cef/host.cpp)加载 ui-vue | 保留名称和经典 app.js。重命名需同步所有构建、升级和宿主入口 |
| 早期预览页 | [构建](../src/cef/CMakeLists.txt)将 frontend/phase2 复制到 ui，[预览测试](../CMakeLists.txt)使用 --cef-preview | 主窗口走另一目录。预览模式和对应测试仍在使用 |
| 曲库分页和播放事件 | [v1 兼容规则](architecture-phase3.md)允许缺少 trackSnapshot、revision 的宿主和客户端 | 保留 getState 与旧事件读取。前后端可分别回退，无档案转换 |
| 本地曲库 | [存储对照](architecture-phase4.md)保留 JSON v2 和内存索引 | 旧读者可读取紧凑 JSON。SQLite 仅用于测试，无数据库迁移 |
| 扩展 | [SDK v1](music-source-extension-sdk.md)与[可选声明式页面](../examples/extension-page/README.md)共存 | 保留无页面包和旧音源。撤销页面能力不改变 SDK 版本，不转移旧授权 |
| 在线服务 | [平台评估](architecture-phase7.md)保留全部提供方、旧歌曲 ID 路由及一次性创建模式 | 设置 MUSXI_EAGER_PROVIDERS=1 并重启可回退。尚无移除依据 |

## 服务文件一致性

[setup-cloud.ps1](../setup-cloud.ps1)将服务和依赖暂存到 build。此前 CEF 重新链接后会整目录复制旧快照，随后只刷新三个文件。本机快照中的 bridge.cjs 仍使用一次性创建，可能使 Phase 7 的改动在重建后失效。

- [CEF 构建](../src/cef/CMakeLists.txt)在资源更新和宿主链接后均刷新 15 个自有服务文件，覆盖主桥接、平台、歌词、配对、扩展和壁纸。Node 运行时、npm 依赖、供应商源码与 Python 环境继续通过原准备脚本更新。
- [架构检查](../scripts/test-architecture.ps1)在构建后调用[部署校验](../scripts/test-deployed-services.ps1)。也可在仓库根目录执行 `./scripts/test-deployed-services.ps1`。自定义输出用 `-Deployed` 指向实际 services 目录。逐文件比较源码和部署结果，排除测试及 Python 环境准备脚本。
- 若回退到 c639a37，先从目标版本重新执行 `./setup-cloud.ps1 -Package`，再重建 cef_host，避免旧快照覆盖服务。无用户档案变更。若需从此基线重新分发，必须保留下述三项安装清单修复，原基线不包含它们。

## 安装清单与验收

[测试安装清单](../installer/MusxiPlayerTest.iss)和[升级安装清单](../installer/MusxiPlayerUpgrade.iss)均补齐三个文件，目标为 `{app}\services`，与现有入口使用相同的覆盖规则。

- [主入口](../services/bridge.cjs)、网易云和 QQ 在加载时依赖 `playlist-read.cjs`。
- [应用](../src/application/application.cpp)单独启动 `lan-pairing-server.cjs`，该入口依赖 `lan-pairing-crypto.cjs`。只探测主入口无法发现配对文件缺失。

[安装包检查](../scripts/test-packaged-services.ps1)在解包后与架构检查共用同一校验。先核对两个清单的 Files 段是否将所有服务源码放入目标目录，再逐文件比较内容。最后用部署目录的 Node 启动两个入口。主服务收到未知命令应返回“未知操作”，配对服务收到 poll 应返回 idle。检查不使用真实账号，不开启配对监听。

本轮按两份清单分别在隔离目录模拟全新复制和覆盖旧文件。两组均通过 15 个文件的内容核对及两项 IPC 探测。逐一省略三个文件的六个反例均被拒绝。未构建或运行安装器，实际安装程序的解包、升级及卸载行为仍需在发布流程验证。

## 回归记录

2026-12-13 在 Windows x64 运行 `./scripts/test-architecture.ps1` 通过。前端测试 168 项，服务测试 151 项，Release 定向 CTest 13 项，前端类型检查、生产构建及 CEF 宿主构建通过。1 万、5 万、10 万首曲库与合成服务基准已生成，运行目录为 `build/architecture/run-7N1dsT`，本地原始报告不随源码提交。未使用真实账号或执行在线写入。

## 运行时依赖结论

- [前端清单](../frontend/package.json)的 12 项直接生产依赖均有源码引用。React 和 React DOM 提供界面入口，Radix 组件、样式工具及 Motion 用于交互，TanStack Virtual 用于歌曲列表。构建工具不作为独立桌面运行时分发。
- [服务清单](../services/package.json)的 12 项直接依赖中，Axios 和 qrcode 有直接调用，form-data 同时由 Axios 引用。其余需结合两个固定版本的供应商源码判断。express、dotenv 和 safe-decode-uri-component 在酷狗的 server.js 有引用，当前桥接直接调用模块。url 的同名引用还需区分 Node 内置模块与 npm 包。以上四项列为后续精简候选，需先验证供应商入口、干净安装、锁文件和许可证清单。
- [平台服务](music-platforms.md)依赖 Node 和 QQ 的 Python 环境。[扩展宿主](../src/cef/extension_packages.cpp)也调用 Python。CEF 和 FFmpeg 仍分别承担桌面宿主和音频解码。此次未新增、移除或升级生产依赖。
