import { useEffect, useRef, useState } from 'react';
import { native } from '../native/client';
import type { DefaultAudioQuality, PlaybackSettings as Settings } from '../native/library';
import { formatUserError } from '../lib/formatUserError';
import { Button } from './ui/button';
import { Select, type SelectOption } from './ui/select';
import { SettingsCard } from './ui/settings-card';
import { StatusBanner } from './ui/status-banner';
import { Switch } from './ui/switch';

const DEFAULT_OUTPUT_DEVICE_VALUE = '__default__';

const AUDIO_QUALITY_OPTIONS: readonly SelectOption[] = [
  { value: 'best', label: '最高可用' },
  { value: '128', label: '标准 · 128 kbps' },
  { value: '320', label: '高品质 · 320 kbps' },
  { value: 'flac', label: '无损 · FLAC' },
];

export default function PlaybackSettings() {
  const [settings, setSettings] = useState<Settings | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const mountedRef = useRef(true);
  const inflightRef = useRef(false);
  useEffect(() => {
    mountedRef.current = true;
    const controller = new AbortController();
    native.library.getPlaybackSettings(controller.signal).then(next => {
      if (!controller.signal.aborted && mountedRef.current) setSettings(next);
    }).catch(e => {
      if (!controller.signal.aborted && mountedRef.current) setError(formatUserError(e, '读取播放设置失败', 96));
    });
    return () => {
      mountedRef.current = false;
      controller.abort();
    };
  }, []);
  async function update(request: () => Promise<Settings>, fallbackError = '保存播放设置失败') {
    if (inflightRef.current) return;
    inflightRef.current = true;
    setBusy(true); setError('');
    try {
      const next = await request();
      if (mountedRef.current) setSettings(next);
    } catch (e) {
      if (mountedRef.current) setError(formatUserError(e, fallbackError, 96));
    } finally {
      inflightRef.current = false;
      if (mountedRef.current) setBusy(false);
    }
  }
  const outputDeviceOptions: SelectOption[] = settings
    ? [
      { value: DEFAULT_OUTPUT_DEVICE_VALUE, label: '系统默认' },
      ...(settings.outputDevice && !settings.devices.some(device => device.id === settings.outputDevice)
        ? [{
          value: settings.outputDevice,
          label: settings.exclusiveMode ? '已保存的设备不可用' : '已保存的设备不可用（使用系统默认）',
          disabled: true,
        }]
        : []),
      ...settings.devices.map(device => ({ value: device.id, label: device.name })),
    ]
    : [];
  return <section className="settings-content" aria-label="播放设置" aria-busy={busy || (!settings && !error)}>
    {error && <StatusBanner variant="danger" className="playback-settings-error" title={error}
      action={!settings ? <Button variant="secondary" disabled={busy} onClick={() => void update(() => native.library.getPlaybackSettings(), '读取播放设置失败')}>重试</Button> : undefined} />}
    {settings ? <>
      <SettingsCard title="音频输出">
        <div className="playback-setting">
          <label id="default-audio-quality-label" htmlFor="default-audio-quality">默认音质</label>
          <Select id="default-audio-quality" className="tw:w-full tw:max-w-[360px] tw:h-10" aria-labelledby="default-audio-quality-label" value={settings.defaultQuality} disabled={busy}
            options={AUDIO_QUALITY_OPTIONS}
            onValueChange={nextValue => {
              const defaultQuality = nextValue as DefaultAudioQuality;
              void update(() => native.library.setPlaybackSettings({ defaultQuality, outputDevice: settings.outputDevice }));
            }} />
          <p>用于新播放的在线歌曲，不可用时降级；本地歌曲使用原始音质。</p>
        </div>
        <div className="playback-setting">
          <label id="audio-output-device-label" htmlFor="audio-output-device">音频输出设备</label>
          <Select id="audio-output-device" className="tw:w-full tw:max-w-[360px] tw:h-10" aria-labelledby="audio-output-device-label"
            value={settings.outputDevice || DEFAULT_OUTPUT_DEVICE_VALUE} disabled={busy}
            options={outputDeviceOptions}
            onValueChange={nextValue => {
              const outputDevice = nextValue === DEFAULT_OUTPUT_DEVICE_VALUE ? '' : nextValue;
              void update(() => native.library.setPlaybackSettings({ defaultQuality: settings.defaultQuality, outputDevice }));
            }} />
        </div>
      </SettingsCard>
      {(settings.exclusiveMode !== undefined || settings.replayGain !== undefined) && <SettingsCard title="音频增强">
        {settings.exclusiveMode !== undefined && <div className="playback-setting">
          <div className="appearance-setting-row">
            <h3 id="exclusive-mode-label">WASAPI 独占模式</h3>
            <Switch className="appearance-switch" checked={settings.exclusiveMode} aria-labelledby="exclusive-mode-label" disabled={busy}
              onCheckedChange={next => void update(() => native.library.setExclusiveMode(next))} />
          </div>
          <p>绕过系统混音器以原采样率输出，独占期间其他应用将静音。</p>
        </div>}
        {settings.replayGain !== undefined && <div className="playback-setting">
          <div className="appearance-setting-row">
            <h3 id="replay-gain-label">响度均衡</h3>
            <Switch className="appearance-switch" checked={settings.replayGain} aria-labelledby="replay-gain-label" disabled={busy}
              onCheckedChange={next => void update(() => native.library.setReplayGain(next))} />
          </div>
          <p>读取音轨 ReplayGain 信息，平衡不同歌曲间的音量差异。</p>
        </div>}
      </SettingsCard>}
    </> : !error && <p className="playback-settings-loading">正在读取播放设置…</p>}
  </section>;
}
