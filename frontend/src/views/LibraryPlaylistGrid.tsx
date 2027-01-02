import CardGridSkeleton from '../components/CardGridSkeleton';
import { musicPlatformName, type LibraryState, type Track } from '../native/library';
import { canOpenPlaylist } from '../lib/playlistLoadingCounts';
import CoverImage from '../components/CoverImage';
import { Button } from '../components/ui/button';
import { EmptyState } from '../components/ui/empty-state';

export default function LibraryPlaylistGrid({ state, visiblePlaylists, created, busy, signedOut, playlistsLoading,
  skeletonCount, open, onPlayPlaylist, signIn }: {
  state: LibraryState | null;
  visiblePlaylists: Track[];
  created: boolean;
  busy: boolean;
  signedOut: boolean;
  playlistsLoading: boolean;
  skeletonCount: number;
  open: (id: string) => void;
  onPlayPlaylist?: (id: string) => void;
  signIn: () => void;
}) {
  if (playlistsLoading) return <CardGridSkeleton count={skeletonCount} label="正在加载歌单列表"/>;
  return <>
    <div className="playlist-grid">
      {created && state?.connected && (() => {
        const canOpenFav = canOpenPlaylist(state, 'musxi:cloud-favorites');
        return (
          <div className="library-playlist-card">
            <Button variant="unstyled" className="playlist"
              disabled={busy || !canOpenFav} onClick={() => open('musxi:cloud-favorites')}>
              <div className="cover placeholder" aria-hidden="true">
                <svg className="playlist-heart size-11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
                  <path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z"/>
                </svg>
              </div>
              <div className="playlist-info">
                <strong>云端收藏整合</strong>
                <span>{state.favoritesCountKnown === false ? '—' : `${state.favoritesCount ?? (state.playlistId === 'musxi:cloud-favorites' ? state.trackCount : 0)} 首`}</span>
              </div>
            </Button>
            {onPlayPlaylist && canOpenFav && !busy && (
              <Button variant="unstyled" className="library-playlist-play" aria-label="播放 云端收藏整合" title="播放全部"
                onClick={() => onPlayPlaylist('musxi:cloud-favorites')}>
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z"/></svg>
              </Button>
            )}
          </div>
        );
      })()}
      {visiblePlaylists.map(list => {
        const canOpen = canOpenPlaylist(state, list.id);
        return (
          <div key={list.id} className="library-playlist-card">
            <Button variant="unstyled" className="playlist" disabled={busy || !canOpen}
              title={canOpen ? undefined : '账号验证或歌单同步完成后可打开'} onClick={() => open(list.id)}>
              <CoverImage url={list.cover} animateLoading/>
              <div className="playlist-info"><strong title={list.name}>{list.name}</strong><span>{list.count} 首{list.platform && ` · ${musicPlatformName(list.platform, list.platformLabel)}`}</span></div>
            </Button>
            {onPlayPlaylist && canOpen && !busy && list.count > 0 && (
              <Button variant="unstyled" className="library-playlist-play" aria-label={`播放 ${list.name}`} title="播放全部"
                onClick={() => onPlayPlaylist(list.id)}>
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z"/></svg>
              </Button>
            )}
          </div>
        );
      })}
    </div>
    {signedOut ? (
      <EmptyState
        className="library-section-empty tw:my-5 tw:items-start tw:px-5 tw:py-4 tw:text-left"
        title="登录后查看你的音乐库。"
        action={<Button onClick={signIn}>扫码登录</Button>}
      />
    ) : state?.connected && !created && !visiblePlaylists.length && (
      <EmptyState
        className="library-section-empty tw:my-5 tw:items-start tw:px-5 tw:py-4 tw:text-left"
        title="暂无收藏歌单。"
      />
    )}
  </>;
}
