import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';
import { native } from '../native/client.ts';
import type { PlayerEvent } from '../native/events.ts';
import type { NativeError, PlayerState, RequestOptions } from '../native/types.ts';
import { maybeStartSmokeTest } from '../native/smokeBootstrap.ts';

export type PlayerMetaSnapshot = Omit<PlayerState, 'positionMs'>;

export interface PlayerMetaStoreState {
  readonly connected: boolean;
  readonly loading: boolean;
  readonly busy: boolean;
  readonly error: string;
  readonly state: PlayerMetaSnapshot | null;
}

export type PlayerMetaState = PlayerMetaStoreState;

export interface PlayerTransport {
  getState(options?: RequestOptions): Promise<PlayerState>;
  pause(options?: RequestOptions): Promise<PlayerState>;
  resume(options?: RequestOptions): Promise<PlayerState>;
  seek(positionMs: number, options?: RequestOptions): Promise<PlayerState>;
  setVolume(volumePercent: number, options?: RequestOptions): Promise<PlayerState>;
  subscribe(listener: (event: PlayerEvent) => void, onError: (error: NativeError) => void): () => void;
}

export interface PlayerStore {
  getMeta(): PlayerMetaStoreState;
  getPositionMs(): number;
  getInterpolatedPositionMs(): number;
  subscribeMeta(listener: () => void): () => void;
  subscribeClock(listener: () => void): () => void;
  acquire(): () => void;
  release(): void;
  destroy(): void;
  setError(message: string): void;
  refresh(): Promise<void>;
  pause(): Promise<void>;
  resume(): Promise<void>;
  seek(positionMs: number): Promise<void>;
  setVolume(volumePercent: number): Promise<void>;
}

function extractMetaSnapshot(snapshot: PlayerState): PlayerMetaSnapshot {
  const { positionMs: _positionMs, ...meta } = snapshot;
  return Object.freeze(meta);
}

function metaSnapshotEqual(a: PlayerMetaSnapshot | null, b: PlayerMetaSnapshot | null): boolean {
  if (a === b) return true;
  if (!a || !b) return false;
  return (
    a.opened === b.opened &&
    a.playing === b.playing &&
    a.durationMs === b.durationMs &&
    a.volumePercent === b.volumePercent &&
    a.trackId === b.trackId &&
    a.sourceTrackId === b.sourceTrackId &&
    a.queueEntryId === b.queueEntryId &&
    a.phase === b.phase &&
    a.error === b.error &&
    a.pending === b.pending &&
    a.requestedPlaying === b.requestedPlaying
  );
}

function shallowEqual<T>(a: T, b: T): boolean {
  if (Object.is(a, b)) return true;
  if (typeof a !== 'object' || a === null || typeof b !== 'object' || b === null) return false;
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

export function createPlayerStore(transport: PlayerTransport = native.player): PlayerStore {
  let meta: PlayerMetaStoreState = Object.freeze({
    connected: false,
    loading: false,
    busy: false,
    error: '',
    state: null,
  });
  let positionMs = 0;
  let positionAnchoredAt = typeof performance !== 'undefined' ? performance.now() : Date.now();
  const MAX_INTERPOLATION_MS = 250;
  const nowPerf = () => (typeof performance !== 'undefined' ? performance.now() : Date.now());

  const metaListeners = new Set<() => void>();
  const clockListeners = new Set<() => void>();

  let refCount = 0;
  let active = false;
  let loading = false;
  let connected = false;
  let epoch = 0;
  let controller: AbortController | undefined;
  let commandController: AbortController | undefined;
  let retry: ReturnType<typeof setTimeout> | undefined;
  let poll: ReturnType<typeof setInterval> | undefined;
  let correction: ReturnType<typeof setInterval> | undefined;
  let unsubscribe: (() => void) | undefined;

  function emitMeta() {
    for (const listener of metaListeners) listener();
  }

  function emitClock() {
    for (const listener of clockListeners) listener();
  }

  function setMeta(patch: Partial<PlayerMetaStoreState>) {
    const nextConnected = patch.connected !== undefined ? patch.connected : meta.connected;
    const nextLoading = patch.loading !== undefined ? patch.loading : meta.loading;
    const nextBusy = patch.busy !== undefined ? patch.busy : meta.busy;
    const nextError = patch.error !== undefined ? patch.error : meta.error;
    const nextState = patch.state !== undefined ? patch.state : meta.state;
    if (
      nextConnected === meta.connected &&
      nextLoading === meta.loading &&
      nextBusy === meta.busy &&
      nextError === meta.error &&
      nextState === meta.state
    ) {
      return;
    }
    meta = Object.freeze({
      connected: nextConnected,
      loading: nextLoading,
      busy: nextBusy,
      error: nextError,
      state: nextState,
    });
    emitMeta();
  }

  function setPositionMs(next: number) {
    positionAnchoredAt = nowPerf();
    if (Object.is(positionMs, next)) return;
    positionMs = next;
    emitClock();
  }

  function applySnapshot(snapshot: PlayerState) {
    const nextMetaSnapshot = extractMetaSnapshot(snapshot);
    const stableState = metaSnapshotEqual(meta.state, nextMetaSnapshot) ? meta.state : nextMetaSnapshot;
    const clockChanged = !Object.is(positionMs, snapshot.positionMs);
    // Commit clock value before firing meta subscribers so readers never observe torn track/position pairs.
    positionAnchoredAt = nowPerf();
    if (clockChanged) {
      positionMs = snapshot.positionMs;
    }
    setMeta({ state: stableState, connected: true, error: '' });
    if (clockChanged) {
      emitClock();
    }
  }

  async function refresh(silent = false) {
    if (!active || (!silent && loading)) return;
    if (!silent) {
      loading = true;
      setMeta({ loading: true });
    }
    const current = new AbortController();
    controller = current;
    const started = epoch;
    try {
      const snapshot = await transport.getState({ signal: current.signal });
      if (active && !current.signal.aborted && started === epoch) {
        connected = true;
        applySnapshot(snapshot);
      }
    } catch (e) {
      if (active && !current.signal.aborted && started === epoch) {
        connected = false;
        setMeta({ connected: false, error: e instanceof Error ? e.message : '读取状态失败' });
      }
    } finally {
      if (active && controller === current) {
        loading = false;
        setMeta({ loading: false });
      }
    }
  }

  async function execute(action: (options: { signal: AbortSignal }) => Promise<PlayerState>) {
    if (!active || !connected) return;
    commandController?.abort();
    setMeta({ busy: true, error: '' });
    const current = new AbortController();
    commandController = current;
    try {
      await action({ signal: current.signal });
      if (!active || current.signal.aborted) return;
      // A v1 poll started before the command cannot confirm its result.
      ++epoch;
      controller?.abort();
      loading = false;
      await refresh(true);
    } catch (e) {
      if (active && !current.signal.aborted) {
        setMeta({ error: e instanceof Error ? e.message : '操作失败' });
      }
    } finally {
      if (active && commandController === current) {
        setMeta({ busy: false });
      }
    }
  }

  function connect() {
    if (!active) return;
    clearTimeout(retry);
    retry = undefined;
    unsubscribe?.();
    unsubscribe = transport.subscribe(
      event => {
        if (!active) return;
        clearInterval(poll);
        poll = undefined;
        ++epoch;
        connected = true;
        applySnapshot(event.state);
      },
      e => {
        if (!active) return;
        if (poll === undefined) {
          ++epoch;
          controller?.abort();
          loading = false;
          setMeta({ loading: false });
          void refresh();
          poll = setInterval(() => void refresh(), 1000);
        }
        clearTimeout(retry);
        retry = setTimeout(connect, e.code === 404 ? 30000 : 1500);
      },
    );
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
    loading = false;
    connected = false;
    ++epoch;
    // Keep the rendered view while reconnecting so hiding preserves manual scroll position.
    setMeta({ loading: false, busy: false, connected: false });
    correction = setInterval(() => {
      if (poll === undefined && !connected) void refresh();
    }, 1500);
    void refresh();
    connect();
    if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
      window.addEventListener('pagehide', onPageHide);
    }
  }

  function stop() {
    active = false;
    clearInterval(correction);
    correction = undefined;
    clearTimeout(retry);
    retry = undefined;
    clearInterval(poll);
    poll = undefined;
    unsubscribe?.();
    unsubscribe = undefined;
    controller?.abort();
    controller = undefined;
    commandController?.abort();
    commandController = undefined;
    loading = false;
    if (typeof window !== 'undefined' && typeof window.removeEventListener === 'function') {
      window.removeEventListener('pagehide', onPageHide);
    }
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
    stop();
    metaListeners.clear();
    clockListeners.clear();
  }

  return {
    getMeta: () => meta,
    getPositionMs: () => positionMs,
    getInterpolatedPositionMs: () => {
      const state = meta.state;
      if (!state?.playing) return positionMs;
      const elapsed = Math.min(MAX_INTERPOLATION_MS, Math.max(0, nowPerf() - positionAnchoredAt));
      const next = positionMs + elapsed;
      return state.durationMs > 0 ? Math.min(state.durationMs, next) : next;
    },
    subscribeMeta(listener) {
      metaListeners.add(listener);
      return () => { metaListeners.delete(listener); };
    },
    subscribeClock(listener) {
      clockListeners.add(listener);
      return () => { clockListeners.delete(listener); };
    },
    acquire,
    release,
    destroy,
    setError(message: string) {
      setMeta({ error: message });
    },
    refresh,
    pause: () => execute(options => transport.pause(options)),
    resume: () => execute(options => transport.resume(options)),
    seek: (nextPositionMs: number) => execute(options => {
      const normalized = Number.isFinite(nextPositionMs) ? Math.max(0, Math.round(nextPositionMs)) : 0;
      return transport.seek(normalized, options);
    }),
    setVolume: (volumePercent: number) => execute(options => transport.setVolume(volumePercent, options)),
  };
}

export const playerStore = createPlayerStore();

export function usePlayerMeta<T>(
  selector: (meta: PlayerMetaStoreState) => T,
  enabled = true,
  store: PlayerStore = playerStore,
): T {
  const selectorRef = useRef(selector);
  selectorRef.current = selector;

  const cacheRef = useRef<{ hasValue: boolean; value: T }>({ hasValue: false, value: undefined as T });

  const subscribe = useCallback(
    (listener: () => void) => (enabled ? store.subscribeMeta(listener) : () => {}),
    [enabled, store],
  );

  const getSnapshot = useCallback(() => {
    const next = selectorRef.current(store.getMeta());
    if (cacheRef.current.hasValue && shallowEqual(cacheRef.current.value, next)) {
      return cacheRef.current.value;
    }
    cacheRef.current = { hasValue: true, value: next };
    return next;
  }, [store]);

  useEffect(() => {
    if (!enabled) return;
    const release = store.acquire();
    const checkSmoke = () => {
      const m = store.getMeta();
      if (m.connected && m.state !== null) {
        maybeStartSmokeTest(true, { onError: message => store.setError(message) });
      }
    };
    checkSmoke();
    const unsubSmoke = store.subscribeMeta(checkSmoke);
    return () => {
      unsubSmoke();
      release();
    };
  }, [enabled, store]);

  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}

export function usePlayerPosition(
  enabled = true,
  store: PlayerStore = playerStore,
): number {
  const subscribe = useCallback(
    (listener: () => void) => (enabled ? store.subscribeClock(listener) : () => {}),
    [enabled, store],
  );
  const getSnapshot = useCallback(() => store.getPositionMs(), [store]);

  useEffect(() => {
    if (!enabled) return;
    return store.acquire();
  }, [enabled, store]);

  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}

export function usePlayerPositionSelector<T>(
  selector: (positionMs: number) => T,
  enabled = true,
  store: PlayerStore = playerStore,
): T {
  const selectorRef = useRef(selector);
  selectorRef.current = selector;

  const cacheRef = useRef<{ hasValue: boolean; value: T }>({ hasValue: false, value: undefined as T });

  const subscribe = useCallback(
    (listener: () => void) => (enabled ? store.subscribeClock(listener) : () => {}),
    [enabled, store],
  );

  const getSnapshot = useCallback(() => {
    const next = selectorRef.current(store.getPositionMs());
    if (cacheRef.current.hasValue && shallowEqual(cacheRef.current.value, next)) {
      return cacheRef.current.value;
    }
    cacheRef.current = { hasValue: true, value: next };
    return next;
  }, [store]);

  useEffect(() => {
    if (!enabled) return;
    return store.acquire();
  }, [enabled, store]);

  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}
