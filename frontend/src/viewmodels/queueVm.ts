import { useCallback, useEffect, useState } from 'react';
import { trackPageSize, type LibraryState, type Track } from '../native/library.ts';
import {
  isSelectedQueueRow,
  resolvePlaybackIdentity,
  type PlaybackIdentity,
} from '../native/adapter/identity.ts';
import { isExternalTrackId, isLocalTrackId } from '../native/adapter/platformRegistry.ts';
import type { useLibrary } from '../composables/useLibrary.ts';
import { usePlayerMeta } from '../stores/playerStore.ts';

export interface QueuePageMetrics {
  readonly count: number;
  readonly pageSize: number;
  readonly pages: number;
  readonly currentIndex: number;
  readonly currentPage: number;
  readonly page: number;
  readonly pageStart: number;
  readonly selectionKey: string;
  readonly listKey: string;
}

export function computeQueuePageMetrics(input: {
  libraryState: LibraryState | null;
  identity: PlaybackIdentity;
  selection?: { id: string; page: number };
  retry: number;
}): QueuePageMetrics {
  const { libraryState, identity, selection, retry } = input;
  const snapshot = libraryState?.queueSnapshot;
  const pageSize = libraryState?.pageSize ?? trackPageSize;
  const count = snapshot?.count ?? libraryState?.queue?.length ?? 0;
  const pages = count > 0 ? Math.max(1, Math.ceil(count / pageSize)) : 1;
  const currentId = libraryState?.queueCurrentId || '';
  const selectionKey = identity.queueSelection
    ? `${identity.queueSelection.id}:${identity.queueSelection.index}`
    : currentId;
  const currentIndex = identity.queueSelection?.index ?? snapshot?.currentIndex ?? 0;
  const currentPage = 1 + Math.floor(Math.max(0, currentIndex) / pageSize);
  const page = count > 0
    ? Math.min(pages, selection?.id === selectionKey ? selection.page : currentPage)
    : 1;
  const pageStart = snapshot ? Math.max(0, page - 1) * pageSize : 0;
  const version = snapshot?.version;
  const listKey = version + '/' + pageSize + '/' + page + '/' + retry;
  return {
    count,
    pageSize,
    pages,
    currentIndex,
    currentPage,
    page,
    pageStart,
    selectionKey,
    listKey,
  };
}

export interface QueueVmOptions {
  library: ReturnType<typeof useLibrary>;
  open: boolean;
}

export interface QueueVm {
  readonly count: number;
  readonly page: number;
  readonly pages: number;
  readonly currentIndex: number;
  readonly currentPage: number;
  readonly pageStart: number;
  readonly pageSize: number;
  readonly listKey: string;
  readonly snapshot: LibraryState['queueSnapshot'];
  readonly tracks: Track[] | undefined;
  readonly loadFailed: boolean;
  readonly loading: boolean;
  readonly identity: PlaybackIdentity;
  readonly currentId: string;
  readonly queueVersion: string;
  readonly selectionKey: string;
  readonly canClear: boolean;
  readonly canReorder: boolean;
  readonly pending: boolean;
  isCurrentRow(track: Track, globalIndex: number): boolean;
  canPlayRow(track: Track): boolean;
  goToPage(nextPage: number): void;
  resetPageSelection(): void;
  retryLoad(): void;
  playTrack(trackId: string): Promise<void>;
  removeTrack(trackId: string): Promise<void>;
  moveTrack(fromIndex: number, toIndex: number, expectedVersion?: string): Promise<boolean>;
  clearQueue(): Promise<void>;
}

export function useQueueVm({ library, open }: QueueVmOptions): QueueVm {
  const playerIdentity = usePlayerMeta(meta =>
    meta.state
      ? {
        opened: meta.state.opened,
        trackId: meta.state.trackId,
        sourceTrackId: meta.state.sourceTrackId,
        queueEntryId: meta.state.queueEntryId,
      }
      : null,
  );
  const identity = resolvePlaybackIdentity(playerIdentity, library.state);
  const [selection, select] = useState<{ id: string; page: number }>();
  const [result, setResult] = useState<{ key: string; tracks?: Track[] }>();
  const [retry, setRetry] = useState(0);

  const snapshot = library.state?.queueSnapshot;
  const currentId = library.state?.queueCurrentId || '';
  const metrics = computeQueuePageMetrics({
    libraryState: library.state,
    identity,
    selection,
    retry,
  });
  const { count, page, pages, currentIndex, currentPage, pageStart, pageSize, selectionKey, listKey } = metrics;
  const version = snapshot?.version;
  const loaded = result?.key === listKey ? result : undefined;
  const tracks = snapshot ? loaded?.tracks : library.state?.queue;
  const { getQueuePage, refresh } = library;

  useEffect(() => {
    if (!open || !version || count <= 0) return;
    const controller = new AbortController();
    const signal = controller.signal;
    void getQueuePage({ version, count, pageSize }, page, signal).then(rows => {
      if (!signal.aborted) setResult({ key: listKey, tracks: rows });
    }).catch(async error => {
      if (signal.aborted) return;
      if (error?.code === 409) await refresh();
      if (!signal.aborted) setResult({ key: listKey });
    });
    return () => controller.abort();
  }, [open, version, count, page, pageSize, listKey, getQueuePage, refresh]);

  const goToPage = useCallback((nextPage: number) => {
    if (Number.isInteger(nextPage) && nextPage >= 1 && nextPage <= pages) {
      select({ id: selectionKey, page: nextPage });
    }
  }, [pages, selectionKey]);

  const resetPageSelection = useCallback(() => {
    select(undefined);
  }, []);

  const retryLoad = useCallback(() => {
    setRetry(n => n + 1);
  }, []);

  const isCurrentRow = useCallback(
    (track: Track, globalIndex: number) =>
      isSelectedQueueRow(track, globalIndex, identity, currentId),
    [identity, currentId],
  );

  const canPlayRow = useCallback(
    (track: Track) => !library.pending && (isLocalTrackId(track.id) || isExternalTrackId(track.id) || !!library.state?.connected),
    [library.pending, library.state?.connected],
  );

  const playTrack = useCallback(
    async (trackId: string) => {
      await library.play('queue', trackId);
    },
    [library],
  );

  const removeTrack = useCallback(
    async (trackId: string) => {
      await library.queueRemove(trackId);
    },
    [library],
  );

  const clearQueue = useCallback(async () => {
    await library.queueClear();
  }, [library]);

  const queueVersion = library.state?.queueSnapshot?.version ?? library.state?.queueVersion ?? '';
  const canReorder = count > 1 && !!queueVersion && !library.pending;

  const moveTrack = useCallback(
    async (fromIndex: number, toIndex: number, expectedVersion?: string): Promise<boolean> => {
      const targetVersion = expectedVersion ?? queueVersion;
      if (!targetVersion || fromIndex === toIndex || fromIndex < 0 || toIndex < 0 || fromIndex >= count || toIndex >= count) return false;
      return library.queueMove(fromIndex, toIndex, targetVersion);
    },
    [library, queueVersion, count],
  );

  const awaitingPagedTracks = !!snapshot && count > 0 && !tracks;

  return {
    count,
    page,
    pages,
    currentIndex,
    currentPage,
    pageStart,
    pageSize,
    listKey,
    snapshot,
    tracks,
    loadFailed: awaitingPagedTracks && !!loaded,
    loading: awaitingPagedTracks && !loaded,
    identity,
    currentId,
    queueVersion,
    selectionKey,
    canClear: count > 0 && !library.pending,
    canReorder,
    pending: library.pending,
    isCurrentRow,
    canPlayRow,
    goToPage,
    resetPageSelection,
    retryLoad,
    playTrack,
    removeTrack,
    moveTrack,
    clearQueue,
  };
}
