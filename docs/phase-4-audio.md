# 音频处理与输出设计

播放设置提供「响度均衡」开关，默认关闭。开启时使用当前音轨的单曲 ReplayGain 增益。FFmpeg 在打开解码源时读取增益与峰值。缺少增益则保持原响度，缺少有效峰值则只允许衰减。防削波按标签记录的峰值限制增益，重采样、混音和 EQ 后的峰值可能与标签不同。

WASAPI 提交 PCM 前按正在提交的音源应用增益，包括提前提交的下一曲。开关在下一批提交到设备的样本上生效。三段 Biquad EQ 在同一边界按声道处理。EQ 参数通过原子值交接，系数只在参数或输出格式变化时更新，处理过程零分配。旁路时沿用原 PCM 写入路径。处理过的 PCM 输出到整数端点时沿用现有抖动量化。

## WASAPI 独占模式

「设置 → 播放 → WASAPI 独占模式」默认关闭。开启后解码线程先获取音源格式，WASAPI 线程再按对应采样率协商端点 PCM。单声道设备格式不可用时可在原采样率输出立体声。不同采样率或声道布局的曲目使用原有队列过渡重新打开端点。同格式曲目继续使用已有的预解码衔接。

独占路径采用定时供数和约 100 ms 设备缓冲，复用现有 PCM 提交和排空逻辑。共享路径继续使用事件驱动。独占音量在播放器内缩放 PCM。暂停时保持端点，播完、卸载或关闭独占时释放。设备占用、权限关闭、格式拒绝或设备拔出时显示错误，用户可手动切换设备或关闭独占。开启响度均衡或调整播放器音量会改变 PCM 数值。

参考 [Microsoft WASAPI 独占模式](https://learn.microsoft.com/en-us/windows/win32/coreaudio/exclusive-mode-streams)、[定时驱动独占输出](https://learn.microsoft.com/en-us/windows/win32/coreaudio/renderexclusivetimerdriven)和 [ReplayGain 2.0 规范](https://wiki.hydrogenaudio.org/index.php?title=ReplayGain_2.0_specification)。
