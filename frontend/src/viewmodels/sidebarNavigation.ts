import { canOpenPlaylist } from '../lib/playlistLoadingCounts.ts';
import type { LibraryState, Track } from '../native/library.ts';
import type { LibrarySection, ShellRoute } from './shellNavigation.ts';

export type SidebarGroupId = 'explore' | 'library' | 'system';
export type SidebarPrimaryId = 'discovery' | 'library' | 'recent' | 'extensions' | 'settings';

export type SidebarChildItem =
  | {
      id: string;
      kind: 'library-section';
      section: LibrarySection;
      label: string;
      active: boolean;
      disabled?: boolean;
    }
  | {
      id: string;
      kind: 'playlist';
      playlistId: string;
      section: LibrarySection;
      label: string;
      count?: number;
      countKnown?: boolean;
      active: boolean;
      disabled: boolean;
      favorite?: boolean;
      title?: string;
    };

export interface SidebarCollapsibleChildren {
  id: string;
  toggleLabel: string;
  ariaLabel: string;
  items: SidebarChildItem[];
}

export interface SidebarPrimaryItem {
  id: SidebarPrimaryId;
  group: SidebarGroupId;
  label: string;
  active: boolean;
  className?: string;
  ariaLabel?: string;
  ariaPressed?: boolean;
  collapsibleChildren?: SidebarCollapsibleChildren;
}

export interface SidebarGroupSection {
  id: SidebarGroupId;
  label: string;
  pushToBottom?: boolean;
  items: SidebarPrimaryItem[];
}

export const SIDEBAR_SUBLIST_STORAGE_KEY = 'musxi-sidebar-sublist-open';
export const DEFAULT_MAX_QUICK_PLAYLISTS = 12;

const LIBRARY_SECTION_ENTRIES: { section: LibrarySection; label: string }[] = [
  { section: 'created', label: '自建歌单' },
  { section: 'saved', label: '收藏歌单' },
  { section: 'local', label: '本地音乐' },
];

function sortQuickPlaylists(playlists: Track[]): Track[] {
  const created = playlists
    .filter(list => list.editable)
    .sort((a, b) => Number(!!b.favorite) - Number(!!a.favorite));
  const saved = playlists.filter(list => !list.editable);
  return [...created, ...saved];
}

export interface BuildSidebarNavigationOptions {
  route: ShellRoute;
  state: LibraryState | null;
  busy: boolean;
  maxQuickPlaylists?: number;
}

export function buildSidebarNavigation({
  route,
  state,
  busy,
  maxQuickPlaylists = DEFAULT_MAX_QUICK_PLAYLISTS,
}: BuildSidebarNavigationOptions): SidebarGroupSection[] {
  const discoveryActive =
    route.kind === 'discovery-home' ||
    route.kind === 'discovery-search' ||
    route.kind === 'discovery-detail';
  const libraryActive =
    route.kind === 'library-collections' || route.kind === 'library-playlist';
  const activePlaylistId = route.kind === 'library-playlist' ? route.playlistId : '';

  const limit = Math.max(0, maxQuickPlaylists);
  const quickPlaylists: Extract<SidebarChildItem, { kind: 'playlist' }>[] = [];

  if (limit > 0 && state?.connected) {
    const canOpenFavorites = canOpenPlaylist(state, 'musxi:cloud-favorites');
    quickPlaylists.push({
      id: 'playlist:musxi:cloud-favorites',
      kind: 'playlist',
      playlistId: 'musxi:cloud-favorites',
      section: 'created',
      label: '云端收藏整合',
      count:
        state.favoritesCount ??
        (state.playlistId === 'musxi:cloud-favorites' ? state.trackCount : undefined),
      countKnown: state.favoritesCountKnown !== false,
      active: activePlaylistId === 'musxi:cloud-favorites',
      disabled: busy || !canOpenFavorites,
      favorite: true,
      title: canOpenFavorites ? '云端收藏整合' : '账号验证或歌单同步完成后可打开',
    });
  }

  const remainingSlots = Math.max(0, limit - quickPlaylists.length);
  if (remainingSlots > 0 && state?.playlists?.length) {
    const sorted = sortQuickPlaylists(state.playlists);
    for (const list of sorted.slice(0, remainingSlots)) {
      const canOpen = canOpenPlaylist(state, list.id);
      quickPlaylists.push({
        id: `playlist:${list.id}`,
        kind: 'playlist',
        playlistId: list.id,
        section: list.editable ? 'created' : 'saved',
        label: list.name,
        count: list.count,
        countKnown: true,
        active: activePlaylistId === list.id,
        disabled: busy || !canOpen,
        favorite: !!list.favorite,
        title: canOpen ? list.name : '账号验证或歌单同步完成后可打开',
      });
    }
  }

  const hasActiveQuickPlaylist = quickPlaylists.some(item => item.active);

  const sectionItems: SidebarChildItem[] = LIBRARY_SECTION_ENTRIES.map(entry => ({
    id: `section:${entry.section}`,
    kind: 'library-section',
    section: entry.section,
    label: entry.label,
    active:
      (route.kind === 'library-collections' && route.section === entry.section) ||
      (route.kind === 'library-playlist' &&
        route.section === entry.section &&
        !hasActiveQuickPlaylist),
  }));

  return [
    {
      id: 'explore',
      label: '探索',
      items: [
        {
          id: 'discovery',
          group: 'explore',
          label: '发现',
          active: discoveryActive,
        },
      ],
    },
    {
      id: 'library',
      label: '我的音乐',
      items: [
        {
          id: 'library',
          group: 'library',
          label: '音乐库',
          active: libraryActive,
          collapsibleChildren: {
            id: 'library-sublist',
            toggleLabel: '分类与歌单',
            ariaLabel: '音乐库二级导航',
            items: [...sectionItems, ...quickPlaylists],
          },
        },
        {
          id: 'recent',
          group: 'library',
          label: '最近播放',
          active: route.kind === 'recent',
          ariaPressed: route.kind === 'recent',
        },
      ],
    },
    {
      id: 'system',
      label: '系统',
      pushToBottom: true,
      items: [
        {
          id: 'extensions',
          group: 'system',
          label: '扩展',
          active: route.kind === 'extensions',
          className: 'extensions-nav',
          ariaLabel: '扩展',
          ariaPressed: route.kind === 'extensions',
        },
        {
          id: 'settings',
          group: 'system',
          label: '设置',
          active: route.kind === 'settings',
          className: 'settings-nav',
          ariaLabel: '设置',
        },
      ],
    },
  ];
}

export function readSidebarSublistOpen(
  storage: Pick<Storage, 'getItem'> | null | undefined,
  defaultOpen = true,
): boolean {
  try {
    const raw = storage?.getItem(SIDEBAR_SUBLIST_STORAGE_KEY);
    if (raw === 'true') return true;
    if (raw === 'false') return false;
    return defaultOpen;
  } catch {
    return defaultOpen;
  }
}

export function writeSidebarSublistOpen(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  open: boolean,
): void {
  try {
    storage?.setItem(SIDEBAR_SUBLIST_STORAGE_KEY, open ? 'true' : 'false');
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}
