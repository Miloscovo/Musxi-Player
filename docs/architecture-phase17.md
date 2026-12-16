# Phase 17 CEF 主窗口绘制基线与局部刷新实验

2026-12-15 在 `9eeb055` 建立基线，12 月 17 日在 `1a73a71` 上对照两条路径。[Phase 16](architecture-phase16.md) 发现前台播放比托盘播放占用更多 CPU。本阶段先验证主窗口每次绘制需要更新多少像素，以及整帧复制和提交的实际开销。本阶段正式版使用原有整帧路径和帧率。当前默认策略见 [Phase 18](architecture-phase18.md)，以下复验命令已适配当前版本。

## 复验

使用 Windows x64 Release 宿主、交互式桌面和默认音频设备。沿用 Phase 16 的隔离档案和静音 WAV，不开启云服务。每轮按前台暂停、前台播放、托盘播放、托盘暂停顺序运行，每段取第 2 至 9.5 秒。

```powershell
./tests/desktop-resources.ps1 -ForceFullPaint -Runs 3 > build/paint.jsonl
python tests/desktop-resources.py build/paint.jsonl
python tests/desktop-resources-test.py
```

- [采样器](../tests/desktop-resources.ps1) 在资源测试模式下附加 `--cef-paint-metrics`。仅主窗口视图的 OnPaint 计入，排除弹出层、歌词、覆盖层和无新帧的窗口重绘。计数先保存在内存，退出时写入隔离目录并归入每轮 JSONL。没有像素内容、用户路径或歌曲标识。
- [桥接](../src/cef/bridge.cpp) 将 CEF 的变化矩形传给[宿主](../src/cef/host.cpp)。每帧计算所有矩形的最小外接矩形，空列表或非法范围按整帧估计。占比按总字节加权，包含矩形之间未变化的像素。它估计单矩形刷新所需面积，不能直接换算成 CPU 收益。
- [合成表面](../src/cef/composition_surface.hpp) 记录主视图复制字节及耗时（局部模式计入范围外像素比较时间），以及成功提交的画布字节和 BeginDraw 至 Commit 的调用耗时。后者包含 Flush 和 EndDraw，反映调用线程经过的时间。上传量按提交的 BGRA 区域计算，未测总线流量或 GPU 完成时间。
- [汇总器](../tests/desktop-resources.py) 使用相同的 7.5 秒窗口。绘制频率按回调计数计算，区别于显示器刷新率。隐藏时允许零帧，前台播放没有绘制则拒绝该轮。未启用绘制采样时保留原报告格式。

## 首轮结果

三轮独立 Release 进程。下表为中位数，每段 7.5 秒。原始报告和逐轮汇总在本机 `build/architecture/phase17/paint.jsonl` 和 `summary.jsonl`。

| 场景 | 回调次数 | 外接矩形占比 | 复制 MiB/s | 上传 MiB/s | 复制 ms/s | 提交 ms/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 前台暂停 | 1 | 1.08% | 0.67 | 0.67 | 0.274 | 0.070 |
| 前台播放 | 120 | 3.44% | 79.80 | 79.80 | 27.830 | 9.319 |
| 托盘播放 | 0 | 无绘制 | 0 | 0 | 0 | 0 |
| 托盘暂停 | 0 | 无绘制 | 0 | 0 | 0 | 0 |

前台播放三轮均为 16 次/秒，外接矩形占比均为 3.44%。复制 27.820–28.544 ms/s，提交 9.155–9.364 ms/s。进程树 CPU 在单核的 13.72%–22.09% 之间波动，不宜用一次运行定性能门槛。前台暂停三轮各有 1、1、7 次绘制。托盘两种状态均未触发主视图绘制。

在这个场景中，若每帧可以只传输外接矩形，按面积估算的单向数据量约为 2.75 MiB/s。该数值未包含首帧、回退、逐行操作和提交固定成本，下面用同一版本的整帧和局部模式验证估算。

## 基线回归记录

Release 宿主构建通过。汇总器三项合成测试通过，重算 Phase 16 报告与原结果逐字节一致。overlay-pixels、window-animation、window-frame-rate、window-composition 和 cef-desktop-smoke 首次通过。窗口合成新增正常上传和尺寸不匹配时跳过上传的断言。cef-test-app-smoke 首次在快捷键录制结束时超时，未修改代码单独复跑通过，原因未确认。

## 局部刷新与保护条件

Phase 17 只在 `--test-app` 的 CEF 冒烟模式下接受 `--cef-partial-paint`。正式入口不启用实验。主窗口首次完整提交后，窗口尺寸和画布一致、无弹窗且未调整大小时，才允许使用变化区域。矩形为空、越界或覆盖整帧时走原路径。缩放、DPI 变化、紧凑动画、补边、弹窗切换、跳过提交和设备重建都会使上一帧失效。局部提交失败时丢弃该表面，用当前完整帧重试，仍失败则进入宿主原有恢复流程。

直接按变化区域更新的首次资源测试以退出码 3 结束。加入范围外比较后，独立验证轮在暂停阶段开始后 187 ms 检出一次矩形外变化，实际复制和上传均回退到 5,230,080 字节。该轮事件位于统计窗口之前。首轮未单独记录失败来源，不能仅凭退出码归因。局部模式逐帧核对矩形外的像素。此检查仍读取大部分画面，因此复制字节的降幅不等于内存访问量或 CPU 降幅。

区域内按完整 BGRA 行宽逐行复制，保持预乘透明通道。上传从源矩形左上角取数据，目标位置使用 [DirectComposition BeginDraw 返回的偏移](https://learn.microsoft.com/en-us/windows/win32/api/dcomp/nf-dcomp-idcompositionsurface-begindraw)。[窗口合成测试](../tests/window-composition.cpp) 用 WARP 纹理读回验证源行跨度、非零目标偏移、透明像素和区域外内容，另用窗口测试覆盖尺寸不一致、补边、弹窗、紧凑模式、模拟 DPI 失效、清空并重建设备，以及四个方向上的漏报变化。

## 对照方法

先用 `-VerifyPaint` 将主窗口 CPU 缓存和每次回调收到的完整像素逐字节对比。另起进程交替运行整帧和局部各三次，性能统计不混入这轮附加验证。每次运行耗时约 43 秒。

```powershell
./tests/desktop-resources.ps1 -VerifyPaint -Runs 1 > build/verify.jsonl
1..3 | ForEach-Object {
    ./tests/desktop-resources.ps1 -ForceFullPaint -Runs 1
    ./tests/desktop-resources.ps1 -PaintMetrics -Runs 1
} > build/compare.jsonl
python tests/desktop-resources.py build/compare.jsonl
```

汇总报告以 `mode` 区分路径，`partialFrames` 为使用局部复制的次数，`outsideFrames` 为范围外不一致导致回退的次数。外接矩形占比的分母始终使用完整源帧字节数。旧报告没有独立帧大小字段，使用当时的整帧复制量计算。

## 交替测量结果与决策

本机 `build/architecture/phase17/compare.jsonl` 与 `results.jsonl` 第一行为验证轮，后六行为交替测量。下表为前台播放三轮中位数，CPU 以一逻辑核为 100%。复制与提交合计按每轮求和后取中位数。

| 指标 | 整帧 | 局部 |
| --- | ---: | ---: |
| 回调次数 / 7.5 秒 | 120 | 120 |
| 外接矩形占比 | 3.44% | 3.44% |
| 复制 MiB/s | 79.80 | 2.75 |
| 上传 MiB/s | 79.80 | 2.75 |
| 比较与复制 ms/s | 28.388 | 24.791 |
| 提交 ms/s | 10.382 | 5.121 |
| 比较、复制和提交合计 ms/s | 38.815 | 30.101 |
| 宿主 CPU | 6.86% | 4.86% |
| 进程树 CPU（范围） | 13.50%（12.38–13.72） | 9.95%（7.52–12.17） |

局部播放三轮的 360 帧全部使用区域更新。六轮前台暂停各 1 帧，两种托盘状态均为 0 帧。局部复制与上传的字节数各减少约 96.6%，但包含安全检查的复制及提交时间合计只减少 8.714 ms/s（约 22.5%）。进程树 CPU 还受渲染进程和后台调度影响，不能将这组 CPU 差值全部归因于上传。该结果只覆盖单机、单曲、稳定主窗口，未测歌词持续滚动和动态壁纸。

Phase 17 当时保留实验入口，正式版继续整帧绘制。对变化矩形的直接信任已被实测否定，保护检查不能省略。启用前仍需在多屏不同 DPI 间拖动、真实显卡驱动重置和长时间透明窗口交互下检查闪烁与残影。当前回归中的表面重建和像素读回不能替代这些实机观察。当前可用 `--cef-full-paint` 回到整帧路径，无需变更用户档案、前端协议、音频或帧率策略。

## 最终回归

对照采样后将上传调用抽出用于纹理读回测试，并整理区域失效标记。最终 Release 重建通过，链接器仍有未使用的延迟加载项告警。默认整帧路径下，overlay-pixels、window-animation、window-frame-rate、window-composition、cef-desktop-smoke、cef-test-app-smoke 六项通过。两个 CEF 冒烟场景分别追加 `--cef-partial-paint --cef-verify-paint` 后均以 0 退出，覆盖透明主题及紧凑窗口等交互。离线汇总器四项测试通过，重算 Phase 16 和 Phase 17 基线输出与原文件逐字节一致。
最终构建另跑一轮资源夹具逐帧校验，前台播放采样窗口内 120 帧全部局部刷新，矩形外不一致 0 帧。此轮未计入性能对照。
