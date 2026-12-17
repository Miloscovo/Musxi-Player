import { isExternalMusicPlatform } from '../library.ts';

export type TrackOriginKind = 'local' | 'cue' | 'external' | 'builtin';

const FULL_PLATFORM_NAMES: Record<string, string> = {
  kugou: '酷狗音乐',
  netease: '网易云音乐',
  qq: 'QQ音乐',
  kuwo: '酷我音乐',
  bilibili: '哔哩哔哩',
  local: '本地音乐',
  cue: 'CUE 分轨',
};

const COMPACT_PLATFORM_NAMES: Record<string, string> = {
  kugou: '酷狗',
  netease: '网易云',
  qq: 'QQ',
  kuwo: '酷我',
  bilibili: 'B站',
  local: '本地',
  cue: 'CUE',
};

export function isLocalTrackId(id: string | null | undefined): boolean {
  return typeof id === 'string' && (id.startsWith('local:') || id.startsWith('cue:'));
}

export function isExternalTrackId(id: string | null | undefined): boolean {
  return typeof id === 'string' && id.startsWith('ext:');
}

export function trackOriginKind(id: string | null | undefined, platform?: string | null): TrackOriginKind {
  if ((typeof id === 'string' && (id.startsWith('cue:') || id.startsWith('local:cue:'))) || platform === 'cue') {
    return 'cue';
  }
  if (isLocalTrackId(id) || platform === 'local') {
    return 'local';
  }
  if (isExternalTrackId(id) || (typeof platform === 'string' && (platform.startsWith('ext:') || isExternalMusicPlatform(platform)))) {
    return 'external';
  }
  return 'builtin';
}

export function formatPlatformName(platform: string | null | undefined, label?: string, compact = false): string {
  const trimmedLabel = label?.trim() || '';
  if (!platform) return trimmedLabel;
  if (isExternalMusicPlatform(platform) || platform.startsWith('ext:')) {
    return trimmedLabel || '外部扩展音源';
  }
  const table = compact ? COMPACT_PLATFORM_NAMES : FULL_PLATFORM_NAMES;
  if (Object.hasOwn(table, platform)) {
    return table[platform];
  }
  return trimmedLabel || platform;
}

export function formatBorrowedSourceLabel(
  originPlatform: string | null | undefined,
  actualPlatform: string | null | undefined,
  actualLabel?: string,
): string {
  const origin = formatPlatformName(originPlatform);
  const actual = formatPlatformName(actualPlatform, actualLabel);
  if (!origin) return actual ? `由${actual}提供` : '';
  if (!actual) return origin;
  return `${origin} · 由${actual}提供`;
}
