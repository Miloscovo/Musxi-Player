import { useEffect, useState } from 'react';
import type { useLibrary } from '../composables/useLibrary';
import { native } from '../native/client';
import { isExternalMusicPlatform, musicPlatformName, platformNames, type AudioInfo, type BuiltinMusicPlatform } from '../native/library';
import { resolvePlaybackSourceSlot } from '../viewmodels/playbackSourceVm';
import { Button } from './ui/button';
import { Popover, PopoverTrigger, PopoverContent } from './ui/popover';

const labels = { netease: '网易云', kugou: '酷狗', qq: 'QQ', local: '本地' };

const qualityLabels: Record<string, string> = {
  '128': '标准 · 128 kbps',
  '320': '高品质 · 320 kbps',
  flac: '无损 · FLAC',
  'netease:hires': 'Hi-Res 无损',
  'netease:jyeffect': '高清环绕声',
  'kugou:high': '高品音质',
};

function formatQualityLabel(id: string): string {
  return qualityLabels[id] ?? id;
}

function formatAudioProcessing(info: AudioInfo): string {
  const parts: string[] = [];
  if (info.replayGain) parts.push('响度均衡');
  if (info.equalizerActive) parts.push('均衡器');
  return parts.length ? parts.join(' · ') : '原声直通';
}

function SignalChainCard({
  originLabel,
  actualLabel,
  borrowedTooltip,
  qualityLabel,
  queuePosition,
  audioInfo,
}: {
  originLabel: string;
  actualLabel: string;
  borrowedTooltip?: string;
  qualityLabel: string;
  queuePosition?: string;
  audioInfo?: AudioInfo | null;
}) {
  const formatText = audioInfo && audioInfo.sampleRate > 0
    ? `${Number((audioInfo.sampleRate / 1000).toFixed(1))} kHz · ${audioInfo.channels}ch`
    : '';
  return (
    <div className="playback-chain-card">
      <strong>播放链路</strong>
      <dl>
        <div><dt>原始来源</dt><dd>{originLabel}</dd></div>
        <div><dt>实际音源</dt><dd>{actualLabel}</dd></div>
        {borrowedTooltip && <div><dt>换源说明</dt><dd>{borrowedTooltip}</dd></div>}
        <div><dt>当前音质</dt><dd>{qualityLabel}</dd></div>
        {formatText && <div><dt>输出格式</dt><dd>{formatText}</dd></div>}
        {audioInfo && audioInfo.sampleRate > 0 && <div><dt>输出模式</dt><dd>{audioInfo.exclusiveMode ? 'WASAPI 独占' : 'WASAPI 共享'}</dd></div>}
        {audioInfo && <div><dt>音频处理</dt><dd>{formatAudioProcessing(audioInfo)}</dd></div>}
        {audioInfo && <div><dt>输出设备</dt><dd>{audioInfo.outputDeviceName}</dd></div>}
        {queuePosition && <div><dt>队列位置</dt><dd>{queuePosition}</dd></div>}
      </dl>
    </div>
  );
}

export default function PlaybackPlatform({ library, currentId, popoverSide = 'top', queueOpen = false }: {
  library: ReturnType<typeof useLibrary>; currentId: string; popoverSide?: 'top' | 'bottom'; queueOpen?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [audioInfo, setAudioInfo] = useState<AudioInfo | null>(null);
  useEffect(() => setOpen(false), [currentId]);
  useEffect(() => { if (queueOpen) setOpen(false); }, [queueOpen]);
  useEffect(() => {
    if (!open || !currentId) return;
    const controller = new AbortController();
    void native.library.getAudioInfo(controller.signal).then(info => {
      if (!controller.signal.aborted) setAudioInfo(info);
    }).catch(() => {
      if (!controller.signal.aborted) setAudioInfo(null);
    });
    return () => controller.abort();
  }, [open, currentId]);
  if (!currentId) return null;

  const state = library.state;
  const source = state?.now.platform;
  const sourceSlot = resolvePlaybackSourceSlot({
    trackId: currentId,
    actualPlatform: source,
    actualLabel: state?.now.platformLabel,
    isCurrent: true,
  });
  const borrowedProps = {
    'data-borrowed-source': sourceSlot.isBorrowed ? 'true' : undefined,
    title: sourceSlot.isBorrowed ? sourceSlot.borrowedTooltip : '查看播放链路',
  };

  const qualities = state?.qualities;
  const activeQuality = qualities && (!qualities.id || qualities.id === currentId)
    ? qualities.options.find(opt => opt.id === qualities.current)?.name || (qualities.current ? formatQualityLabel(qualities.current) : '')
    : '';
  const queueTotal = state?.queueSnapshot?.count ?? state?.queue?.length ?? 0;
  const queueIdx = state?.queueSelection?.index
    ?? state?.queueSnapshot?.currentIndex
    ?? (state?.queueCurrentId && state.queue ? state.queue.findIndex(item => item.id === state.queueCurrentId) : -1);
  const queuePosition = queueTotal > 0 && queueIdx >= 0 ? `第 ${queueIdx + 1} / ${queueTotal} 首` : undefined;

  if (isExternalMusicPlatform(source) || currentId.startsWith('ext:')) {
    const extName = isExternalMusicPlatform(source)
      ? musicPlatformName(source, state?.now.platformLabel)
      : '外置音源';
    return (
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <Button variant="unstyled" className="song-platform-tag playback-platform" aria-label="查看播放链路" {...borrowedProps}>
            {extName}
          </Button>
        </PopoverTrigger>
        <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu playback-chain-popover" aria-label="播放链路信息">
          <SignalChainCard
            originLabel={extName}
            actualLabel={extName}
            borrowedTooltip={sourceSlot.borrowedTooltip}
            qualityLabel={activeQuality || '由扩展决定'}
            queuePosition={queuePosition}
            audioInfo={audioInfo}
          />
        </PopoverContent>
      </Popover>
    );
  }

  const platform = source || (currentId.startsWith('local:') || currentId.startsWith('cue:') ? 'local' : currentId.startsWith('netease:') ? 'netease' : currentId.startsWith('qq:') ? 'qq' : 'kugou');
  if (platform === 'local') {
    const localLabel = currentId.startsWith('cue:') ? '本地音频（CUE 分轨）' : '本地音频';
    return (
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <Button variant="unstyled" className="song-platform-tag playback-platform local" aria-label="查看播放链路" title="查看播放链路">
            本地
          </Button>
        </PopoverTrigger>
        <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu playback-chain-popover" aria-label="播放链路信息">
          <SignalChainCard
            originLabel={localLabel}
            actualLabel="本地文件解码"
            qualityLabel="原始文件"
            queuePosition={queuePosition}
            audioInfo={audioInfo}
          />
        </PopoverContent>
      </Popover>
    );
  }

  const busy = library.pending || state?.operation.status === 'pending';
  const originPlatformLabel = currentId.startsWith('netease:')
    ? platformNames.netease
    : currentId.startsWith('qq:')
      ? platformNames.qq
      : currentId.startsWith('kugou:')
        ? platformNames.kugou
        : platformNames[platform];
  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button variant="unstyled" className={`song-platform-tag playback-platform ${platform}`} aria-label="切换播放平台" {...borrowedProps}>
          {labels[platform]}
        </Button>
      </PopoverTrigger>
      <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu playback-chain-popover" aria-label="播放平台">
        <SignalChainCard
          originLabel={originPlatformLabel}
          actualLabel={platformNames[platform]}
          borrowedTooltip={sourceSlot.borrowedTooltip}
          qualityLabel={activeQuality || '默认音质'}
          queuePosition={queuePosition}
          audioInfo={audioInfo}
        />
        <div className="playback-chain-divider" aria-hidden="true" />
        <div className="playback-chain-section-label">切换音源</div>
        {(['netease', 'kugou', 'qq'] as BuiltinMusicPlatform[]).filter(target => target === platform || state?.now.platforms?.includes(target)).map(target => {
          const connected = state?.accounts?.find(account => account.platform === target)?.connected ?? (target === 'kugou' && state?.connected);
          return <Button key={target} variant="unstyled" className="playback-chain-option" aria-pressed={platform === target} disabled={busy || !connected}
            onClick={() => { if (target !== platform) void library.setPlatform(currentId, target); setOpen(false); }}>
            <span>{platformNames[target]}{!connected && '（未登录）'}</span>
            {platform === target && <span className="playback-chain-check" aria-hidden="true">✓</span>}
          </Button>;
        })}
      </PopoverContent>
    </Popover>
  );
}
