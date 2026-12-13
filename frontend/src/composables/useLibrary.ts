import { trackPageSize, type BuiltinMusicPlatform, type MusicPlatform } from '../native/library';
import { useEffect, useMemo, useRef, useState } from 'react';
import { native } from '../native/client';
import type { LibraryState, PlaybackOrder, AudioQuality } from '../native/library';
import { PlaylistPages } from './playlistPages';
export function useLibrary() {
  const [state, setState] = useState<LibraryState | null>(null);
  const [error, setError] = useState(''); const [pending, setPending] = useState(false); const [page, setPage] = useState(1);
  const [readError, setReadError] = useState('');
  const runtime = useRef({ active: false, pending: false, page: 1, state: null as LibraryState | null,
    controller: new AbortController(), reader: new AbortController(), task: null as Promise<boolean> | null, tracks: new PlaylistPages() });
  const actions = useMemo(() => {
    const r = runtime.current;
    function changePage(next: number) { r.page = next; setPage(next); }
    function cancelRead() {
      r.reader.abort(); r.task = null;
    }
    function refresh(nextPage = false, filtering = false): Promise<boolean> {
      if (!r.active) return Promise.resolve(false);
      if (r.task) return r.task;
      const deadline = filtering ? performance.now() + 16 : 0;
      const requestedPage = nextPage ? r.page + 1 : r.page;
      r.reader = new AbortController();
      const signal = r.reader.signal;
      const task = (async () => {
        try {
          let page = requestedPage;
          const previous = r.state;
          // Only a stale snapshot warrants another read. Transport errors go to the UI.
          for (let attempt = 0; attempt < 2 && !signal.aborted; attempt++) {
            let value: LibraryState;
            if (nextPage && attempt === 0 && previous?.trackSnapshot) {
              const result = await native.library.getTrackPage(previous, page, signal);
              if (!result) continue;
              value = { ...previous, tracks: result.tracks };
            } else value = await native.library.getState(page, signal, true);
            if (signal.aborted) return false;
            if (previous && (value.playlistId !== previous.playlistId || value.trackSnapshot?.session !== previous.trackSnapshot?.session)) {
              r.tracks = new PlaylistPages();
              if (page !== 1) {
                r.state = null; setState(null); changePage(1);
                page = 1;
                value = await native.library.getState(page, signal, true);
                if (signal.aborted) return false;
              }
            }
            const snapshot = await r.tracks.update(value, page, index => native.library.getTrackPage(value, index, signal),
              attempt === 0 ? deadline : 0);
            if (signal.aborted) return false;
            if (!snapshot) continue;
            if (snapshot.page !== r.page) changePage(snapshot.page);
            r.state = snapshot.state; setState(snapshot.state); setReadError(''); return true;
          }
        } catch (e) { if (r.active && !signal.aborted) setReadError(String(e)); }
        return false;
      })();
      const pendingTask = task.finally(() => { if (r.task === pendingTask) r.task = null; });
      r.task = pendingTask; return pendingTask;
    }
    async function loadNextPage(filtering = false) {
      if (r.task) await r.task;
      if (!r.active || r.pending || !r.state || r.page * trackPageSize >= r.state.trackCount) return false;
      return refresh(true, filtering);
    }
    async function refreshAfterAction(signal: AbortSignal) {
      if (signal.aborted) return;
      cancelRead();
      await refresh();
    }
    async function run(action: (signal: AbortSignal) => Promise<unknown>, onFailure?: () => void) {
      if (!r.active || r.pending) { onFailure?.(); return; }
      r.pending = true; setPending(true); setError('');
      const signal = r.controller.signal;
      try { await action(signal); await refreshAfterAction(signal); }
      catch (e) {
        if (r.active && !signal.aborted) {
          setError(e instanceof Error ? e.message : String(e));
          onFailure?.();
        }
      }
      finally { if (r.active && !signal.aborted) { r.pending = false; setPending(false); } }
    }
    async function playback(action: (signal: AbortSignal) => Promise<unknown>) {
      if (!r.active) return;
      const signal = r.controller.signal;
      try { await action(signal); await refreshAfterAction(signal); }
      catch (e) { if (r.active && !signal.aborted) setError(e instanceof Error ? e.message : String(e)); }
    }
    function resetPages() {
      cancelRead(); changePage(1); r.tracks = new PlaylistPages();
    }
    return { refresh: () => refresh(), getQueuePage: native.library.getQueuePage, loadNextPage, discover: native.library.discover,
      async search(query: string, p = 1, extensionId?: string): Promise<string | null> {
        let id: string | null = null;
        await run(async signal => { id = (await native.library.search(query, p, signal, extensionId)).id; });
        return id;
      },
      sourceCollections: (extensionId: string) => run(signal => native.library.sourceCollections(extensionId, signal)),
      open: (id: string, onFailure?: () => void) => run(signal => { resetPages(); return native.library.open(id, signal); }, onFailure),
      play: (source: 'search' | 'library' | 'queue' | 'local' | 'recent', id: string) => playback(signal => native.library.play(source, id, signal)),
      playDiscovery: (platform: BuiltinMusicPlatform, id: string) => playback(signal => native.library.playDiscovery(platform, id, signal)),
      playPlaylist: (id: string) => run(signal => native.library.playPlaylist(id, signal)),
      setPlaybackOrder: (order: PlaybackOrder) => run(signal => native.library.setPlaybackOrder(order, signal)),
      qualities: (id: string) => run(signal => native.library.qualities(id, signal)),
      setQuality: (id: string, quality: AudioQuality) => run(signal => native.library.setQuality(id, quality, signal)),
      setPlatform: (id: string, platform: MusicPlatform) => run(signal => native.library.setPlatform(id, platform, signal)),
      queueNext: (source: 'search' | 'library' | 'local' | 'recent' | 'discovery', id: string) => run(signal => native.library.queueNext(source, id, signal)),
      queueRemove: (id: string) => run(signal => native.library.queueRemove(id, signal)),
      queueClear: () => run(signal => native.library.queueClear(signal)),
      recentRemove: (id:string) => run(signal=>native.library.recentRemove(id,signal)),
      recentClear: () => run(signal=>native.library.recentClear(signal)),
      importLocal: () => run(signal => native.library.importLocal(signal)),
      rescanLocal: (id: string) => run(signal => { resetPages(); return native.library.rescanLocal(id, signal); }),
      removeLocalFolder: (id: string) => run(signal => native.library.removeLocalFolder(id, signal)),
      removeLocalTrack: (id: string, playlistId: string) => run(signal => native.library.removeLocalTrack(id, playlistId, signal)),
      skip: (delta: -1 | 1) => playback(signal => native.library.skip(delta, signal)),
      menu: (id: string) => run(signal => native.library.menu(id, signal)),
      favorite: (id: string, enabled: boolean, platform?: MusicPlatform) => run(signal => native.library.favorite(id, enabled, signal, platform)),
      add: (id: string, playlistId: string, platform?: MusicPlatform) => run(signal => native.library.add(id, playlistId, signal, platform)),
      login: (platform?:BuiltinMusicPlatform) => run(signal => native.library.login(signal,platform)), logout: (platform?:BuiltinMusicPlatform) => run(signal => native.library.logout(signal,platform)),
      pairStart: (mode: 'multi' | 'single', platform?: BuiltinMusicPlatform) => run(signal => native.library.pairStart(mode, platform, signal)),
      pairStop: () => playback(signal => native.library.pairStop(signal)),
      sync: () => run(signal => native.library.sync(signal)), cancel: () => run(signal => native.library.cancel(signal)) };
  }, []);
  useEffect(() => {
    const r = runtime.current; r.active = true; r.pending = false; r.task = null;
    r.controller = new AbortController(); setPending(false);
    const unwatch = native.observeChanges('library', async (signal, connected) => {
      if (r.task) await r.task;
      if (signal.aborted) return;
      if (!await actions.refresh()) return 800;
      const pairing = r.state?.pairing?.status;
      const busy = r.pending || r.state?.busy || r.state?.playlistLoading || r.state?.playlistsRefreshing ||
        pairing === 'starting' || pairing === 'waiting' || pairing === 'verifying' || pairing === 'importing';
      return connected ? (busy ? 1500 : 10000) : (busy ? 120 : 800);
    });
    function stop() { r.active = false; unwatch(); r.reader.abort(); r.controller.abort(); }
    window.addEventListener('pagehide', stop);
    return () => { stop(); window.removeEventListener('pagehide', stop); };
  }, [actions]);
  return { state, error: error || readError, pending, page, ...actions };
}
