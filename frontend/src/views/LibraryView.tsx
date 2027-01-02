import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { animate } from 'motion/mini';
import { AccountDialog } from '../components/AccountDialog';
import PlaylistHeroHeader from '../components/library/PlaylistHeroHeader';
import PageHeader from '../components/shell/PageHeader';
import { SidebarProvider } from '../components/ui/sidebar';
import type { Appearance } from '../composables/appearance';
import type { AppUpdates } from '../composables/useAppUpdates';
import type { DynamicWallpaperController } from '../composables/useDynamicWallpaper';
import { useExtensionCatalog } from '../composables/useExtensionCatalog';
import { useLowPowerMode } from '../composables/useLowPowerMode';
import type { useFullscreenAppOverlay } from '../composables/useFullscreenAppOverlay';
import type { useLibrary } from '../composables/useLibrary';
import type { ShortcutsController } from '../composables/useShortcuts';
import { createUpdateFocusRouteTracker } from '../composables/updateFocusRequest';
import type { WallpaperController } from '../composables/useWallpaper';
import { useAppShellContext } from '../contexts/AppShellContext';
import { isDemoMode } from '../demo/context.ts';
import {
  readPlaylistLoadingCount,
  readTrackLoadingCount,
  rememberPlaylistLoadingCounts,
  rememberTrackLoadingCount,
} from '../lib/playlistLoadingCounts';
import { isCurrentSong } from '../lib/songPlayback';
import { isBuiltinMusicPlatform, musicPlatformName, type BuiltinMusicPlatform as MusicPlatform, type Track } from '../native/library';
import type { PlayerState } from '../native/types';
import type { Theme } from '../native/window';
import { hasMoreTracks } from '../stores/pagination';
import type { PlayerMetaSnapshot } from '../stores/playerStore';
import { useSearchVm } from '../viewmodels/searchVm';
import {
  DEFAULT_SHELL_ROUTE,
  goBackFromRoute,
  projectShellRoute,
  resolvePageHeaderSpec,
  routeNavigationKey,
  type LibrarySection,
  type SettingsSection,
  type ShellRoute,
} from '../viewmodels/shellNavigation';
import {
  buildSidebarNavigation,
  type SidebarChildItem,
  type SidebarPrimaryId,
} from '../viewmodels/sidebarNavigation';
import { useTrackListVm } from '../viewmodels/trackListVm';
import { discoveryPlatforms } from './DiscoveryView';
import ExtensionsView from './ExtensionsView';
import LibraryCollectionsView from './library/LibraryCollectionsView';
import LibrarySidebar from './library/LibrarySidebar';
import TrackListContainer from './library/TrackListContainer';
import { PageSession } from './PageSession';
import SearchWorkspace from './search/SearchWorkspace';
import SettingsWorkspace from './settings/SettingsWorkspace';

export type LibraryCommandRequest =
  | { id: number; kind: 'route'; route: ShellRoute }
  | { id: number; kind: 'playlist'; playlistId: string; section: LibrarySection }
  | { id: number; kind: 'search'; query: string };

export default function LibraryView(props: {
  library?: ReturnType<typeof useLibrary>; theme?: Theme; appearance?: Appearance; onAppearance?: (next: Appearance) => void;
  transparency?: number; onTransparency?: (value: number) => void; updates?: AppUpdates; showUpdates?: number;
  commandRequest?: LibraryCommandRequest | null;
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
  const commandRequest = props.commandRequest ?? null;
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
  const [lowPowerMode] = useLowPowerMode();
  const lowPowerModeRef = useRef(lowPowerMode);
  lowPowerModeRef.current = lowPowerMode;
  const dynamicWallpaper = props.dynamicWallpaper ?? ctx?.dynamicWallpaper;
  if (!lib || !shortcuts || !overlay || !dynamicWallpaper) {
    throw new Error('LibraryView requires AppShellProvider or explicit library/shortcuts/overlay/dynamicWallpaper props');
  }
  const resolvedLib = lib;
  const { state, error, pending, page } = resolvedLib;

  const [route, setRoute] = useState<ShellRoute>(DEFAULT_SHELL_ROUTE);
  const lastLibrarySection = useRef<LibrarySection>('created');
  const lastSettingsSection = useRef<SettingsSection>('appearance');
  const projected = projectShellRoute(route);
  const {
    view,
    showTracks,
    librarySection,
    settingsSection,
    requestedPlaylist,
    discoveryDetail,
    discoveryHome,
    isLocal,
    fixedPageHeader,
  } = projected;

  const search = useSearchVm({ library: lib, view, showTracks });
  const catalog = useExtensionCatalog(view, dynamicWallpaper);
  const { musicSources, searchSource, setSearchSource } = catalog;
  const [extensionHeaderActions, setExtensionHeaderActions] = useState<HTMLDivElement | null>(null);
  const [query, setQuery] = useState('');
  const [playlistQuery, setPlaylistQuery] = useState('');
  const [playlistOpenRejected, setPlaylistOpenRejected] = useState(false);
  const [discoveryChoice, setDiscoveryChoice] = useState<MusicPlatform | undefined>(() =>
    discoveryPlatforms.find(platform => platform === localStorage.getItem('discovery-platform')));
  const discoveryPlatform = discoveryChoice || discoveryPlatforms.find(platform =>
    state?.accounts?.some(account => account.platform === platform && account.connected)) || 'kugou';
  const guestPlatform = isBuiltinMusicPlatform(discoveryDetail?.platform) && !state?.accounts?.some(account =>
    account.platform === discoveryDetail.platform && account.connected) ? discoveryDetail.platform : undefined;

  const [removeFoldersOpen, setRemoveFoldersOpen] = useState(false);
  const [rescanning, setRescanning] = useState(false);
  const [account, setAccount] = useState(false);
  const [menuId, setMenuId] = useState('');
  const [accountPlatform, setAccountPlatform] = useState<MusicPlatform | null>(null);
  const jumpToFullscreenAppShortcuts = useRef(false);
  const updateFocusTrackerRef = useRef(createUpdateFocusRouteTracker());
  const consumeUpdateFocus = useCallback((requestId: number) => {
    updateFocusTrackerRef.current.consume(requestId);
  }, []);
  const isUpdatesRoute = route.kind === 'settings' && route.section === 'updates';
  useLayoutEffect(() => {
    updateFocusTrackerRef.current.syncRoute(isUpdatesRoute, showUpdates);
  }, [isUpdatesRoute, showUpdates]);
  const content = useRef<HTMLDivElement>(null);
  const pageScroll = useRef<HTMLDivElement>(null);
  const busy = pending || !!state?.busy;
  const layoutKey = `${!!guestPlatform}:${!!error}:${isDemoMode()}`;

  const {
    rows,
    playlistFilter,
    flushPlaylistFilter,
    waitingForPlaylist,
    songScroll,
    songList,
    virtualSongs,
    listOffset,
    skeletonPageRows,
    scrollbarVisible,
    scrollPlaylist,
    checkLoadMore,
    resetScroll,
  } = useTrackListVm({
    library: lib,
    view,
    showTracks,
    requestedPlaylist,
    playlistOpenRejected,
    playlistQuery,
    search,
    isLocal,
    busy,
    layoutKey,
    widthSource: 'hybrid',
    contentRef: content,
    pageScrollRef: pageScroll,
  });

  useEffect(() => {
    if (showUpdates) {
      navigate(() => {
        resetScroll();
        lastSettingsSection.current = 'updates';
        setRoute({ kind: 'settings', section: 'updates' });
      });
    }
  }, [showUpdates]);

  useEffect(() => {
    const blurSearch = (event: PointerEvent) => {
      const box = content.current?.querySelector('.collection-search');
      const focused = document.activeElement;
      const target = event.target instanceof Element ? event.target : null;
      if (target?.closest('[data-slot="select-content"]')) return;
      if (box && focused instanceof HTMLElement && box.contains(focused) && event.target instanceof Node && !box.contains(event.target)) {
        focused.blur();
      }
    };
    document.addEventListener('pointerdown', blurSearch, true);
    return () => document.removeEventListener('pointerdown', blurSearch, true);
  }, []);

  useEffect(() => { if (!busy) setRescanning(false); }, [busy]);
  useEffect(() => {
    if (!state) return;
    rememberTrackLoadingCount(localStorage, state, pending, error);
    rememberPlaylistLoadingCounts(localStorage, state, pending, error);
  }, [state, pending, error]);

  const signedOut = !!state && !state.connected && !state.playlistsRefreshing && !busy && !error &&
    (['kugou', 'netease', 'qq'] as const).every(p => {
      const a = state.accounts?.find(item => item.platform === p);
      return a?.connected === false && !a.error;
    });
  const visiblePlaylists = state?.playlists
    .filter(list => (librarySection === 'created' ? list.editable : librarySection === 'saved' ? !list.editable : false))
    .sort((a, b) => (librarySection === 'created' ? Number(!!b.favorite) - Number(!!a.favorite) : 0)) ?? [];
  const playlistReadFailed = view === 'library' && showTracks &&
    (playlistOpenRejected || (!discoveryDetail && waitingForPlaylist) || (!!state?.playlistIncomplete && (!discoveryDetail || state?.playlistId === discoveryDetail.id)));
  const playlistTitle = waitingForPlaylist
    ? state?.playlists.find(list => list.id === requestedPlaylist)?.name || (requestedPlaylist === 'musxi:cloud-favorites' ? '云端收藏整合' : '歌单')
    : state?.playlistName;
  const songsLoading = view !== 'recent' && !error && (!state || (view === 'library' && (busy || state.playlistLoading)) || (view === 'search' && search.pending));
  const showPlaylistError = playlistReadFailed && (playlistOpenRejected || waitingForPlaylist || !state?.trackCount);
  const emptyTracksLabel = showPlaylistError ? '歌单加载失败' : ((view === 'library' || view === 'recent') && !!playlistFilter)
    ? ((view === 'library' && hasMoreTracks(page, state) && !error) ? '正在搜索歌单…' : playlistReadFailed ? '已加载歌曲中无匹配结果' : '未找到匹配的歌曲')
    : view === 'search'
      ? (search.status === 'failed' ? '搜索失败，请重试' : search.status === 'cancelled' ? '搜索已取消' : (search.status === 'completed' && search.query) ? `未找到“${search.query}”相关歌曲` : '暂无歌曲')
      : '暂无歌曲';
  const trackSkeletonCount = view === 'library'
    ? Math.min(skeletonPageRows, readTrackLoadingCount(localStorage, state, requestedPlaylist || state?.playlistId || ''))
    : skeletonPageRows;
  const starting = !!state && !state.connected && !state.accounts?.length &&
    (state.status === '登录后，把收藏带到这里。' || state.status === '正在连接本机接口…');
  const accountError = (!state && error) || state?.accounts?.some(item => item.error);
  const readingAccounts = !state || state.status === '正在连接本机接口…' || state.accounts?.some(item => item.verifying);
  const accountStatus = accountError ? '账号状态异常，点击查看' : readingAccounts ? '正在读取账号…' : undefined;
  const playlistsLoading = !error && (!state || (!state.playlists.length && (state.playlistsRefreshing ?? (busy || starting))));
  const skeletonCount = playlistsLoading
    ? (visiblePlaylists.length ? visiblePlaylists.length + Number(librarySection === 'created') : readPlaylistLoadingCount(localStorage, starting ? null : state, librarySection))
    : 6;

  const renderPageBody = (children: ReactNode) => fixedPageHeader
    ? <div ref={pageScroll} className={`page-scroll${scrollbarVisible ? ' scrollbar-visible' : ''}`}>{children}</div>
    : children;

  const navigationKey = routeNavigationKey(route);
  const [navigationRevision, setNavigationRevision] = useState(0);
  const previousNavigation = useRef(navigationKey);
  const transition = useRef<ReturnType<typeof animate> | null>(null);
  const navigationRequest = useRef(0);
  const pageTargets = () => content.current ? Array.from(content.current.children).filter(el => !el.matches('header,nav')) : [];

  function navigate(update: () => void) {
    ++navigationRequest.current;
    transition.current?.cancel();
    update();
    setNavigationRevision(value => value + 1);
  }

  useEffect(() => () => {
    ++navigationRequest.current;
    transition.current?.cancel();
  }, []);

  useLayoutEffect(() => {
    if (previousNavigation.current === navigationKey && !navigationRevision) return;
    previousNavigation.current = navigationKey;
    transition.current?.cancel();
    if (lowPowerModeRef.current || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    transition.current = animate(pageTargets(), { opacity: [0, 1] }, { duration: 0.11, ease: 'easeOut' });
    return () => transition.current?.cancel();
  }, [navigationKey, navigationRevision]);

  useLayoutEffect(() => {
    if (route.kind !== 'settings' || route.section !== 'shortcuts' || !jumpToFullscreenAppShortcuts.current) return;
    pageScroll.current?.querySelector('#fullscreen-app-overlay-shortcuts')?.scrollIntoView({ block: 'start' });
    jumpToFullscreenAppShortcuts.current = false;
  }, [route, navigationRevision]);

  const lastCommandIdRef = useRef(0);
  useEffect(() => {
    if (!commandRequest || commandRequest.id === lastCommandIdRef.current) return;
    lastCommandIdRef.current = commandRequest.id;
    if (commandRequest.kind === 'search') {
      const q = commandRequest.query.trim();
      if (!q) return;
      setQuery(q);
      navigate(() => setRoute({ kind: 'discovery-search' }));
      void search.submit(q, searchSource);
      return;
    }
    if (commandRequest.kind === 'playlist') {
      open(commandRequest.playlistId, commandRequest.section);
      return;
    }
    const next = commandRequest.route;
    navigate(() => {
      resetScroll();
      if (next.kind === 'library-collections') {
        lastLibrarySection.current = next.section;
        if (next.section === 'local') void lib.open('musxi:local');
      } else if (next.kind === 'settings') {
        lastSettingsSection.current = next.section;
      } else if (next.kind === 'discovery-home') {
        setQuery('');
      }
      setRoute(next);
    });
  }, [commandRequest]);

  function open(id: string, section: LibrarySection) {
    // Switch immediately and open the requested playlist.
    navigate(() => {
      const request = navigationRequest.current;
      resetScroll();
      setPlaylistQuery('');
      setPlaylistOpenRejected(false);
      lastLibrarySection.current = section;
      setRoute({ kind: 'library-playlist', section, playlistId: id });
      void resolvedLib.open(id, () => {
        if (request === navigationRequest.current) setPlaylistOpenRejected(true);
      });
    });
  }

  function signIn(platform: MusicPlatform) {
    if (busy) return;
    setAccountPlatform(platform);
    setAccount(true);
    void resolvedLib.login(platform);
  }

  function clearDiscoverySearch() {
    ++navigationRequest.current;
    transition.current?.cancel();
    resetScroll();
    setQuery('');
    search.clear();
    setRoute(current =>
      current.kind === 'discovery-home' || current.kind === 'discovery-search' || current.kind === 'discovery-detail'
        ? { kind: 'discovery-home' }
        : current,
    );
  }

  async function openDiscovery(list: Track) {
    const request = ++navigationRequest.current;
    transition.current?.cancel();
    resetScroll();
    setPlaylistQuery('');
    setPlaylistOpenRejected(false);
    setRoute({ kind: 'discovery-detail', playlist: list });
    await resolvedLib.open(list.id, () => {
      if (request === navigationRequest.current) setPlaylistOpenRejected(true);
    });
    if (request === navigationRequest.current) resetScroll();
  }

  async function searchSongs() {
    resetScroll();
    if (!query.trim() || view !== 'search' || busy || search.pending) return;
    navigate(() => setRoute({ kind: 'discovery-search' }));
    await search.submit(query, searchSource);
  }

  const handleSelectSidebarPrimary = (id: SidebarPrimaryId) => {
    switch (id) {
      case 'discovery':
        navigate(() => {
          resetScroll();
          setQuery('');
          search.clear();
          setRoute({ kind: 'discovery-home' });
        });
        break;
      case 'library':
        navigate(() => {
          resetScroll();
          setRoute({ kind: 'library-collections', section: lastLibrarySection.current });
        });
        break;
      case 'recent':
        navigate(() => {
          resetScroll();
          setPlaylistQuery('');
          setRoute({ kind: 'recent' });
        });
        break;
      case 'extensions':
        navigate(() => {
          resetScroll();
          setRoute({ kind: 'extensions' });
        });
        break;
      case 'settings':
        navigate(() => {
          resetScroll();
          setRoute({ kind: 'settings', section: lastSettingsSection.current });
        });
        break;
    }
  };

  const handleSelectSidebarChild = (item: SidebarChildItem) => {
    if (item.kind === 'library-section') {
      navigate(() => {
        resetScroll();
        lastLibrarySection.current = item.section;
        setRoute({ kind: 'library-collections', section: item.section });
        if (item.section === 'local') void lib.open('musxi:local');
      });
      return;
    }
    open(item.playlistId, item.section);
  };

  const handleHeaderBack = () => {
    navigate(() => {
      const next = goBackFromRoute(route);
      if (route.kind === 'discovery-detail') {
        resetScroll();
        setQuery('');
        search.clear();
      } else {
        resetScroll();
      }
      setRoute(next);
    });
  };

  const headerSpec = resolvePageHeaderSpec(route, {
    dynamicWallpaperManagerActive: dynamicWallpaper.manager && dynamicWallpaper.settings.enabled,
    playlistTitle,
  });

  const sidebarGroups = useMemo(
    () => buildSidebarNavigation({ route, state, busy }),
    [route, state, busy],
  );

  const menu = async (id: string) => { setMenuId(id); await lib.menu(id); };
  const closeMenu = (id: string) => setMenuId(current => (current === id ? '' : current));
  const trackListProps = {
    library: lib, state, error, busy, rows, songScroll, songList, virtualSongs, listOffset, scrollbarVisible,
    onScroll: checkLoadMore, playback, onResume, menuId, onMenu: menu, onCloseMenu: closeMenu, songsLoading, trackSkeletonCount, showPlaylistError, emptyTracksLabel,
  };

  const isPlaylistDetailRoute = route.kind === 'library-playlist' || route.kind === 'discovery-detail';
  const isDiscoverySearchMode = headerSpec.searchMode === 'discovery';
  const searchValue = isDiscoverySearchMode ? query : playlistQuery;
  const playPlaylistDisabled = busy || playlistReadFailed || state?.playlistLoading || state?.playlistIncomplete ||
    !state?.trackCount || (!isLocal && !state?.connected && !guestPlatform && !state?.playlistId.startsWith('ext:')) ||
    (!!discoveryDetail && state?.playlistId !== discoveryDetail.id);
  const handlePlayPlaylist = () => {
    if (guestPlatform) signIn(guestPlatform);
    else if (state) void lib.playPlaylist(state.playlistId);
  };
  const handleRescanLocal = () => {
    if (state) {
      setRescanning(true);
      void lib.rescanLocal(state.playlistId);
    }
  };
  const handlePlaylistSearchChange = (value: string) => {
    resetScroll();
    setPlaylistQuery(value);
  };
  const handlePlaylistSearchClear = () => {
    resetScroll();
    setPlaylistQuery('');
  };
  const handlePlaylistSearchSubmit = () => {
    resetScroll();
    flushPlaylistFilter();
  };

  const renderWorkspace = (): ReactNode => {
    switch (route.kind) {
      case 'extensions':
        return renderPageBody(<ExtensionsView catalog={catalog} wallpaper={dynamicWallpaper} headerActions={extensionHeaderActions} />);
      case 'settings':
        return (
          <SettingsWorkspace
            settingsSection={settingsSection}
            onSelectSection={section => navigate(() => {
              resetScroll();
              lastSettingsSection.current = section;
              setRoute({ kind: 'settings', section });
            })}
            theme={theme}
            appearance={appearance}
            onAppearance={onAppearance}
            transparency={transparency}
            onTransparency={onTransparency}
            updates={updates}
            showUpdates={updateFocusTrackerRef.current.pendingRequest(showUpdates)}
            onConsumeShowUpdates={consumeUpdateFocus}
            shortcuts={shortcuts}
            overlay={overlay}
            coverUrl={state?.now?.cover}
            wallpaper={wallpaper}
            wallpaperEnabled={wallpaperEnabled}
            onWallpaperEnabled={onWallpaperEnabled}
            playerTransparent={playerTransparent}
            onPlayerTransparent={onPlayerTransparent}
            liquidGlass={liquidGlass}
            onLiquidGlass={onLiquidGlass}
            dynamicWallpaper={dynamicWallpaper}
            onJumpToOverlayShortcuts={() => navigate(() => {
              resetScroll();
              jumpToFullscreenAppShortcuts.current = true;
              lastSettingsSection.current = 'shortcuts';
              setRoute({ kind: 'settings', section: 'shortcuts' });
            })}
            onOpenDynamicWallpaper={() => navigate(() => {
              resetScroll();
              setRoute({ kind: 'extensions' });
              dynamicWallpaper.setManager(dynamicWallpaper.settings.enabled);
            })}
            renderPageBody={renderPageBody}
          />
        );
      case 'library-collections':
        return (
          <LibraryCollectionsView
            librarySection={librarySection}
            onSelectSection={section => navigate(() => {
              resetScroll();
              lastLibrarySection.current = section;
              setRoute({ kind: 'library-collections', section });
              if (section === 'local') void lib.open('musxi:local');
            })}
            isLocal={isLocal}
            state={state}
            busy={busy}
            signedOut={signedOut}
            playlistsLoading={playlistsLoading}
            skeletonCount={skeletonCount}
            visiblePlaylists={visiblePlaylists}
            musicSources={musicSources}
            removeFoldersOpen={removeFoldersOpen}
            onRemoveFoldersOpenChange={setRemoveFoldersOpen}
            onOpenPlaylist={id => open(id, librarySection)}
            onPlayPlaylist={id => void lib.playPlaylist(id)}
            onImportLocal={lib.importLocal}
            onRemoveLocalFolder={id => void lib.removeLocalFolder(id)}
            onLoadSourceCollections={sourceId => void lib.sourceCollections(sourceId)}
            onOpenSignIn={() => { setAccountPlatform(null); setAccount(true); }}
            renderPageBody={renderPageBody}
          />
        );
      case 'discovery-home':
      case 'discovery-search':
        return (
          <SearchWorkspace
            discoveryHome={discoveryHome}
            discoveryPlatform={discoveryPlatform}
            onSelectDiscoveryPlatform={platform => {
              setDiscoveryChoice(platform);
              localStorage.setItem('discovery-platform', platform);
              resetScroll();
            }}
            library={lib}
            onOpenDiscovery={list => void openDiscovery(list)}
            onSignIn={signIn}
            menuId={menuId}
            onMenu={menu}
            onCloseMenu={closeMenu}
            renderPageBody={renderPageBody}
            trackListProps={trackListProps}
          />
        );
      case 'discovery-detail':
      case 'library-playlist':
      case 'recent': {
        const activePlaylistId = requestedPlaylist || state?.playlistId || '';
        const playlistMeta = route.kind === 'discovery-detail'
          ? discoveryDetail
          : route.kind === 'library-playlist'
            ? (state?.playlists.find(list => list.id === activePlaylistId)
              ?? state?.localPlaylists?.find(list => list.id === activePlaylistId)
              ?? null)
            : null;
        const isFavoriteHeart = route.kind === 'library-playlist' && activePlaylistId === 'musxi:cloud-favorites';
        const isLocalIntegrated = route.kind === 'library-playlist' && activePlaylistId === 'musxi:local';
        const heroTitle = isLocalIntegrated
          ? '本地歌曲整合'
          : route.kind === 'discovery-detail'
            ? (discoveryDetail?.name || playlistTitle || '推荐歌单')
            : (playlistMeta?.name || playlistTitle || (isFavoriteHeart ? '云端收藏整合' : '歌单'));
        const heroCover = playlistMeta?.cover || '';
        const heroEyebrow = route.kind === 'discovery-detail'
          ? '推荐歌单'
          : isFavoriteHeart
            ? '云端收藏'
            : (isLocal || isLocalIntegrated)
              ? '本地目录'
              : '歌单详情';
        const heroTrackCount = state?.playlistId === activePlaylistId && typeof state?.trackCount === 'number'
          ? state.trackCount
          : (typeof playlistMeta?.count === 'number' ? playlistMeta.count : undefined);
        const heroSubtitle = playlistMeta?.platform
          ? musicPlatformName(playlistMeta.platform, playlistMeta.platformLabel)
          : undefined;
        const currentTrackIndex = rows.findIndex(song => isCurrentSong(song, playback, state?.now));
        return (
          <>
            {(route.kind === 'library-playlist' || route.kind === 'discovery-detail') && (
              <PlaylistHeroHeader
                title={heroTitle}
                titleTabIndex={headerSpec.titleTabIndex}
                cover={heroCover}
                eyebrow={heroEyebrow}
                trackCount={heroTrackCount}
                subtitle={heroSubtitle}
                isFavoriteHeart={isFavoriteHeart}
                showPlayPlaylist={headerSpec.showPlayPlaylist}
                onPlayPlaylist={handlePlayPlaylist}
                playPlaylistDisabled={playPlaylistDisabled}
                showLocateCurrent={currentTrackIndex >= 0}
                onLocateCurrent={() => {
                  if (currentTrackIndex >= 0) {
                    virtualSongs.scrollToIndex(currentTrackIndex, { align: 'center', behavior: lowPowerMode ? 'auto' : 'smooth' });
                  }
                }}
                showRescanLocal={headerSpec.showRescanLocal}
                onRescanLocal={handleRescanLocal}
                rescanLocalDisabled={busy || waitingForPlaylist || playlistOpenRejected}
                rescanningLabel={rescanning && busy ? '扫描中…' : '重新扫描'}
                searchValue={playlistQuery}
                onSearchChange={handlePlaylistSearchChange}
                onSearchSubmit={handlePlaylistSearchSubmit}
                onSearchClear={handlePlaylistSearchClear}
                searchDisabled={busy || !playlistQuery.trim()}
              />
            )}
            <TrackListContainer
              {...trackListProps}
              view={route.kind === 'recent' ? 'recent' : 'library'}
              ariaLabel={route.kind === 'recent' ? '最近播放' : discoveryDetail?.name || playlistTitle}
              isLocal={isLocal}
              discoveryDetail={discoveryDetail}
              onRetryDiscovery={list => void openDiscovery(list)}
              signIn={guestPlatform ? () => signIn(guestPlatform) : undefined}
            />
          </>
        );
      }
    }
  };

  return (
    <PageSession playback={playback}>
      <SidebarProvider asChild>
        <section className="library-shell" data-theme={theme}>
          <LibrarySidebar
            groups={sidebarGroups}
            state={state}
            accountStatus={accountStatus}
            liquidGlass={liquidGlass && !lowPowerMode}
            updates={updates}
            hideUpdateDot={!!ctx?.compact || !!ctx?.lyricsOpen}
            onOpenUpdates={ctx?.onOpenUpdates}
            onOpenAccountManager={() => {
              setAccountPlatform(null);
              setAccount(true);
            }}
            onSelectPrimary={handleSelectSidebarPrimary}
            onSelectChild={handleSelectSidebarChild}
          />
          <div
            ref={content}
            data-scroll-playlist={scrollPlaylist || undefined}
            className={`library-content${fixedPageHeader ? ' fixed-page-header' : ''}${scrollbarVisible ? ' scrollbar-visible' : ''}`}
            onScroll={checkLoadMore}
          >
            <PageHeader
              spec={headerSpec}
              compactNavOnly={isPlaylistDetailRoute}
              onBack={handleHeaderBack}
              onClearRecent={() => void lib.recentClear()}
              clearRecentDisabled={pending || !state?.recent?.length}
              onPlayPlaylist={handlePlayPlaylist}
              playPlaylistDisabled={playPlaylistDisabled}
              onRescanLocal={handleRescanLocal}
              rescanLocalDisabled={busy || waitingForPlaylist || playlistOpenRejected}
              rescanningLabel={rescanning && busy ? '扫描中…' : '重新扫描'}
              onSyncLibrary={() => void lib.sync()}
              syncLibraryVisible={!!state?.connected}
              syncLibraryDisabled={busy || !!state?.playlistsRefreshing}
              extensionHeaderActionsRef={setExtensionHeaderActions}
              searchValue={searchValue}
              onSearchChange={value => {
                if (isDiscoverySearchMode) {
                  if (!value) clearDiscoverySearch();
                  else setQuery(value);
                } else {
                  resetScroll();
                  setPlaylistQuery(value);
                }
              }}
              onSearchSubmit={() => {
                if (isDiscoverySearchMode) void searchSongs();
                else handlePlaylistSearchSubmit();
              }}
              onSearchClear={() => {
                if (isDiscoverySearchMode) clearDiscoverySearch();
                else {
                  resetScroll();
                  setPlaylistQuery('');
                }
              }}
              searchDisabled={busy || (isDiscoverySearchMode && search.pending) || !searchValue.trim()}
              musicSources={musicSources}
              searchSource={searchSource}
              onSearchSourceChange={setSearchSource}
            />
            {view !== 'recent' && isDemoMode() && (
              <p className="demo-notice">演示模式：播放进度与导入文件夹均为模拟，不播放真实音频、不读取真实文件、不登录真实账号；刷新页面后重置。</p>
            )}
            {renderWorkspace()}
          </div>
          {account && (
            <AccountDialog
              key={accountPlatform || 'chooser'}
              open={account}
              onOpenChange={setAccount}
              initialPlatform={accountPlatform}
              library={lib}
            />
          )}
        </section>
      </SidebarProvider>
    </PageSession>
  );
}
