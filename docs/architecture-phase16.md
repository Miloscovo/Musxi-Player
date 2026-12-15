# Phase 16 依赖治理与运行时资源

2026-12-15，基线 `cb1ef75`。验证 [Phase 8](architecture-phase8.md) 的四项服务依赖候选，并建立离线桌面进程资源基线。

## 服务依赖边界

[酷狗桥接](../services/bridge.cjs)直接加载固定版本的 util/request 和授权模块。独立 HTTP 服务入口 server.js 使用 express、dotenv 和 safe-decode-uri-component，播放器未启动该入口。酷狗和[网易云](../services/netease.cjs)的请求工具通过 Node 内置 url 解析地址。移除这四个 npm 包后，独立运行上游 HTTP 服务需要自行准备其依赖。供应商源码保持原样。

保留的锁文件包记录与基线逐项一致。同步更新[许可证清单](../licenses/cloud-node/manifest.json)和[第三方声明](../THIRD_PARTY_NOTICES.md)，保留原许可证文本。当前清单按安装实例计数，包括不同父包下重复安装的 debug 和 ms。

## Windows x64 干净安装对照

Node 24.20.0、npm 11.19.0。在两个隔离目录复制各自的清单、锁文件以及相同的服务源码和 vendor，执行 `npm.cmd ci --ignore-scripts --no-audit --no-fund` 和 `npm.cmd test`。用 `Get-ChildItem node_modules -Recurse -File -Force | Measure-Object Length -Sum` 统计文件逻辑字节，包含隐藏文件。基线字节数与 [Phase 7](architecture-phase7.md) 一致。

| 指标 | 基线 | 精简后 |
| --- | ---: | ---: |
| 直接依赖 | 12 | 8 |
| 安装实例 | 122 | 63 |
| 文件 | 1,355 | 885 |
| 逻辑字节 | 10,981,817 | 8,536,880 |
| 服务测试通过 | 153/153 | 153/153 |

减少 2,444,937 字节（22.3%）。该结果限于全新安装的服务依赖目录。旧 CEF 输出或覆盖升级可能保留历史文件。未构建安装器，未测压缩体积、在线请求、启动耗时或常驻内存收益。

## 检查与回退

[服务准备脚本](../setup-cloud.ps1) 在暂存前运行[依赖检查](../scripts/test-service-dependencies.cjs)，跳过安装时也执行。核对实际包路径、名称、版本和锁文件，比对许可证清单的实例、来源、版本及许可证标识，并检查文本目录。两个供应商的请求工具及 180 + 15 个模块在隔离临时目录中加载，不调用在线接口。更新供应商版本时同步核对检查脚本中的目录。旧依赖树被拒绝，精简树通过。

在仓库根目录复验，首次或锁文件变动后执行完整安装。

```powershell
./setup-cloud.ps1
build/runtime/node.exe --no-global-search-paths scripts/test-service-dependencies.cjs build/services
./scripts/test-deployed-services.ps1 -Deployed build/services
```

本机完整安装后 Node 153 项和 QQ Python 8 项通过。下载 Node 许可证时连接失败，使用已安装依赖以 `-SkipInstall` 重试成功。暂存目录通过依赖检查、15 个服务文件核对、主桥接和局域网配对 IPC 探测。原始日志在本机 `build/architecture/p16-cd7e28`。

[部署校验](../scripts/test-deployed-services.ps1) 也会运行同一检查。此次 CEF 增量构建后，旧 Release 目录保留了 accepts 和 express 等包，IPC 正常但依赖检查拒绝通过。已备份本机旧目录并将干净的 build/services/node_modules 复制到空的部署位置。暂存和 Release 两处复验均通过。依赖减少后，应使用干净输出目录重建或在停止应用后备份原有依赖目录并整目录替换。覆盖复制不会清除旧文件。

回退时将服务清单、锁文件、第三方声明、许可证清单、部署校验和准备脚本一起恢复到基线，撤下新增检查，重新执行完整安装并在干净输出目录重建。无用户数据迁移。

## 桌面进程测量

在 Windows 交互式会话中使用 Release 构建、PowerShell 7.3 以上版本和 Python 3。从仓库根目录执行以下命令。运行时保持默认音频设备可用，避免操作测试窗口。

```powershell
./tests/desktop-resources.ps1 -Runs 3 > build/desktop-resources.jsonl
python tests/desktop-resources.py build/desktop-resources.jsonl
```

[采样脚本](../tests/desktop-resources.ps1) 每轮新建临时目录，复用[曲库夹具](../tests/catalog-startup.py)生成 60 秒静音 WAV 并恢复暂停位置。宿主通过 `--test-app --cef-smoke --cef-catalog-smoke=resources` 使用独立缓存和曲库，关闭云服务与更新，显示主窗口。[页面测试](../frontend/src/native/smoke.ts) 等待播放器稳定，按顺序测量前台暂停、前台播放、托盘播放、托盘暂停。每段至少 10 秒。播放进度须前进至少 9 秒，暂停偏差不超过 100 毫秒。托盘调用实际最小化命令，结束时宿主验证窗口已隐藏。仅测试模式接收时间戳，未更改正式 bridge 契约。

每约 500 毫秒采集本轮主进程和同名 CEF 后代进程。[汇总脚本](../tests/desktop-resources.py) 只取每段第 2 至 9.5 秒，避免将切换开销和后台计时器延迟计入。CPU 用进程累计 CPU 时间增量除以墙钟时间，100% 代表一个逻辑核心。相邻样本的进程集合改变时跳过该区间，报告跳过数，有效时间少于 4.5 秒则拒绝。内存为私有提交量，各采样点先按进程求和，再按时间取中位数。线程和句柄同理。

## 结果与后续判断

Release 宿主、前端类型检查和生产构建通过。前端 175 项测试通过。CTest 的 application-close、application-reentrancy、cef-app-smoke、cef-desktop-smoke、cef-test-app-smoke 全部通过。原曲库夹具使用 100 首歌曲复验串行与并行启动，两种模式均恢复当前曲目。另用合成数据验证采样汇总对进程替换和有效区间不足的处理。

三轮独立进程，12 段均为主进程和 5 个同名子进程，每段有效 6.56 至 7.07 秒，未跳过区间。下表为三轮中位数，括号内为最小值至最大值。原始采样与逐轮汇总保存在本机 `build/architecture/p16-cd7e28/final.jsonl` 和 `summary.jsonl`。

| 状态 | 进程树 CPU（单核 %） | 主进程 CPU（单核 %） | 进程树私有 MiB | 主进程私有 MiB | 总线程 | 总句柄 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 前台暂停 | 4.87（3.10–7.07） | 3.32 | 330.1（321.2–333.8） | 107.6 | 221 | 3279 |
| 前台播放 | 20.93（19.92–21.25） | 11.95 | 348.8（340.1–352.7） | 110.7 | 223 | 3293 |
| 托盘播放 | 2.43（1.55–4.53） | 2.43 | 351.7（340.1–353.1） | 110.7 | 223 | 3286 |
| 托盘暂停 | 0.48（0.22–1.33） | 0.48 | 341.2（329.9–341.6） | 111.2 | 223 | 3297 |

前台播放 CPU 高于托盘播放，两组私有内存范围重叠。优先验证主窗口绘制开销。[CEF 回调](../src/cef/bridge.cpp) 当前未使用脏矩形，[合成表面](../src/cef/composition_surface.hpp) 会复制整帧并上传画布。后续应先统计每秒绘制次数、变化区域比例、复制字节和提交耗时，再判断是否值得做局部刷新实验。实验需要验证弹窗叠加、透明度、缩放、拖动调整窗口大小和设备恢复。本阶段保留原帧率、渲染及音频策略。

该场景仅含一首本地音频，不含云服务、系统媒体集成、桌面歌词、动态壁纸和真实用户曲库。固定测试顺序下可能有初始化和缓存影响。短时数据不能判定泄漏，也不能用来推断移除 npm 包对桌面 CPU 或内存的影响。撤下测量入口时同步回退宿主、桥接、前端测量分支及测试脚本，重建 CEF 即可。
