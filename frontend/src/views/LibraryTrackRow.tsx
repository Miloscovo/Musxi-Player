import type { RefCallback } from 'react';
import { platformNames, type Track } from '../native/library';
import type { PlayerState } from '../native/types';
import type { useLibrary } from '../composables/useLibrary';
import { isCurrentSong } from '../lib/songPlayback';
import CoverImage from '../components/CoverImage';
import PlayerControl from '../components/PlayerControl';
import { Button } from '../components/ui/button';
import { ContextMenu, ContextMenuTrigger, ContextMenuContent, ContextMenuItem,
  ContextMenuSub, ContextMenuSubTrigger, ContextMenuSubContent } from '../components/ui/context-menu';

const time = (ms: number) => `${Math.floor(ms / 60000)}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')}`;

export default function LibraryTrackRow({ song, index, offset, measureElement, view, isLocal, library: lib,
  playback, onResume, menuSelected, menu, closeMenu }: {
  song: Track;
  index: number;
  offset: number;
  measureElement: RefCallback<HTMLDivElement>;
  view: 'library' | 'search' | 'recent';
  isLocal: boolean;
  library: Pick<ReturnType<typeof useLibrary>, 'state' | 'error' | 'pending' | 'play' | 'queueNext' | 'favorite' | 'add'
    | 'removeLocalTrack' | 'recentRemove'>;
  playback?: PlayerState | null;
  onResume?: () => void;
  menuSelected: boolean;
  menu: (id: string) => Promise<void>;
  closeMenu: (id: string) => void;
}) {
  const { state, error, pending } = lib;
  const busy = pending || !!state?.busy;
  const playSource = view === 'recent' ? 'recent' : view === 'search' ? 'search' : isLocal ? 'local' : 'library';
  const songIsLocal = isLocal || (view === 'recent' && song.id.startsWith('local:'));
  const current = isCurrentSong(song, playback, state?.now);
  const playing = current && !!playback?.playing;
  const cannotPlay = pending || (!songIsLocal && !state?.connected);
  const playSong = () => {
    if (cannotPlay) return;
    if (current) { if (!playback?.playing && !playback?.pending) onResume?.(); }
    else void lib.play(playSource, song.id);
  };
  return <ContextMenu modal={false} onOpenChange={opened => {
    if (opened && !songIsLocal) void menu(song.id);
    else closeMenu(song.id);
  }}>
    <ContextMenuTrigger asChild>
      <div ref={measureElement} data-index={index} aria-rowindex={index + 2} className={`song track-row${current ? ' active' : ''}`} role="row"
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
          <span className="track-title">{song.name}</span>
          {view === 'recent' && (songIsLocal || !song.platforms?.length) && <span className="song-platforms">
            <small className={`song-platform-tag ${song.platform || 'local'}`}>
              {songIsLocal ? '本地' : song.platform === 'netease' ? '网易云' : song.platform === 'qq' ? 'QQ' : '酷狗'}
            </small>
          </span>}
          {(view === 'search' || view === 'recent' || (view === 'library' && state?.playlistId === 'musxi:cloud-favorites')) && song.platforms ?
            <span className="song-platforms">{song.platforms.map(platform => <small key={platform} className={`song-platform-tag ${platform}`}
              title={`${platformNames[platform]}${view === 'search' ? '搜索结果' : view === 'recent' ? '歌曲来源' : '收藏歌曲'}`}>
              {platform === 'netease' ? '网易云' : platform === 'kugou' ? '酷狗' : 'QQ'}
            </small>)}</span> : view === 'search' && song.platform && <small className="song-platform">{platformNames[song.platform]}</small>}
        </strong>
        <span className="track-artist" role="cell">{song.artist}</span>
        <span className="track-album" role="cell">{song.album || '—'}</span>
        <span className="track-duration" role="cell">{time(song.duration)}</span>
        <div className="song-actions">
          <PlayerControl variant="unstyled" className="song-play" disabled={cannotPlay} aria-label={`播放 ${song.name}`} onClick={playSong}>
            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 4v16l13-8z"/></svg>
          </PlayerControl>
          <Button variant="unstyled" className="song-menu" disabled={busy} aria-label="歌曲操作"
            onClick={() => { if (!songIsLocal) void menu(song.id); }}>•••</Button>
        </div>
      </div>
    </ContextMenuTrigger>
    <ContextMenuContent aria-label="歌曲操作">
      <ContextMenuItem disabled={cannotPlay} onSelect={() => void lib.queueNext(playSource, song.id)}>下一首播放</ContextMenuItem>
      {songIsLocal ? isLocal ? <ContextMenuItem disabled={busy} onSelect={() => void lib.removeLocalTrack(song.id,state!.playlistId)}>移除</ContextMenuItem>
        : <ContextMenuItem onSelect={() => void lib.play(playSource, song.id)}>播放</ContextMenuItem> : menuSelected && state?.menu.id === song.id ? <>
        {state.menu.providers ? <>
          {[false,true].map(liked => {
            const providers=state.menu.providers!.filter(provider=>provider.liked===liked);
            return !!providers.length && <ContextMenuSub key={String(liked)}><ContextMenuSubTrigger disabled={busy}>{liked?'取消收藏':'收藏到我喜欢'}</ContextMenuSubTrigger>
              <ContextMenuSubContent aria-label={liked?'选择取消收藏的平台':'选择收藏平台'}>{providers.map(provider=>
                <ContextMenuItem key={provider.platform} disabled={busy || !provider.canFavorite} onSelect={()=>void lib.favorite(song.id,!liked,provider.platform)}>{platformNames[provider.platform]}</ContextMenuItem>
              )}</ContextMenuSubContent>
            </ContextMenuSub>;
          })}
          <ContextMenuSub><ContextMenuSubTrigger disabled={busy || !state.menu.providers.some(provider=>provider.playlists.length)}>添加到歌单</ContextMenuSubTrigger>
            <ContextMenuSubContent aria-label="选择歌单平台">{state.menu.providers.filter(provider=>provider.playlists.length).map(provider=>
              <ContextMenuSub key={provider.platform}><ContextMenuSubTrigger disabled={busy}>{platformNames[provider.platform]}</ContextMenuSubTrigger>
                <ContextMenuSubContent aria-label={`${platformNames[provider.platform]}歌单`}>{provider.playlists.map(list=>
                  <ContextMenuItem key={list.id} disabled={busy} onSelect={()=>void lib.add(song.id,list.id,provider.platform)}>{list.name}</ContextMenuItem>
                )}</ContextMenuSubContent>
              </ContextMenuSub>
            )}</ContextMenuSubContent>
          </ContextMenuSub>
        </> : <><ContextMenuItem disabled={busy || !state.menu.canFavorite} onSelect={() => void lib.favorite(song.id, !state.menu.liked)}>
          {state.menu.liked ? '取消收藏' : '收藏到我喜欢'}
        </ContextMenuItem>
        <ContextMenuSub><ContextMenuSubTrigger disabled={busy || !state.menu.playlists.length}>添加到歌单</ContextMenuSubTrigger>
          <ContextMenuSubContent aria-label="选择歌单">{state.menu.playlists.map(list =>
            <ContextMenuItem key={list.id} disabled={busy} onSelect={() => void lib.add(song.id, list.id)}>{list.name}</ContextMenuItem>
          )}</ContextMenuSubContent>
        </ContextMenuSub>
        </>}
      </> : <ContextMenuItem disabled>{error || '正在读取歌曲信息…'}</ContextMenuItem>}
      {view==='recent' && <ContextMenuItem onSelect={()=>void lib.recentRemove(song.id)}>移除记录</ContextMenuItem>}
    </ContextMenuContent>
  </ContextMenu>;
}
