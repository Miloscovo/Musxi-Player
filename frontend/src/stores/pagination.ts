import { trackPageSize, type LibraryState } from '../native/library.ts';
import { NativeError } from '../native/types.ts';

export function effectivePageSize(state?: Pick<LibraryState, 'pageSize'> | null): number {
  const size = state?.pageSize;
  if (typeof size === 'number' && Number.isFinite(size) && size > 0) {
    return size;
  }
  return trackPageSize;
}

export function hasMoreTracks(
  page: number,
  state?: Pick<LibraryState, 'pageSize' | 'trackCount'> | null,
): boolean {
  if (!state) return false;
  return page * effectivePageSize(state) < state.trackCount;
}

export function totalTrackPages(
  state?: Pick<LibraryState, 'pageSize' | 'trackCount'> | null,
): number {
  if (!state || state.trackCount <= 0) return 1;
  return Math.max(1, Math.ceil(state.trackCount / effectivePageSize(state)));
}

export function isAbortError(error: unknown): boolean {
  if (error instanceof NativeError && error.code === 499) return true;
  if (error instanceof Error && error.name === 'AbortError') return true;
  if (typeof error === 'object' && error !== null) {
    const candidate = error as { name?: unknown; code?: unknown };
    if (candidate.name === 'AbortError' || candidate.code === 499) return true;
  }
  return false;
}
