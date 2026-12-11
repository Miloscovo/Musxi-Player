import { AccountDialog, PlatformIcon } from '../components/AccountDialog';
import { isBuiltinMusicPlatform, musicPlatformName, platformNames, type BuiltinMusicPlatform as MusicPlatform } from '../native/library';
import { isDemoMode } from '../demo/context.ts';
import { native } from '../native/client';
import { isMusicSource, type MusicSourceEntry } from '../native/extensions';
import { useEffect, useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type ReactNode } from 'react';
import { animate } from 'motion/mini';
import { useVirtualizer } from '@tanstack/react-virtual';
import type { useLibrary } from '../composables/useLibrary';
import { readPlaylistLoadingCount, rememberPlaylistLoadingCounts, readTrackLoadingCount, rememberTrackLoadingCount } from '../lib/playlistLoadingCounts';
import type { PlayerState } from '../native/types';
import type { Theme } from '../native/window';
import { safeImage, type Track } from '../native/library';
import CoverImage from '../components/CoverImage';
import { ExtensionIcon } from '../components/ExtensionIcon';
import { Button } from '../components/ui/button';
import { Dialog, DialogTrigger, DialogContent, DialogTitle, DialogDescription } from '../components/ui/dialog';
import { SidebarProvider, Sidebar, SidebarRail } from '../components/ui/sidebar';
import { Tooltip, TooltipTrigger, TooltipProvider, TooltipContent } from '../components/ui/tooltip';
import LibraryPlaylistGrid from './LibraryPlaylistGrid';
import LibraryTrackRow from './LibraryTrackRow';
import DiscoveryView, { discoveryPlatforms } from './DiscoveryView';

import AppearanceSettings from '../components/AppearanceSettings';
import LiquidGlassSurface from '../components/LiquidGlassSurface';
import PlaybackSettings from '../components/PlaybackSettings';
import FullscreenAppOverlaySettings from '../components/FullscreenAppOverlaySettings';
import ExtensionsView from './ExtensionsView';
import type { useFullscreenAppOverlay } from '../composables/useFullscreenAppOverlay';
import ShortcutSettings from '../components/ShortcutSettings';
import LyricsSettings from '../components/LyricsSettings';
import type { ShortcutsController } from '../composables/useShortcuts';
import type { WallpaperController } from '../composables/useWallpaper';
import type { DynamicWallpaperController } from '../composables/useDynamicWallpaper';
import UpdateSettings from '../components/UpdateSettings';
import type { AppUpdates } from '../composables/useAppUpdates';
import type { Appearance } from '../composables/appearance';
type LibrarySection = 'created' | 'saved' | 'local';
const librarySections: { id: LibrarySection; label: string; icon: string }[] = [
  { id: 'created', label: '自建歌单', icon: 'M12 8v8M8 12h8M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0Z' },
  { id: 'saved', label: '收藏歌单', icon: 'm12 3 2.8 5.7 6.3.9-4.6 4.5 1.1 6.3-5.6-3-5.6 3 1.1-6.3L3 9.6l6.3-.9L12 3Z' },
  { id: 'local', label: '本地音乐', icon: 'M3 7V5a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z' },
];
const trashIcon='M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7';
function appendUnique(previous: Track[], incoming?: Track[]) {
  if (!incoming?.length) return previous;
  const indices = new Map(previous.map((track,index) => [track.id,index])); const rows = [...previous];
  for (const track of incoming) { const index=indices.get(track.id); if(index!==undefined)rows[index]=track;else {indices.set(track.id,rows.length);rows.push(track);} }
  return rows;
}
export default function LibraryView({ library: lib, theme, appearance, onAppearance, transparency = 50, onTransparency, updates, showUpdates = 0, shortcuts,
  wallpaper,wallpaperEnabled,onWallpaperEnabled,playerTransparent,onPlayerTransparent,liquidGlass,onLiquidGlass,playback,onResume,overlay,dynamicWallpaper }: {
  library: ReturnType<typeof useLibrary>; theme: Theme; appearance?: Appearance; onAppearance?: (next: Appearance) => void;
  transparency?: number; onTransparency?: (value: number) => void;
  updates?: AppUpdates; showUpdates?: number;
  shortcuts: ShortcutsController;
  overlay: ReturnType<typeof useFullscreenAppOverlay>;
  playback?: PlayerState | null; onResume?: () => void;
  wallpaper?:WallpaperController;wallpaperEnabled?:boolean;onWallpaperEnabled?:(value:boolean)=>void;
  playerTransparent?:boolean;onPlayerTransparent?:(value:boolean)=>void;
  liquidGlass?:boolean;onLiquidGlass?:(value:boolean)=>void;
  dynamicWallpaper:DynamicWallpaperController;
}) {
  const { state, error, pending, page } = lib;
  const playlistRows = state?.tracks || [];
  const [searchRows, setSearchRows] = useState<Track[]>([]);
  const [view, setView] = useState<'library' | 'search' | 'settings' | 'recent' | 'extensions'>('library');
  const [musicSources, setMusicSources] = useState<MusicSourceEntry[]>([]);
  const [searchSource, setSearchSource] = useState('');
  const submittedSource = useRef('');
  useEffect(() => {
    if (view !== 'search' && view !== 'library') return;
    const controller = new AbortController();
    void native.extensions.list({ signal: controller.signal }).then(snapshot => {
      if (controller.signal.aborted) return;
      const enabled = snapshot.extensions.filter(isMusicSource).filter(source => source.enabled);
      setMusicSources(enabled);
      setSearchSource(previous => enabled.some(source => source.id === previous) ? previous : '');
    }).catch(() => {});
    return () => controller.abort();
  }, [view]);
  const [extensionHeaderActions, setExtensionHeaderActions] = useState<HTMLDivElement | null>(null);
  const [query, setQuery] = useState(''); const [showTracks, setShowTracks] = useState(false);
  const [requestedPlaylist, setRequestedPlaylist] = useState('');
  const [playlistOpenRejected, setPlaylistOpenRejected] = useState(false);
  const [discoveryPlaylist, setDiscoveryPlaylist] = useState<Track | null>(null);
  const [discoveryChoice, setDiscoveryChoice] = useState<MusicPlatform | undefined>(() =>
    discoveryPlatforms.find(platform => platform === localStorage.getItem('discovery-platform')));
  const discoveryPlatform = discoveryChoice || discoveryPlatforms.find(platform =>
    state?.accounts?.some(account => account.platform === platform && account.connected)) || 'kugou';
  const discoveryDetail = view === 'library' && showTracks ? discoveryPlaylist : null;
  const discoveryHome = view === 'search' && !showTracks;
  const guestPlatform = isBuiltinMusicPlatform(discoveryDetail?.platform) && !state?.accounts?.some(account =>
    account.platform === discoveryDetail.platform && account.connected) ? discoveryDetail.platform : undefined;
  const [requestedSearch, setRequestedSearch] = useState('');
  const searchOperationBefore = useRef('');
  const [skeletonPageRows, setSkeletonPageRows] = useState(8);
  const [librarySection, setLibrarySection] = useState<LibrarySection>('created');
  const [settingsSection, setSettingsSection] = useState<'appearance' | 'playback' | 'shortcuts' | 'lyrics' | 'updates'>('appearance');
  const jumpToFullscreenAppShortcuts = useRef(false);
  const [removeFoldersOpen, setRemoveFoldersOpen] = useState(false);
  useEffect(() => {
    // The dock notice asks for the update details page.
    if (showUpdates) navigate(() => { setView('settings'); setSettingsSection('updates'); setShowTracks(false); });
  }, [showUpdates]);
  const [playlistQuery, setPlaylistQuery] = useState('');
  const content = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const blurSearch = (event: PointerEvent) => {
      const search = content.current?.querySelector('.collection-search');
      const focused = document.activeElement;
      if (search && focused instanceof HTMLElement && search.contains(focused)
        && event.target instanceof Node && !search.contains(event.target)) focused.blur();
    };
    document.addEventListener('pointerdown', blurSearch, true);
    return () => document.removeEventListener('pointerdown', blurSearch, true);
  }, []);
  const pageScroll = useRef<HTMLDivElement>(null);
  const songScroll = useRef<HTMLDivElement>(null);
  const songList = useRef<HTMLDivElement>(null);
  const [listOffset, setListOffset] = useState(0);
  const previousPlaylist = useRef<string | undefined>(undefined); const previousKeywords = useRef<string | undefined>(undefined);
  const loadingMore = useRef(false); const [scrollbarVisible, setScrollbarVisible] = useState(false);
  const [account, setAccount] = useState(false); const [menuId, setMenuId] = useState('');
  const [accountPlatform, setAccountPlatform] = useState<MusicPlatform | null>(null);
  const isLocal = view === 'library' && !discoveryDetail && librarySection === 'local';
  const busy = pending || !!state?.busy;
  const [rescanning, setRescanning] = useState(false);
  useEffect(() => { if (!busy) setRescanning(false); }, [busy]);
  const signedOut = !!state && !state.connected && !state.playlistsRefreshing && !busy && !error && (['kugou','netease','qq'] as const).every(platform => {
    const account = state.accounts?.find(account => account.platform === platform);
    return account?.connected === false && !account.error;
  });
  const visiblePlaylists = state?.playlists.filter(list => librarySection === 'created' ? list.editable
    : librarySection === 'saved' ? !list.editable : false).sort((a,b)=>librarySection==='created' ? Number(!!b.favorite)-Number(!!a.favorite) : 0) ?? [];
  const playlistFilter = playlistQuery.trim().toLocaleLowerCase();
  const filteredPlaylistRows = useMemo(() => playlistFilter
    ? playlistRows.filter(song => [song.name, song.artist, song.album || '']
      .some(value => value.toLocaleLowerCase().includes(playlistFilter)))
    : playlistRows, [playlistRows, playlistFilter]);
  const searchSettled = state?.operation.kind === 'search' && state.operation.id !== searchOperationBefore.current
    && ['completed','failed','cancelled'].includes(state.operation.status);
  const searchPending = (!!requestedSearch && !searchSettled) || (state?.operation.kind === 'search' && state.operation.status === 'pending');
  const onlinePlaylist = view === 'library' && showTracks && !isLocal && !discoveryDetail;
  const waitingForPlaylist = onlinePlaylist && !!requestedPlaylist && state?.playlistId !== requestedPlaylist;
  const playlistReadFailed = onlinePlaylist && (playlistOpenRejected || waitingForPlaylist || !!state?.playlistIncomplete);
  const playlistTitle = waitingForPlaylist
    ? state?.playlists.find(list => list.id === requestedPlaylist)?.name || (requestedPlaylist === 'musxi:cloud-favorites' ? '云端收藏整合' : '歌单')
    : state?.playlistName;
  const rows = discoveryDetail && state?.playlistId !== discoveryDetail.id ? [] : view === 'recent' ? (state?.recent || []).filter(song=>!playlistFilter || [song.name,song.artist,song.album || ''].some(value=>value.toLocaleLowerCase().includes(playlistFilter))) : view === 'search' ? (requestedSearch && searchPending && state?.keywords !== requestedSearch ? [] : searchRows) :
    waitingForPlaylist || (requestedPlaylist && busy && !error && state?.playlistId !== requestedPlaylist) ? [] : isLocal && state?.playlistId !== 'musxi:local' && !state?.playlistId.startsWith('local-folder:') ? [] : filteredPlaylistRows;
  const songsLoading = view !== 'recent' && !error && (!state || (view === 'library' && (busy || state.playlistLoading)) || (view === 'search' && searchPending));
  const showPlaylistError = playlistReadFailed && (waitingForPlaylist || !state?.trackCount);
  const filteringTracks = (view === 'library' || view === 'recent') && !!playlistFilter;
  const searchingMoreTracks = view === 'library' && !!state && page * 50 < state.trackCount && !error;
  const emptyTracksLabel = showPlaylistError ? '歌单加载失败' : filteringTracks
    ? searchingMoreTracks ? '正在搜索歌单…' : playlistReadFailed ? '已加载歌曲中无匹配结果' : '未找到匹配的歌曲'
    : '暂无歌曲';
  const trackSkeletonCount = view === 'library' ? Math.min(skeletonPageRows, readTrackLoadingCount(localStorage, state, requestedPlaylist || state?.playlistId || '')) : skeletonPageRows;
  useEffect(() => {
    if (state) rememberTrackLoadingCount(localStorage, state, pending, error);
  }, [state, pending, error]);
  useEffect(() => { if (searchSettled || error) setRequestedSearch(''); }, [searchSettled, error]);
  const starting = !!state && !state.connected && !state.accounts?.length &&
    (state.status === '登录后，把收藏带到这里。' || state.status === '正在连接本机接口…');
  const playlistsLoading = !error && (!state || !state.playlists.length &&
    (state.playlistsRefreshing ?? (busy || starting)));
  const skeletonCount = playlistsLoading ? (visiblePlaylists.length ? visiblePlaylists.length + Number(librarySection === 'created')
    : readPlaylistLoadingCount(localStorage, starting ? null : state, librarySection)) : 6;
  useEffect(() => { if (state) rememberPlaylistLoadingCounts(localStorage, state, pending, error); }, [state, pending, error]);
  const tracksVisible = view === 'recent' || (view === 'search' && showTracks) || (view === 'library' && showTracks);
  const fixedPageHeader = discoveryHome || view === 'settings' || view === 'extensions' || (view === 'library' && !showTracks);
  const renderPageBody = (children: ReactNode) => fixedPageHeader
    ? <div ref={pageScroll} className={`page-scroll${scrollbarVisible ? ' scrollbar-visible' : ''}`}>{children}</div>
    : children;
  const navigationKey = JSON.stringify([view, view === 'settings' ? settingsSection :
    view === 'library' ? [librarySection, showTracks, showTracks ? state?.playlistId : ''] : view === 'search' ? showTracks : '']);
  const [navigationRevision, setNavigationRevision] = useState(0);
  const previousNavigation = useRef(navigationKey);
  const transition = useRef<ReturnType<typeof animate> | null>(null);
  const navigationRequest = useRef(0);
  function pageTargets() {
    return content.current ? Array.from(content.current.children).filter(element => !element.matches('header,nav')) : [];
  }
  function navigate(update: () => void) {
    const request = ++navigationRequest.current;
    transition.current?.cancel();
    const commit = () => {
      if (request !== navigationRequest.current) return;
      update();
      setNavigationRevision(value => value + 1);
    };
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) { commit(); return; }
    transition.current = animate(pageTargets(), { opacity: [1, 0] }, { duration: 0.09, ease: 'easeOut' });
    void transition.current.then(commit);
  }
  useEffect(() => () => { ++navigationRequest.current; transition.current?.cancel(); }, []);
  useLayoutEffect(() => {
    if (previousNavigation.current === navigationKey && !navigationRevision) return;
    previousNavigation.current = navigationKey;
    transition.current?.cancel();
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    transition.current = animate(pageTargets(), { opacity: [0, 1] }, { duration: 0.09, ease: 'easeOut' });
    return () => transition.current?.cancel();
  }, [navigationKey, navigationRevision]);
  useLayoutEffect(() => {
    if (view !== 'settings' || settingsSection !== 'shortcuts' || !jumpToFullscreenAppShortcuts.current) return;
    pageScroll.current?.querySelector('#fullscreen-app-overlay-shortcuts')?.scrollIntoView({ block: 'start' });
    jumpToFullscreenAppShortcuts.current = false;
  }, [view, settingsSection, navigationRevision]);
  const virtualSongs = useVirtualizer({
    count: tracksVisible ? rows.length : 0,
    getScrollElement: () => songScroll.current,
    getItemKey: index => rows[index].id,
    estimateSize: () => window.innerWidth <= 1100 ? 70 : 61,
    scrollMargin: listOffset,
    overscan: 8,
    useFlushSync: false,
  });
  // Headers stay outside the song viewport; only the list padding offsets rows.
  function measureListOffset() {
    const element = songScroll.current; const list = songList.current;
    if (element && list) {
      const offset = list.getBoundingClientRect().top - element.getBoundingClientRect().top + element.scrollTop
        + parseFloat(getComputedStyle(list).paddingTop);
      setListOffset(offset);
      setSkeletonPageRows(Math.max(1, Math.floor((element.clientHeight - offset) / (window.innerWidth <= 1100 ? 70 : 61))));
    }
  }
  useLayoutEffect(measureListOffset);
  useLayoutEffect(() => {
    const element = content.current;
    if (!element) return;
    let compactRows = window.innerWidth <= 1100;
    const observer = new ResizeObserver(() => {
      const nextCompactRows = window.innerWidth <= 1100;
      // Width-only changes do not change row height; retain measured scroll positions.
      if (compactRows !== nextCompactRows) {
        compactRows = nextCompactRows;
        virtualSongs.measure();
      }
      measureListOffset();
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [virtualSongs]);
  useLayoutEffect(() => {
    const changed = state?.playlistId !== previousPlaylist.current;
    previousPlaylist.current = state?.playlistId;
    if (changed) setPlaylistQuery('');
  }, [state?.playlistId]);
  useLayoutEffect(() => {
    const changed = state?.keywords !== previousKeywords.current;
    previousKeywords.current = state?.keywords;
    setSearchRows(previous => appendUnique(changed ? [] : previous, state?.search));
  }, [state?.keywords, state?.search]);
  function resetScroll() { if (content.current) content.current.scrollTop = 0; if (pageScroll.current) pageScroll.current.scrollTop = 0; if (songScroll.current) songScroll.current.scrollTop = 0; setScrollbarVisible(false); }
  useEffect(() => {
    function updateScrollbarVisibility(event: PointerEvent) {
      const element = songScroll.current || pageScroll.current;
      if (!element) { setScrollbarVisible(false); return; }
      const bounds = element.getBoundingClientRect();
      const edgeWidth = Math.max(14, element.offsetWidth - element.clientWidth + 4);
      setScrollbarVisible(event.clientX >= bounds.right - edgeWidth && event.clientX <= window.innerWidth);
    }
    window.addEventListener('pointermove', updateScrollbarVisibility, { passive: true });
    return () => window.removeEventListener('pointermove', updateScrollbarVisibility);
  }, []);
  useLayoutEffect(resetScroll, [view, state?.playlistId, state?.keywords]);
  async function loadMore() {
    if (loadingMore.current || busy || !state || !content.current?.querySelector('.track-table')) return;
    if (waitingForPlaylist || (discoveryDetail && state.playlistId !== discoveryDetail.id)) return;
    if (view === 'library' && showTracks && page * 50 < state.trackCount) {
      loadingMore.current = true;
      try { await lib.loadNextPage(); } finally { loadingMore.current = false; }
    } else if (view === 'search' && state.searchMore && state.keywords) {
      loadingMore.current = true;
      try { await lib.search(state.keywords, state.searchPage + 1, submittedSource.current); } finally { loadingMore.current = false; }
    }
  }
  function checkLoadMore() {
    // A playlist filter must also search songs beyond the pages already shown.
    if (view === 'library' && showTracks && playlistFilter) { void loadMore(); return; }
    // Wait for accumulated rows to render before checking the scroll height.
    if (!rows.length && (view === 'search' ? state?.search.length : state?.tracks.length)) return;
    const element = songScroll.current;
    if (element && element.scrollHeight - element.scrollTop - element.clientHeight <= 140) void loadMore();
  }
  useEffect(checkLoadMore, [rows.length, playlistRows.length, busy, playlistFilter, view, showTracks, isLocal]);
  async function open(id: string) {
    const request = ++navigationRequest.current;
    transition.current?.cancel();
    resetScroll(); setPlaylistQuery(''); setRequestedPlaylist(id); setPlaylistOpenRejected(false);
    await lib.open(id, () => {
      if (request === navigationRequest.current) setPlaylistOpenRejected(true);
    });
    if (request === navigationRequest.current) navigate(() => setShowTracks(true));
  }
  function signIn(platform: MusicPlatform) {
    if (busy) return;
    setAccountPlatform(platform);
    setAccount(true);
    void lib.login(platform);
  }
  function clearDiscoverySearch() {
    resetScroll(); setQuery(''); setRequestedSearch(''); setRequestedPlaylist(''); setShowTracks(false); setDiscoveryPlaylist(null);
  }
  async function openDiscovery(list: Track) {
    const request = ++navigationRequest.current;
    transition.current?.cancel();
    resetScroll(); setPlaylistQuery(''); setRequestedPlaylist(list.id);
    setDiscoveryPlaylist(list); setView('library'); setShowTracks(true);
    await lib.open(list.id);
    if (request === navigationRequest.current) resetScroll();
  }
  async function searchSongs() {
    resetScroll();
    if (!query.trim() || view === 'recent' || (view === 'library' && showTracks)) return;
    searchOperationBefore.current = state?.operation.id || '';
    setRequestedSearch(query.trim());
    submittedSource.current = searchSource;
    navigate(() => { setSearchRows([]); setView('search'); setShowTracks(true); }); await lib.search(query, 1, searchSource);
  }
  async function menu(id: string) { setMenuId(id); await lib.menu(id); }

  const sidebar = <aside className="sidebar" aria-label="主导航">
      {liquidGlass && <LiquidGlassSurface/>}
      <div className="sidebar-accounts">{(['netease','qq','kugou'] as MusicPlatform[]).map(platform => {
        const entry = state?.accounts?.find(a => a.platform === platform);
        const connected = entry?.connected ?? (platform === 'kugou' && !!state?.connected);
        const avatar = connected ? safeImage(entry?.avatar || (platform === 'kugou' ? state?.avatar || '' : '')) : '';
        const label = platform === 'qq' ? 'QQ音乐' : platformNames[platform];
        return <div className="sidebar-account" key={platform}><PlatformIcon platform={platform}/><strong>{label}</strong>
          <Button variant="unstyled" className="platform-avatar" aria-label={`${label}账号管理`} title={connected ? entry?.user || '已登录' : '未登录'} onClick={() => {
            setAccountPlatform(platform); setAccount(true); if (!connected) void lib.login(platform);
          }}>{avatar ? <img src={avatar} alt={`${label}用户头像`}/> : <span aria-hidden="true"/>}</Button>
        </div>;
      })}</div>
      <Button variant="unstyled" className={view === 'search' || discoveryDetail ? 'selected' : ''} onClick={() => navigate(() => { clearDiscoverySearch(); setView('search'); })}>
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10" cy="10" r="6.5" fill="none" stroke="currentColor" strokeWidth="1.8"/><path d="m15 15 6 6" stroke="currentColor" strokeWidth="1.8"/></svg> 发现</Button>
      <Button variant="unstyled" className={view === 'library' && !discoveryDetail ? 'selected' : ''} onClick={() => navigate(() => { resetScroll(); setRequestedPlaylist(''); setDiscoveryPlaylist(null); setView('library'); setShowTracks(false); })}>
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="M10 18V5l10-2v13" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinejoin="round"/><circle cx="7" cy="18" r="3" fill="currentColor"/><circle cx="17" cy="16" r="3" fill="currentColor"/></svg> 音乐库</Button>
      <Button variant="unstyled" className={view === 'recent' ? 'selected' : ''} aria-pressed={view === 'recent'} onClick={() => navigate(() => { resetScroll(); setPlaylistQuery(''); setView('recent'); setShowTracks(false); })}>
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l4 2"/></svg> 最近播放</Button>
      <Button variant="unstyled" className={`extensions-nav${view === 'extensions' ? ' selected' : ''}`} aria-label="扩展" aria-pressed={view === 'extensions'} onClick={() => navigate(() => { resetScroll(); setView('extensions'); setShowTracks(false); })}>
        <ExtensionIcon className="icon"/> 扩展</Button>
      <Button variant="unstyled" className={`settings-nav${view === 'settings' ? ' selected' : ''}`} aria-label="设置" onClick={() => navigate(() => { resetScroll(); setView('settings'); setShowTracks(false); })}>
        <svg className="icon" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round"><path d="M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73l-.22.38a2 2 0 0 0 .73 2.73l.15.09a2 2 0 0 1 1 1.73v.5a2 2 0 0 1-1 1.73l-.15.09a2 2 0 0 0-.73 2.73l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.38a2 2 0 0 0-.73-2.73l-.15-.09a2 2 0 0 1-1-1.73v-.5a2 2 0 0 1 1-1.73l.15-.09a2 2 0 0 0 .73-2.73l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z"/><circle cx="12" cy="12" r="3"/></svg> 设置</Button>
    </aside>;
  return <SidebarProvider asChild><section className="library-shell" data-theme={theme}>
    <Sidebar asChild>{sidebar}</Sidebar>
    <SidebarRail/>
    <div ref={content} className={`library-content${fixedPageHeader ? ' fixed-page-header' : ''}${scrollbarVisible ? ' scrollbar-visible' : ''}`} onScroll={checkLoadMore}>
      {!(view === 'extensions' && dynamicWallpaper.manager && dynamicWallpaper.settings.enabled) && <header className={view === 'library' ? (showTracks ? 'playlist-header' : 'library-home-header') : view === 'extensions' ? 'extensions-header' : ''}><div className="page-heading">
        {view === 'library' && showTracks && <Button variant="unstyled" className="back-button" aria-label={discoveryDetail ? "返回发现" : "返回歌单"} onClick={() => navigate(() => {
          if (discoveryDetail) { clearDiscoverySearch(); setView("search"); }
          else { resetScroll(); setRequestedPlaylist(''); setShowTracks(false); }
        })}><svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="m15 5-7 7 7 7" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/></svg></Button>}
        <h1 tabIndex={view === 'extensions' ? -1 : undefined}
          className={view === 'recent' ? 'recent-title' : view === 'search' ? 'discovery-title' : view === 'settings' ? 'settings-title' : view === 'extensions' ? 'extensions-title' : ''}>{view === 'recent' ? '最近播放' : view === 'extensions' ? '扩展' : view === 'settings' ? '设置' : view === 'search' ? '发现' : discoveryDetail ? discoveryDetail.name : showTracks ? (isLocal && state?.playlistId === 'musxi:local' ? '本地歌曲整合' : playlistTitle) : '音乐库'}</h1>
      </div><div className="header-actions" ref={view === 'extensions' ? setExtensionHeaderActions : undefined}>
        {view === 'recent' && <Button variant="ghost" className="playlist-play-button" disabled={pending || !state?.recent?.length} onClick={()=>void lib.recentClear()}>清空记录</Button>}
        {view === 'library' && showTracks && <Button variant="ghost" className="playlist-play-button" aria-label="播放歌单" title="播放歌单"
          disabled={busy || playlistReadFailed || state?.playlistLoading || state?.playlistIncomplete || !state?.trackCount ||
            (!isLocal && !state?.connected && !guestPlatform && !state?.playlistId.startsWith('ext:')) ||
            (!!discoveryDetail && state?.playlistId !== discoveryDetail.id)} onClick={() => {
            if (guestPlatform) signIn(guestPlatform);
            else if (state) void lib.playPlaylist(state.playlistId);
          }}>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z"/></svg><span>播放</span>
        </Button>}
        {isLocal && showTracks && <Button variant="ghost" className="playlist-play-button" disabled={busy} aria-live="polite" onClick={() => { if(state) { setRescanning(true); void lib.rescanLocal(state.playlistId); } }}>{rescanning && busy ? '扫描中…' : '重新扫描'}</Button>}
        {(view === 'recent' || view === 'search' || showTracks) && <form className="collection-search" onSubmit={event => { event.preventDefault(); void searchSongs(); }}>
          {view === 'search' && musicSources.length > 0 && <select aria-label="搜索音源" value={searchSource}
            onChange={event => setSearchSource(event.currentTarget.value)}>
            <option value="">内置音源</option>
            {musicSources.map(source => <option key={source.id} value={source.id}>{source.name}</option>)}
          </select>}
          <Button variant="unstyled" type="submit" disabled={busy || !(view !== 'search' ? playlistQuery : query).trim()} aria-label="搜索"><svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.6" fill="none" stroke="currentColor" strokeWidth="2"/><path d="m16 16 5 5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg></Button>
          <input value={view !== 'search' ? playlistQuery : query} onChange={event => {
            if (view !== 'search') { resetScroll(); setPlaylistQuery(event.currentTarget.value); }
            else if (!event.currentTarget.value) clearDiscoverySearch();
            else setQuery(event.currentTarget.value);
          }} maxLength={120} placeholder={view !== 'search' ? '搜索此列表中的歌曲、歌手或专辑…' : '搜索歌曲、歌手或专辑…'} aria-label="搜索歌曲、歌手或专辑"/>
          {(view === 'search' ? query : playlistQuery) && <Button variant="unstyled" type="button" className="search-clear" aria-label="清除搜索内容" title="清除搜索内容" onClick={event => {
            if (view === 'search') clearDiscoverySearch();
            else { resetScroll(); setPlaylistQuery(''); }
            event.currentTarget.form?.querySelector('input')?.focus();
          }}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg></Button>}
        </form>}
      </div></header>}
      {view !== 'recent' && isDemoMode() && <p className="demo-notice">演示模式：播放进度与导入文件夹均为模拟，不播放真实音频、不读取真实文件、不登录真实账号；刷新页面后重置。</p>}
      {view === 'settings' && <nav className="library-sections settings-sections" aria-label="设置分类"
        style={{ '--settings-columns': 4 + Number(!!updates && !updates.unsupported) } as CSSProperties}>
        {([{ id: 'appearance', label: '外观', icon: 'M12 3a9 9 0 1 0 0 18h1a2 2 0 0 0 1.5-3.3l-.2-.2a1.5 1.5 0 0 1 1.1-2.5H18a3 3 0 0 0 3-3 9 9 0 0 0-9-9ZM8 8a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Zm5-1a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Zm4 4a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6ZM6 13a.8.8 0 1 0 0-1.6.8.8 0 0 0 0 1.6Z' },
          { id: 'playback', label: '播放', icon: 'M11 4 6 8H3v8h3l5 4V4Zm4 4a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14' },
          { id: 'shortcuts', label: '快捷键', icon: 'M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2ZM6 8h.01M10 8h.01M14 8h.01M18 8h.01M6 12h.01M10 12h.01M14 12h.01M18 12h.01M7 16h10' },
          { id: 'lyrics', label: '歌词与组件', icon: 'M6 3h12a3 3 0 0 1 3 3v12a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3ZM7 12h2m4 0h4M7 16h6m3 0h1' },
          ...(updates && !updates.unsupported ? [{ id: 'updates', label: '关于与更新', icon: 'M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20ZM12 11v6m0-10h.01' }] as const : [])] as const).map(section =>
          <Button key={section.id} variant="secondary" className="library-section" aria-pressed={settingsSection === section.id}
            onClick={() => navigate(() => { resetScroll();setSettingsSection(section.id); })}><svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d={section.icon}/></svg>{section.label}</Button>)}
      </nav>}
      {view === 'library' && !showTracks && <nav className="library-sections" aria-label="音乐库分类">
        {librarySections.map(section => <Button key={section.id} variant="secondary" className="library-section"
          aria-pressed={librarySection === section.id} onClick={() => navigate(() => {
            resetScroll(); setLibrarySection(section.id);
            setShowTracks(false);
            if(section.id === 'local') void lib.open('musxi:local');
          })}>
          <svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d={section.icon}/></svg>{section.label}
        </Button>)}
      </nav>}
      {discoveryHome && <nav className="library-sections discovery-platforms" aria-label="推荐平台">
        {discoveryPlatforms.map(platform => <Button key={platform} variant="secondary" className="library-section"
          aria-pressed={platform === discoveryPlatform} onClick={() => {
            setDiscoveryChoice(platform); localStorage.setItem('discovery-platform', platform); resetScroll();
          }}>{platformNames[platform]}</Button>)}
      </nav>}
      {renderPageBody(<>
      {isLocal && !showTracks && <div className="playlist-grid local-import-grid">
        <Button variant="ghost" className="playlist local-all" disabled={busy} onClick={() => void open('musxi:local')}>
          <CoverImage url=""/><div className="playlist-info"><strong>本地歌曲整合</strong>{state?.playlistId === 'musxi:local' && <span>{state.trackCount} 首</span>}</div>
        </Button>
        {state?.localPlaylists?.map(list => <Button key={list.id} variant="ghost" className="playlist" disabled={busy} onClick={() => void open(list.id)}>
          <CoverImage url={list.cover}/><div className="playlist-info"><strong>{list.name}</strong><span>{list.count} 首{list.platform && ` · ${musicPlatformName(list.platform, list.platformLabel)}`}</span></div>
        </Button>)}
        <TooltipProvider delayDuration={300}>
        <Tooltip><TooltipTrigger asChild>
          <Button variant="ghost" className="playlist local-import" disabled={busy} onClick={lib.importLocal}>
            <span className="cover placeholder" aria-hidden="true"><svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8"><path d="M3 7V5a2 2 0 0 1 2-2h5l2 3h7a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7Z"/><path d="M12 10v6m-3-3h6"/></svg></span>
            <div className="playlist-info"><strong>{state?.busy ? '正在导入…' : '导入音乐文件夹'}</strong></div>
          </Button>
        </TooltipTrigger><TooltipContent side="bottom"><strong>支持的音乐格式</strong>
          <div>MP3、WAV、FLAC、AAC、M4A / MP4、OGG / OGA、Opus、WMA、DSF（含 DSD512）</div>
          <small>包含子文件夹，重复文件不会重复导入；具体编码须受当前解码器支持。</small>
        </TooltipContent></Tooltip>
      </TooltipProvider>
        <Dialog open={removeFoldersOpen} onOpenChange={setRemoveFoldersOpen}>
          <DialogTrigger asChild><Button variant="ghost" className="playlist local-import local-remove" disabled={busy}>
            <span className="cover placeholder" aria-hidden="true"><svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8"><path d={trashIcon}/></svg></span>
            <div className="playlist-info"><strong>移除音乐文件夹</strong></div>
          </Button></DialogTrigger>
          <DialogContent className="local-folder-dialog">
            <DialogTitle>移除音乐文件夹</DialogTitle>
            <DialogDescription>点击文件夹名称，从音乐库移除。电脑上的音乐文件会保留。</DialogDescription>
            <div className="local-folder-options">
              {state?.localPlaylists?.length ? state.localPlaylists.map(list=><Button key={list.id} variant="secondary" disabled={busy}
                onClick={()=>void lib.removeLocalFolder(list.id)}>
                <span>{list.name}</span>
              </Button>) : <p>暂无已导入的音乐文件夹。</p>}
            </div>
            <Button variant="secondary" onClick={()=>setRemoveFoldersOpen(false)}>关闭</Button>
          </DialogContent>
        </Dialog>
      </div>}
      {view === 'extensions' ? <ExtensionsView wallpaper={dynamicWallpaper} headerActions={extensionHeaderActions}/> : view === 'settings' ? settingsSection === 'updates' && updates ? <UpdateSettings updates={updates}/> : settingsSection === 'shortcuts' ? <ShortcutSettings shortcuts={shortcuts} overlayEnabled={overlay.state.enabled}/> : settingsSection === 'lyrics' ? <><LyricsSettings coverUrl={state?.now?.cover}/><FullscreenAppOverlaySettings overlay={overlay} onShortcutSettings={() => navigate(() => { resetScroll(); jumpToFullscreenAppShortcuts.current = true; setSettingsSection('shortcuts'); })}/></> : settingsSection === 'playback' ? <PlaybackSettings/> : <AppearanceSettings appearance={appearance ?? { mode: theme === 'dark' || theme === 'glass' ? 'dark' : 'light', transparent: theme === 'glass' || theme === 'glass-light', tone: 'green' }} onAppearance={onAppearance ?? (() => {})} transparency={transparency} onTransparency={onTransparency ?? (() => {})}
        wallpaper={wallpaper} wallpaperEnabled={wallpaperEnabled} onWallpaperEnabled={onWallpaperEnabled} playerTransparent={playerTransparent} onPlayerTransparent={onPlayerTransparent} liquidGlass={liquidGlass} onLiquidGlass={onLiquidGlass}
        dynamicWallpaperEnabled={dynamicWallpaper.settings.enabled} onDynamicWallpaper={() => navigate(() => {resetScroll();setView('extensions');setShowTracks(false);dynamicWallpaper.setManager(dynamicWallpaper.settings.enabled);})}/> : view === 'library' && !showTracks ? <>
        {!isLocal && <>
          {musicSources.map(source => <Button key={source.id} variant="secondary" disabled={busy}
            onClick={() => void lib.sourceCollections(source.id)}>加载 {source.name} 的歌单</Button>)}
          <LibraryPlaylistGrid state={state} visiblePlaylists={visiblePlaylists} created={librarySection === 'created'}
            busy={busy} signedOut={signedOut && !visiblePlaylists.some(list => list.id.startsWith('ext:'))} playlistsLoading={playlistsLoading} skeletonCount={skeletonCount}
            open={open} signIn={() => { setAccountPlatform(null); setAccount(true); }}/>
        </>}
      </> : discoveryHome ? <DiscoveryView platform={discoveryPlatform} library={lib} open={list => void openDiscovery(list)} signIn={signIn} menuId={menuId} menu={menu}
        closeMenu={id => setMenuId(current => current === id ? '' : current)}/> : <>
        <div className="track-table" role="table" aria-label={view === 'recent' ? '最近播放' : view === 'library' ? discoveryDetail?.name || playlistTitle : '搜索结果'}>
          <div className="track-table-head track-row" role="row"><span role="columnheader" aria-label="序号"/><span aria-hidden="true"/><span role="columnheader">歌曲</span><span role="columnheader">歌手</span><span role="columnheader">专辑</span><span role="columnheader">时长</span><span aria-hidden="true"/></div>
          <div ref={songScroll} className={`song-scroll${scrollbarVisible ? ' scrollbar-visible' : ''}`} onScroll={checkLoadMore}>
          <div ref={songList} className="song-list" role="rowgroup" style={{ position: 'relative', height: virtualSongs.getTotalSize() }}>{virtualSongs.getVirtualItems().map(item => {
            const song = rows[item.index];
            return <LibraryTrackRow key={song.id} song={song} index={item.index} offset={item.start - listOffset}
              measureElement={virtualSongs.measureElement} view={view} isLocal={isLocal} library={lib} playback={playback}
              onResume={onResume} signIn={guestPlatform ? () => signIn(guestPlatform) : undefined} menuSelected={menuId === song.id} menu={menu}
              closeMenu={id => setMenuId(current => current === id ? '' : current)}/>;
          })}</div>
          {discoveryDetail && !songsLoading && ((state?.playlistId === discoveryDetail.id && state.playlistIncomplete) || error) && <div className="discovery-status" role="status">
            <span>{error || '歌单未完整加载'}</span><Button variant="ghost" disabled={busy} onClick={() => void openDiscovery(discoveryDetail)}>重试</Button>
          </div>}
          {!rows.length && (songsLoading ? <div className="track-loading" role="status" aria-label="正在加载歌曲列表">
            {Array.from({ length: trackSkeletonCount }, (_, index) => <div key={index} className="song track-row track-skeleton" aria-hidden="true">
              <i className="track-index"/><i className="cover"/><i className="track-name"/><i className="track-artist"/>
              <i className="track-album"/><i className="track-duration"/><span className="song-actions"/>
            </div>)}
          </div> : <p className="empty-tracks" role={showPlaylistError ? 'status' : undefined}>{emptyTracksLabel}</p>)}
          </div>
        </div>
      </>}
      </>)}
    </div>
    {account && <AccountDialog key={accountPlatform || 'chooser'} open={account} onOpenChange={setAccount} initialPlatform={accountPlatform} library={lib}/>}
  </section></SidebarProvider>;
}
