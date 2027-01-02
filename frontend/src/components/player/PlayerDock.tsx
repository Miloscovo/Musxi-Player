import type { ReactNode, RefObject } from 'react';
import CoverImage from '../CoverImage';
import LiquidGlassSurface from '../LiquidGlassSurface';
import PlaybackPlatform from '../PlaybackPlatform';
import PlayerActions from '../PlayerActions';
import PlayerControl from '../PlayerControl';
import QueuePanel from '../QueuePanel';
import { Button } from '../ui/button';
import { MarqueeText } from '../ui/marquee-text';
import PlayerSeekBar from './PlayerSeekBar';
import PlayerVolumeControl from './PlayerVolumeControl';
import SleepTimerButton from './SleepTimerButton';
import type { PlayerLayout } from '../../composables/playerLayout';
import type { MessageAction } from '../MessageAlerts';
import { playerStore, type PlayerMetaSnapshot } from '../../stores/playerStore';
import type { useLibrary } from '../../composables/useLibrary';
import type { useDesktopLyrics } from '../../composables/useDesktopLyrics';
import type { matchingTrack } from '../../composables/useTrackMetadata';

export interface PlayerDockProps {
  playerElement: RefObject<HTMLElement | null>;
  playerRail: RefObject<HTMLButtonElement | null>;
  shellEnabled: boolean;
  liquidGlass: boolean;
  compact: boolean;
  compactBusy: boolean;
  lyricsOpen: boolean;
  playerCollapsed: boolean;
  railLabel: string;
  loading: boolean;
  connected: boolean;
  state: PlayerMetaSnapshot | null;
  trackId: string;
  currentTrack: ReturnType<typeof matchingTrack>;
  wantsPlay: boolean;
  status: string;
  library: ReturnType<typeof useLibrary>;
  desktop: ReturnType<typeof useDesktopLyrics>;
  onSetCompact: (value: boolean) => void;
  onToggleRail: () => void;
  onToggleLyrics: () => void;
  onNotice: (notice: string | { text: string; action?: MessageAction }) => void;
  onMute: () => void;
  playerLayout?: PlayerLayout;
  queueOpen?: boolean;
  onToggleQueue?: () => void;
  children?: ReactNode;
}

export default function PlayerDock({
  playerElement,
  playerRail,
  shellEnabled,
  liquidGlass,
  compact,
  compactBusy,
  lyricsOpen,
  playerCollapsed,
  railLabel,
  loading,
  connected,
  state,
  trackId,
  currentTrack,
  wantsPlay,
  status,
  library,
  desktop,
  onSetCompact,
  onToggleRail,
  onToggleLyrics,
  onNotice,
  onMute,
  playerLayout = 'floating',
  queueOpen,
  onToggleQueue,
  children,
}: PlayerDockProps) {
  const popoverSide = playerLayout === 'topbar' ? 'bottom' : 'top';
  return <section ref={playerElement} className="player" data-player-layout={playerLayout} data-lyrics-mode={lyricsOpen && !compact || undefined} data-lyrics-collapsed={playerCollapsed || undefined} aria-label="播放器" aria-busy={loading} onClickCapture={event => {
    if (compact && (event.target as Element).closest('[aria-haspopup],.queue-control')) void onSetCompact(false);
  }}>
    {shellEnabled && <Button variant="unstyled" ref={playerRail} className="player-rail" hidden={playerCollapsed} data-state={compact ? 'collapsed' : 'expanded'} disabled={compactBusy || playerCollapsed}
      aria-label={railLabel} aria-expanded={!compact && !playerCollapsed}
      title={railLabel} onClick={onToggleRail} />}
    <div className="player-surface" data-player-layout={playerLayout}>
      {liquidGlass && <LiquidGlassSurface />}
      <div className="player-content" inert={playerCollapsed}>
        <div className="player-now-capsule">
          <PlayerSeekBar />

          <div className="player-track" inert={lyricsOpen && !compact}><Button variant="unstyled" className="lyrics-toggle" aria-expanded={lyricsOpen}
            aria-label={lyricsOpen ? '收起歌词页' : '展开歌词页'} title={lyricsOpen ? '收起歌词' : '查看歌词'} onClick={onToggleLyrics}>
            <CoverImage url={currentTrack?.cover || ''} size={300} animateLoading crossfade />
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d={lyricsOpen ? 'm6 9 6 6 6-6' : 'm6 15 6-6 6 6'} /></svg>
          </Button>
            <div className="track" key={trackId || 'empty'} data-track-animated={trackId ? 'true' : undefined}>
              <div className="playback-title">
                <MarqueeText as="h2" id="playback" text={currentTrack?.name || '尚未选择歌曲'} title={currentTrack?.name} />
                <PlaybackPlatform library={library} currentId={currentTrack ? trackId : ''} popoverSide={popoverSide} queueOpen={queueOpen} />
              </div>
              <MarqueeText as="p" text={currentTrack?.artist || status} title={currentTrack?.artist || undefined} />
            </div>
          </div>
        </div>

        {state && <PlayerActions library={library} currentId={currentTrack ? trackId : ''} onNotice={onNotice} popoverSide={popoverSide}>
          <PlayerControl variant="unstyled" aria-label="上一首" onClick={() => library.skip(-1)}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6.5 5.5v13" /><path d="M18.5 5.5v13L8 12z" /></svg></PlayerControl>
          <PlayerControl variant="unstyled" className="play-button" aria-label={wantsPlay ? '暂停' : '播放'} disabled={!connected || !state.opened} onClick={() => wantsPlay ? void playerStore.pause() : void playerStore.resume()}>
            {wantsPlay ? <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="7" y="5" width="3.5" height="14" rx="1.2" /><rect x="13.5" y="5" width="3.5" height="14" rx="1.2" /></svg> :
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z" /></svg>}
          </PlayerControl>

          <PlayerControl variant="unstyled" aria-label="下一首" onClick={() => library.skip(1)}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M17.5 5.5v13" /><path d="M5.5 5.5v13L16 12z" /></svg></PlayerControl>
        </PlayerActions>}
        <div className="player-side"><SleepTimerButton popoverSide={popoverSide} onNotice={onNotice} />{desktop.state.enabled && <PlayerControl variant="unstyled" className="desktop-lyrics-toggle" aria-label="歌词悬浮组件"
          aria-pressed={desktop.state.visible} title={desktop.state.visible ? '关闭歌词悬浮组件' : '打开歌词悬浮组件'} onClick={() => void desktop.setVisible(!desktop.state.visible)}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><rect x="2.8" y="4.5" width="18.4" height="15" rx="4" /><text x="12" y="16.1" textAnchor="middle">词</text></svg>
        </PlayerControl>}<PlayerVolumeControl onMute={onMute} />

          <QueuePanel library={library} drawerOpen={queueOpen} onToggleDrawer={onToggleQueue} popoverSide={popoverSide} onNotice={onNotice} />
        {lyricsOpen && !compact && !playerCollapsed && (
          <PlayerControl variant="unstyled" className="lyrics-dock-collapse" aria-label="收起播放栏" aria-expanded={true} title="收起播放栏" onClick={onToggleRail}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 9 6 6 6-6" /></svg>
          </PlayerControl>
        )}
        </div>
      </div>
    </div>
    {children}
  </section>;
}
