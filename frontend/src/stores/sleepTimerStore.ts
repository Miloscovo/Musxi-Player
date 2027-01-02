import { useEffect, useSyncExternalStore } from 'react';
import { native } from '../native/client.ts';
import type { SleepTimerState } from '../native/library.ts';

export type SleepTimerParams =
  | { mode: 'off' }
  | { mode: 'end_of_track' }
  | { mode: 'minutes'; minutes: number };

export interface SleepTimerSnapshot {
  readonly timer: SleepTimerState | null;
  readonly supported: boolean;
  readonly busy: boolean;
}

export type SleepTimerSetResult =
  | { status: 'updated'; state: SleepTimerState }
  | { status: 'unsupported' }
  | { status: 'busy' };

export interface SleepTimerApi {
  getSleepTimer(signal?: AbortSignal): Promise<SleepTimerState | null>;
  setSleepTimer(params: SleepTimerParams, signal?: AbortSignal): Promise<SleepTimerState | null>;
}

export interface SleepTimerStore {
  getSnapshot(): SleepTimerSnapshot;
  subscribe(listener: () => void): () => void;
  refresh(signal?: AbortSignal): Promise<SleepTimerState | null>;
  setTimer(params: SleepTimerParams, signal?: AbortSignal): Promise<SleepTimerSetResult>;
}

export function createSleepTimerStore(api: SleepTimerApi = native.library): SleepTimerStore {
  let snapshot: SleepTimerSnapshot = { timer: null, supported: true, busy: false };
  let readSeq = 0;
  let writeSeq = 0;
  let activeWriteId = 0;
  let inflightRead: Promise<SleepTimerState | null> | null = null;
  const listeners = new Set<() => void>();

  const emit = (next: SleepTimerSnapshot) => {
    if (
      snapshot.timer === next.timer &&
      snapshot.supported === next.supported &&
      snapshot.busy === next.busy
    ) {
      return;
    }
    snapshot = next;
    for (const listener of listeners) listener();
  };

  const refresh = (signal?: AbortSignal): Promise<SleepTimerState | null> => {
    if (signal?.aborted || snapshot.busy) return Promise.resolve(snapshot.timer);
    if (inflightRead) return inflightRead;
    const seq = ++readSeq;
    const writeBase = writeSeq;
    let task!: Promise<SleepTimerState | null>;
    task = (async () => {
      try {
        const next = await api.getSleepTimer();
        if (seq !== readSeq || writeSeq !== writeBase || snapshot.busy) {
          return snapshot.timer;
        }
        if (next === null) {
          emit({ timer: null, supported: false, busy: snapshot.busy });
          return null;
        }
        emit({ timer: next, supported: true, busy: snapshot.busy });
        return next;
      } catch {
        return snapshot.timer;
      } finally {
        if (inflightRead === task) inflightRead = null;
      }
    })();
    inflightRead = task;
    return task;
  };

  const setTimer = async (
    params: SleepTimerParams,
    signal?: AbortSignal,
  ): Promise<SleepTimerSetResult> => {
    if (snapshot.busy || activeWriteId !== 0) return { status: 'busy' };
    const myWriteId = ++writeSeq;
    activeWriteId = myWriteId;
    ++readSeq;
    inflightRead = null;
    emit({ ...snapshot, busy: true });
    try {
      const next = await api.setSleepTimer(params, signal);
      // Finalize counters and ownership BEFORE notifying subscribers so a synchronous follow-up write is safe (ST-R5).
      if (activeWriteId === myWriteId) {
        activeWriteId = 0;
        ++writeSeq;
        ++readSeq;
        inflightRead = null;
      }
      if (signal?.aborted) {
        emit({ ...snapshot, busy: activeWriteId !== 0 });
        void refresh();
        return { status: 'busy' };
      }
      if (next === null) {
        emit({ timer: null, supported: false, busy: activeWriteId !== 0 });
        return { status: 'unsupported' };
      }
      emit({ timer: next, supported: true, busy: activeWriteId !== 0 });
      return { status: 'updated', state: next };
    } catch (error) {
      if (activeWriteId === myWriteId) {
        activeWriteId = 0;
        emit({ ...snapshot, busy: false });
      }
      if (signal?.aborted) void refresh();
      throw error;
    }
  };

  return {
    getSnapshot: () => snapshot,
    subscribe(listener) {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
    refresh,
    setTimer,
  };
}

export const sleepTimerStore = createSleepTimerStore();

export function useSleepTimer(store: SleepTimerStore = sleepTimerStore): SleepTimerSnapshot {
  const snapshot = useSyncExternalStore(store.subscribe, store.getSnapshot, store.getSnapshot);
  useEffect(() => {
    const controller = new AbortController();
    void store.refresh(controller.signal);
    return () => controller.abort();
  }, [store]);
  return snapshot;
}
