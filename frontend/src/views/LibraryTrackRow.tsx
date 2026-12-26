import { useEffect, useRef, useState, type RefCallback } from 'react';
import { isExternalMusicPlatform, type Track } from '../native/library';
import { formatPlatformName, isLocalTrackId } from '../native/adapter/platformRegistry';
import type { PlayerState } from '../native/types';
import type { PlayerMetaSnapshot } from '../stores/playerStore';
import type { useLibrary } from '../composables/useLibrary';
import { isCurrentSong } from '../lib/songPlayback';
import CoverImage from '../components/CoverImage';
import PlayerControl from '../components/PlayerControl';
import { Button } from '../components/ui/button';
import { ContextMenu, ContextMenuTrigger, ContextMenuContent, ContextMenuItem } from '../components/ui/context-menu';
import { PageSongMenu } from './PageSession';
import SongMenuActions from './SongMenuActions';

const time = (ms: number) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;

export default function LibraryTrackRow({ song, index, offset, measureElement, view, isLocal, library: lib,
  playback, onResume, signIn, menuSelected, menu, closeMenu }: {
  song: Track;
  index: number;
  offset: number;
  measureElement: RefCallback<HTMLDivElement>;
  view: 'library' | 'search' | 'recent';
  isLocal: boolean;
  library: Pick<ReturnType<typeof useLibrary>, 'state' | 'error' | 'pending' | 'play' | 'queueNext' | 'favorite' | 'add'
    | 'removeLocalTrack' | 'recentRemove'>;
  playback?: PlayerMetaSnapshot | PlayerState | null;
  onResume?: () => void;
  signIn?: () => void;
  menuSelected: boolean;
  menu: (id: string) => Promise<void>;
  closeMenu: (id: string) => void;
}) {
  const { state, pending } = lib;
  const busy = pending || !!state?.busy;
  const playSource = view === 'recent' ? 'recent' : view === 'search' ? 'search' : isLocal ? 'local' : 'library';
  const songIsLocal = isLocal || (view === 'recent' && isLocalTrackId(song.id));
  const external = isExternalMusicPlatform(song.platform);
  const current = isCurrentSong(song, playback, state?.now);
  const playing = current && !!playback?.playing;
  const cannotPlay = pending || (!songIsLocal && !external && !state?.connected && !signIn);
  const [menuOpen, setMenuOpen] = useState(false);
  const closeMenuRef = useRef(closeMenu);
  closeMenuRef.current = closeMenu;
  useEffect(() => {
    const id = song.id;
    return () => { closeMenuRef.current(id); };
  }, [song.id]);
  const playSong = () => {
    if (cannotPlay) return;
    if (signIn && !external) { signIn(); return; }
    if (current) { if (!playback?.playing && !playback?.pending) onResume?.(); }
    else void lib.play(playSource, song.id);
  };
  return <ContextMenu modal={false} onOpenChange={opened => {
    setMenuOpen(opened);
    if (opened && !songIsLocal && (!signIn || external)) void menu(song.id);
    else closeMenu(song.id);
  }}>
    <ContextMenuTrigger asChild>
      <div ref={measureElement} data-index={index} aria-rowindex={index + 2} data-menu-open={menuOpen ? 'true' : undefined} className={`song track-row${current ? ' active' : ''}`} role="row"
        style={{ position: 'absolute', top: 0, left: 0, width: '100%', transform: `translateY(${offset}px)` }}
        tabIndex={0}
        onKeyDown={event => {
          if (event.target === event.currentTarget && event.key === 'Enter') {
            event.preventDefault();
            playSong();
          }
        }}
        onClick={event => {
          if (event.defaultPrevented || event.button !== 0 || event.detail > 1
            || (event.target as Element).closest('button,a,input,select,[role=menuitem]')) return;
          playSong();
        }}>
        <span className="track-index" role="cell" data-current={current || undefined} data-playing={playing || undefined}>
          <span className="track-number">{index + 1}</span>
          <PlayerControl variant="unstyled" className="track-index-play" disabled={cannotPlay} aria-label={`播放 ${song.name}`}
            onClick={event => { if (event.detail <= 1) playSong(); }}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m8 5 11 7-11 7z"/></svg>
          </PlayerControl>
          {current && <span className="track-wave" role="img" aria-label={playing ? '正在播放' : '已暂停'}><i/><i/><i/><i/></span>}
        </span>
        <CoverImage url={song.cover} size={300} animateLoading/>
        <strong className="track-name" role="cell">
          <span className="track-title" title={song.name}>{song.name}</span>
          {view === 'recent' && (songIsLocal || !song.platforms?.length) && <span className="song-platforms">
            <small className={`song-platform-tag ${isExternalMusicPlatform(song.platform) ? '' : song.platform || 'local'}`}>
              {songIsLocal ? '本地' : formatPlatformName(song.platform || 'kugou', song.platformLabel, true)}
            </small>
          </span>}
          {(view === 'search' || view === 'recent' || (view === 'library' && state?.playlistId === 'musxi:cloud-favorites')) && song.platforms ?
            <span className="song-platforms">{song.platforms.map(platform => <small key={platform}
              className={`song-platform-tag ${isExternalMusicPlatform(platform) ? '' : platform}`}
              title={`${formatPlatformName(platform, song.platformLabel)}${view === 'search' ? '搜索结果' : view === 'recent' ? '歌曲来源' : '收藏歌曲'}`}>
              {formatPlatformName(platform, song.platformLabel, true)}
            </small>)}</span> : view === 'search' && song.platform && <small className="song-platform">{formatPlatformName(song.platform, song.platformLabel)}</small>}
        </strong>
        <span className="track-artist" role="cell" title={song.artist}>{song.artist}</span>
        <span className="track-album" role="cell" title={song.album || undefined}>{song.album || '—'}</span>
        <span className="track-duration" role="cell">{time(song.duration)}</span>
        <div className="song-actions">
          <PlayerControl variant="unstyled" className="song-play" disabled={cannotPlay} aria-label={`播放 ${song.name}`} onClick={playSong}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 4v16l13-8z"/></svg>
          </PlayerControl>
          <Button variant="unstyled" className="song-menu" disabled={busy || !!signIn} aria-label="歌曲操作"
            onClick={event => {
              const rect = event.currentTarget.getBoundingClientRect();
              event.currentTarget.dispatchEvent(new MouseEvent('contextmenu', {
                bubbles: true,
                cancelable: true,
                clientX: rect.left,
                clientY: rect.bottom + 4,
              }));
            }}>
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="5" cy="12" r="1.75" fill="currentColor"/>
              <circle cx="12" cy="12" r="1.75" fill="currentColor"/>
              <circle cx="19" cy="12" r="1.75" fill="currentColor"/>
            </svg>
          </Button>
        </div>
      </div>
    </ContextMenuTrigger>
    <ContextMenuContent aria-label="歌曲操作">
      <ContextMenuItem disabled={cannotPlay || !!signIn} onSelect={() => void lib.queueNext(playSource, song.id)}>下一首播放</ContextMenuItem>
      {songIsLocal ? isLocal ? <ContextMenuItem disabled={busy} onSelect={() => void lib.removeLocalTrack(song.id,state!.playlistId)}>移除</ContextMenuItem>
        : <ContextMenuItem onSelect={() => void lib.play(playSource, song.id)}>播放</ContextMenuItem> : signIn ? <ContextMenuItem onSelect={signIn}>登录后播放</ContextMenuItem> : <SongMenuActions song={song} library={lib} selected={menuSelected}/>}
      {view==='recent' && <ContextMenuItem onSelect={()=>void lib.recentRemove(song.id)}>移除记录</ContextMenuItem>}
      <PageSongMenu name={song.name}/>
    </ContextMenuContent>
  </ContextMenu>;
}
