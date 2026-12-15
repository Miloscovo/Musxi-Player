# Phase 15 应用领域边界

2026-12-15，基于 `aa1756f`。内置音源异步点播和歌单分批加载已移入[调度模块](../src/application/request_scheduler.hpp)。原有 3 个点播和 6 个歌单全局状态由两个对象管理。可脱离全局 Application、CEF 和真实设备验证任务生命周期。

## 责任划分

| 所有者 | 负责内容 |
| --- | --- |
| AudioJob | 连接支持的点播协议、当前服务任务代次、下一次轮询时间、生成轮询及取消请求、解包结果 |
| PlaylistJob | 生成加载令牌，保存目标歌单、服务版本和轮询时间，判断回复归属与完整性 |
| [Application](../src/application/application.cpp) | 选择播放意图、结算预加载交接、串行发送请求、驱动 Windows 定时器、将结果交给播放器或回收迟到缓存 |
| [内置平台服务](../services/multi-platform.cjs) | 在新点播开始时取消旧任务，实际获取音频并保存结果供轮询领取 |

应用线程独占调度状态。轮询时间由调用者传入。任务不直接访问窗口、IPC、播放器、文件系统或全局队列。保留现有 CEF 方法、负载、播放队列身份和历史格式。

## 行为契约

- 仅采信内置服务成功回复中的布尔值 `audioJobs: true`。未协商或服务断开后沿用同步返回结果的 `audio` 协议。扩展服务的同名字段不能改变内置服务行为。
- 在处理无缝交接后读取播放代次，确保 `audio_start` 的令牌和应用记录的代次一致。新任务立即允许首次轮询，之后至少间隔 15 ms。直接点播优先，已到期的曲库任务仍可在两次点播轮询之间运行。
- 只有与活动任务匹配的终态回复才能结束该任务并停止定时器。旧任务的就绪结果仍交给应用回收缓存，迟到失败不能覆盖新选择。取消请求只发一次。
- 保留 [PR #41](https://github.com/Miloscovo/Musxi-Player/pull/41) 的扩展撤权和解码归属逻辑。后续队列条目身份、音源切换与回退不在本批范围内。

## 歌单分批加载

- `tracks_start` 每次开新令牌，即使连续打开同一歌单也不复用。首次可以立即轮询，此后 `tracks_progress` 至少间隔 200 ms，通信通道空闲且没有待处理的点播或打开请求时才派发。
- 先检查任务、令牌、服务版本和歌单 ID，再发布歌曲、账号和收藏数量。换歌单时已排队的新选择优先。旧令牌和更低版本的结果不更新当前页面。缺少必要字段、未知状态或目标歌单不匹配时终止本次加载，保留已显示的行并标记不完整。
- 接受不带歌曲的进度通知。服务版本控制轮询增量，前端分页版本仍由曲目内容决定。仅服务版本变化时，前端可继续使用已缓存的页面。
- 部分列表允许单曲点播。加载中、加载失败、带警告或因断连中止的列表不能整单播放或写入完整快照。关闭服务和退出登录时清空任务，序号保持递增。外置音源歌单仍走独立的 `tracks` 请求。

## 验证与回退

[独立状态测试](../tests/application-state.cpp)使用虚拟时间覆盖轮询边界、重复点播、迟到结果、异常令牌、同一歌单重开、版本回退、警告和断连。[接口测试](../tests/library-interface.cpp)在实际短轮询占用通信通道时发起新选择，并验证旧歌单的回复不能覆盖新选择、歌曲分页或收藏数。[接管测试](../tests/application-gapless.cpp)覆盖扩展能力隔离、撤权和无缝播放。

在配置好音频测试的 Windows Release 构建目录运行以下命令。设备测试会短暂播放合成音频。

```powershell
cmake --build build/cef-msvc --config Release --target music_application application-state library-interface application-gapless player-interface playback-history audio-application playback-latency local-music application-close application-reentrancy cef_host
ctest --test-dir build/cef-msvc -C Release --output-on-failure -R '^(application-state|library-interface|application-gapless|player-interface|audio-application|playback-history|local-music|application-close|application-reentrancy|cef-desktop-smoke|cef-test-app-smoke)$'
node --test services/multi-platform.test.cjs
npm.cmd --prefix frontend test
& build/cef-msvc/Release/playback-latency.exe build/cef-msvc/audio-fixtures > build/p15-latency.json
if ($LASTEXITCODE) { throw 'Playback benchmark failed' }
python tests/playback-latency.py build/p15-latency.json
```

2026-12-15 在 Windows x64 MSVC Release 下完成宿主构建、前端类型检查和生产构建。两组 CTest 共 12/12 通过，含 CEF 桌面和测试档案冒烟测试。服务测试 55/55、前端测试 175/175、播放基准 85 条记录通过。基准使用合成音频和模拟服务，默认关闭设备复用作为对照，不据此判断线上延迟。

点播和歌单任务可以分别回退。恢复对应的应用调度逻辑、命令适配器和测试后，移除对应的任务类。无需迁移用户数据。
