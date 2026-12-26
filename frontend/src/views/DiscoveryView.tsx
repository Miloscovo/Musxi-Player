import { useEffect, useState } from 'react';
import CardGridSkeleton from '../components/CardGridSkeleton';
import CoverImage from '../components/CoverImage';
import { Button } from '../components/ui/button';
import { EmptyState } from '../components/ui/empty-state';
import { ContextMenu, ContextMenuContent, ContextMenuItem, ContextMenuTrigger } from '../components/ui/context-menu';
import type { useLibrary } from '../composables/useLibrary';
import { platformNames, type DiscoveryKind, type DiscoveryResult, type BuiltinMusicPlatform as MusicPlatform, type Track } from '../native/library';
import SongMenuActions from './SongMenuActions';

export const discoveryPlatforms = Object.keys(platformNames) as MusicPlatform[];
let requestSequence = 0;

function useRecommendations(discover: ReturnType<typeof useLibrary>['discover'], platform: MusicPlatform, kind: DiscoveryKind, enabled: boolean, day?: string, user?: string) {
  const [result, setResult] = useState<DiscoveryResult>();
  const countKey = kind === 'songs' && user ? 'musxi-discovery-song-count:' + JSON.stringify([platform, user]) : '';
  const [songCount, setSongCount] = useState(() => {
    try {
      const count = countKey ? Number(localStorage.getItem(countKey)) : 0;
      return Number.isInteger(count) && count > 0 && count <= 1000 ? count : undefined;
    } catch { return undefined; }
  });
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    if (!enabled) return;
    setResult(previous => previous?.rows.length ? previous : undefined);
    const controller = new AbortController();
    const token = Date.now().toString(36) + '-' + ++requestSequence;
    let timer: ReturnType<typeof setTimeout>;
    async function read() {
      try {
        const next = await discover(platform, kind, token, controller.signal);
        if (controller.signal.aborted) return;
        if (next.status === 'pending') timer = setTimeout(() => void read(), 300);
        else {
          if (kind === 'songs' && next.status === 'completed') {
            const count = next.rows.length;
            setSongCount(count || undefined);
            if (countKey) {
              try {
                if (count) localStorage.setItem(countKey, String(count));
                else localStorage.removeItem(countKey);
              } catch { /* The current view can still reuse its in-memory count. */ }
            }
          }
          setResult(next);
        }
      } catch {
        if (!controller.signal.aborted) setResult({status:'failed',rows:[]});
      }
    }
    void read();
    return () => { controller.abort(); clearTimeout(timer); };
  }, [platform, kind, enabled, attempt, day, countKey, discover]);
  return {result, songCount, retry: () => {setResult(undefined);setAttempt(value => value + 1);}};
}

function RecommendationStatus({ result, retry, label, kind, songCount }: ReturnType<typeof useRecommendations> & {label: string; kind: DiscoveryKind}) {
  if (!result) return <CardGridSkeleton count={kind === 'songs' ? songCount : 6}
    layout={kind === 'songs' ? 'discovery-songs' : 'discovery-playlists'} label={'正在加载' + label}/>;
  if (result.status === 'failed') return (
    <EmptyState
      className="discovery-status tw:min-h-12 tw:flex-row tw:flex-wrap tw:justify-start tw:gap-2.5 tw:px-4 tw:py-3 tw:text-left"
      role="status"
      title={label + '加载失败'}
      action={<Button variant="ghost" onClick={retry}>重试</Button>}
    />
  );
  return result.rows.length ? null : (
    <EmptyState
      className="discovery-status tw:min-h-12 tw:flex-row tw:flex-wrap tw:justify-start tw:gap-2.5 tw:px-4 tw:py-3 tw:text-left"
      role="status"
      title={'暂无' + label}
    />
  );
}

type DiscoveryProps = {
  platform: MusicPlatform;
  library: ReturnType<typeof useLibrary>;
  open: (list: Track) => void;
  signIn: (platform: MusicPlatform) => void;
  menuId: string;
  menu: (id: string) => Promise<void>;
  closeMenu: (id: string) => void;
};

export default function DiscoveryView(props: DiscoveryProps) {
  const {platform, library} = props;
  const account = library.state?.accounts?.find(account => account.platform === platform);
  return <div className="discovery-home">
    <Recommendations key={JSON.stringify([platform, account?.connected, account?.user, account?.verifying])} {...props}/>
  </div>;
}

function Recommendations({ platform, library, open, signIn, menuId, menu, closeMenu }: DiscoveryProps) {
  const account = library.state?.accounts?.find(account => account.platform === platform);
  const daily = platform !== 'qq';
  const [day, setDay] = useState(() => new Date().toDateString());
  useEffect(() => {
    if (!daily) return;
    let timer: ReturnType<typeof setTimeout>;
    function refreshDay() {
      clearTimeout(timer);
      const now = new Date();
      setDay(now.toDateString());
      const tomorrow = new Date(now.getFullYear(), now.getMonth(), now.getDate() + 1);
      timer = setTimeout(refreshDay, tomorrow.getTime() - now.getTime());
    }
    refreshDay();
    window.addEventListener('focus', refreshDay);
    document.addEventListener('visibilitychange', refreshDay);
    return () => {
      clearTimeout(timer);
      window.removeEventListener('focus', refreshDay);
      document.removeEventListener('visibilitychange', refreshDay);
    };
  }, [daily]);
  const playlists = useRecommendations(library.discover, platform, 'playlists', true);
  const songs = useRecommendations(library.discover, platform, 'songs', !!account?.connected && !account.verifying, daily ? day : undefined, account?.user);
  const busy = library.pending || !!library.state?.busy;
  const title = platform === 'qq' ? '猜你喜欢' : '每日推荐歌曲';
  return <>
    <section aria-labelledby="discovery-songs">
      <h2 id="discovery-songs">{title}</h2>
      {account?.verifying || account?.connected ? <>
        <RecommendationStatus {...songs} kind="songs" label={title}/>
        {!!songs.result?.rows.length && <div className="playlist-grid discovery-songs">{songs.result.rows.map(song => <ContextMenu key={song.id} modal={false} onOpenChange={opened => {
          if (opened) void menu(song.id); else closeMenu(song.id);
        }}>
          <ContextMenuTrigger asChild>
            <Button variant="unstyled" className="discovery-song" aria-label={'播放 ' + song.name}
              onClick={() => void library.playDiscovery(platform, song.id)}>
              <span className="discovery-song-cover">
                <CoverImage url={song.cover} size={300} animateLoading/>
                <span className="discovery-song-play" aria-hidden="true">
                  <svg viewBox="0 0 24 24"><path d="M8.5 5.5v13L19 12z"/></svg>
                </span>
              </span>
              <span className="discovery-song-info"><strong title={song.name}>{song.name}</strong><span title={song.artist}>{song.artist}</span></span>
            </Button>
          </ContextMenuTrigger>
          <ContextMenuContent aria-label="歌曲操作">
            <ContextMenuItem disabled={busy} onSelect={() => void library.queueNext('discovery', song.id)}>下一首播放</ContextMenuItem>
            <SongMenuActions song={song} library={library} selected={menuId === song.id}/>
          </ContextMenuContent>
        </ContextMenu>)}</div>}
      </> : (
        <EmptyState
          className="discovery-status tw:min-h-12 tw:flex-row tw:flex-wrap tw:justify-start tw:gap-2.5 tw:px-4 tw:py-3 tw:text-left"
          role="status"
          title={'登录' + platformNames[platform] + '查看' + title}
          action={<Button variant="secondary" disabled={busy} onClick={() => signIn(platform)}>登录</Button>}
        />
      )}
    </section>
    <section aria-labelledby="discovery-playlists">
      <h2 id="discovery-playlists">推荐歌单</h2>
      <RecommendationStatus {...playlists} kind="playlists" label="推荐歌单"/>
      {!!playlists.result?.rows.length && <div className="playlist-grid discovery-playlists">{playlists.result.rows.map(list =>
        <Button key={list.id} variant="unstyled" className="playlist" disabled={busy} onClick={() => open(list)}>
          <span className="discovery-playlist-cover">
            <CoverImage url={list.cover} animateLoading/>
            <span className="discovery-play-badge" aria-hidden="true">
              <svg viewBox="0 0 24 24"><path d="M8.5 5.5v13L19 12z"/></svg>
            </span>
          </span>
          <span className="playlist-info"><strong title={list.name}>{list.name}</strong>{list.count > 0 && <span>{list.count} 首</span>}</span>
        </Button>)}</div>}
    </section>
  </>;
}
