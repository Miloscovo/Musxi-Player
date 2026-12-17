import { useRef, useState, useEffect, type ComponentProps } from 'react';
import { AnimatePresence, motion, useIsPresent } from 'motion/react';
import { trackPageSize, type Track } from '../native/library';
import { isSelectedQueueRow, queueRowKey, resolvePlaybackIdentity } from '../native/adapter/identity';
import { isLocalTrackId } from '../native/adapter/platformRegistry';
import type { useLibrary } from '../composables/useLibrary';
import { usePlayerMeta } from '../stores/playerStore';
import { Button } from './ui/button';
import PlayerControl from './PlayerControl';
import { Popover, PopoverTrigger, PopoverContent } from './ui/popover';

function QueueSurface(props: ComponentProps<typeof motion.div>) {
  const present = useIsPresent();
  return <motion.div {...props} inert={!present} />;
}

export default function QueuePanel({ library }: { library: ReturnType<typeof useLibrary> }) {
  const [open, setOpen] = useState(false);
  const currentRow = useRef<HTMLLIElement>(null);
  const snapshot = library.state?.queueSnapshot;
  const pageSize = library.state?.pageSize ?? trackPageSize;
  const count = snapshot?.count ?? library.state?.queue?.length ?? 0;
  const pages = count > 0 ? Math.max(1, Math.ceil(count / pageSize)) : 1;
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
  const currentId = library.state?.queueCurrentId || '';
  const selectionKey = identity.queueSelection
    ? `${identity.queueSelection.id}:${identity.queueSelection.index}`
    : currentId;
  const currentIndex = identity.queueSelection?.index ?? snapshot?.currentIndex ?? 0;
  const currentPage = 1 + Math.floor(Math.max(0, currentIndex) / pageSize);
  const page = count > 0 ? Math.min(pages, selection?.id === selectionKey ? selection.page : currentPage) : 1;
  const pageStart = snapshot ? Math.max(0, page - 1) * pageSize : 0;
  const version = snapshot?.version;
  const key = version + '/' + pageSize + '/' + page + '/' + retry;
  const loaded = result?.key === key ? result : undefined;
  const tracks = snapshot ? loaded?.tracks : library.state?.queue;
  const { getQueuePage, refresh } = library;
  useEffect(() => {
    if (!open || !version || count <= 0) return;
    const controller = new AbortController();
    const signal = controller.signal;
    void getQueuePage({ version, count, pageSize }, page, signal).then(rows => {
      if (!signal.aborted) setResult({ key, tracks: rows });
    }).catch(async error => {
      if (signal.aborted) return;
      if (error?.code === 409) await refresh();
      if (!signal.aborted) setResult({ key });
    });
    return () => controller.abort();
  }, [open, version, count, page, pageSize, key, getQueuePage, refresh]);
  useEffect(() => {
    if (open) currentRow.current?.scrollIntoView({ block: 'nearest' });
  }, [open, selectionKey, loaded]);
  return <Popover open={open} onOpenChange={next => { setOpen(next); if (!next) select(undefined); }}>
    <PopoverTrigger asChild><PlayerControl variant="unstyled" className="preview-control queue-control" aria-label="播放列表" title="播放列表">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 5h12M4 10h12M4 15h7M17 14v7l5-3.5z" /></svg>
    </PlayerControl></PopoverTrigger>
    <AnimatePresence initial={false}>
      {open && <PopoverContent forceMount asChild side="top" align="end" sideOffset={48} className="queue-fade" aria-label="播放列表" onOpenAutoFocus={event => event.preventDefault()}>
        <QueueSurface initial={{ opacity: 0 }} animate={{ opacity: 1 }} exit={{ opacity: 0 }}
          transition={{ duration: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 0.15 }}>
          <div className="queue-panel-header"><h2>播放列表 ({count})</h2>
            <Button variant="unstyled" className="queue-action" aria-label="清空播放列表" disabled={!count || library.pending} onClick={() => void library.queueClear()}>
              <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M9 4h6M6 7v13h12V7" /></svg>
            </Button>
          </div>
          <ul key={key} className="queue-panel-list">{tracks?.map((track, idx) => {
            const globalIndex = pageStart + idx;
            const current = isSelectedQueueRow(track, globalIndex, identity, currentId);
            const cannotPlay = library.pending || (!isLocalTrackId(track.id) && !library.state?.connected);
            const seconds = Math.floor(track.duration / 1000);
            return <li key={queueRowKey(track, globalIndex)} ref={current ? currentRow : undefined} className={`queue-row${current ? ' current' : ''}`}>
              <Button variant="unstyled" className="queue-song" disabled={cannotPlay} title={track.name} onClick={() => void library.play('queue', track.id)}>
                <strong>{track.name}</strong><span>{Math.floor(seconds / 60)}分{seconds % 60}秒</span>
              </Button>
              <Button variant="unstyled" className="queue-action queue-play" aria-label={`${current ? '重新播放' : '播放'} ${track.name}`} disabled={cannotPlay} onClick={() => void library.play('queue', track.id)}>
                <svg viewBox="0 0 24 24" aria-hidden="true">{current ? <><rect x="7" y="5" width="3.5" height="14" rx="1.2" /><rect x="13.5" y="5" width="3.5" height="14" rx="1.2" /></> : <path d="m7 4 14 8-14 8z" />}</svg>
              </Button>
              <Button variant="unstyled" className="queue-action" aria-label={`从播放列表移除 ${track.name}`} disabled={library.pending} onClick={() => void library.queueRemove(track.id)}>
                <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18" /></svg>
              </Button>
            </li>;
          })}</ul>
          {snapshot && count > 0 && !tracks && (loaded
            ? <Button variant="unstyled" onClick={() => setRetry(n => n + 1)}>读取失败，点击重试</Button>
            : <p role="status">正在加载播放列表…</p>)}
          {snapshot && count > 0 && <form className="queue-pages" onSubmit={event => {
            event.preventDefault();
            const next = Number(new FormData(event.currentTarget).get('page'));
            if (Number.isInteger(next) && next >= 1 && next <= pages) select({ id: selectionKey, page: next });
          }}>
            <Button type="button" variant="unstyled" disabled={page <= 1} onClick={() => select({ id: selectionKey, page: page - 1 })}>上一页</Button>
            <input key={page} name="page" aria-label="播放列表页码" type="number" min={1} max={pages} defaultValue={page} required /> / {pages}
            <Button type="button" variant="unstyled" disabled={page >= pages} onClick={() => select({ id: selectionKey, page: page + 1 })}>下一页</Button>
          </form>}
          {!count && <p className="queue-empty">播放列表为空</p>}
        </QueueSurface>
      </PopoverContent>}
    </AnimatePresence>
  </Popover>;
}
