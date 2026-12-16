# Phase 18 CEF 主窗口局部刷新与故障回退

2026-12-17，基线 `d415e98`。[Phase 17](architecture-phase17.md) 在稳定播放时测得复制与提交耗时下降，也检出过 CEF 变化矩形漏报。主窗口现已默认启用带像素检查的局部刷新，首次绘制及保护条件不满足时仍提交整帧。

## 启动与回退

完全退出播放器后再启动，已有进程不会动态切换绘制策略。

| 启动参数 | 主窗口行为 |
| --- | --- |
| 无相关参数 | 默认启用局部刷新 |
| `--cef-partial-paint` | 兼容旧启动命令，效果与默认启动一致 |
| `--cef-full-paint` | 强制整帧，同时提供两个参数时优先 |

选项不写入配置。预览和更新夹具不启用局部刷新。普通窗口不启用逐帧校验日志或性能采集。添加 `--cef-full-paint` 并重启即可回退，移除后重启恢复默认策略，无需改动用户档案。歌词、覆盖层、弹窗及音频路径保持原行为。

## 失败处理

- 尺寸、DPI、显示配置或窗口显隐变化后，下一次有效提交先恢复完整画面。变化矩形外不一致时仅对该帧使用整帧。
- 局部提交失败时立即丢弃失败的绘图表面，使用本次回调仍然有效的完整 BGRA 帧重试。整帧也失败时继续走原宿主恢复流程。
- 第一次局部提交失败后，该主窗口在本进程内停止局部提交，包括清空并重建设备之后。冒烟模式同时报告失败，避免自动回退掩盖回归。
- [窗口合成测试](../tests/window-composition.cpp) 使用测试专用入口替换为 1×1 表面，触发真实的越界 BeginDraw 失败。断言当帧整帧复制、提交量和缓存内容，随后验证连续刷新和设备重建都不再尝试局部绘制。该入口不编入宿主。

## 复验

在配置好的 Windows x64 Release 构建下执行。第一轮同时传入两个参数，确认强制整帧优先。第二轮不传绘制策略参数，在默认路径上检查局部上传并逐帧校验。只需采样默认路径时使用 `-PaintMetrics`。

```powershell
./tests/desktop-resources.ps1 -PartialPaint -ForceFullPaint -Runs 1 > build/full.jsonl
./tests/desktop-resources.ps1 -VerifyPaint -Runs 1 > build/partial.jsonl
python tests/desktop-resources.py build/full.jsonl
python tests/desktop-resources.py build/partial.jsonl
```

## 首批结果

Windows x64 Release 构建通过。窗口合成含故障注入、窗口动画、帧率、覆盖层像素各连续通过三轮。最终宿主构建后，window-composition、cef-desktop-smoke、cef-test-app-smoke 均通过，离线汇总器四项测试通过。

隔离资源夹具两轮均为 16 次回调/秒。7.5 秒前台播放窗口中，强制整帧轮的 120 帧均使用整帧，上传 79.80 MiB/s。逐帧验证轮的 120 帧均使用局部绘制，上传 2.75 MiB/s，缓存校验通过。本机报告在 `build/architecture/phase18/`。这两轮验证路径选择，不用于推断长期 CPU 收益。

## 持续回归与上线决策

[原生窗口测试](../tests/window-composition.cpp) 在同一窗口依次使用 96、120、144、192、144、120、96 DPI 对应的物理缓冲区尺寸，模拟 100%、125%、150%、200% 缩放往返。每段更新 128 次带预乘透明度的小矩形，在中点释放并重建设备。每轮共 896 帧，其中尺寸切换或重建后的首帧共 14 帧要求整帧，另 882 帧要求局部上传。逐帧核对完整 CPU 缓存、上传字节数与矩形边缘透明度。该测试覆盖尺寸计算和重建后的首次提交，不改变系统 DPI。

新增 `cef-partial-paint-smoke`，用真实 CEF 主窗口运行[透明度交互测试](../frontend/src/native/smoke.ts)。浅色、深色透明主题各执行 5 轮 0、25、50、75、100、75、50、25 共 80 次滑杆设值，检查背景、标题栏和控件透明度，同时覆盖交互缩放、紧凑模式切换等原有场景。校验模式将每帧 CPU 缓存与 CEF 原始像素比较，要求主窗口实际完成过局部上传。测试只使用测试档案，不在普通启动时运行。

```powershell
ctest --test-dir build/cef-msvc -C Release -R '^(window-composition|cef-desktop-smoke|cef-test-app-smoke|cef-partial-paint-smoke)$' --no-tests=error --output-on-failure
```

最终 Release 构建与前端类型检查、生产构建通过。前端 175 项单测、离线汇总器 4 项单测通过。扩展后的窗口合成、动画、帧率和覆盖层像素测试各连续通过 3 轮。最终 CTest 上述 4 项全部通过，其中局部刷新用时 59.14 秒。日志保存在本机 `build/architecture/phase18/final18.log`。

**默认启用局部刷新。** `cef-partial-paint-smoke` 不传入 `--cef-partial-paint`，只要整个校验过程没有实际完成局部上传，测试就会失败。自动化比较覆盖 CPU 像素缓存、纹理上传与页面交互，不能直接观察显示器最终输出的每一帧。

切换默认策略后重新构建 Release，窗口合成、桌面和局部刷新三项测试通过。使用 `-PaintMetrics` 采样时，前台播放窗口内 120 帧全部局部刷新，上传 2.75 MiB/s。同时指定旧局部参数和强制整帧参数时，120 帧全部整帧上传，上传 79.80 MiB/s。两轮均为每秒 16 次绘制。本机记录见 `build/architecture/phase18/default.jsonl` 与 `override.jsonl`。

## 实机验证限制

当前桌面仅有一台显示器。仍需目视检查跨不同 DPI 显示器拖动、长时间透明主题交互和真实驱动恢复时的残影与闪烁。故障注入覆盖局部绘制失败，无法替代物理设备恢复。遇到异常可使用 `--cef-full-paint` 临时回退。
