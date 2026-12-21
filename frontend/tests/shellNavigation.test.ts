import assert from 'node:assert/strict';
import test from 'node:test';
import { createDemoLibrary } from '../src/demo/data.ts';
import type { LibraryState, Track } from '../src/native/library.ts';
import {
  DEFAULT_SHELL_ROUTE,
  goBackFromRoute,
  projectShellRoute,
  resolvePageHeaderSpec,
  routeNavigationKey,
  type ShellRoute,
} from '../src/viewmodels/shellNavigation.ts';
import {
  SIDEBAR_SUBLIST_STORAGE_KEY,
  buildSidebarNavigation,
  readSidebarSublistOpen,
  writeSidebarSublistOpen,
} from '../src/viewmodels/sidebarNavigation.ts';

function samplePlaylist(overrides: Partial<Track> = {}): Track {
  return {
    id: 'netease:pl-1',
    name: '深夜歌单',
    artist: 'Tester',
    cover: '',
    duration: 0,
    count: 12,
    editable: true,
    platform: 'netease',
    ...overrides,
  };
}

function connectedLibrary(playlists: Track[] = []): LibraryState {
  return {
    ...createDemoLibrary(),
    connected: true,
    playlistsRefreshing: false,
    favoritesCount: 42,
    favoritesCountKnown: true,
    accounts: [
      { platform: 'netease', name: '网易云', connected: true, user: 'u1', error: '', playlistsReady: true },
      { platform: 'qq', name: 'QQ音乐', connected: true, user: 'u2', error: '', playlistsReady: false },
      { platform: 'kugou', name: '酷狗', connected: true, user: 'u3', error: '', playlistsReady: true },
    ],
    playlists,
  };
}

test('projectShellRoute projects all 8 ShellRoute variants accurately', () => {
  const discoveryList = samplePlaylist({ id: 'qq:disc-1', name: '发现精选', platform: 'qq' });

  const cases: { route: ShellRoute; expected: ReturnType<typeof projectShellRoute> }[] = [
    {
      route: { kind: 'discovery-home' },
      expected: {
        view: 'search',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: true,
        isLocal: false,
        fixedPageHeader: true,
      },
    },
    {
      route: { kind: 'discovery-search' },
      expected: {
        view: 'search',
        showTracks: true,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      },
    },
    {
      route: { kind: 'discovery-detail', playlist: discoveryList },
      expected: {
        view: 'library',
        showTracks: true,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: 'qq:disc-1',
        discoveryDetail: discoveryList,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      },
    },
    {
      route: DEFAULT_SHELL_ROUTE,
      expected: {
        view: 'library',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: true,
      },
    },
    {
      route: { kind: 'library-playlist', section: 'local', playlistId: 'local-folder:abc' },
      expected: {
        view: 'library',
        showTracks: true,
        librarySection: 'local',
        settingsSection: 'appearance',
        requestedPlaylist: 'local-folder:abc',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: true,
        fixedPageHeader: false,
      },
    },
    {
      route: { kind: 'recent' },
      expected: {
        view: 'recent',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      },
    },
    {
      route: { kind: 'extensions' },
      expected: {
        view: 'extensions',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: true,
      },
    },
    {
      route: { kind: 'settings', section: 'shortcuts' },
      expected: {
        view: 'settings',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'shortcuts',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: true,
      },
    },
  ];

  for (const item of cases) {
    assert.deepEqual(projectShellRoute(item.route), item.expected);
  }
});

test('goBackFromRoute and routeNavigationKey keep deterministic route transitions', () => {
  const discoveryList = samplePlaylist({ id: 'qq:disc-9' });
  assert.deepEqual(goBackFromRoute({ kind: 'discovery-detail', playlist: discoveryList }), {
    kind: 'discovery-home',
  });
  assert.deepEqual(
    goBackFromRoute({ kind: 'library-playlist', section: 'saved', playlistId: 'netease:1' }),
    { kind: 'library-collections', section: 'saved' },
  );
  assert.deepEqual(goBackFromRoute({ kind: 'recent' }), { kind: 'recent' });

  assert.notEqual(
    routeNavigationKey({ kind: 'library-collections', section: 'created' }),
    routeNavigationKey({ kind: 'library-collections', section: 'local' }),
  );
  assert.notEqual(
    routeNavigationKey({ kind: 'library-playlist', section: 'created', playlistId: 'a' }),
    routeNavigationKey({ kind: 'library-playlist', section: 'created', playlistId: 'b' }),
  );
  assert.notEqual(
    routeNavigationKey({ kind: 'settings', section: 'appearance' }),
    routeNavigationKey({ kind: 'settings', section: 'updates' }),
  );
});

test('resolvePageHeaderSpec preserves exact titles, classes, back labels, and wallpaper hiding', () => {
  const discoveryList = samplePlaylist({ id: 'qq:disc-2', name: '热歌榜' });

  const home = resolvePageHeaderSpec(
    { kind: 'library-collections', section: 'created' },
    { dynamicWallpaperManagerActive: false },
  );
  assert.equal(home.visible, true);
  assert.equal(home.headerClassName, 'library-home-header');
  assert.equal(home.title, '音乐库');
  assert.equal(home.showPageToolbar, true);
  assert.equal(home.searchMode, 'none');

  const detail = resolvePageHeaderSpec(
    { kind: 'discovery-detail', playlist: discoveryList },
    { dynamicWallpaperManagerActive: false },
  );
  assert.equal(detail.headerClassName, 'playlist-header');
  assert.equal(detail.title, '热歌榜');
  assert.deepEqual(detail.backButton, { ariaLabel: '返回发现' });
  assert.equal(detail.showPlayPlaylist, true);
  assert.equal(detail.showRescanLocal, false);
  assert.equal(detail.searchMode, 'collection');

  const localMerged = resolvePageHeaderSpec(
    { kind: 'library-playlist', section: 'local', playlistId: 'musxi:local' },
    { dynamicWallpaperManagerActive: false, currentPlaylistId: 'musxi:local', playlistTitle: '忽略' },
  );
  assert.equal(localMerged.title, '本地歌曲整合');
  assert.deepEqual(localMerged.backButton, { ariaLabel: '返回歌单' });
  assert.equal(localMerged.showRescanLocal, true);

  const localFolder = resolvePageHeaderSpec(
    { kind: 'library-playlist', section: 'local', playlistId: 'local-folder:1' },
    { dynamicWallpaperManagerActive: false, currentPlaylistId: 'local-folder:1', playlistTitle: 'FLAC 收藏' },
  );
  assert.equal(localFolder.title, 'FLAC 收藏');
  assert.equal(localFolder.showRescanLocal, true);

  const recent = resolvePageHeaderSpec(
    { kind: 'recent' },
    { dynamicWallpaperManagerActive: false },
  );
  assert.equal(recent.titleClassName, 'recent-title');
  assert.equal(recent.showClearRecent, true);
  assert.equal(recent.searchMode, 'collection');

  const extNormal = resolvePageHeaderSpec(
    { kind: 'extensions' },
    { dynamicWallpaperManagerActive: false },
  );
  assert.equal(extNormal.visible, true);
  assert.equal(extNormal.headerClassName, 'extensions-header');
  assert.equal(extNormal.titleClassName, 'extensions-title');
  assert.equal(extNormal.titleTabIndex, -1);
  assert.equal(extNormal.attachExtensionActionsRef, true);

  const extWallpaper = resolvePageHeaderSpec(
    { kind: 'extensions' },
    { dynamicWallpaperManagerActive: true },
  );
  assert.equal(extWallpaper.visible, false);

  const settings = resolvePageHeaderSpec(
    { kind: 'settings', section: 'appearance' },
    { dynamicWallpaperManagerActive: false },
  );
  assert.equal(settings.titleClassName, 'settings-title');
  assert.equal(settings.title, '设置');
});

test('buildSidebarNavigation returns 3 groups, exact smoke labels, and sorted capped quick playlists', () => {
  const playlists = [
    samplePlaylist({ id: 'netease:created-1', name: '普通自建', editable: true, favorite: false }),
    samplePlaylist({ id: 'qq:saved-1', name: 'QQ 收藏（同步中）', editable: false, platform: 'qq' }),
    samplePlaylist({ id: 'kugou:fav-1', name: '置顶喜爱', editable: true, favorite: true, platform: 'kugou' }),
    samplePlaylist({ id: 'netease:saved-2', name: '被截断收藏', editable: false, platform: 'netease' }),
  ];
  const state = connectedLibrary(playlists);

  const groups = buildSidebarNavigation({
    route: { kind: 'library-playlist', section: 'created', playlistId: 'kugou:fav-1' },
    state,
    busy: false,
    maxQuickPlaylists: 4,
  });

  assert.deepEqual(
    groups.map(group => group.id),
    ['explore', 'library', 'system'],
  );
  assert.equal(groups[2].pushToBottom, true);

  const level1 = groups.flatMap(group => group.items);
  assert.deepEqual(
    level1.map(item => item.label),
    ['发现', '音乐库', '最近播放', '扩展', '设置'],
  );
  assert.equal(level1.find(item => item.id === 'extensions')?.className, 'extensions-nav');
  assert.equal(level1.find(item => item.id === 'extensions')?.ariaLabel, '扩展');
  assert.equal(level1.find(item => item.id === 'settings')?.className, 'settings-nav');
  assert.equal(level1.find(item => item.id === 'library')?.active, true);

  const sublist = level1.find(item => item.id === 'library')?.collapsibleChildren;
  assert.ok(sublist);
  assert.equal(sublist.id, 'library-sublist');

  const sectionChildren = sublist.items.filter(item => item.kind === 'library-section');
  assert.deepEqual(
    sectionChildren.map(item => item.label),
    ['自建歌单', '收藏歌单', '本地音乐'],
  );
  // Active quick playlist takes over highlight from section child.
  assert.ok(sectionChildren.every(item => !item.active));

  const playlistChildren = sublist.items.filter(item => item.kind === 'playlist');
  assert.deepEqual(
    playlistChildren.map(item => item.playlistId),
    ['musxi:cloud-favorites', 'kugou:fav-1', 'netease:created-1', 'qq:saved-1'],
  );
  assert.equal(playlistChildren[1].active, true);
  assert.equal(playlistChildren[1].disabled, false);
  // QQ account has playlistsReady: false so canOpenPlaylist disables it.
  assert.equal(playlistChildren[3].disabled, true);
  assert.equal(playlistChildren[0].count, 42);
});

test('buildSidebarNavigation highlights section child when route playlist is not in quick list', () => {
  const groups = buildSidebarNavigation({
    route: { kind: 'library-playlist', section: 'local', playlistId: 'local-folder:hidden' },
    state: connectedLibrary([]),
    busy: false,
    maxQuickPlaylists: 2,
  });
  const sublist = groups[1].items[0].collapsibleChildren!;
  const localChild = sublist.items.find(
    item => item.kind === 'library-section' && item.section === 'local',
  );
  assert.equal(localChild?.active, true);
});

test('sidebar sublist persistence gracefully tolerates missing or throwing storage', () => {
  const map = new Map<string, string>();
  const storage = {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
  assert.equal(readSidebarSublistOpen(storage, true), true);
  writeSidebarSublistOpen(storage, false);
  assert.equal(map.get(SIDEBAR_SUBLIST_STORAGE_KEY), 'false');
  assert.equal(readSidebarSublistOpen(storage, true), false);
  writeSidebarSublistOpen(storage, true);
  assert.equal(readSidebarSublistOpen(storage, false), true);

  const throwingStorage = {
    getItem: () => {
      throw new Error('blocked');
    },
    setItem: () => {
      throw new Error('blocked');
    },
  };
  assert.equal(readSidebarSublistOpen(throwingStorage, false), false);
  assert.doesNotThrow(() => writeSidebarSublistOpen(throwingStorage, true));
});
