# Phase 1 应用状态拆分与分页验证

本阶段只调整 C++17 应用层和测试。CEF 命令、公开行格式、页长 50、曲目身份、用户档案格式与前端交互保持不变。构建无需新增依赖。基准定义见 [Phase 0](architecture-baseline.md)。

## 所有权与生命周期

| 实现 | 写入边界 | 使用约束 |
| --- | --- | --- |
| [LibraryCatalog](../src/application/library_catalog.hpp) | 加载、扫描完成、移除成功后统一替换曲目、目录和成员位置 | TrackView 只供同步读取，不能跨曲库替换、消息循环或异步任务持有 |
| [PlaybackQueue](../src/application/playback_queue.hpp) | 维护队列和当前位置。集中处理去重、下一首、按条件移除、解析后曲目替换 | 整体替换保留原游标，恢复历史时显式重定位。清空队列复位游标 |
| [PlaybackIntent](../src/application/playback_queue.hpp) | 直接点播覆盖待处理请求，取出或取消后清空待处理项，保留目标 ID 供异步结果核对 | 调度顺序、请求代次和音频任务仍由 Application 协调 |
| [AccountState](../src/application/account_state.hpp) | 集中维护账号公开状态与连接标记，统一校验平台和歌单就绪条件 | 凭据、登录流程和网络请求仍沿用原有服务 |

Application 持有这些实例。旧 .inc 文件通过只读引用访问当前值，写入经领域方法执行。现有全局协调逻辑、异步执行和轮询留待后续阶段。

## 读取成本

[适配器](../src/application/library_adapter.inc) 通过只读视图直接投影公开字段。全部歌曲和云端列表按原位置读取；文件夹按成员索引读取。同一首歌可以出现在多个文件夹，重复的同一文件夹 ID 仅计一次。索引在曲库发布时重建，每个有效成员关系增加一个位置和相应容器开销。内存成本随成员关系总数增加。

每次普通读取只投影当前页，仍需生成目录卡片、搜索结果、队列和历史等快照字段。播放整个歌单仍需遍历全部选中行。没有更改查找在线点播目标的算法，也未替换 JSON 存储。

## 验收与回退

- [独立模块测试](../tests/application-state.cpp) 可在无 CEF、无 FFmpeg 的 Core 构建中编译。覆盖借用原始行、目录替换与去重、队列游标、点播覆盖与取消、账号就绪。
- [适配器测试](../tests/library-interface.cpp) 增加 103 首交错归属的样例，核对嵌套目录第 2 页的顺序、总量、越界空页与路径脱敏。[本地音乐测试](../tests/local-music.cpp) 覆盖旧档案、重扫、移除与保存失败。
- [架构验证脚本](../scripts/test-architecture.ps1) 已纳入 application-state。使用启用 MUSXI_TEST_AUDIO_DEVICE 的构建时，可另外运行以下用例。音频设备用例会短暂发声。

```powershell
cmake --build build/cef-msvc --config Release --target local-music audio-application lyrics-match lyrics-online
ctest --test-dir build/cef-msvc -C Release -R '^(local-music|audio-application|lyrics-match|lyrics-online)$' --no-tests=error --output-on-failure
```

若发生目录错位、状态回归或资源问题，切回上一版应用即可。索引只驻留内存，原有 JSON 档案没有格式变更。源码回退时需配套还原适配器和测试夹具，避免混用新旧状态写入方式。

## 同机对照结果

Windows x64、MSVC Release、Node 24.20.0。使用 Phase 0 的单文件夹样例、相同公开字段和页长。基线为 run-oBRkcn，本轮为 run-vjOdxq。原生末页耗时以毫秒计，各预热一次后采样 20 次。两轮分别检查末页长度、末项 ID、总数、文件夹数量统计和私有路径脱敏。

| 曲目数 | 基线 P50 | 本轮 P50 | 本轮 P95 | 两轮返回字节数 |
| ---: | ---: | ---: | ---: | ---: |
| 10,000 | 25.86 | 0.1645 | 0.18 | 8,353 |
| 50,000 | 114.92 | 0.1657 | 0.29 | 8,459 |
| 100,000 | 198.72 | 0.1607 | 0.17 | 8,463 |

10 万首时，前两轮探索样本的末页 P50 分别为 0.33 和 0.30 毫秒。第一轮与编译重叠，两轮夹具均在读取时额外持有合成数据。最终夹具在保存前把数据移入曲库，使用同一份数据测量后续操作。控制组移除目录信息后仍校验公开行一致。

本轮 10 万首 JSON 加载 P50 为 514.54 毫秒，保存为 506.26 毫秒。在线末项点播受理 P50 为 5.23 毫秒，探索轮为 23.30 和 20.87 毫秒，Phase 0 三轮为 5.66 至 22.02 毫秒。该路径保留线性查找，不能据此断言点播改善。分页计时不包含 IPC、界面绘制、真实磁盘扫描或音频输出。多目录内存峰值、长时间播放与端到端延迟还需另测。

本轮定向验证通过 17 项 CTest，包含音频样本准备、音频设备、本地曲库、歌词、扩展、应用边界和 CEF 冒烟。application-state 另在 CEF 与 FFmpeg 均关闭的 Core 构建中通过。
