import assert from 'node:assert/strict';
import test from 'node:test';
import {
  createLibraryStore,
  type LibraryChangeReader,
  type LibraryTransport,
} from '../src/stores/libraryStore.ts';
import { effectivePageSize, hasMoreTracks, isAbortError } from '../src/stores/pagination.ts';
import type { LibraryState, Track } from '../src/native/library.ts';
import { NativeError } from '../src/native/types.ts';

function makeTrack(id: string): Track {
  return {
    id,
    name: `Track ${id}`,
    artist: 'Artist',
    cover: '',
    duration: 180,
    count: 0,
    editable: false,
  };
}

function makeState(overrides: Partial<LibraryState> = {}): LibraryState {
  return {
    connected: true,
    busy: false,
    user: 'Tester',
    status: '',
    notice: '',
    qr: '',
    avatar: '',
    playlists: [],
    tracks: [makeTrack('kugou:1')],
    trackCount: 1,
    playlistId: 'liked',
    playlistName: '我喜欢',
    search: [],
    keywords: '',
    searchPage: 1,
    searchMore: false,
    searchTotal: 0,
    now: { name: 'Track 1', artist: 'Artist', cover: '', platform: 'kugou' },
    menu: { id: '', liked: false, canFavorite: true, playlists: [] },
    operation: { id: '0', status: 'idle', kind: '', error: '' },
    ...overrides,
  };
}

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function createMockTransport(initial: LibraryState = makeState()) {
  let currentState = initial;
  let getStateCalls = 0;
  let unwatchCalls = 0;
  let reader: LibraryChangeReader | null = null;
  let nextFavorite: ((id: string, enabled: boolean, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextPlay: ((source: string, id: string, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextSkip: ((delta: -1 | 1, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextQueueRemove: ((id: string, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextQueueMove: ((fromIndex: number, toIndex: number, version: string, signal?: AbortSignal) => Promise<{ id: string; version: string; currentIndex: number }>) | null = null;
  let nextGetState: ((page?: number, signal?: AbortSignal) => Promise<LibraryState>) | null = null;
  let nextOpen: ((id: string, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextSync: ((signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextPlayPlaylist: ((id: string, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  let nextRescanLocal: ((id: string, signal?: AbortSignal) => Promise<{ id: string }>) | null = null;
  const playCalls: { source: string; id: string }[] = [];
  const playPlaylistCalls: string[] = [];
  const skipCalls: (-1 | 1)[] = [];
  const requestedPages: number[] = [];

  const ok = async () => ({ id: 'op-1' });

  const transport: LibraryTransport = {
    async getState(page = 1, signal?: AbortSignal) {
      getStateCalls += 1;
      requestedPages.push(page);
      if (nextGetState) {
        const handler = nextGetState;
        nextGetState = null;
        return handler(page, signal);
      }
      return currentState;
    },
    async getQueuePage() {
      return [];
    },
    async getTrackPage(state, page, signal) {
      return transport.getState(page, signal, true);
    },
    async discover() {
      return { status: 'completed', rows: [] };
    },
    playDiscovery: ok,
    search: ok,
    sourceCollections: ok,
    async open(id, signal) {
      if (nextOpen) {
        const handler = nextOpen;
        nextOpen = null;
        return handler(id, signal);
      }
      return { id: 'op-1' };
    },
    async play(source, id, signal) {
      playCalls.push({ source, id });
      if (nextPlay) {
        const handler = nextPlay;
        nextPlay = null;
        return handler(source, id, signal);
      }
      return { id: `play:${id}` };
    },
    importLocal: ok,
    async rescanLocal(id, signal) {
      if (nextRescanLocal) {
        const handler = nextRescanLocal;
        nextRescanLocal = null;
        return handler(id, signal);
      }
      return { id: 'op-1' };
    },
    removeLocalFolder: ok,
    removeLocalTrack: ok,
    async playPlaylist(id, signal) {
      playPlaylistCalls.push(id);
      if (nextPlayPlaylist) {
        const handler = nextPlayPlaylist;
        nextPlayPlaylist = null;
        return handler(id, signal);
      }
      return { id: 'op-1' };
    },
    setPlaybackOrder: ok,
    qualities: ok,
    setQuality: ok,
    setPlatform: ok,
    queueNext: ok,
    async queueMove(from, to, version, signal) {
      if (nextQueueMove) {
        const handler = nextQueueMove;
        nextQueueMove = null;
        return handler(from, to, version, signal);
      }
      return { id: 'op-1', version, currentIndex: 0 };
    },
    async queueRemove(id, signal) {
      if (nextQueueRemove) {
        const handler = nextQueueRemove;
        nextQueueRemove = null;
        return handler(id, signal);
      }
      return { id: `queue:${id}` };
    },
    queueClear: ok,
    recentRemove: ok,
    recentClear: ok,
    async skip(delta, signal) {
      skipCalls.push(delta);
      if (nextSkip) {
        const handler = nextSkip;
        nextSkip = null;
        return handler(delta, signal);
      }
      return { id: `skip:${delta}` };
    },
    menu: ok,
    async favorite(id, enabled, signal) {
      if (nextFavorite) {
        const handler = nextFavorite;
        nextFavorite = null;
        return handler(id, enabled, signal);
      }
      return { id: `fav:${id}` };
    },
    add: ok,
    login: ok,
    logout: ok,
    pairStart: ok,
    pairStop: ok,
    async sync(signal) {
      if (nextSync) {
        const handler = nextSync;
        nextSync = null;
        return handler(signal);
      }
      return { id: 'op-1' };
    },
    cancel: ok,
  };

  const observeLibraryChanges = (nextReader: LibraryChangeReader) => {
    reader = nextReader;
    let active = true;
    return () => {
      if (!active) return;
      active = false;
      unwatchCalls += 1;
      if (reader === nextReader) reader = null;
    };
  };

  return {
    transport,
    observeLibraryChanges,
    playCalls,
    playPlaylistCalls,
    skipCalls,
    requestedPages,
    get getStateCalls() {
      return getStateCalls;
    },
    get unwatchCalls() {
      return unwatchCalls;
    },
    setCurrentState(state: LibraryState) {
      currentState = state;
    },
    setNextFavorite(handler: typeof nextFavorite) {
      nextFavorite = handler;
    },
    setNextPlay(handler: typeof nextPlay) {
      nextPlay = handler;
    },
    setNextSkip(handler: typeof nextSkip) {
      nextSkip = handler;
    },
    setNextQueueRemove(handler: typeof nextQueueRemove) {
      nextQueueRemove = handler;
    },
    setNextQueueMove(handler: typeof nextQueueMove) {
      nextQueueMove = handler;
    },
    setNextGetState(handler: typeof nextGetState) {
      nextGetState = handler;
    },
    setNextOpen(handler: typeof nextOpen) {
      nextOpen = handler;
    },
    setNextSync(handler: typeof nextSync) {
      nextSync = handler;
    },
    setNextPlayPlaylist(handler: typeof nextPlayPlaylist) {
      nextPlayPlaylist = handler;
    },
    setNextRescanLocal(handler: typeof nextRescanLocal) {
      nextRescanLocal = handler;
    },
    async triggerObserver(connected = true) {
      if (!reader) return undefined;
      return reader(new AbortController().signal, connected);
    },
  };
}

test('playback (play / skip) is not blocked while a mutation (favorite) is pending', async () => {
  const mock = createMockTransport();
  const favGate = deferred<{ id: string }>();
  let favSignal: AbortSignal | undefined;
  mock.setNextFavorite((_id, _enabled, signal) => {
    favSignal = signal;
    return favGate.promise;
  });

  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  const favTask = store.favorite('kugou:1', true);
  assert.equal(store.getSnapshot().pending, true);
  assert.equal(store.getSnapshot().pendingScopes.has('menu'), true);

  await store.play('library', 'kugou:2');
  await store.skip(1);

  assert.deepEqual(mock.playCalls, [{ source: 'library', id: 'kugou:2' }]);
  assert.deepEqual(mock.skipCalls, [1]);
  assert.equal(favSignal?.aborted, false);
  assert.equal(store.getSnapshot().pendingScopes.has('menu'), true);

  favGate.resolve({ id: 'fav-ok' });
  await favTask;
  assert.equal(store.getSnapshot().pending, false);
  assert.equal(store.getSnapshot().pendingScopes.size, 0);

  release();
  store.destroy();
});

test('consecutive play commands apply latest-wins, abort prior command, and suppress 499 error', async () => {
  const mock = createMockTransport();
  const firstPlayGate = deferred<{ id: string }>();
  let firstSignal: AbortSignal | undefined;
  mock.setNextPlay((_source, _id, signal) => {
    firstSignal = signal;
    return firstPlayGate.promise;
  });

  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  const first = store.play('library', 'kugou:1');
  assert.equal(firstSignal?.aborted, false);

  const second = store.play('library', 'kugou:2');
  assert.equal(firstSignal?.aborted, true);

  firstPlayGate.reject(new NativeError(499, 'Request cancelled'));
  await first;
  await second;

  assert.equal(store.getSnapshot().error, '');
  assert.equal(isAbortError(new NativeError(499, 'Request cancelled')), true);
  assert.equal(isAbortError(Object.assign(new Error('Aborted'), { name: 'AbortError' })), true);
  assert.deepEqual(mock.playCalls, [
    { source: 'library', id: 'kugou:1' },
    { source: 'library', id: 'kugou:2' },
  ]);

  release();
  store.destroy();
});

test('pendingScopes isolates mutation scopes while keeping same-scope mutual exclusion', async () => {
  const mock = createMockTransport();
  const favGate = deferred<{ id: string }>();
  const queueGate = deferred<{ id: string }>();
  mock.setNextFavorite(() => favGate.promise);
  mock.setNextQueueRemove(() => queueGate.promise);

  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  const favTask = store.favorite('kugou:1', true);
  assert.equal(store.getSnapshot().pending, true);
  assert.equal(store.getSnapshot().pendingScopes.has('menu'), true);
  assert.equal(store.getSnapshot().pendingScopes.has('queue'), false);

  // Another mutation in a different scope runs concurrently without being blocked.
  const queueTask = store.queueRemove('kugou:9');
  assert.equal(store.getSnapshot().pendingScopes.has('menu'), true);
  assert.equal(store.getSnapshot().pendingScopes.has('queue'), true);

  // Completing queue only clears 'queue', leaving 'menu' pending.
  queueGate.resolve({ id: 'q-ok' });
  await queueTask;
  assert.equal(store.getSnapshot().pending, true);
  assert.equal(store.getSnapshot().pendingScopes.has('queue'), false);
  assert.equal(store.getSnapshot().pendingScopes.has('menu'), true);

  // Completing menu clears pending completely.
  favGate.resolve({ id: 'f-ok' });
  await favTask;
  assert.equal(store.getSnapshot().pending, false);
  assert.equal(store.getSnapshot().pendingScopes.size, 0);

  release();
  store.destroy();
});

test('hasMoreTracks and loadNextPage respect state.pageSize (e.g. 25) instead of hardcoding 50', async () => {
  assert.equal(effectivePageSize({ pageSize: 25 }), 25);
  assert.equal(effectivePageSize({}), 50);
  assert.equal(hasMoreTracks(1, { pageSize: 25, trackCount: 30 }), true);
  assert.equal(hasMoreTracks(2, { pageSize: 25, trackCount: 30 }), false);
  assert.equal(hasMoreTracks(1, { pageSize: 25, trackCount: 25 }), false);
  assert.equal(hasMoreTracks(1, null), false);

  const rows = Array.from({ length: 30 }, (_, i) => makeTrack(`kugou:${i + 1}`));
  const page1State = makeState({
    pageSize: 25,
    trackCount: 30,
    tracks: rows.slice(0, 25),
  });
  const page2State = makeState({
    pageSize: 25,
    trackCount: 30,
    tracks: rows.slice(25, 30),
  });

  const mock = createMockTransport(page1State);
  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  await store.refresh();
  assert.equal(store.getSnapshot().page, 1);
  assert.equal(hasMoreTracks(store.getSnapshot().page, store.getSnapshot().state), true);

  mock.setCurrentState(page2State);
  const loaded = await store.loadNextPage();
  assert.equal(loaded, true);
  assert.deepEqual(mock.requestedPages, [1, 2]);
  assert.equal(store.getSnapshot().state?.tracks.length, 30);

  // Even if called again when page 2 already covers 30 tracks (2 * 25 >= 30), no extra request is issued.
  const loadedAgain = await store.loadNextPage();
  assert.equal(loadedAgain, false);
  assert.deepEqual(mock.requestedPages, [1, 2]);

  // A new page size invalidates both the previous page number and cached rows.
  mock.setCurrentState(makeState({ pageSize: 10, trackCount: 30, tracks: rows.slice(0, 10) }));
  await store.refresh();
  assert.deepEqual(mock.requestedPages, [1, 2, 2, 1]);
  assert.equal(store.getSnapshot().page, 1);
  assert.deepEqual(store.getSnapshot().state?.tracks, rows.slice(0, 10));

  release();
  store.destroy();
});

test('destroy aborts in-flight channels, unsubscribes observer, and prevents leaked listener notifications', async () => {
  const mock = createMockTransport();
  const favGate = deferred<{ id: string }>();
  const playGate = deferred<{ id: string }>();
  const readGate = deferred<LibraryState>();
  let favSignal: AbortSignal | undefined;
  let playSignal: AbortSignal | undefined;
  let readSignal: AbortSignal | undefined;

  mock.setNextFavorite((_id, _enabled, signal) => {
    favSignal = signal;
    return favGate.promise;
  });
  mock.setNextPlay((_source, _id, signal) => {
    playSignal = signal;
    return playGate.promise;
  });
  mock.setNextGetState((_page, signal) => {
    readSignal = signal;
    return readGate.promise;
  });

  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  store.acquire();

  let notificationsAfterDestroy = 0;
  let destroyed = false;
  store.subscribe(() => {
    if (destroyed) notificationsAfterDestroy += 1;
  });

  const readTask = store.refresh();
  const favTask = store.favorite('kugou:1', true);
  const playTask = store.play('library', 'kugou:2');

  destroyed = true;
  store.destroy();

  assert.equal(mock.unwatchCalls, 1);
  assert.equal(readSignal?.aborted, true);
  assert.equal(favSignal?.aborted, true);
  assert.equal(playSignal?.aborted, true);

  readGate.resolve(makeState());
  favGate.resolve({ id: 'late-fav' });
  playGate.resolve({ id: 'late-play' });
  await Promise.all([readTask, favTask, playTask]);

  assert.equal(notificationsAfterDestroy, 0);
  assert.equal(await mock.triggerObserver(), undefined);
});

test('open() uses playlist-open scope and does not clear sync() lock or block playPlaylist()', async () => {
  const mock = createMockTransport();
  const syncGate = deferred<{ id: string }>();
  const openGate = deferred<{ id: string }>();
  mock.setNextSync(() => syncGate.promise);
  mock.setNextOpen(() => openGate.promise);

  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  const syncTask = store.sync();
  assert.equal(store.getSnapshot().pendingScopes.has('playlist'), true);

  const openTask = store.open('pl-2');
  assert.equal(store.getSnapshot().pendingScopes.has('playlist-open'), true);
  assert.equal(store.getSnapshot().pendingScopes.has('playlist'), true);

  openGate.resolve({ id: 'open-ok' });
  await openTask;

  // sync() is still in flight; open() must NOT have cleared the 'playlist' scope.
  assert.equal(store.getSnapshot().pendingScopes.has('playlist'), true);
  assert.equal(store.getSnapshot().pendingScopes.has('playlist-open'), false);
  assert.equal(store.getSnapshot().pending, true);

  syncGate.resolve({ id: 'sync-ok' });
  await syncTask;
  assert.equal(store.getSnapshot().pendingScopes.has('playlist'), false);

  // Conversely, playPlaylist() must not be blocked while open() is in flight.
  const openGate2 = deferred<{ id: string }>();
  mock.setNextOpen(() => openGate2.promise);
  const openTask2 = store.open('pl-3');
  assert.equal(store.getSnapshot().pendingScopes.has('playlist-open'), true);

  await store.playPlaylist('pl-3');
  assert.deepEqual(mock.playPlaylistCalls, ['pl-3']);

  openGate2.resolve({ id: 'open-2-ok' });
  await openTask2;

  release();
  store.destroy();
});

test('rescanLocal preserves loaded pages on failure and resets only after success', async () => {
  const rows = Array.from({ length: 60 }, (_, idx) => makeTrack(`local:${idx + 1}`));
  const page1 = makeState({
    playlistId: 'musxi:local',
    trackCount: 60,
    tracks: rows.slice(0, 50),
    pageSize: 50,
  });
  const page2 = makeState({
    playlistId: 'musxi:local',
    trackCount: 60,
    tracks: rows.slice(50, 60),
    pageSize: 50,
  });
  const mock = createMockTransport(page1);
  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  await store.refresh();
  mock.setCurrentState(page2);
  await store.loadNextPage();
  assert.equal(store.getSnapshot().page, 2);
  assert.equal(store.getSnapshot().state?.tracks.length, 60);

  mock.setNextRescanLocal(async () => {
    throw new NativeError(500, 'scan failed');
  });
  await store.rescanLocal('musxi:local');
  assert.equal(store.getSnapshot().page, 2);
  assert.equal(store.getSnapshot().state?.tracks.length, 60);

  mock.setCurrentState(page1);
  mock.setNextRescanLocal(async () => ({ id: 'scan-ok' }));
  await store.rescanLocal('musxi:local');
  assert.equal(store.getSnapshot().page, 1);
  assert.equal(store.getSnapshot().state?.tracks.length, 50);

  release();
  store.destroy();
});

test('queueMove returns false and triggers refresh on 409 conflict', async () => {
  const initial = makeState({ queueVersion: 'v1' });
  const refreshed = makeState({ queueVersion: 'v2' });
  const mock = createMockTransport(initial);
  const store = createLibraryStore(mock.transport, mock.observeLibraryChanges);
  const release = store.acquire();

  await store.refresh();
  const callsBefore = mock.getStateCalls;
  mock.setCurrentState(refreshed);
  mock.setNextQueueMove(async () => {
    throw new NativeError(409, '播放队列已更新，请重试');
  });

  const ok = await store.queueMove(0, 1, 'v1');
  assert.equal(ok, false);
  await new Promise(resolve => setTimeout(resolve, 10));
  assert.ok(mock.getStateCalls > callsBefore);
  assert.equal(store.getSnapshot().state?.queueVersion, 'v2');

  release();
  store.destroy();
});
