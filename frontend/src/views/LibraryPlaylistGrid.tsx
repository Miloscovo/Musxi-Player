import { platformNames, type LibraryState, type Track } from '../native/library';
import { canOpenPlaylist } from '../lib/playlistLoadingCounts';
import CoverImage from '../components/CoverImage';
import { Button } from '../components/ui/button';

export default function LibraryPlaylistGrid({ state, visiblePlaylists, created, busy, signedOut, playlistsLoading,
  skeletonCount, open, signIn }: {
  state: LibraryState | null;
  visiblePlaylists: Track[];
  created: boolean;
  busy: boolean;
  signedOut: boolean;
  playlistsLoading: boolean;
  skeletonCount: number;
  open: (id: string) => void;
  signIn: () => void;
}) {
  if (playlistsLoading) return <div className="playlist-grid" role="status" aria-label="正在加载歌单列表">
    {Array.from({ length: skeletonCount }, (_, index) => <div key={index} className="playlist playlist-skeleton" aria-hidden="true">
      <i className="cover"/><div className="playlist-info"><i/><i/></div>
    </div>)}
  </div>;
  return <>
    <div className="playlist-grid">
      {created && state?.connected && <Button variant="ghost" className="playlist"
        disabled={busy || !canOpenPlaylist(state, 'musxi:cloud-favorites')} onClick={() => open('musxi:cloud-favorites')}>
        <div className="cover placeholder" aria-hidden="true">
          <svg className="playlist-heart size-11" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
            <path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z"/>
          </svg>
        </div>
        <div className="playlist-info">
          <strong>云端收藏整合</strong>
          <span>{state.favoritesCountKnown === false ? '—' : `${state.favoritesCount ?? (state.playlistId === 'musxi:cloud-favorites' ? state.trackCount : 0)} 首`}</span>
        </div>
      </Button>}
      {visiblePlaylists.map(list => {
        const canOpen = canOpenPlaylist(state, list.id);
        return <Button variant="ghost" key={list.id} className="playlist" disabled={busy || !canOpen}
          title={canOpen ? undefined : '账号验证或歌单同步完成后可打开'} onClick={() => open(list.id)}>
          <CoverImage url={list.cover} animateLoading/>
          <div className="playlist-info"><strong>{list.name}</strong><span>{list.count} 首{list.platform && ` · ${platformNames[list.platform]}`}</span></div>
        </Button>;
      })}
    </div>
    {signedOut ? <div className="library-section-empty"><p>登录后查看你的音乐库。</p><Button onClick={signIn}>扫码登录</Button></div>
      : state?.connected && !created && !visiblePlaylists.length && <p className="library-section-empty">暂无收藏歌单。</p>}
  </>;
}
