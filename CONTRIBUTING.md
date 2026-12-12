# 参与 Musxi Player 开发

小修复可以直接提交 PR。涉及多个领域时，请先查看[架构决策](docs/architecture.md)、[实施路线](docs/architecture-roadmap.md)和已有 PR，在 Issue 里说明计划，减少重复工作。桌面端以最新 main 为基线。提交前记录测试所用的提交号，主分支变化后复核相关接口和冲突。

## 选择验证范围

项目不提供预编译 FFmpeg SDK。桌面贡献者可使用自行编译或第三方的 Windows x64 共享开发包。默认开发构建允许二进制哈希差异。提交前可运行 `./build.ps1 -Mode Validation -Test -FixtureTool <本地工具路径>`，附上所用版本、差异摘要与实际测试结果。请保留发行清单原值。仅检查构建策略可直接运行 `./tests/sdk-modes.ps1`。

| 改动 | 本地检查 | 验收重点 |
|---|---|---|
| Core、领域状态 | 见下方精简构建 | 队列、曲库、账号和任务失效，含 application-state |
| React | 在 frontend 运行 `npm ci`、`npm test`、`npm run build` | 用 `npm run dev` 的 ?demo 检查布局和交互，涉及桥接时补测真实宿主 |
| Node 服务 | 在 services 运行 `npm ci --ignore-scripts`、`npm test` | 模拟慢请求、取消、失败和乱序返回 |
| Python | Python 3.13.7 运行 `python tests/extension_packages_test.py`，QQ 测试按 [CI](.github/workflows/test.yml) 准备运行时 | 使用临时档案和模拟服务 |
| Application、CEF、音频 | 按 [README](README.md) 和 [SDK 指南](docs/ffmpeg-development.md) 配置完整构建 | 重建受影响的测试目标，验证宿主与旧接口。设备测试说明所用设备及可听输出 |

Windows x64 安装 MSVC、Windows SDK 和兼容的 CMake 后，在仓库根目录运行以下命令即可验证 Core。

```powershell
cmake -S . -B build/core -A x64 -DMUSXI_ENABLE_CEF=OFF -DMUSXI_ENABLE_FFMPEG=OFF
cmake --build build/core --config Release --parallel
ctest --test-dir build/core -C Release --output-on-failure --no-tests=error
```

CI 第一层并行运行 Core、前端、服务和 Python 检查。第二层在服务测试成功后运行模拟延迟场景，保留测量报告。第三层在具备 SDK 的 Windows 环境执行完整验证，当前由维护者手动运行。部分测试直接包含 application.cpp，只重建 cef_host 会留下旧测试程序。请列出尚未验证的项目及原因。

## 性能与架构提案

性能改动按[基线说明](docs/architecture-baseline.md)在同一台机器比较基线和候选。完整环境运行 `./scripts/test-architecture.ps1`。记录构建模式、数据规模、预热和次数、原始样本、请求数、中位数及可用的 P95。服务就绪、界面更新与实际发声分别报告。共享 CI 的绝对耗时仅供观察，行为断言失败时检查失败。

变更桥接契约、持久化、权限或跨领域状态所有权时，用架构提案模板说明问题与证据、备选方案、兼容矩阵、迁移与回退、验收标准。维护者在讨论中记录采纳、修改或暂缓的理由。采纳后更新架构决策和路线图，按可独立验证的步骤提交实现，在 PR 中链接讨论和测试记录。

## 依赖、隐私和署名

- 区分开发工具与分发依赖。新增依赖说明现有实现的缺口、体积、来源、版本和许可证，按 [AGENTS.md](AGENTS.md) 核查许可证及 NOTICE，必要时更新 THIRD_PARTY_NOTICES.md 与 licenses/。不明或受限制的许可证先提交维护者审查。
- 测试使用合成数据或隔离档案。日志、截图、报告不得包含凭据、授权链接、真实服务响应或私人路径。
- 保留原提交作者和共同作者。移植代码注明原提交及 PR，引用设计或测试思路注明提出者与链接。独立实现与引用的建议分别说明。提交归属遵循 [AGENTS.md](AGENTS.md)。
