import { useEffect, useState } from 'react';
import type { useLibrary } from '../composables/useLibrary';
import { isExternalMusicPlatform, musicPlatformName, platformNames, type BuiltinMusicPlatform } from '../native/library';
import { resolvePlaybackSourceSlot } from '../viewmodels/playbackSourceVm';
import { Button } from './ui/button';
import { Popover, PopoverTrigger, PopoverContent } from './ui/popover';

const labels = { netease: '网易云', kugou: '酷狗', qq: 'QQ', local: '本地' };
export default function PlaybackPlatform({ library, currentId, popoverSide = 'top' }: {
  library: ReturnType<typeof useLibrary>; currentId: string; popoverSide?: 'top' | 'bottom';
}) {
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [currentId]);
  if (!currentId) return null;
  const source = library.state?.now.platform;
  const sourceSlot = resolvePlaybackSourceSlot({
    trackId: currentId,
    actualPlatform: source,
    actualLabel: library.state?.now.platformLabel,
    isCurrent: true,
  });
  const borrowedProps = {
    'data-borrowed-source': sourceSlot.isBorrowed ? 'true' : undefined,
    title: sourceSlot.isBorrowed ? sourceSlot.borrowedTooltip : undefined,
  };
  if (isExternalMusicPlatform(source) || currentId.startsWith('ext:'))
    return <span className="song-platform-tag playback-platform" {...borrowedProps}>{isExternalMusicPlatform(source)
      ? musicPlatformName(source, library.state?.now.platformLabel) : '外置音源'}</span>;
  const platform = source || (currentId.startsWith('local:') || currentId.startsWith('cue:') ? 'local' : currentId.startsWith('netease:') ? 'netease' : currentId.startsWith('qq:') ? 'qq' : 'kugou');
  if (platform === 'local') return <span className="song-platform-tag playback-platform local">本地</span>;
  const busy = library.pending || library.state?.operation.status === 'pending';
  return <Popover open={open} onOpenChange={setOpen}>
    <PopoverTrigger asChild><Button variant="unstyled" className={`song-platform-tag playback-platform ${platform}`} aria-label="切换播放平台" {...borrowedProps}>{labels[platform]}</Button></PopoverTrigger>
    <PopoverContent side={popoverSide} sideOffset={16} className="player-action-menu" aria-label="播放平台">
      {(['netease', 'kugou', 'qq'] as BuiltinMusicPlatform[]).filter(target => target === platform || library.state?.now.platforms?.includes(target)).map(target => {
        const connected = library.state?.accounts?.find(account => account.platform === target)?.connected ?? (target === 'kugou' && library.state?.connected);
        return <Button key={target} variant="unstyled" aria-pressed={platform === target} disabled={busy || !connected}
          onClick={() => { if (target !== platform) void library.setPlatform(currentId, target); setOpen(false); }}>
          {platformNames[target]}{!connected && '（未登录）'}
        </Button>;
      })}
    </PopoverContent>
  </Popover>;
}
