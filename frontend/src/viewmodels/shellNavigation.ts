import type { Track } from '../native/library.ts';
import type { LibraryShellView } from './searchVm.ts';

export type LibrarySection = 'created' | 'saved' | 'local';
export type SettingsSection = 'appearance' | 'playback' | 'shortcuts' | 'lyrics' | 'updates';

export type ShellRoute =
  | { kind: 'discovery-home' }
  | { kind: 'discovery-search' }
  | { kind: 'discovery-detail'; playlist: Track }
  | { kind: 'library-collections'; section: LibrarySection }
  | { kind: 'library-playlist'; section: LibrarySection; playlistId: string }
  | { kind: 'recent' }
  | { kind: 'extensions' }
  | { kind: 'settings'; section: SettingsSection };

export const DEFAULT_SHELL_ROUTE: ShellRoute = {
  kind: 'library-collections',
  section: 'created',
};

export interface ProjectedShellRoute {
  view: LibraryShellView;
  showTracks: boolean;
  librarySection: LibrarySection;
  settingsSection: SettingsSection;
  requestedPlaylist: string;
  discoveryDetail: Track | null;
  discoveryHome: boolean;
  isLocal: boolean;
  fixedPageHeader: boolean;
}

export function goBackFromRoute(route: ShellRoute): ShellRoute {
  if (route.kind === 'discovery-detail') {
    return { kind: 'discovery-home' };
  }
  if (route.kind === 'library-playlist') {
    return { kind: 'library-collections', section: route.section };
  }
  return route;
}

export function routeNavigationKey(route: ShellRoute): string {
  switch (route.kind) {
    case 'discovery-home':
      return JSON.stringify(['search', false]);
    case 'discovery-search':
      return JSON.stringify(['search', true]);
    case 'discovery-detail':
      return JSON.stringify(['library', 'discovery-detail', true, route.playlist.id]);
    case 'library-collections':
      return JSON.stringify(['library', route.section, false, '']);
    case 'library-playlist':
      return JSON.stringify(['library', route.section, true, route.playlistId]);
    case 'recent':
      return JSON.stringify(['recent', '']);
    case 'extensions':
      return JSON.stringify(['extensions', '']);
    case 'settings':
      return JSON.stringify(['settings', route.section]);
  }
}

export function projectShellRoute(route: ShellRoute): ProjectedShellRoute {
  switch (route.kind) {
    case 'discovery-home':
      return {
        view: 'search',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: true,
        isLocal: false,
        fixedPageHeader: true,
      };
    case 'discovery-search':
      return {
        view: 'search',
        showTracks: true,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      };
    case 'discovery-detail':
      return {
        view: 'library',
        showTracks: true,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: route.playlist.id,
        discoveryDetail: route.playlist,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      };
    case 'library-collections':
      return {
        view: 'library',
        showTracks: false,
        librarySection: route.section,
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: route.section === 'local',
        fixedPageHeader: true,
      };
    case 'library-playlist':
      return {
        view: 'library',
        showTracks: true,
        librarySection: route.section,
        settingsSection: 'appearance',
        requestedPlaylist: route.playlistId,
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: route.section === 'local',
        fixedPageHeader: false,
      };
    case 'recent':
      return {
        view: 'recent',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: false,
      };
    case 'extensions':
      return {
        view: 'extensions',
        showTracks: false,
        librarySection: 'created',
        settingsSection: 'appearance',
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: true,
      };
    case 'settings':
      return {
        view: 'settings',
        showTracks: false,
        librarySection: 'created',
        settingsSection: route.section,
        requestedPlaylist: '',
        discoveryDetail: null,
        discoveryHome: false,
        isLocal: false,
        fixedPageHeader: true,
      };
  }
}

export interface PageHeaderSpec {
  visible: boolean;
  headerClassName: string;
  titleClassName: string;
  titleTabIndex: number | undefined;
  title: string;
  backButton: { ariaLabel: string } | null;
  showPageToolbar: boolean;
  showClearRecent: boolean;
  showPlayPlaylist: boolean;
  showRescanLocal: boolean;
  showSyncLibrary: boolean;
  searchMode: 'none' | 'discovery' | 'collection';
  attachExtensionActionsRef: boolean;
}

export interface ResolvePageHeaderOptions {
  dynamicWallpaperManagerActive: boolean;
  playlistTitle?: string;
}

export function resolvePageHeaderSpec(
  route: ShellRoute,
  options: ResolvePageHeaderOptions,
): PageHeaderSpec {
  const { dynamicWallpaperManagerActive, playlistTitle = '' } = options;

  switch (route.kind) {
    case 'discovery-home':
    case 'discovery-search':
      return {
        visible: true,
        headerClassName: '',
        titleClassName: 'discovery-title',
        titleTabIndex: undefined,
        title: '发现',
        backButton: null,
        showPageToolbar: false,
        showClearRecent: false,
        showPlayPlaylist: false,
        showRescanLocal: false,
        showSyncLibrary: false,
        searchMode: 'discovery',
        attachExtensionActionsRef: false,
      };
    case 'discovery-detail':
      return {
        visible: true,
        headerClassName: 'playlist-header',
        titleClassName: '',
        titleTabIndex: undefined,
        title: route.playlist.name,
        backButton: { ariaLabel: '返回发现' },
        showPageToolbar: false,
        showClearRecent: false,
        showPlayPlaylist: true,
        showRescanLocal: false,
        showSyncLibrary: false,
        searchMode: 'collection',
        attachExtensionActionsRef: false,
      };
    case 'library-collections':
      return {
        visible: true,
        headerClassName: 'library-home-header',
        titleClassName: '',
        titleTabIndex: undefined,
        title: '音乐库',
        backButton: null,
        showPageToolbar: true,
        showClearRecent: false,
        showPlayPlaylist: false,
        showRescanLocal: false,
        showSyncLibrary: route.section === 'created' || route.section === 'saved',
        searchMode: 'none',
        attachExtensionActionsRef: false,
      };
    case 'library-playlist': {
      const isLocal = route.section === 'local';
      return {
        visible: true,
        headerClassName: 'playlist-header',
        titleClassName: '',
        titleTabIndex: undefined,
        title: isLocal && route.playlistId === 'musxi:local' ? '本地歌曲整合' : playlistTitle,
        backButton: { ariaLabel: '返回歌单' },
        showPageToolbar: false,
        showClearRecent: false,
        showPlayPlaylist: true,
        showRescanLocal: isLocal,
        showSyncLibrary: false,
        searchMode: 'collection',
        attachExtensionActionsRef: false,
      };
    }
    case 'recent':
      return {
        visible: true,
        headerClassName: '',
        titleClassName: 'recent-title',
        titleTabIndex: undefined,
        title: '最近播放',
        backButton: null,
        showPageToolbar: false,
        showClearRecent: true,
        showPlayPlaylist: false,
        showRescanLocal: false,
        showSyncLibrary: false,
        searchMode: 'collection',
        attachExtensionActionsRef: false,
      };
    case 'extensions':
      return {
        visible: !dynamicWallpaperManagerActive,
        headerClassName: 'extensions-header',
        titleClassName: 'extensions-title',
        titleTabIndex: -1,
        title: '扩展',
        backButton: null,
        showPageToolbar: false,
        showClearRecent: false,
        showPlayPlaylist: false,
        showRescanLocal: false,
        showSyncLibrary: false,
        searchMode: 'none',
        attachExtensionActionsRef: true,
      };
    case 'settings':
      return {
        visible: true,
        headerClassName: '',
        titleClassName: 'settings-title',
        titleTabIndex: undefined,
        title: '设置',
        backButton: null,
        showPageToolbar: false,
        showClearRecent: false,
        showPlayPlaylist: false,
        showRescanLocal: false,
        showSyncLibrary: false,
        searchMode: 'none',
        attachExtensionActionsRef: false,
      };
  }
}
