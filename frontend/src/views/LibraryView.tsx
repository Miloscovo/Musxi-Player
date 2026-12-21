import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { animate } from 'motion/mini';
import { AccountDialog } from '../components/AccountDialog';
import { Button } from '../components/ui/button';
import { SidebarProvider } from '../components/ui/sidebar';
import type { Appearance } from '../composables/appearance';
import type { AppUpdates } from '../composables/useAppUpdates';
import type { DynamicWallpaperController } from '../composables/useDynamicWallpaper';
import { useExtensionCatalog } from '../composables/useExtensionCatalog';
import type { useFullscreenAppOverlay } from '../composables/useFullscreenAppOverlay';
import type { useLibrary } from '../composables/useLibrary';
import type { ShortcutsController } from '../composables/useShortcuts';
import type { WallpaperController } from '../composables/useWallpaper';
import { useAppShellContext } from '../contexts/AppShellContext';
import { isDemoMode } from '../demo/context.ts';
import { readPlaylistLoadingCount, readTrackLoadingCount, rememberPlaylistLoadingCounts, rememberTrackLoadingCount } from '../lib/playlistLoadingCounts';
import { isBuiltinMusicPlatform, type BuiltinMusicPlatform as MusicPlatform, type Track } from '../native/library';
import type { PlayerState } from '../native/types';
import type { Theme } from '../native/window';
import { hasMoreTracks } from '../stores/pagination';
import type { PlayerMetaSnapshot } from '../stores/playerStore';
import { useSearchVm, type LibraryShellView } from '../viewmodels/searchVm';
import { useTrackListVm } from '../viewmodels/trackListVm';
import { discoveryPlatforms } from './DiscoveryView';
import ExtensionsView from './ExtensionsView';
import LibraryCollectionsView, { type LibrarySection } from './library/LibraryCollectionsView';
import LibrarySidebar from './library/LibrarySidebar';
import TrackListContainer from './library/TrackListContainer';
import { PageSession, PageToolbar } from './PageSession';
import SearchWorkspace from './search/SearchWorkspace';
import SettingsWorkspace, { type SettingsSection } from './settings/SettingsWorkspace';

export default function LibraryView(props: {
  library?: ReturnType<typeof useLibrary>; theme?: Theme; appearance?: Appearance; onAppearance?: (next: Appearance) => void;
  transparency?: number; onTransparency?: (value: number) => void; updates?: AppUpdates; showUpdates?: number;
  shortcuts?: ShortcutsController; overlay?: ReturnType<typeof useFullscreenAppOverlay>;
  playback?: PlayerMetaSnapshot | PlayerState | null; onResume?: () => void;
  wallpaper?: WallpaperController; wallpaperEnabled?: boolean; onWallpaperEnabled?: (value: boolean) => void;
  playerTransparent?: boolean; onPlayerTransparent?: (value: boolean) => void;
  liquidGlass?: boolean; onLiquidGlass?: (value: boolean) => void; dynamicWallpaper?: DynamicWallpaperController;
}) {
  const ctx = useAppShellContext();
  const lib = props.library ?? ctx?.library;
  const theme = props.theme ?? ctx?.theme ?? 'light';
  const appearance = props.appearance ?? ctx?.appearance;
  const onAppearance = props.onAppearance ?? ctx?.onAppearance;
  const transparency = props.transparency ?? ctx?.transparency ?? 50;
  const onTransparency = props.onTransparency ?? ctx?.onTransparency;
  const updates = props.updates ?? ctx?.updates;
  const showUpdates = props.showUpdates ?? 0;
  const shortcuts = props.shortcuts ?? ctx?.shortcuts;
  const overlay = props.overlay ?? ctx?.overlay;
  const playback = props.playback;
  const onResume = props.onResume;
  const wallpaper = props.wallpaper ?? ctx?.wallpaper;
  const wallpaperEnabled = props.wallpaperEnabled ?? ctx?.wallpaperEnabled;
  const onWallpaperEnabled = props.onWallpaperEnabled ?? ctx?.onWallpaperEnabled;
  const playerTransparent = props.playerTransparent ?? ctx?.playerTransparent;
  const onPlayerTransparent = props.onPlayerTransparent ?? ctx?.onPlayerTransparent;
  const liquidGlass = props.liquidGlass ?? ctx?.liquidGlass;
  const onLiquidGlass = props.onLiquidGlass ?? ctx?.onLiquidGlass;
  const dynamicWallpaper = props.dynamicWallpaper ?? ctx?.dynamicWallpaper;
  if (!lib || !shortcuts || !overlay || !dynamicWallpaper) {
    throw new Error('LibraryView requires AppShellProvider or explicit library/shortcuts/overlay/dynamicWallpaper props');
  }
  const resolvedLib = lib;
  const { state, error, pending, page } = resolvedLib;
  const [view, setView] = useState<LibraryShellView>('library'); const [showTracks, setShowTracks] = useState(false);
  const search = useSearchVm({ library: lib, view, showTracks });
  const catalog = useExtensionCatalog(view, dynamicWallpaper);
  const { musicSources, searchSource, setSearchSource } = catalog;
  const [extensionHeaderActions, setExtensionHeaderActions] = useState<HTMLDivElement | null>(null);
  const [query, setQuery] = useState(''); const [playlistQuery, setPlaylistQuery] = useState('');
  const [requestedPlaylist, setRequestedPlaylist] = useState(''); const [playlistOpenRejected, setPlaylistOpenRejected] = useState(false);
  const [discoveryPlaylist, setDiscoveryPlaylist] = useState<Track | null>(null);
  const [discoveryChoice, setDiscoveryChoice] = useState<MusicPlatform | undefined>(() =>
    discoveryPlatforms.find(platform => platform === localStorage.getItem('discovery-platform')));
  const discoveryPlatform = discoveryChoice || discoveryPlatforms.find(platform =>
    state?.accounts?.some(account => account.platform === platform && account.connected)) || 'kugou';
  const discoveryDetail = view === 'library' && showTracks ? discoveryPlaylist : null;
  const discoveryHome = view === 'search' && !showTracks;
  const guestPlatform = isBuiltinMusicPlatform(discoveryDetail?.platform) && !state?.accounts?.some(account =>
    account.platform === discoveryDetail.platform && account.connected) ? discoveryDetail.platform : undefined;
  const [librarySection, setLibrarySection] = useState<LibrarySection>('created'); const [settingsSection, setSettingsSection] = useState<SettingsSection>('appearance');
  const [removeFoldersOpen, setRemoveFoldersOpen] = useState(false); const [rescanning, setRescanning] = useState(false);
  const [account, setAccount] = useState(false); const [menuId, setMenuId] = useState('');
  const [accountPlatform, setAccountPlatform] = useState<MusicPlatform | null>(null); const jumpToFullscreenAppShortcuts = useRef(false);
  const content = useRef<HTMLDivElement>(null); const pageScroll = useRef<HTMLDivElement>(null);
  const isLocal = view === 'library' && !discoveryDetail && librarySection === 'local';
  const busy = pending || !!state?.busy;
  const layoutKey = `${!!guestPlatform}:${!!error}:${isDemoMode()}`;
  const { rows, playlistFilter, waitingForPlaylist, songScroll, songList, virtualSongs, listOffset, skeletonPageRows, scrollbarVisible, checkLoadMore, resetScroll } = useTrackListVm({
    library: lib, view, showTracks, requestedPlaylist, playlistOpenRejected, playlistQuery, search, isLocal, busy, layoutKey, contentRef: content, pageScrollRef: pageScroll,
  });
  useEffect(() => { if (showUpdates) navigate(() => { setView('settings'); setSettingsSection('updates'); setShowTracks(false); }); }, [showUpdates]);
  useEffect(() => {
    const blurSearch = (event: PointerEvent) => {
      const box = content.current?.querySelector('.collection-search'); const focused = document.activeElement;
      if (box && focused instanceof HTMLElement && box.contains(focused) && event.target instanceof Node && !box.contains(event.target)) focused.blur();
    };
    document.addEventListener('pointerdown', blurSearch, true); return () => document.removeEventListener('pointerdown', blurSearch, true);
  }, []);
  useEffect(() => { if (!busy) setRescanning(false); }, [busy]);
  useEffect(() => { if (!state) return; rememberTrackLoadingCount(localStorage, state, pending, error); rememberPlaylistLoadingCounts(localStorage, state, pending, error); }, [state, pending, error]);
  const signedOut = !!state && !state.connected && !state.playlistsRefreshing && !busy && !error && (['kugou', 'netease', 'qq'] as const).every(p => { const a = state.accounts?.find(item => item.platform === p); return a?.connected === false && !a.error; });
  const visiblePlaylists = state?.playlists.filter(list => (librarySection === 'created' ? list.editable : librarySection === 'saved' ? !list.editable : false)).sort((a, b) => (librarySection === 'created' ? Number(!!b.favorite) - Number(!!a.favorite) : 0)) ?? [];
  const playlistReadFailed = view === 'library' && showTracks &&
    (playlistOpenRejected || (!discoveryDetail && waitingForPlaylist) || (!!state?.playlistIncomplete && (!discoveryDetail || state?.playlistId === discoveryDetail.id)));
  const playlistTitle = waitingForPlaylist ? state?.playlists.find(list => list.id === requestedPlaylist)?.name || (requestedPlaylist === 'musxi:cloud-favorites' ? '云端收藏整合' : '歌单') : state?.playlistName;
  const songsLoading = view !== 'recent' && !error && (!state || (view === 'library' && (busy || state.playlistLoading)) || (view === 'search' && search.pending));
  const showPlaylistError = playlistReadFailed && (playlistOpenRejected || waitingForPlaylist || !state?.trackCount);
  const emptyTracksLabel = showPlaylistError ? '歌单加载失败' : ((view === 'library' || view === 'recent') && !!playlistFilter)
    ? ((view === 'library' && hasMoreTracks(page, state) && !error) ? '正在搜索歌单…' : playlistReadFailed ? '已加载歌曲中无匹配结果' : '未找到匹配的歌曲') : '暂无歌曲';
  const trackSkeletonCount = view === 'library' ? Math.min(skeletonPageRows, readTrackLoadingCount(localStorage, state, requestedPlaylist || state?.playlistId || '')) : skeletonPageRows;
  const starting = !!state && !state.connected && !state.accounts?.length && (state.status === '登录后，把收藏带到这里。' || state.status === '正在连接本机接口…');
  const playlistsLoading = !error && (!state || (!state.playlists.length && (state.playlistsRefreshing ?? (busy || starting))));
  const skeletonCount = playlistsLoading ? (visiblePlaylists.length ? visiblePlaylists.length + Number(librarySection === 'created') : readPlaylistLoadingCount(localStorage, starting ? null : state, librarySection)) : 6;
  const fixedPageHeader = discoveryHome || view === 'settings' || view === 'extensions' || (view === 'library' && !showTracks);
  const renderPageBody = (children: ReactNode) => fixedPageHeader ? <div ref={pageScroll} className={`page-scroll${scrollbarVisible ? ' scrollbar-visible' : ''}`}>{children}</div> : children;
  const navigationKey = JSON.stringify([view, view === 'settings' ? settingsSection : view === 'library' ? [librarySection, showTracks, showTracks ? requestedPlaylist : ''] : view === 'search' ? showTracks : '']);
  const [navigationRevision, setNavigationRevision] = useState(0); const previousNavigation = useRef(navigationKey);
  const transition = useRef<ReturnType<typeof animate> | null>(null); const navigationRequest = useRef(0);
  const pageTargets = () => content.current ? Array.from(content.current.children).filter(el => !el.matches('header,nav')) : [];
  function navigate(update: () => void) {
    const request = ++navigationRequest.current; transition.current?.cancel();
    const commit = () => { if (request !== navigationRequest.current) return; update(); setNavigationRevision(value => value + 1); };
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) { commit(); return; }
    transition.current = animate(pageTargets(), { opacity: [1, 0] }, { duration: 0.09, ease: 'easeOut' }); void transition.current.then(commit);
  }
  useEffect(() => () => { ++navigationRequest.current; transition.current?.cancel(); }, []);
  useLayoutEffect(() => {
    if (previousNavigation.current === navigationKey && !navigationRevision) return;
    previousNavigation.current = navigationKey; transition.current?.cancel();
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    transition.current = animate(pageTargets(), { opacity: [0, 1] }, { duration: 0.09, ease: 'easeOut' }); return () => transition.current?.cancel();
  }, [navigationKey, navigationRevision]);
  useLayoutEffect(() => {
    if (view !== 'settings' || settingsSection !== 'shortcuts' || !jumpToFullscreenAppShortcuts.current) return;
    pageScroll.current?.querySelector('#fullscreen-app-overlay-shortcuts')?.scrollIntoView({ block: 'start' }); jumpToFullscreenAppShortcuts.current = false;
  }, [view, settingsSection, navigationRevision]);
  async function open(id: string) {
    const request = ++navigationRequest.current; transition.current?.cancel(); resetScroll(); setPlaylistQuery(''); setRequestedPlaylist(id); setPlaylistOpenRejected(false);
    await resolvedLib.open(id, () => { if (request === navigationRequest.current) setPlaylistOpenRejected(true); });
    if (request === navigationRequest.current) navigate(() => setShowTracks(true));
  }
  function signIn(platform: MusicPlatform) { if (busy) return; setAccountPlatform(platform); setAccount(true); void resolvedLib.login(platform); }
  function clearDiscoverySearch() { resetScroll(); setQuery(''); search.clear(); setRequestedPlaylist(''); setShowTracks(false); setDiscoveryPlaylist(null); }
  async function openDiscovery(list: Track) {
    const request = ++navigationRequest.current; transition.current?.cancel(); resetScroll(); setPlaylistQuery(''); setRequestedPlaylist(list.id); setPlaylistOpenRejected(false);
    setDiscoveryPlaylist(list); setView('library'); setShowTracks(true);
    await resolvedLib.open(list.id, () => { if (request === navigationRequest.current) setPlaylistOpenRejected(true); });
    if (request === navigationRequest.current) resetScroll();
  }
  async function searchSongs() {
    resetScroll(); if (!query.trim() || view !== 'search' || busy || search.pending) return;
    navigate(() => { setView('search'); setShowTracks(true); }); await search.submit(query, searchSource);
  }
  const menu = async (id: string) => { setMenuId(id); await lib.menu(id); };
  const closeMenu = (id: string) => setMenuId(current => (current === id ? '' : current));
  const trackListProps = {
    library: lib, state, error, busy, rows, songScroll, songList, virtualSongs, listOffset, scrollbarVisible,
    onScroll: checkLoadMore, playback, onResume, menuId, onMenu: menu, onCloseMenu: closeMenu, songsLoading, trackSkeletonCount, showPlaylistError, emptyTracksLabel,
  };

  return <PageSession playback={playback}><SidebarProvider asChild><section className="library-shell" data-theme={theme}>
    <LibrarySidebar state={state} view={view} hasDiscoveryDetail={!!discoveryDetail} liquidGlass={liquidGlass}
      onAccountClick={(platform, connected) => { setAccountPlatform(platform); setAccount(true); if (!connected) void lib.login(platform); }}
      onSelectDiscovery={() => navigate(() => { clearDiscoverySearch(); setView('search'); })}
      onSelectLibrary={() => navigate(() => { resetScroll(); setRequestedPlaylist(''); setDiscoveryPlaylist(null); setView('library'); setShowTracks(false); })}
      onSelectRecent={() => navigate(() => { resetScroll(); setPlaylistQuery(''); setView('recent'); setShowTracks(false); })}
      onSelectExtensions={() => navigate(() => { resetScroll(); setView('extensions'); setShowTracks(false); })}
      onSelectSettings={() => navigate(() => { resetScroll(); setView('settings'); setShowTracks(false); })}/>
    <div ref={content} className={`library-content${fixedPageHeader ? ' fixed-page-header' : ''}${scrollbarVisible ? ' scrollbar-visible' : ''}`} onScroll={checkLoadMore}>
      {!(view === 'extensions' && dynamicWallpaper.manager && dynamicWallpaper.settings.enabled) && <header className={view === 'library' ? (showTracks ? 'playlist-header' : 'library-home-header') : view === 'extensions' ? 'extensions-header' : ''}><div className="page-heading">
        {view === 'library' && showTracks && <Button variant="unstyled" className="back-button" aria-label={discoveryDetail ? '返回发现' : '返回歌单'} onClick={() => navigate(() => {
          if (discoveryDetail) { clearDiscoverySearch(); setView('search'); } else { resetScroll(); setRequestedPlaylist(''); setShowTracks(false); }
        })}><svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><path d="m15 5-7 7 7 7" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round"/></svg></Button>}
        <h1 tabIndex={view === 'extensions' ? -1 : undefined} className={view === 'recent' ? 'recent-title' : view === 'search' ? 'discovery-title' : view === 'settings' ? 'settings-title' : view === 'extensions' ? 'extensions-title' : ''}>{view === 'recent' ? '最近播放' : view === 'extensions' ? '扩展' : view === 'settings' ? '设置' : view === 'search' ? '发现' : discoveryDetail ? discoveryDetail.name : showTracks ? (isLocal && state?.playlistId === 'musxi:local' ? '本地歌曲整合' : playlistTitle) : '音乐库'}</h1>
      </div><div className="header-actions" ref={view === 'extensions' ? setExtensionHeaderActions : undefined}>
        {view === 'library' && !showTracks && <PageToolbar/>}
        {view === 'recent' && <Button variant="unstyled" className="playlist-play-button" disabled={pending || !state?.recent?.length} onClick={() => void lib.recentClear()}>清空记录</Button>}
        {view === 'library' && showTracks && <Button variant="unstyled" className="playlist-play-button" aria-label="播放歌单" title="播放歌单"
          disabled={busy || playlistReadFailed || state?.playlistLoading || state?.playlistIncomplete || !state?.trackCount || (!isLocal && !state?.connected && !guestPlatform && !state?.playlistId.startsWith('ext:')) || (!!discoveryDetail && state?.playlistId !== discoveryDetail.id)}
          onClick={() => { if (guestPlatform) signIn(guestPlatform); else if (state) void lib.playPlaylist(state.playlistId); }}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8.5 5.5v13L19 12z"/></svg><span>播放</span></Button>}
        {isLocal && showTracks && <Button variant="unstyled" className="playlist-play-button" disabled={busy || waitingForPlaylist || playlistOpenRejected} aria-live="polite" onClick={() => { if (state) { setRescanning(true); void lib.rescanLocal(state.playlistId); } }}>{rescanning && busy ? '扫描中…' : '重新扫描'}</Button>}
        {(view === 'recent' || view === 'search' || showTracks) && <form className="collection-search" onSubmit={event => { event.preventDefault(); void searchSongs(); }}>
          {view === 'search' && musicSources.length > 0 && <select aria-label="搜索音源" value={searchSource} onChange={event => setSearchSource(event.currentTarget.value)}><option value="">内置音源</option>{musicSources.map(source => <option key={source.id} value={source.id}>{source.name}</option>)}</select>}
          <Button variant="unstyled" type="submit" disabled={busy || (view === 'search' && search.pending) || !(view !== 'search' ? playlistQuery : query).trim()} aria-label="搜索"><svg className="icon" viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.8" cy="10.8" r="6.6" fill="none" stroke="currentColor" strokeWidth="2"/><path d="m16 16 5 5" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg></Button>
          <input value={view !== 'search' ? playlistQuery : query} onChange={event => { if (view !== 'search') { resetScroll(); setPlaylistQuery(event.currentTarget.value); } else if (!event.currentTarget.value) clearDiscoverySearch(); else setQuery(event.currentTarget.value); }} maxLength={120} placeholder={view !== 'search' ? '搜索此列表中的歌曲、歌手或专辑…' : '搜索歌曲、歌手或专辑…'} aria-label="搜索歌曲、歌手或专辑"/>
          {(view === 'search' ? query : playlistQuery) && <Button variant="unstyled" type="button" className="search-clear" aria-label="清除搜索内容" title="清除搜索内容" onClick={event => { if (view === 'search') clearDiscoverySearch(); else { resetScroll(); setPlaylistQuery(''); } event.currentTarget.form?.querySelector('input')?.focus(); }}><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round"/></svg></Button>}
        </form>}
      </div></header>}
      {view !== 'recent' && isDemoMode() && <p className="demo-notice">演示模式：播放进度与导入文件夹均为模拟，不播放真实音频、不读取真实文件、不登录真实账号；刷新页面后重置。</p>}
      {view === 'extensions' ? renderPageBody(<ExtensionsView catalog={catalog} wallpaper={dynamicWallpaper} headerActions={extensionHeaderActions}/>)
        : view === 'settings' ? <SettingsWorkspace settingsSection={settingsSection} onSelectSection={section => navigate(() => { resetScroll(); setSettingsSection(section); })} theme={theme} appearance={appearance} onAppearance={onAppearance} transparency={transparency} onTransparency={onTransparency} updates={updates} shortcuts={shortcuts} overlay={overlay} coverUrl={state?.now?.cover} wallpaper={wallpaper} wallpaperEnabled={wallpaperEnabled} onWallpaperEnabled={onWallpaperEnabled} playerTransparent={playerTransparent} onPlayerTransparent={onPlayerTransparent} liquidGlass={liquidGlass} onLiquidGlass={onLiquidGlass} dynamicWallpaper={dynamicWallpaper}
          onJumpToOverlayShortcuts={() => navigate(() => { resetScroll(); jumpToFullscreenAppShortcuts.current = true; setSettingsSection('shortcuts'); })}
          onOpenDynamicWallpaper={() => navigate(() => { resetScroll(); setView('extensions'); setShowTracks(false); dynamicWallpaper.setManager(dynamicWallpaper.settings.enabled); })} renderPageBody={renderPageBody}/>
        : view === 'library' && !showTracks ? <LibraryCollectionsView librarySection={librarySection} onSelectSection={section => navigate(() => { resetScroll(); setLibrarySection(section); setShowTracks(false); if (section === 'local') void lib.open('musxi:local'); })} isLocal={isLocal} state={state} busy={busy} signedOut={signedOut} playlistsLoading={playlistsLoading} skeletonCount={skeletonCount} visiblePlaylists={visiblePlaylists} musicSources={musicSources} removeFoldersOpen={removeFoldersOpen} onRemoveFoldersOpenChange={setRemoveFoldersOpen}
          onOpenPlaylist={id => void open(id)} onImportLocal={lib.importLocal} onRemoveLocalFolder={id => void lib.removeLocalFolder(id)} onLoadSourceCollections={sourceId => void lib.sourceCollections(sourceId)} onOpenSignIn={() => { setAccountPlatform(null); setAccount(true); }} renderPageBody={renderPageBody}/>
        : view === 'search' ? <SearchWorkspace discoveryHome={discoveryHome} discoveryPlatform={discoveryPlatform} onSelectDiscoveryPlatform={platform => { setDiscoveryChoice(platform); localStorage.setItem('discovery-platform', platform); resetScroll(); }} library={lib} onOpenDiscovery={list => void openDiscovery(list)} onSignIn={signIn} menuId={menuId} onMenu={menu} onCloseMenu={closeMenu} renderPageBody={renderPageBody} trackListProps={trackListProps}/>
        : <TrackListContainer {...trackListProps} view={view === 'recent' ? 'recent' : 'library'} ariaLabel={view === 'recent' ? '最近播放' : discoveryDetail?.name || playlistTitle} isLocal={isLocal} discoveryDetail={discoveryDetail} onRetryDiscovery={list => void openDiscovery(list)} signIn={guestPlatform ? () => signIn(guestPlatform) : undefined}/>}
    </div>
    {account && <AccountDialog key={accountPlatform || 'chooser'} open={account} onOpenChange={setAccount} initialPlatform={accountPlatform} library={lib}/>}
  </section></SidebarProvider></PageSession>;
}
