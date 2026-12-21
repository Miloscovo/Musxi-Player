import {
  isExternalMusicPlatform,
  type AudioQuality,
  type BuiltinMusicPlatform,
  type LibraryState,
  type MusicPlatform,
  type Track,
} from '../native/library.ts';
import {
  formatPlatformName,
  isExternalTrackId,
  isLocalTrackId,
} from '../native/adapter/platformRegistry.ts';

export interface TrackActionMenuInput {
  trackId: string;
  state: LibraryState | null;
  pending: boolean;
  error?: string;
}

export interface TrackFavoriteTarget {
  readonly key: string;
  readonly platform?: MusicPlatform;
  readonly label: string;
  readonly liked: boolean;
  readonly canFavorite: boolean;
  readonly disabled: boolean;
}

export interface TrackPlaylistGroup {
  readonly key: string;
  readonly platform?: BuiltinMusicPlatform;
  readonly label: string;
  readonly playlists: readonly Track[];
}

export interface TrackQualityOptionVm {
  readonly id: AudioQuality | 'original';
  readonly name: string;
  readonly selected: boolean;
  readonly disabled: boolean;
}

export interface TrackQualityVm {
  readonly ready: boolean;
  readonly loading: boolean;
  readonly options: readonly TrackQualityOptionVm[];
  readonly emptyText: string;
}

export interface TrackActionMenuVm {
  readonly isLocal: boolean;
  readonly isExternal: boolean;
  readonly ready: boolean;
  readonly busy: boolean;
  readonly unavailable: boolean;
  readonly liked: boolean;
  readonly hasProviders: boolean;
  readonly showFavorite: boolean;
  readonly showAddToPlaylist: boolean;
  readonly favoriteTargets: readonly TrackFavoriteTarget[];
  readonly playlistGroups: readonly TrackPlaylistGroup[];
  readonly qualities: TrackQualityVm;
  readonly loadingText: string;
}

function inferTrackPlatform(trackId: string, state: LibraryState | null): MusicPlatform | '' {
  if (isExternalTrackId(trackId)) {
    const separator = trackId.lastIndexOf(':');
    const candidate = separator > 0 ? trackId.slice(0, separator) : '';
    if (isExternalMusicPlatform(candidate)) return candidate;
  }
  if (trackId.startsWith('netease:')) return 'netease';
  if (trackId.startsWith('qq:')) return 'qq';
  if (trackId.startsWith('kugou:')) return 'kugou';
  const nowPlatform = state?.now.platform;
  if (nowPlatform && nowPlatform !== 'local') {
    return nowPlatform;
  }
  return 'kugou';
}

export function buildTrackActionMenuVm(input: TrackActionMenuInput): TrackActionMenuVm {
  const { trackId, state, pending, error } = input;
  const isLocal = isLocalTrackId(trackId);
  const isExternal = isExternalTrackId(trackId);
  const ready = !!trackId && state?.menu.id === trackId;
  const busy = pending || !!state?.busy;
  const unavailable =
    !trackId ||
    pending ||
    (!isLocal && ((!isExternal && !state?.connected) || !!state?.busy));

  const providers = ready && !isExternal ? state.menu.providers : undefined;
  const hasProviders = !!providers;

  const liked = !trackId || isLocal
    ? false
    : ready
      ? (providers ? providers.some(provider => provider.liked) : state.menu.liked)
      : !!state?.now.liked;

  const currentPlatform = inferTrackPlatform(trackId, state);

  const externalLabel = state?.now.platform === currentPlatform ? state.now.platformLabel : undefined;

  const favoriteTargets: TrackFavoriteTarget[] = [];
  if (ready && state && !isLocal) {
    if (isExternal) {
      const label = isExternalMusicPlatform(currentPlatform)
        ? formatPlatformName(currentPlatform, externalLabel)
        : '外置音源';
      favoriteTargets.push({
        key: currentPlatform || 'external',
        platform: undefined,
        label,
        liked: state.menu.liked,
        canFavorite: state.menu.canFavorite,
        disabled: busy || !state.menu.canFavorite,
      });
    } else if (providers) {
      for (const provider of providers) {
        favoriteTargets.push({
          key: provider.platform,
          platform: provider.platform,
          label: formatPlatformName(provider.platform),
          liked: provider.liked,
          canFavorite: provider.canFavorite,
          disabled: busy || !provider.canFavorite,
        });
      }
    } else {
      favoriteTargets.push({
        key: currentPlatform || 'default',
        platform: undefined,
        label: formatPlatformName(currentPlatform),
        liked: state.menu.liked,
        canFavorite: state.menu.canFavorite,
        disabled: busy || !state.menu.canFavorite,
      });
    }
  }

  const playlistGroups: TrackPlaylistGroup[] = [];
  if (ready && state && !isLocal) {
    if (providers) {
      for (const provider of providers) {
        if (!provider.playlists.length) continue;
        playlistGroups.push({
          key: provider.platform,
          platform: provider.platform,
          label: formatPlatformName(provider.platform),
          playlists: provider.playlists,
        });
      }
    } else if (state.menu.playlists.length > 0) {
      playlistGroups.push({
        key: currentPlatform || 'default',
        platform: undefined,
        label: isExternal
          ? (isExternalMusicPlatform(currentPlatform)
              ? formatPlatformName(currentPlatform, externalLabel)
              : '外置音源')
          : formatPlatformName(currentPlatform),
        playlists: state.menu.playlists,
      });
    }
  }

  let qualities: TrackQualityVm;
  if (isLocal) {
    qualities = {
      ready: true,
      loading: false,
      options: [{ id: 'original', name: '原始音质', selected: true, disabled: false }],
      emptyText: '',
    };
  } else {
    const qualityReady = !!trackId && state?.qualities?.id === trackId;
    const rawOptions = qualityReady ? state?.qualities?.options ?? [] : [];
    const currentQuality = qualityReady ? state?.qualities?.current ?? '' : '';
    if (qualityReady && rawOptions.length > 0) {
      qualities = {
        ready: true,
        loading: false,
        options: rawOptions.map(option => ({
          id: option.id,
          name: option.name,
          selected: currentQuality === option.id,
          disabled: busy,
        })),
        emptyText: '',
      };
    } else {
      const loading =
        (state?.operation.kind === 'qualities' && state.operation.status === 'pending') ||
        pending;
      qualities = {
        ready: qualityReady,
        loading,
        options: [],
        emptyText: loading ? '正在获取可用音质…' : '暂无可确认的可用音质',
      };
    }
  }

  const showFavorite = !isExternal || (ready && !!state?.menu.canFavorite);
  const showAddToPlaylist = !isExternal || (ready && playlistGroups.length > 0);
  const loadingText = error || '正在读取歌曲信息…';

  return {
    isLocal,
    isExternal,
    ready,
    busy,
    unavailable,
    liked,
    hasProviders,
    showFavorite,
    showAddToPlaylist,
    favoriteTargets,
    playlistGroups,
    qualities,
    loadingText,
  };
}
