import assert from 'node:assert/strict';
import test from 'node:test';
import { createPlayerStore, type PlayerTransport } from '../src/stores/playerStore.ts';
import { NativeError, type PlayerState, type RequestOptions } from '../src/native/types.ts';
import type { PlayerEvent } from '../src/native/events.ts';

function makeState(overrides: Partial<PlayerState> = {}): PlayerState {
  return Object.freeze({
    opened: true,
    playing: true,
    positionMs: 1000,
    durationMs: 180000,
    volumePercent: 75,
    trackId: 'track-1',
    phase: 'playing' as const,
    pending: false,
    requestedPlaying: true,
    ...overrides,
  });
}

function createMockTransport(initial: PlayerState = makeState()) {
  let listener: ((event: PlayerEvent) => void) | null = null;
  let onError: ((error: NativeError) => void) | null = null;
  let subscribeCalls = 0;
  let unsubscribeCalls = 0;
  let getStateCalls = 0;
  let nextGetState: ((options?: RequestOptions) => Promise<PlayerState>) | null = null;
  let nextSeek: ((positionMs: number, options?: RequestOptions) => Promise<PlayerState>) | null = null;
  let currentState = initial;

  const transport: PlayerTransport = {
    async getState(options?: RequestOptions) {
      getStateCalls += 1;
      if (nextGetState) {
        const handler = nextGetState;
        nextGetState = null;
        return handler(options);
      }
      return currentState;
    },
    async pause() {
      currentState = makeState({ ...currentState, playing: false, requestedPlaying: false, phase: 'paused' });
      return currentState;
    },
    async resume() {
      currentState = makeState({ ...currentState, playing: true, requestedPlaying: true, phase: 'playing' });
      return currentState;
    },
    async seek(positionMs: number, options?: RequestOptions) {
      if (nextSeek) {
        const handler = nextSeek;
        nextSeek = null;
        return handler(positionMs, options);
      }
      currentState = makeState({ ...currentState, positionMs });
      return currentState;
    },
    async setVolume(volumePercent: number) {
      currentState = makeState({ ...currentState, volumePercent });
      return currentState;
    },
    subscribe(nextListener, nextOnError) {
      subscribeCalls += 1;
      listener = nextListener;
      onError = nextOnError;
      let active = true;
      return () => {
        if (!active) return;
        active = false;
        unsubscribeCalls += 1;
        if (listener === nextListener) listener = null;
        if (onError === nextOnError) onError = null;
      };
    },
  };

  return {
    transport,
    get counts() {
      return { subscribeCalls, unsubscribeCalls, getStateCalls };
    },
    setCurrentState(state: PlayerState) {
      currentState = state;
    },
    setNextGetState(handler: (options?: RequestOptions) => Promise<PlayerState>) {
      nextGetState = handler;
    },
    setNextSeek(handler: (positionMs: number, options?: RequestOptions) => Promise<PlayerState>) {
      nextSeek = handler;
    },
    pushEvent(state: PlayerState, event: PlayerEvent['event'] = 'player.positionChanged') {
      currentState = state;
      listener?.({ version: 1, event, state });
    },
    pushError(code: number, message = 'Disconnected') {
      onError?.(new NativeError(code, message));
    },
  };
}

test('positionMs updates notify clock listeners only and preserve meta object references', async () => {
  const initial = makeState({ positionMs: 1000 });
  const mock = createMockTransport(initial);
  const store = createPlayerStore(mock.transport);

  let metaCalls = 0;
  let clockCalls = 0;
  const unsubMeta = store.subscribeMeta(() => { metaCalls += 1; });
  const unsubClock = store.subscribeClock(() => { clockCalls += 1; });

  const release = store.acquire();
  await Promise.resolve();
  await Promise.resolve();

  assert.equal(store.getMeta().connected, true);
  assert.equal(store.getPositionMs(), 1000);
  assert.equal('positionMs' in (store.getMeta().state as Record<string, unknown>), false);

  const stableMeta = store.getMeta();
  const stableState = stableMeta.state;
  metaCalls = 0;
  clockCalls = 0;

  for (const positionMs of [1250, 1500, 1750, 2000, 2500]) {
    mock.pushEvent(makeState({ positionMs }), 'player.positionChanged');
  }

  assert.equal(clockCalls, 5);
  assert.equal(store.getPositionMs(), 2500);
  assert.equal(metaCalls, 0);
  assert.strictEqual(store.getMeta(), stableMeta);
  assert.strictEqual(store.getMeta().state, stableState);

  unsubMeta();
  unsubClock();
  release();
  store.destroy();
});

test('meta listeners update accurately on track, playing, volume, phase, and error changes', async () => {
  const mock = createMockTransport(makeState({ positionMs: 3000 }));
  const store = createPlayerStore(mock.transport);

  let metaCalls = 0;
  let clockCalls = 0;
  store.subscribeMeta(() => { metaCalls += 1; });
  store.subscribeClock(() => { clockCalls += 1; });

  const release = store.acquire();
  await Promise.resolve();
  await Promise.resolve();

  metaCalls = 0;
  clockCalls = 0;

  mock.pushEvent(makeState({ positionMs: 3000, trackId: 'track-2' }), 'player.trackChanged');
  assert.equal(metaCalls, 1);
  assert.equal(clockCalls, 0);
  assert.equal(store.getMeta().state?.trackId, 'track-2');

  mock.pushEvent(makeState({ positionMs: 3000, trackId: 'track-2', playing: false, phase: 'paused' }), 'player.stateChanged');
  assert.equal(metaCalls, 2);
  assert.equal(clockCalls, 0);
  assert.equal(store.getMeta().state?.playing, false);
  assert.equal(store.getMeta().state?.phase, 'paused');

  mock.pushEvent(makeState({ positionMs: 3000, trackId: 'track-2', playing: false, phase: 'paused', volumePercent: 40 }), 'player.volumeChanged');
  assert.equal(metaCalls, 3);
  assert.equal(store.getMeta().state?.volumePercent, 40);

  mock.pushEvent(makeState({ positionMs: 3000, trackId: 'track-2', playing: false, phase: 'failed', error: 'WASAPI 独占模式：设备忙碌' }), 'player.stateChanged');
  assert.equal(metaCalls, 4);
  assert.equal(store.getMeta().state?.phase, 'failed');
  assert.equal(store.getMeta().state?.error, 'WASAPI 独占模式：设备忙碌');

  release();
  store.destroy();
});

test('epoch discards stale getState replies and consecutive commands abort prior in-flight commands', async () => {
  const mock = createMockTransport(makeState({ trackId: 'initial', positionMs: 100 }));
  let resolveStale!: (state: PlayerState) => void;
  mock.setNextGetState(() => new Promise<PlayerState>(resolve => { resolveStale = resolve; }));

  const store = createPlayerStore(mock.transport);
  const release = store.acquire();

  // Push a fresh subscription event while the initial getState is still in flight.
  mock.pushEvent(makeState({ trackId: 'fresh', positionMs: 5000 }), 'player.trackChanged');
  resolveStale(makeState({ trackId: 'stale', positionMs: 50 }));
  await Promise.resolve();
  await Promise.resolve();

  assert.equal(store.getMeta().state?.trackId, 'fresh');
  assert.equal(store.getPositionMs(), 5000);

  // Issue two consecutive seek commands; the first must be aborted without setting an error.
  let firstSignal: AbortSignal | undefined;
  let rejectFirst!: (reason?: unknown) => void;
  mock.setNextSeek((_pos, options) => {
    firstSignal = options?.signal;
    return new Promise<PlayerState>((_resolve, reject) => { rejectFirst = reject; });
  });

  const firstSeek = store.seek(10000);
  assert.equal(store.getMeta().busy, true);
  assert.equal(firstSignal?.aborted, false);

  const secondSeek = store.seek(20000);
  assert.equal(firstSignal?.aborted, true);

  rejectFirst(new NativeError(499, 'Aborted'));
  await firstSeek;
  await secondSeek;

  assert.equal(store.getMeta().busy, false);
  assert.equal(store.getMeta().error, '');
  assert.equal(store.getPositionMs(), 20000);

  release();
  store.destroy();
});

test('reference counting, 404 retry backoff, and destroy leave no leaked timers', async t => {
  t.mock.timers.enable({ apis: ['setTimeout', 'setInterval'] });
  const mock = createMockTransport(makeState({ positionMs: 500 }));
  const store = createPlayerStore(mock.transport);

  const r1 = store.acquire();
  const r2 = store.acquire();
  await Promise.resolve();
  await Promise.resolve();

  assert.equal(mock.counts.subscribeCalls, 1);
  assert.equal(mock.counts.unsubscribeCalls, 0);

  // Releasing one holder keeps the store active.
  r1();
  assert.equal(mock.counts.unsubscribeCalls, 0);

  // Trigger a 404 subscription failure: 1000ms poll starts, reconnect waits 30000ms.
  const getStateBeforeError = mock.counts.getStateCalls;
  mock.pushError(404, 'Not found');
  await Promise.resolve();
  assert.equal(mock.counts.getStateCalls, getStateBeforeError + 1);

  t.mock.timers.tick(1000);
  await Promise.resolve();
  assert.equal(mock.counts.getStateCalls, getStateBeforeError + 2);
  assert.equal(mock.counts.subscribeCalls, 1);

  // Releasing the last holder stops polling and cancels pending 30000ms reconnect timer.
  r2();
  assert.equal(mock.counts.unsubscribeCalls, 1);

  const countsAfterRelease = { ...mock.counts };
  t.mock.timers.tick(60000);
  await Promise.resolve();
  assert.deepEqual(mock.counts, countsAfterRelease);

  // Re-acquire and destroy directly: no timers or listeners should fire afterwards.
  store.acquire();
  await Promise.resolve();
  let metaAfterDestroy = 0;
  let clockAfterDestroy = 0;
  store.subscribeMeta(() => { metaAfterDestroy += 1; });
  store.subscribeClock(() => { clockAfterDestroy += 1; });
  store.destroy();
  mock.pushEvent(makeState({ positionMs: 9999, trackId: 'after-destroy' }), 'player.trackChanged');

  const countsAfterDestroy = { ...mock.counts };
  t.mock.timers.tick(60000);
  await Promise.resolve();
  assert.deepEqual(mock.counts, countsAfterDestroy);
  assert.equal(metaAfterDestroy, 0);
  assert.equal(clockAfterDestroy, 0);
});

test('seek normalizes fractional and negative positions to unsigned integers before calling transport', async () => {
  const seekArgs: number[] = [];
  const mock = createMockTransport(makeState({ positionMs: 1000 }));
  const originalSeek = mock.transport.seek;
  mock.transport.seek = (positionMs, options) => {
    seekArgs.push(positionMs);
    return originalSeek(positionMs, options);
  };

  const store = createPlayerStore(mock.transport);
  const release = store.acquire();
  await Promise.resolve();
  await Promise.resolve();

  await store.seek(26929.375);
  await store.seek(-10);
  await store.seek(Number.NaN);

  assert.deepEqual(seekArgs, [26929, 0, 0]);
  release();
  store.destroy();
});
