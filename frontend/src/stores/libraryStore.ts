import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';
import { native } from '../native/client.ts';
import type {
  AudioQuality,
  BuiltinMusicPlatform,
  createLibraryClient,
  LibraryState,
  MusicPlatform,
  PlaybackOrder,
} from '../native/library.ts';
import { PlaylistPages } from '../composables/playlistPages.ts';
import { effectivePageSize, hasMoreTracks, isAbortError } from './pagination.ts';

export type MutationScope =
  | 'account'
  | 'playlist'
  | 'playlist-open'
  | 'queue'
  | 'menu'
  | 'search'
  | 'local'
  | 'playback';

export type LibraryTransport = Pick<
  ReturnType<typeof createLibraryClient>,
  | 'getState'
  | 'getQueuePage'
  | 'getTrackPage'
  | 'discover'
  | 'playDiscovery'
  | 'search'
  | 'sourceCollections'
  | 'open'
  | 'play'
  | 'importLocal'
  | 'rescanLocal'
  | 'removeLocalFolder'
  | 'removeLocalTrack'
  | 'playPlaylist'
  | 'setPlaybackOrder'
  | 'qualities'
  | 'setQuality'
  | 'setPlatform'
  | 'queueNext'
  | 'queueRemove'
  | 'queueMove'
  | 'queueClear'
  | 'recentRemove'
  | 'recentClear'
  | 'skip'
  | 'menu'
  | 'favorite'
  | 'add'
  | 'login'
  | 'logout'
  | 'pairStart'
  | 'pairStop'
  | 'sync'
  | 'cancel'
>;

export type LibraryChangeReader = (signal: AbortSignal, connected: boolean) => Promise<number | void>;
export type ObserveLibraryChanges = (read: LibraryChangeReader) => () => void;

export interface LibraryStoreSnapshot {
  readonly state: LibraryState | null;
  readonly error: string;
  readonly pending: boolean;
  readonly pendingScopes: ReadonlySet<MutationScope>;
  readonly page: number;
}

export interface LibraryStore {
  getSnapshot(): LibraryStoreSnapshot;
  subscribe(listener: () => void): () => void;
  acquire(): () => void;
  release(): void;
  destroy(): void;
  refresh(nextPage?: boolean, filtering?: boolean): Promise<boolean>;
  getQueuePage: LibraryTransport['getQueuePage'];
  loadNextPage(filtering?: boolean): Promise<boolean>;
  discover: LibraryTransport['discover'];
  search(query: string, page?: number, extensionId?: string): Promise<string | null>;
  sourceCollections(extensionId: string): Promise<void>;
  open(id: string, onFailure?: () => void): Promise<void>;
  play(source: 'search' | 'library' | 'queue' | 'local' | 'recent', id: string): Promise<void>;
  playDiscovery(platform: BuiltinMusicPlatform, id: string): Promise<void>;
  playPlaylist(id: string): Promise<void>;
  setPlaybackOrder(order: PlaybackOrder): Promise<void>;
  qualities(id: string): Promise<void>;
  setQuality(id: string, quality: AudioQuality): Promise<void>;
  setPlatform(id: string, platform: MusicPlatform): Promise<void>;
  queueNext(source: 'search' | 'library' | 'local' | 'recent' | 'discovery', id: string): Promise<void>;
  queueRemove(id: string): Promise<void>;
  queueMove(fromIndex: number, toIndex: number, version: string): Promise<boolean>;
  queueClear(): Promise<void>;
  recentRemove(id: string): Promise<void>;
  recentClear(): Promise<void>;
  importLocal(): Promise<void>;
  rescanLocal(id: string): Promise<void>;
  removeLocalFolder(id: string): Promise<void>;
  removeLocalTrack(id: string, playlistId: string): Promise<void>;
  skip(delta: -1 | 1): Promise<void>;
  menu(id: string): Promise<void>;
  favorite(id: string, enabled: boolean, platform?: MusicPlatform): Promise<void>;
  add(id: string, playlistId: string, platform?: MusicPlatform): Promise<void>;
  login(platform?: BuiltinMusicPlatform): Promise<void>;
  logout(platform?: BuiltinMusicPlatform): Promise<void>;
  pairStart(mode: 'multi' | 'single', platform?: BuiltinMusicPlatform): Promise<void>;
  pairStop(): Promise<void>;
  sync(): Promise<void>;
  cancel(): Promise<void>;
}

function shallowEqual<T>(a: T, b: T): boolean {
  if (Object.is(a, b)) return true;
  if (typeof a !== 'object' || a === null || typeof b !== 'object' || b === null) return false;
  if (a instanceof Set || b instanceof Set) {
    if (!(a instanceof Set) || !(b instanceof Set) || a.size !== b.size) return false;
    for (const item of a) {
      if (!b.has(item)) return false;
    }
    return true;
  }
  if (Array.isArray(a) || Array.isArray(b)) {
    if (!Array.isArray(a) || !Array.isArray(b) || a.length !== b.length) return false;
    for (let i = 0; i < a.length; i++) {
      if (!Object.is(a[i], b[i])) return false;
    }
    return true;
  }
  const keysA = Object.keys(a);
  const keysB = Object.keys(b);
  if (keysA.length !== keysB.length) return false;
  for (const key of keysA) {
    if (
      !Object.prototype.hasOwnProperty.call(b, key) ||
      !Object.is((a as Record<string, unknown>)[key], (b as Record<string, unknown>)[key])
    ) {
      return false;
    }
  }
  return true;
}

const EMPTY_SCOPES: ReadonlySet<MutationScope> = Object.freeze(new Set<MutationScope>());

export function createLibraryStore(
  transport: LibraryTransport = native.library,
  observeLibraryChanges: ObserveLibraryChanges = read => native.observeChanges('library', read),
): LibraryStore {
  let state: LibraryState | null = null;
  let actionError = '';
  let readError = '';
  let page = 1;
  let pendingScopes = new Set<MutationScope>();
  let snapshot: LibraryStoreSnapshot = Object.freeze({
    state: null,
    error: '',
    pending: false,
    pendingScopes: EMPTY_SCOPES,
    page: 1,
  });

  const listeners = new Set<() => void>();

  let refCount = 0;
  let active = false;
  let openSeq = 0;
  let openController: AbortController | undefined;
  let unwatch: (() => void) | undefined;

  // Read Channel
  let readController: AbortController | undefined;
  let readEpoch = 0;
  let readTask: Promise<boolean> | null = null;
  let tracks = new PlaylistPages();

  // Playback Channel (never blocked by mutations; latest-wins)
  let playbackController: AbortController | undefined;
  let playbackSeq = 0;

  // Mutation Channel (isolated from playback aborts; tracked by MutationScope)
  let mutationController: AbortController | undefined;

  function emitSnapshot() {
    const nextError = actionError || readError;
    const nextPending = pendingScopes.size > 0;
    const nextScopes: ReadonlySet<MutationScope> =
      pendingScopes.size === 0 ? EMPTY_SCOPES : new Set(pendingScopes);
    const scopesSame =
      nextScopes.size === snapshot.pendingScopes.size &&
      [...nextScopes].every(scope => snapshot.pendingScopes.has(scope));
    if (
      state === snapshot.state &&
      nextError === snapshot.error &&
      nextPending === snapshot.pending &&
      page === snapshot.page &&
      scopesSame
    ) {
      return;
    }
    snapshot = Object.freeze({
      state,
      error: nextError,
      pending: nextPending,
      pendingScopes: nextScopes,
      page,
    });
    for (const listener of listeners) listener();
  }

  function cancelRead() {
    readEpoch += 1;
    readController?.abort();
    readController = undefined;
    readTask = null;
  }

  function resetPages() {
    cancelRead();
    page = 1;
    tracks = new PlaylistPages();
    emitSnapshot();
  }

  function refresh(nextPage = false, filtering = false): Promise<boolean> {
    if (!active) return Promise.resolve(false);
    if (readTask) return readTask;
    const epoch = ++readEpoch;
    const controller = new AbortController();
    readController = controller;
    const signal = controller.signal;
    const deadline = filtering ? performance.now() + 16 : 0;
    const requestedPage = nextPage ? page + 1 : page;

    const task = (async () => {
      try {
        let targetPage = requestedPage;
        const previous = state;
        for (let attempt = 0; attempt < 2 && !signal.aborted && epoch === readEpoch; attempt++) {
          let value: LibraryState;
          if (nextPage && attempt === 0 && previous?.trackSnapshot) {
            const result = await transport.getTrackPage(previous, targetPage, signal);
            if (!result) continue;
            value = { ...previous, tracks: result.tracks };
          } else {
            value = await transport.getState(targetPage, signal, true);
          }
          if (!active || signal.aborted || epoch !== readEpoch) return false;
          if (
            previous &&
            (value.playlistId !== previous.playlistId ||
              effectivePageSize(value) !== effectivePageSize(previous) ||
              value.trackSnapshot?.session !== previous.trackSnapshot?.session)
          ) {
            tracks = new PlaylistPages();
            if (targetPage !== 1) {
              state = null;
              page = 1;
              emitSnapshot();
              targetPage = 1;
              value = await transport.getState(targetPage, signal, true);
              if (!active || signal.aborted || epoch !== readEpoch) return false;
            }
          }
          const updated = await tracks.update(
            value,
            targetPage,
            index => transport.getTrackPage(value, index, signal),
            attempt === 0 ? deadline : 0,
          );
          if (!active || signal.aborted || epoch !== readEpoch) return false;
          if (!updated) continue;
          page = updated.page;
          state = updated.state;
          readError = '';
          emitSnapshot();
          return true;
        }
      } catch (e) {
        if (active && !signal.aborted && epoch === readEpoch && !isAbortError(e)) {
          readError = e instanceof Error ? e.message : String(e);
          emitSnapshot();
        }
      }
      return false;
    })();

    const pendingTask = task.finally(() => {
      if (readTask === pendingTask) readTask = null;
      if (readController === controller) readController = undefined;
    });
    readTask = pendingTask;
    return pendingTask;
  }

  async function loadNextPage(filtering = false): Promise<boolean> {
    if (readTask) await readTask;
    if (!active || pendingScopes.size > 0 || !hasMoreTracks(page, state)) return false;
    return refresh(true, filtering);
  }

  async function refreshAfterAction(signal: AbortSignal): Promise<void> {
    if (!active || signal.aborted) return;
    cancelRead();
    await refresh();
  }

  async function run(
    scope: MutationScope,
    action: (signal: AbortSignal) => Promise<unknown>,
    onFailure?: () => void,
    onError?: (error: unknown) => void,
  ): Promise<boolean> {
    if (!active || pendingScopes.has(scope)) {
      onFailure?.();
      return false;
    }
    const controller = mutationController ?? new AbortController();
    mutationController = controller;
    const signal = controller.signal;
    pendingScopes.add(scope);
    actionError = '';
    emitSnapshot();
    let ok = false;
    try {
      await action(signal);
      if (active && !signal.aborted) {
        await refreshAfterAction(signal);
      }
      ok = true;
    } catch (e) {
      if (active && !signal.aborted && !isAbortError(e)) {
        actionError = e instanceof Error ? e.message : String(e);
        emitSnapshot();
        onError?.(e);
        onFailure?.();
      }
    } finally {
      if (pendingScopes.delete(scope) && active && !signal.aborted) {
        emitSnapshot();
      }
    }
    return ok;
  }

  async function playback(action: (signal: AbortSignal) => Promise<unknown>): Promise<void> {
    if (!active) return;
    playbackController?.abort();
    const seq = ++playbackSeq;
    const controller = new AbortController();
    playbackController = controller;
    const signal = controller.signal;
    try {
      await action(signal);
      if (!active || signal.aborted || seq !== playbackSeq) return;
      if (actionError) {
        actionError = '';
        emitSnapshot();
      }
      await refreshAfterAction(signal);
    } catch (e) {
      if (active && !signal.aborted && seq === playbackSeq && !isAbortError(e)) {
        actionError = e instanceof Error ? e.message : String(e);
        emitSnapshot();
      }
    } finally {
      if (playbackController === controller) {
        playbackController = undefined;
      }
    }
  }

  function onPageHide() {
    stop();
  }

  function onPageShow() {
    if (refCount > 0 && !active) {
      start();
    }
  }

  function start() {
    if (active) return;
    active = true;
    readTask = null;
    pendingScopes = new Set();
    mutationController = new AbortController();
    emitSnapshot();
    unwatch = observeLibraryChanges(async (signal, connected) => {
      if (readTask) await readTask;
      if (!active || signal.aborted) return;
      if (!await refresh()) return 800;
      const pairing = state?.pairing?.status;
      const busy =
        pendingScopes.size > 0 ||
        state?.busy ||
        state?.playlistLoading ||
        state?.playlistsRefreshing ||
        pairing === 'starting' ||
        pairing === 'waiting' ||
        pairing === 'verifying' ||
        pairing === 'importing';
      return connected ? (busy ? 1500 : 10000) : (busy ? 120 : 800);
    });
    if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
      window.addEventListener('pagehide', onPageHide);
    }
  }

  function stop() {
    active = false;
    unwatch?.();
    unwatch = undefined;
    cancelRead();
    openSeq += 1;
    openController?.abort();
    openController = undefined;
    playbackSeq += 1;
    playbackController?.abort();
    playbackController = undefined;
    mutationController?.abort();
    mutationController = undefined;
    pendingScopes = new Set();
    if (typeof window !== 'undefined' && typeof window.removeEventListener === 'function') {
      window.removeEventListener('pagehide', onPageHide);
    }
    emitSnapshot();
  }

  function acquire(): () => void {
    refCount += 1;
    if (refCount === 1) {
      if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
        window.addEventListener('pageshow', onPageShow);
      }
      start();
    }
    let released = false;
    return () => {
      if (released) return;
      released = true;
      release();
    };
  }

  function release() {
    if (refCount <= 0) return;
    refCount -= 1;
    if (refCount === 0) {
      if (typeof window !== 'undefined' && typeof window.removeEventListener === 'function') {
        window.removeEventListener('pageshow', onPageShow);
      }
      stop();
    }
  }

  function destroy() {
    refCount = 0;
    if (typeof window !== 'undefined' && typeof window.removeEventListener === 'function') {
      window.removeEventListener('pageshow', onPageShow);
    }
    listeners.clear();
    stop();
  }

  return {
    getSnapshot: () => snapshot,
    subscribe(listener) {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
    acquire,
    release,
    destroy,
    refresh,
    getQueuePage: transport.getQueuePage,
    loadNextPage,
    discover: transport.discover,
    async search(query: string, p = 1, extensionId?: string): Promise<string | null> {
      let id: string | null = null;
      await run('search', async signal => {
        id = (await transport.search(query, p, signal, extensionId)).id;
      });
      return id;
    },
    sourceCollections: (extensionId: string) =>
      run('search', signal => transport.sourceCollections(extensionId, signal)).then(() => undefined),
    open: async (id: string, onFailure?: () => void) => {
      if (!active) return;
      openController?.abort();
      const seq = ++openSeq;
      const controller = new AbortController();
      openController = controller;
      const signal = controller.signal;
      pendingScopes.add('playlist-open');
      actionError = '';
      emitSnapshot();
      try {
        await transport.open(id, signal);
        if (!active || signal.aborted || seq !== openSeq) return;
        resetPages();
        await refreshAfterAction(signal);
      } catch (e) {
        if (active && !signal.aborted && seq === openSeq && !isAbortError(e)) {
          actionError = e instanceof Error ? e.message : String(e);
          emitSnapshot();
          onFailure?.();
        }
      } finally {
        if (openController === controller) {
          openController = undefined;
          pendingScopes.delete('playlist-open');
          if (active && !signal.aborted) {
            emitSnapshot();
          }
        }
      }
    },
    play: (source: 'search' | 'library' | 'queue' | 'local' | 'recent', id: string) =>
      playback(signal => transport.play(source, id, signal)),
    playDiscovery: (platform: BuiltinMusicPlatform, id: string) =>
      playback(signal => transport.playDiscovery(platform, id, signal)),
    playPlaylist: (id: string) => run('playlist', signal => transport.playPlaylist(id, signal)).then(() => undefined),
    setPlaybackOrder: (order: PlaybackOrder) =>
      run('playback', signal => transport.setPlaybackOrder(order, signal)).then(() => undefined),
    qualities: (id: string) => run('playback', signal => transport.qualities(id, signal)).then(() => undefined),
    setQuality: (id: string, quality: AudioQuality) =>
      run('playback', signal => transport.setQuality(id, quality, signal)).then(() => undefined),
    setPlatform: (id: string, platform: MusicPlatform) =>
      run('playback', signal => transport.setPlatform(id, platform, signal)).then(() => undefined),
    queueNext: (source: 'search' | 'library' | 'local' | 'recent' | 'discovery', id: string) =>
      run('queue', signal => transport.queueNext(source, id, signal)).then(() => undefined),
    queueRemove: (id: string) => run('queue', signal => transport.queueRemove(id, signal)).then(() => undefined),
    queueMove: (fromIndex: number, toIndex: number, version: string) =>
      run('queue', signal => transport.queueMove(fromIndex, toIndex, version, signal), undefined, error => {
        if ((error as { code?: number })?.code === 409) void refresh();
      }),
    queueClear: () => run('queue', signal => transport.queueClear(signal)).then(() => undefined),
    recentRemove: (id: string) => run('queue', signal => transport.recentRemove(id, signal)).then(() => undefined),
    recentClear: () => run('queue', signal => transport.recentClear(signal)).then(() => undefined),
    importLocal: () => run('local', signal => transport.importLocal(signal)).then(() => undefined),
    rescanLocal: (id: string) =>
      run('local', async signal => {
        await transport.rescanLocal(id, signal);
        if (!signal.aborted) resetPages();
      }).then(() => undefined),
    removeLocalFolder: (id: string) =>
      run('local', signal => transport.removeLocalFolder(id, signal)).then(() => undefined),
    removeLocalTrack: (id: string, playlistId: string) =>
      run('local', signal => transport.removeLocalTrack(id, playlistId, signal)).then(() => undefined),
    skip: (delta: -1 | 1) => playback(signal => transport.skip(delta, signal)),
    menu: (id: string) => run('menu', signal => transport.menu(id, signal)).then(() => undefined),
    favorite: (id: string, enabled: boolean, platform?: MusicPlatform) =>
      run('menu', signal => transport.favorite(id, enabled, signal, platform)).then(() => undefined),
    add: (id: string, playlistId: string, platform?: MusicPlatform) =>
      run('menu', signal => transport.add(id, playlistId, signal, platform)).then(() => undefined),
    login: (platform?: BuiltinMusicPlatform) =>
      run('account', signal => transport.login(signal, platform)).then(() => undefined),
    logout: (platform?: BuiltinMusicPlatform) =>
      run('account', signal => transport.logout(signal, platform)).then(() => undefined),
    pairStart: (mode: 'multi' | 'single', platform?: BuiltinMusicPlatform) =>
      run('account', signal => transport.pairStart(mode, platform, signal)).then(() => undefined),
    pairStop: () => playback(signal => transport.pairStop(signal)),
    sync: () => run('playlist', signal => transport.sync(signal)).then(() => undefined),
    cancel: () =>
      playback(signal => {
        cancelRead();
        return transport.cancel(signal);
      }),
  };
}

export const libraryStore = createLibraryStore();

export function useLibrarySelector<T>(
  selector: (snapshot: LibraryStoreSnapshot) => T,
  store: LibraryStore = libraryStore,
): T {
  const selectorRef = useRef(selector);
  selectorRef.current = selector;

  const cacheRef = useRef<{ hasValue: boolean; value: T }>({
    hasValue: false,
    value: undefined as T,
  });

  const subscribe = useCallback(
    (listener: () => void) => store.subscribe(listener),
    [store],
  );

  const getSnapshot = useCallback(() => {
    const next = selectorRef.current(store.getSnapshot());
    if (cacheRef.current.hasValue && shallowEqual(cacheRef.current.value, next)) {
      return cacheRef.current.value;
    }
    cacheRef.current = { hasValue: true, value: next };
    return next;
  }, [store]);

  useEffect(() => store.acquire(), [store]);

  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}
