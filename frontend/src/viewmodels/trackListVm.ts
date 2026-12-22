import { useCallback, useEffect, useLayoutEffect, useRef, useState, type RefObject } from 'react';
import { useVirtualizer, type Virtualizer } from '@tanstack/react-virtual';
import { useCollectionRows } from '../composables/useCollectionRows.ts';
import type { useLibrary } from '../composables/useLibrary.ts';
import type { Track } from '../native/library.ts';
import { hasMoreTracks } from '../stores/pagination.ts';
import {
  trackRowHeightForLayout,
  trackRowHeightForWidth,
} from '../styles/breakpoints.ts';
import type { LibraryShellView } from './searchVm.ts';

export interface DebouncedScheduler {
  schedule(): void;
  flushNow(): void;
  cancel(): void;
}

export function createDebouncedScheduler(delayMs: number, callback: () => void): DebouncedScheduler {
  let timer: ReturnType<typeof setTimeout> | null = null;
  let pending = false;

  return {
    schedule() {
      if (timer !== null) clearTimeout(timer);
      pending = true;
      timer = setTimeout(() => {
        timer = null;
        pending = false;
        callback();
      }, delayMs);
    },
    flushNow() {
      if (timer !== null) {
        clearTimeout(timer);
        timer = null;
      }
      if (!pending) return;
      pending = false;
      callback();
    },
    cancel() {
      if (timer !== null) {
        clearTimeout(timer);
        timer = null;
      }
      pending = false;
    },
  };
}

export function useDebouncedValue<T>(value: T, delayMs = 150): T {
  const [debounced, setDebounced] = useState<T>(value);

  useEffect(() => {
    if (typeof value === 'string' && value === '') {
      setDebounced(value);
      return;
    }
    const scheduler = createDebouncedScheduler(delayMs, () => setDebounced(value));
    scheduler.schedule();
    return () => scheduler.cancel();
  }, [value, delayMs]);

  return debounced;
}

export interface TrackListScrollBox {
  getBoundingClientRect(): { top: number };
  scrollTop: number;
  clientHeight: number;
}

export interface TrackListContentBox {
  getBoundingClientRect(): { top: number };
  paddingTop?: number;
}

export interface TrackListLayout {
  offset: number;
  skeletonRows: number;
}

function readPaddingTop(listEl: TrackListContentBox): number {
  if (typeof listEl.paddingTop === 'number' && Number.isFinite(listEl.paddingTop)) {
    return listEl.paddingTop;
  }
  if (typeof getComputedStyle === 'function' && typeof Element !== 'undefined' && listEl instanceof Element) {
    const parsed = parseFloat(getComputedStyle(listEl).paddingTop);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

export type TrackListWidthSource = 'viewport' | 'container' | 'hybrid';

export function resolveTrackListWidth(
  containerWidth: number,
  viewportWidth: number,
  widthSource: TrackListWidthSource = 'viewport',
): number {
  if (widthSource === 'container' && containerWidth > 0) {
    return containerWidth;
  }
  return viewportWidth;
}

// A width change keeps row order intact. Preserve the top row and its clipped pixels.
export function remapTrackScrollTop(top: number, margin: number, from: number, to: number): number {
  if (top <= margin) return top;
  const row = Math.floor((top - margin) / from);
  const clipped = (top - margin) % from;
  return margin + row * to + Math.min(clipped, to - 1);
}

export function computeTrackListLayout(
  scrollEl: TrackListScrollBox,
  listEl: TrackListContentBox,
  viewportWidth: number,
  rowHeightOverride?: 70 | 61,
): TrackListLayout {
  const paddingTop = readPaddingTop(listEl);
  const offset = listEl.getBoundingClientRect().top - scrollEl.getBoundingClientRect().top
    + scrollEl.scrollTop + paddingTop;
  const rowHeight = rowHeightOverride ?? trackRowHeightForWidth(viewportWidth);
  const skeletonRows = Math.max(1, Math.floor((scrollEl.clientHeight - offset) / rowHeight));
  return { offset, skeletonRows };
}

export interface TrackListVmOptions {
  library: ReturnType<typeof useLibrary>;
  view: LibraryShellView;
  showTracks: boolean;
  requestedPlaylist: string;
  playlistOpenRejected: boolean;
  playlistQuery: string;
  search: {
    rows: Track[];
    pending: boolean;
    loadMore: () => Promise<void> | void;
  };
  isLocal: boolean;
  busy: boolean;
  layoutKey?: string;
  /** 'viewport' keeps parity with @media(max-width:1100px); 'container' honors @container; 'hybrid' honors both. */
  widthSource?: TrackListWidthSource;
  contentRef: RefObject<HTMLDivElement | null>;
  pageScrollRef: RefObject<HTMLDivElement | null>;
}

export interface TrackListVm {
  rows: Track[];
  playlistFilter: string;
  waitingForPlaylist: boolean;
  tracksVisible: boolean;
  songScroll: RefObject<HTMLDivElement | null>;
  songList: RefObject<HTMLDivElement | null>;
  virtualSongs: Virtualizer<HTMLDivElement, Element>;
  listOffset: number;
  skeletonPageRows: number;
  scrollbarVisible: boolean;
  loadMore: () => Promise<void>;
  checkLoadMore: () => void;
  resetScroll: () => void;
}

export function useTrackListVm({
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
  widthSource = 'viewport',
  contentRef,
  pageScrollRef,
}: TrackListVmOptions): TrackListVm {
  const { state, page } = lib;
  const debouncedQuery = useDebouncedValue(playlistQuery, 150);
  const { rows, playlistFilter, waitingForPlaylist } = useCollectionRows({
    state,
    view,
    showTracks,
    requestedPlaylist,
    playlistOpenRejected,
    playlistQuery: debouncedQuery,
    searchRows: search.rows,
  });

  const tracksVisible = view === 'recent' || (view === 'search' && showTracks) || (view === 'library' && showTracks);
  const songScroll = useRef<HTMLDivElement>(null);
  const songList = useRef<HTMLDivElement>(null);
  const containerWidthRef = useRef(0);
  const loadingMore = useRef(false);
  const recheckLoadMore = useRef(false);
  const checkLoadMoreRef = useRef<() => void>(() => {});
  const mountedRef = useRef(true);
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);
  const [listOffset, setListOffset] = useState(0);
  const [skeletonPageRows, setSkeletonPageRows] = useState(8);
  const [scrollbarVisible, setScrollbarVisible] = useState(false);

  const getRowHeight = useCallback(
    () => trackRowHeightForLayout(containerWidthRef.current, window.innerWidth, widthSource),
    [widthSource],
  );

  const virtualSongs = useVirtualizer({
    count: tracksVisible ? rows.length : 0,
    getScrollElement: () => songScroll.current,
    getItemKey: index => rows[index].id,
    estimateSize: () => getRowHeight(),
    scrollMargin: listOffset,
    overscan: 8,
    useFlushSync: false,
  });

  // Headers stay outside the song viewport; only the list padding offsets rows.
  const measureListOffset = useCallback(() => {
    const element = songScroll.current;
    const list = songList.current;
    if (!element || !list) return;
    const { offset, skeletonRows } = computeTrackListLayout(
      element,
      list,
      resolveTrackListWidth(containerWidthRef.current, window.innerWidth, widthSource),
      getRowHeight(),
    );
    setListOffset(prev => (prev === offset ? prev : offset));
    setSkeletonPageRows(prev => (prev === skeletonRows ? prev : skeletonRows));
  }, [widthSource, getRowHeight]);

  useLayoutEffect(() => {
    measureListOffset();
  }, [measureListOffset, tracksVisible, rows.length, showTracks, view, requestedPlaylist, layoutKey]);

  // Apply after React commits the new virtual height so the old scroll range cannot clamp it.
  const pendingScroll = useRef<{ element: HTMLDivElement; top: number } | null>(null);
  useLayoutEffect(() => {
    const pending = pendingScroll.current;
    pendingScroll.current = null;
    if (pending && pending.element === songScroll.current) pending.element.scrollTop = pending.top;
  });

  useLayoutEffect(() => {
    const element = contentRef.current;
    if (!element) return;
    containerWidthRef.current = element.clientWidth;
    let rowHeight = getRowHeight();
    const observer = new ResizeObserver(entries => {
      const nextContainerWidth = entries[0]?.contentRect.width || element.clientWidth;
      containerWidthRef.current = nextContainerWidth;
      const nextHeight = getRowHeight();
      if (rowHeight !== nextHeight) {
        const scroll = songScroll.current;
        if (scroll) {
          pendingScroll.current = {
            element: scroll,
            top: remapTrackScrollTop(scroll.scrollTop, virtualSongs.options.scrollMargin, rowHeight, nextHeight),
          };
        }
        rowHeight = nextHeight;
        virtualSongs.measure();
      }
      measureListOffset();
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [contentRef, virtualSongs, measureListOffset, getRowHeight]);

  const resetScroll = useCallback(() => {
    if (contentRef.current) contentRef.current.scrollTop = 0;
    if (pageScrollRef.current) pageScrollRef.current.scrollTop = 0;
    if (songScroll.current) songScroll.current.scrollTop = 0;
    setScrollbarVisible(false);
  }, [contentRef, pageScrollRef]);

  useEffect(() => {
    function updateScrollbarVisibility(event: PointerEvent) {
      const element = songScroll.current || pageScrollRef.current;
      if (!element) {
        setScrollbarVisible(false);
        return;
      }
      const bounds = element.getBoundingClientRect();
      const edgeWidth = Math.max(14, element.offsetWidth - element.clientWidth + 4);
      setScrollbarVisible(event.clientX >= bounds.right - edgeWidth && event.clientX <= window.innerWidth);
    }
    window.addEventListener('pointermove', updateScrollbarVisibility, { passive: true });
    return () => window.removeEventListener('pointermove', updateScrollbarVisibility);
  }, [pageScrollRef]);

  const activePlaylistKey = view === 'library' && showTracks ? requestedPlaylist : '';
  useLayoutEffect(() => {
    resetScroll();
  }, [resetScroll, view, showTracks, activePlaylistKey]);

  const loadMore = useCallback(async () => {
    if (loadingMore.current) {
      recheckLoadMore.current = true;
      return;
    }
    if (busy || !state || !contentRef.current?.querySelector('.track-table')) return;
    if (waitingForPlaylist || (playlistOpenRejected && view === 'library')) return;
    if (view === 'library' && showTracks && hasMoreTracks(page, state)) {
      loadingMore.current = true;
      recheckLoadMore.current = false;
      try {
        await lib.loadNextPage(!!playlistFilter);
      } finally {
        loadingMore.current = false;
        if (recheckLoadMore.current) {
          recheckLoadMore.current = false;
          queueMicrotask(() => {
            if (mountedRef.current) checkLoadMoreRef.current();
          });
        }
      }
    } else if (view === 'search' && showTracks && !search.pending) {
      loadingMore.current = true;
      recheckLoadMore.current = false;
      try {
        await search.loadMore();
      } finally {
        loadingMore.current = false;
        if (recheckLoadMore.current) {
          recheckLoadMore.current = false;
          queueMicrotask(() => {
            if (mountedRef.current) checkLoadMoreRef.current();
          });
        }
      }
    }
  }, [busy, state, contentRef, waitingForPlaylist, playlistOpenRejected, view, showTracks, page, lib, playlistFilter, search]);

  const checkLoadMore = useCallback(() => {
    // A playlist filter must also search songs beyond the pages already shown.
    if (view === 'library' && showTracks && playlistFilter) {
      void loadMore();
      return;
    }
    // Wait for accumulated rows to render before checking the scroll height.
    if (!rows.length && (view === 'search' ? state?.search.length : state?.tracks.length)) return;
    const element = songScroll.current;
    if (element && element.scrollHeight - element.scrollTop - element.clientHeight <= 140) void loadMore();
  }, [view, showTracks, playlistFilter, loadMore, rows.length, state?.search.length, state?.tracks.length]);

  checkLoadMoreRef.current = checkLoadMore;

  useEffect(() => {
    checkLoadMore();
  }, [checkLoadMore, rows.length, state?.tracks.length, busy, search.pending, playlistFilter, view, showTracks, isLocal]);

  return {
    rows,
    playlistFilter,
    waitingForPlaylist,
    tracksVisible,
    songScroll,
    songList,
    virtualSongs,
    listOffset,
    skeletonPageRows,
    scrollbarVisible,
    loadMore,
    checkLoadMore,
    resetScroll,
  };
}
