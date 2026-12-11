import type { BuiltinMusicPlatform, MusicPlatform } from '../native/library';
import { useEffect, useMemo, useRef, useState } from 'react';
import { native } from '../native/client';
import type { LibraryState, PlaybackOrder, AudioQuality } from '../native/library';
import { PlaylistPages } from './playlistPages';
export function useLibrary() {
  const [state, setState] = useState<LibraryState | null>(null);
  const [error, setError] = useState(''); const [pending, setPending] = useState(false); const [page, setPage] = useState(1);
  const runtime = useRef({ active: false, pending: false, page: 1, state: null as LibraryState | null,
    controller: new AbortController(), task: null as Promise<boolean> | null, tracks: new PlaylistPages() });
  const actions = useMemo(() => {
    const r = runtime.current;
    function changePage(next: number) { r.page = next; setPage(next); }
    function refresh(): Promise<boolean> {
      if (!r.active) return Promise.resolve(false);
      if (r.task) return r.task;
      const requestedPage = r.page; const signal = r.controller.signal;
      const task = (async () => {
        try {
          const value = await native.library.getState(requestedPage, signal);
          if (r.active && !signal.aborted && requestedPage === r.page) {
            if (r.state && value.playlistId !== r.state.playlistId && r.page !== 1) changePage(1);
            else {
              const snapshot = await r.tracks.update(value, requestedPage, page => native.library.getState(page, signal));
              if (snapshot && r.active && !signal.aborted && requestedPage === r.page) {
                if (snapshot.page !== r.page) changePage(snapshot.page);
                r.state = snapshot.state; setState(snapshot.state); return true;
              }
            }
          }
        } catch (e) { if (r.active && !signal.aborted) setError(String(e)); }
        return false;
      })();
      const pendingTask = task.finally(() => { if (r.task === pendingTask) r.task = null; });
      r.task = pendingTask; return pendingTask;
    }
    async function loadNextPage() {
      if (r.task) await r.task;
      if (!r.active || !r.state || r.page * 50 >= r.state.trackCount) return false;
      const previousPage = r.page; changePage(previousPage + 1);
      if (await refresh()) return true;
      if (r.page === previousPage + 1) changePage(previousPage);
      return false;
    }
    async function run(action: (signal: AbortSignal) => Promise<unknown>, onFailure?: () => void) {
      if (!r.active || r.pending) { onFailure?.(); return; }
      r.pending = true; setPending(true); setError('');
      const signal = r.controller.signal;
      try { await action(signal); await refresh(); }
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
      try { await action(signal); await refresh(); }
      catch (e) { if (r.active && !signal.aborted) setError(e instanceof Error ? e.message : String(e)); }
    }
    return { refresh, loadNextPage, discover: native.library.discover,
      search: (query: string, p = 1, extensionId?: string) => run(signal => native.library.search(query, p, signal, extensionId)),
      sourceCollections: (extensionId: string) => run(signal => native.library.sourceCollections(extensionId, signal)),
      open: (id: string, onFailure?: () => void) => { changePage(1); return run(signal => native.library.open(id, signal), onFailure); },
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
      rescanLocal: (id: string) => { changePage(1); r.tracks = new PlaylistPages(); return run(signal => native.library.rescanLocal(id, signal)); },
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
    void actions.refresh(); let lastRead = Date.now();
    const timer = setInterval(() => {
      const pairingActive = r.state?.pairing?.status === 'starting' || r.state?.pairing?.status === 'waiting' || r.state?.pairing?.status === 'verifying' || r.state?.pairing?.status === 'importing';
      if (r.state && !r.pending && !r.state.busy && !r.state.playlistLoading && !r.state.playlistsRefreshing && !pairingActive && Date.now() - lastRead < 800) return;
      lastRead = Date.now(); void actions.refresh();
    }, 120);
    function stop() { r.active = false; clearInterval(timer); r.controller.abort(); }
    window.addEventListener('pagehide', stop);
    return () => { stop(); window.removeEventListener('pagehide', stop); };
  }, [actions]);
  return { state, error, pending, page, ...actions };
}
