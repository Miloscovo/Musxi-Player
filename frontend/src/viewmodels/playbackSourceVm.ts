import {
  formatBorrowedSourceLabel,
  formatPlatformName,
  isExternalTrackId,
  isLocalTrackId,
} from '../native/adapter/platformRegistry.ts';

export interface PlaybackSourceSlotInput {
  trackId: string;
  originPlatform?: string | null;
  actualPlatform?: string | null;
  actualLabel?: string;
  isCurrent: boolean;
  entryId?: string;
}

export interface PlaybackSourceSlot {
  readonly origin: string;
  readonly actual: string;
  readonly isBorrowed: boolean;
  readonly isExternal: boolean;
  readonly compactSourceLabel: string;
  readonly borrowedCompactLabel: string;
  readonly borrowedTooltip: string;
  readonly entryId?: string;
}

export function inferTrackOriginPlatform(
  trackId: string,
  explicitPlatform?: string | null,
): string {
  const explicit = explicitPlatform?.trim() || '';
  if (explicit) return explicit;
  if (!trackId) return '';
  if (trackId.startsWith('cue:') || trackId.startsWith('local:cue:')) return 'cue';
  if (isLocalTrackId(trackId)) return 'local';
  if (trackId.startsWith('netease:')) return 'netease';
  if (trackId.startsWith('qq:')) return 'qq';
  if (trackId.startsWith('kugou:')) return 'kugou';
  if (isExternalTrackId(trackId)) {
    const separator = trackId.lastIndexOf(':');
    return separator > 3 ? trackId.slice(0, separator) : 'ext:';
  }
  return '';
}

export function resolvePlaybackSourceSlot({
  trackId,
  originPlatform,
  actualPlatform,
  actualLabel,
  isCurrent,
  entryId,
}: PlaybackSourceSlotInput): PlaybackSourceSlot {
  const origin = inferTrackOriginPlatform(trackId, originPlatform);
  const actual = actualPlatform?.trim() || origin;
  const isLocalOrigin = origin === 'local' || origin === 'cue';
  const isBorrowed =
    isCurrent &&
    !isLocalOrigin &&
    !!origin &&
    !!actual &&
    origin !== actual;
  const isExternal =
    actual.startsWith('ext:') ||
    isExternalTrackId(trackId);
  const compactActual = formatPlatformName(actual, actualLabel, true);
  const compactSourceLabel = compactActual;
  const borrowedTooltip = isBorrowed
    ? formatBorrowedSourceLabel(origin, actual, actualLabel)
    : '';
  const borrowedCompactLabel = isBorrowed && compactActual
    ? `借源 · ${compactActual}`
    : '';

  return Object.freeze({
    origin,
    actual,
    isBorrowed,
    isExternal,
    compactSourceLabel,
    borrowedCompactLabel,
    borrowedTooltip,
    entryId: entryId || undefined,
  });
}
