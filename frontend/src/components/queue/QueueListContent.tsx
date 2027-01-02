import { useCallback, useEffect, useRef, useState } from 'react';
import { queueRowKey } from '../../native/adapter/identity';
import { isLocalTrackId } from '../../native/adapter/platformRegistry';
import type { useLibrary } from '../../composables/useLibrary';
import type { MessageAction } from '../MessageAlerts';
import { usePlayerMeta } from '../../stores/playerStore';
import { resolvePlaybackSourceSlot } from '../../viewmodels/playbackSourceVm';
import { useQueueVm } from '../../viewmodels/queueVm';
import CoverImage from '../CoverImage';
import { Button } from '../ui/button';

const COVER_ROOT_MARGIN = '120px 0px';
const QUEUE_DRAG_MIME = 'application/x-musxi-queue-row';

interface DragSession {
  index: number;
  rowKey: string;
  version: string;
}

function formatQueueDuration(ms: number): string {
  const totalSeconds = Math.max(0, Math.floor(ms / 1000));
  const minutes = Math.floor(totalSeconds / 60);
  const seconds = totalSeconds % 60;
  return `${minutes}:${String(seconds).padStart(2, '0')}`;
}

export interface QueueListContentProps {
  library: ReturnType<typeof useLibrary>;
  open: boolean;
  onClose?: () => void;
  onNotice?: (notice: string | { text: string; action?: MessageAction }) => void;
}

export default function QueueListContent({
  library,
  open,
  onClose,
  onNotice,
}: QueueListContentProps) {
  const listRef = useRef<HTMLUListElement>(null);
  const [visibleCovers, setVisibleCovers] = useState<ReadonlySet<string>>(() => new Set());
  const [dragSession, setDragSession] = useState<DragSession | null>(null);
  const [dropTarget, setDropTarget] = useState<{ index: number; position: 'before' | 'after' } | null>(null);
  const [pendingFocus, setPendingFocus] = useState<{ targetIndex: number; entryId?: string; trackId: string } | null>(null);
  const isPlaying = usePlayerMeta(meta => !!meta.state?.playing);
  const queue = useQueueVm({ library, open });
  const {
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
    loadFailed,
    loading,
    canClear,
    canReorder,
    pending,
    currentId,
    queueVersion,
    isCurrentRow,
    canPlayRow,
    goToPage,
    resetPageSelection,
    retryLoad,
    playTrack,
    removeTrack,
    moveTrack,
    clearQueue,
  } = queue;
  const locatePendingRef = useRef(false);
  const canLocateCurrent = count > 0 && (!!currentId || currentIndex >= 0);

  const locateCurrent = useCallback(() => {
    if (!canLocateCurrent) return;
    if (snapshot && page !== currentPage) {
      locatePendingRef.current = true;
      goToPage(currentPage);
      return;
    }
    const current = listRef.current?.querySelector<HTMLElement>('li.queue-row.current');
    current?.scrollIntoView({ block: 'center', behavior: 'smooth' });
  }, [canLocateCurrent, snapshot, page, currentPage, goToPage]);

  useEffect(() => {
    if (!locatePendingRef.current || !tracks?.length) return;
    const current = listRef.current?.querySelector<HTMLElement>('li.queue-row.current');
    if (current) {
      locatePendingRef.current = false;
      current.scrollIntoView({ block: 'center', behavior: 'smooth' });
    }
  }, [tracks, page]);

  // Polling can replace the tracks array without changing the selected row.
  const currentRow = useCallback((row: HTMLLIElement | null) => {
    if (open) row?.scrollIntoView({ block: 'nearest' });
  }, [open]);

  useEffect(() => () => resetPageSelection(), [resetPageSelection]);

  useEffect(() => {
    if (!open) setPendingFocus(null);
    setDragSession(null);
    setDropTarget(null);
  }, [open, listKey, queueVersion]);

  useEffect(() => {
    if (!dragSession) return;
    const clearDrag = () => {
      setDragSession(null);
      setDropTarget(null);
    };
    window.addEventListener('dragend', clearDrag);
    window.addEventListener('drop', clearDrag);
    return () => {
      window.removeEventListener('dragend', clearDrag);
      window.removeEventListener('drop', clearDrag);
    };
  }, [dragSession]);

  useEffect(() => {
    if (!pendingFocus || !tracks?.length) return;
    const row = listRef.current?.querySelector<HTMLElement>(`li.queue-row[data-queue-index="${pendingFocus.targetIndex}"]`);
    if (!row) return;
    const rowEntryId = row.getAttribute('data-queue-entry-id') || undefined;
    const rowTrackId = row.getAttribute('data-track-id') || '';
    if (pendingFocus.entryId ? rowEntryId !== pendingFocus.entryId : rowTrackId !== pendingFocus.trackId) return;
    setPendingFocus(null);
    const control = row.querySelector<HTMLButtonElement>('.queue-play') ?? row.querySelector<HTMLButtonElement>('button:not(:disabled)');
    control?.focus({ preventScroll: true });
    row.scrollIntoView({ block: 'nearest' });
  }, [pendingFocus, tracks, page, listKey]);

  useEffect(() => {
    const list = listRef.current;
    if (!open || !list || !tracks?.length || typeof IntersectionObserver === 'undefined') {
      setVisibleCovers(previous => previous.size ? new Set() : previous);
      return;
    }

    const keys = new Set<string>();
    const observer = new IntersectionObserver(
      entries => {
        for (const entry of entries) {
          const key = entry.target.getAttribute('data-queue-cover-key')!;
          if (entry.isIntersecting) keys.add(key);
          else keys.delete(key);
        }
        setVisibleCovers(new Set(keys));
      },
      { root: list, rootMargin: COVER_ROOT_MARGIN },
    );

    list.querySelectorAll('[data-queue-cover-key]').forEach(cover => observer.observe(cover));

    return () => {
      observer.takeRecords();
      observer.disconnect();
    };
  }, [open, listKey, tracks]);

  const hasIntersectionObserver = typeof IntersectionObserver !== 'undefined';

  return (
    <>
      <div className="queue-panel-header">
        <h2>播放列表 ({count})</h2>
        {canLocateCurrent && (
          <Button
            variant="unstyled"
            className="queue-action queue-locate"
            aria-label="定位到正在播放"
            title="定位到正在播放"
            onClick={locateCurrent}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <circle cx="12" cy="12" r="7" />
              <circle cx="12" cy="12" r="2.2" fill="currentColor" stroke="none" />
              <path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3" />
            </svg>
          </Button>
        )}
        <Button
          variant="unstyled"
          className="queue-action"
          aria-label="清空播放列表"
          title="清空播放列表"
          disabled={!canClear}
          onClick={() => void clearQueue()}
        >
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M4 7h16M9 4h6M6 7v13h12V7" />
          </svg>
        </Button>
        {onClose && (
          <Button
            variant="unstyled"
            className="queue-action queue-close"
            aria-label="关闭播放列表"
            title="关闭播放列表"
            onClick={onClose}
          >
            <svg viewBox="0 0 24 24" aria-hidden="true">
              <path d="m6 6 12 12M18 6 6 18" />
            </svg>
          </Button>
        )}
      </div>
      <ul key={listKey} ref={listRef} className="queue-panel-list">
        {tracks?.map((track, idx) => {
          const globalIndex = pageStart + idx;
          const rowKey = queueRowKey(track, globalIndex);
          const current = isCurrentRow(track, globalIndex);
          const cannotPlay = !canPlayRow(track);
          const coverVisible = open && (!hasIntersectionObserver || visibleCovers.has(rowKey));
          const sourceSlot = resolvePlaybackSourceSlot({
            trackId: track.id,
            originPlatform: track.platform,
            actualPlatform: current ? library.state?.now.platform : track.platform,
            actualLabel: current ? library.state?.now.platformLabel : track.platformLabel,
            isCurrent: current,
            entryId: track.entryId,
          });
          const showSourceBadge = sourceSlot.isBorrowed || sourceSlot.isExternal;
          return (
            <li
              key={rowKey}
              ref={current ? currentRow : undefined}
              className={`queue-row${current ? ' current' : ''}${dragSession?.index === globalIndex && dragSession.version === queueVersion ? ' dragging' : ''}`}
              draggable={canReorder}
              data-queue-index={globalIndex}
              data-track-id={track.id}
              data-drop-position={dropTarget?.index === globalIndex ? dropTarget.position : undefined}
              data-queue-entry-id={sourceSlot.entryId}
              data-borrowed-source={sourceSlot.isBorrowed ? 'true' : undefined}
              data-unavailable={cannotPlay ? 'true' : undefined}
              onDragStart={event => {
                if (!canReorder || !queueVersion) return;
                setDragSession({ index: globalIndex, rowKey, version: queueVersion });
                event.dataTransfer.effectAllowed = 'move';
                event.dataTransfer.setData(QUEUE_DRAG_MIME, JSON.stringify({ index: globalIndex, version: queueVersion }));
                event.dataTransfer.setData('text/plain', String(globalIndex));
              }}
              onDragOver={event => {
                const validType = !event.dataTransfer.types.length || event.dataTransfer.types.includes(QUEUE_DRAG_MIME);
                if (!canReorder || !dragSession || !validType || dragSession.version !== queueVersion || dragSession.index === globalIndex) return;
                event.preventDefault();
                event.dataTransfer.dropEffect = 'move';
                const rect = event.currentTarget.getBoundingClientRect();
                const position: 'before' | 'after' = event.clientY < rect.top + rect.height / 2 ? 'before' : 'after';
                setDropTarget(prev => (prev?.index === globalIndex && prev.position === position ? prev : { index: globalIndex, position }));
              }}
              onDrop={event => {
                const validType = !event.dataTransfer.types.length || event.dataTransfer.types.includes(QUEUE_DRAG_MIME);
                if (!canReorder || !dragSession || !validType) return;
                event.preventDefault();
                const rect = event.currentTarget.getBoundingClientRect();
                const position: 'before' | 'after' = event.clientY < rect.top + rect.height / 2 ? 'before' : 'after';
                const rawTarget = position === 'after' ? globalIndex + 1 : globalIndex;
                const toIndex = dragSession.index < rawTarget ? rawTarget - 1 : rawTarget;
                const { index: fromIndex, version: expectedVersion } = dragSession;
                setDragSession(null);
                setDropTarget(null);
                if (expectedVersion !== queueVersion) return;
                if (fromIndex !== toIndex) void moveTrack(fromIndex, toIndex, expectedVersion);
              }}
              onDragEnd={() => {
                setDragSession(null);
                setDropTarget(null);
              }}
              onKeyDown={event => {
                if (!canReorder || !event.altKey) return;
                let targetIndex = -1;
                if (event.key === 'ArrowUp' && globalIndex > 0) targetIndex = globalIndex - 1;
                else if (event.key === 'ArrowDown' && globalIndex < count - 1) targetIndex = globalIndex + 1;
                if (targetIndex < 0) return;
                event.preventDefault();
                const capturedVersion = queueVersion;
                const movedEntryId = sourceSlot.entryId;
                const movedTrackId = track.id;
                void moveTrack(globalIndex, targetIndex, capturedVersion).then(ok => {
                  if (!ok) return;
                  setPendingFocus({ targetIndex, entryId: movedEntryId, trackId: movedTrackId });
                  if (snapshot) {
                    const targetPage = 1 + Math.floor(targetIndex / pageSize);
                    if (targetPage !== page) goToPage(targetPage);
                  }
                });
              }}
            >
              <span className="queue-song-cover" data-queue-cover-key={rowKey}>
                {coverVisible ? (
                  <CoverImage url={track.cover} size={300} animateLoading />
                ) : (
                  <span className="cover placeholder" aria-hidden="true" />
                )}
                {current && (
                  <span className={`queue-cover-eq${isPlaying ? ' playing' : ''}`} aria-hidden="true">
                    <i /><i /><i />
                  </span>
                )}
                <Button
                  variant="unstyled"
                  className="queue-action queue-play"
                  aria-label={`${current ? '重新播放' : '播放'} ${track.name}`}
                  disabled={cannotPlay}
                  onClick={() => void playTrack(track.id)}
                >
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    {current ? (
                      <>
                        <rect x="7" y="5" width="3.5" height="14" rx="1.2" />
                        <rect x="13.5" y="5" width="3.5" height="14" rx="1.2" />
                      </>
                    ) : (
                      <path d="M8.5 5.5v13L19 12z" />
                    )}
                  </svg>
                </Button>
              </span>
              <Button
                variant="unstyled"
                className="queue-song"
                disabled={cannotPlay}
                title={sourceSlot.borrowedTooltip ? `${track.name}（${sourceSlot.borrowedTooltip}）` : track.name}
                onClick={() => void playTrack(track.id)}
              >
                <span className="queue-song-info">
                  <strong>{track.name}</strong>
                  <span className="queue-song-meta">
                    <span className="queue-song-artist">{track.artist || '未知歌手'}</span>
                    {showSourceBadge && (
                      <span
                        className="queue-source-badge"
                        data-borrowed={sourceSlot.isBorrowed ? 'true' : undefined}
                        title={sourceSlot.borrowedTooltip || sourceSlot.compactSourceLabel}
                      >
                        {sourceSlot.isBorrowed ? sourceSlot.borrowedCompactLabel : sourceSlot.compactSourceLabel}
                      </span>
                    )}
                  </span>
                </span>
              </Button>
              <div className="queue-row-tail">
                {track.duration > 0 && (
                  <span className="queue-song-duration">{formatQueueDuration(track.duration)}</span>
                )}
                <Button
                  variant="unstyled"
                  className="queue-action queue-remove"
                  aria-label={`从播放列表移除 ${track.name}`}
                  disabled={pending}
                  onClick={() => {
                    const state = library.state;
                    const reAddSource: 'recent' | 'local' | 'library' | 'search' | null =
                      state?.recent?.some(item => item.id === track.id)
                        ? 'recent'
                        : isLocalTrackId(track.id)
                          ? 'local'
                          : state?.tracks?.some(item => item.id === track.id)
                            ? 'library'
                            : state?.search?.some(item => item.id === track.id)
                              ? 'search'
                              : null;
                    void removeTrack(track.id).then(() => {
                      if (!onNotice) return;
                      if (reAddSource) {
                        onNotice({
                          text: `已从队列移除「${track.name}」`,
                          action: {
                            label: '重新加入下一首',
                            onClick: () => { void library.queueNext(reAddSource, track.id); },
                          },
                        });
                      } else {
                        onNotice(`已从队列移除「${track.name}」`);
                      }
                    });
                  }}
                >
                  <svg viewBox="0 0 24 24" aria-hidden="true">
                    <path d="m6 6 12 12M18 6 6 18" />
                  </svg>
                </Button>
              </div>
            </li>
          );
        })}
      </ul>
      {loadFailed && (
        <div role="alert">
          <Button variant="unstyled" onClick={retryLoad}>
            读取失败，点击重试
          </Button>
        </div>
      )}
      {loading && <p role="status">正在加载播放列表…</p>}
      {snapshot && count > 0 && (
        <form
          className="queue-pages"
          onSubmit={event => {
            event.preventDefault();
            goToPage(Number(new FormData(event.currentTarget).get('page')));
          }}
        >
          <Button
            type="button"
            variant="unstyled"
            disabled={page <= 1}
            onClick={() => goToPage(page - 1)}
          >
            上一页
          </Button>
          <input
            key={page}
            name="page"
            aria-label="播放列表页码"
            type="number"
            min={1}
            max={pages}
            defaultValue={page}
            required
          />{' '}
          / {pages}
          <Button
            type="button"
            variant="unstyled"
            disabled={page >= pages}
            onClick={() => goToPage(page + 1)}
          >
            下一页
          </Button>
        </form>
      )}
      {!count && (
        <div className="queue-empty">
          <svg viewBox="0 0 24 24" aria-hidden="true">
            <path d="M9 18V6l11-2v12" />
            <circle cx="6.5" cy="18" r="2.5" />
            <circle cx="17.5" cy="16" r="2.5" />
          </svg>
          <strong>播放列表为空</strong>
          <span>从歌单或搜索中点击歌曲即可加入队列</span>
        </div>
      )}
    </>
  );
}
