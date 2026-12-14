# Phase 14 WASAPI 共享模式设备复用

2026-12-14，基于 `06ecd69`。正式播放路径已启用默认共享流复用。计时、故障注入和原因报告只在独立基准中编译。没有改动 CEF 接口、队列结构、用户设置或缓存格式。

## 最终对照

在同一台 Windows x64 设备上以 MSVC Release 测试。按 [Phase 13](architecture-phase13.md) 的口径，从调用原生 `library.play` 计至输出时钟首次推进。对照组和复用组共用新的本地点播路径。对照组在输出层强制重新打开设备。按队尾 WAV、FLAC、MP3 循环，每轮交替两组顺序，各五轮。下表为毫秒中位数。

| 队列 | 每组样本 | 重新打开 | 复用 | 复用时首次 PCM | 复用时观察到进度 | 命中 |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 3 | 15 | 200.055 | 31.054 | 3.069 | 35.993 | 15/15 |
| 100000 | 15 | 199.084 | 32.081 | 4.876 | 36.244 | 15/15 |

合并两种队列后，时钟等待中位数从 199.282 ms 降至 31.121 ms，减少 84.4%。最长等待从 223.062 ms 降至 47.093 ms。结论限于本机正在播放时直接换歌，未测鼠标、CEF、网络或扬声器实际发声。

## 未命中定位与资源测试

最初两轮各命中 29/30，未记录失败原因。补上分类后，在十万首队列连续点播 1200 次，1131 次复用，69 次没有可用客户端。旧版 `playLocal` 先卸载再装载，后端若先处理卸载就会释放设备。保留显式卸载语义，取消符合条件的本地换歌中间卸载后，同一测试命中 1200/1200。没有把原先两次未分类记录追认为同一原因。

每 120 次切歌采集本进程的句柄数和私有字节数。下表为修正后结果，私有内存按 MiB 换算。

| 指标 | 预热后 | 采样峰值 | 第 1200 次 | 后端销毁后 |
| --- | ---: | ---: | ---: | ---: |
| 句柄 | 219 | 219 | 219 | 192 |
| 私有内存 | 44.26 | 46.73 | 46.71 | 46.58 |

最后三个播放采样点为 46.73、46.73、46.71 MiB。销毁后测试进程和十万首队列仍在。短时高频切歌不能排除长时间运行中的缓慢增长。

## 生命周期与验证

- [本地点播](../src/application/local_music.inc)先取消预加载并处理已经越过的曲目边界，确认当前为本地播放、无云端缓存、默认共享设备且仍在播放后，直接装载下一首。其余路径沿用原关闭流程。
- [输出线程](../src/audio/wasapi_player.cpp)核对默认端点，停止旧流、取消解码、重置客户端、检查剩余帧及设备时钟归零，再应用音量。新旧路径共用曲目状态初始化，丢弃旧事件、进度、切换令牌、均衡器历史和提交计数。仅保留设备、输出格式、容量及音量。显式卸载仍释放设备。
- 无客户端、指定设备、独占、已停止、端点变化、残留数据和重置错误均重新打开。真实设备测试在播放中选择另一输出端点，未更改系统默认设备。默认端点变化、设备失效、缓冲残留采用故障注入，未进行物理拔插。
- 预加载期间切到单声道样本，前 4096 个浮点样本与按输出格式独立解码的结果完全相同。另验证暂停后重开、复用后解码失败和恢复、跨来源清理缓存。此检查不能覆盖硬件内部残留。
- 回退时同时恢复 `playLocal` 的中间关闭和 `loadFile` 的无条件释放及打开，移除配套复用测试。无需迁移数据。

## 复测

沿用 Phase 13 的 FFmpeg 和音频设备测试配置，串行运行，默认设备会短暂播放合成音频。

```powershell
cmake --build build/cef-msvc --config Release --target playback-latency
ctest --test-dir build/cef-msvc -C Release -R '^audio-fixtures$' --output-on-failure
& build/cef-msvc/Release/playback-latency.exe build/cef-msvc/audio-fixtures --reuse > build/p14.json
if ($LASTEXITCODE) { throw 'Reuse experiment failed' }
python tests/playback-latency.py build/p14.json --reuse
& build/cef-msvc/Release/playback-latency.exe build/cef-msvc/audio-fixtures --soak > build/p14-soak.json
if ($LASTEXITCODE) { throw 'Switch stress test failed' }
python tests/playback-latency.py build/p14-soak.json --soak
```

基准不带参数开关时仍运行 85 条禁用复用的 Phase 13 对照记录。复用报告增加固定场景、命中标志及原因分类，资源报告仅保存计数，不保存设备标识、路径或 PCM。成功时设备耗时包括端点核对、停止、清理及重置，回退时设备耗时仅含重新打开，完整等待查看 `clockMs`。
