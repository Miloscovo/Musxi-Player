import assert from 'node:assert/strict';
import test from 'node:test';
import { createDemoTransport } from '../src/demo/context.ts';
import { createNativeClient } from '../src/native/client.ts';
import { parseAudioInfo, parsePlaybackSettings, parseSleepTimer } from '../src/native/library.ts';
import type { CefTransport } from '../src/native/transport.ts';
import { NativeError } from '../src/native/types.ts';
import { createSleepTimerStore } from '../src/stores/sleepTimerStore.ts';

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

test('parsePlaybackSettings, parseAudioInfo, and parseSleepTimer validate Stage 3 fields', () => {
  const settings = parsePlaybackSettings({
    defaultQuality: 'flac',
    outputDevice: '',
    devices: [],
    replayGain: true,
    exclusiveMode: false,
    equalizer: [3, -1, 2],
  });
  assert.deepEqual(settings.equalizer, [3, -1, 2]);
  assert.throws(() => parsePlaybackSettings({ defaultQuality: 'flac', outputDevice: '', devices: [], equalizer: [13, 0, 0] }));
  assert.throws(() => parsePlaybackSettings({ defaultQuality: 'flac', outputDevice: '', devices: [], equalizer: [0, 0] }));

  const info = parseAudioInfo({
    sampleRate: 48000,
    channels: 2,
    outputDeviceId: 'dev-1',
    outputDeviceName: 'Test DAC',
    exclusiveMode: true,
    replayGain: false,
    equalizerActive: true,
    equalizer: [3, -1, 2],
    underruns: 0,
  });
  assert.equal(info.sampleRate, 48000);
  assert.throws(() => parseAudioInfo({ sampleRate: -1 }));

  const timer = parseSleepTimer({ mode: 'minutes', remainingMs: 60000, targetEpochMs: 123456 });
  assert.equal(timer.mode, 'minutes');
  assert.throws(() => parseSleepTimer({ mode: 'invalid', remainingMs: 0, targetEpochMs: 0 }));
});

test('optional Stage 3 APIs return null only for 404 and rethrow 400 validation errors', async () => {
  let responseCode = 404;
  const host: CefTransport = {
    cefQuery(query) {
      queueMicrotask(() => query.onFailure(responseCode, responseCode === 404 ? 'not found' : 'bad param'));
      return 1;
    },
    cefQueryCancel() { },
  };
  const client = createNativeClient(host);

  assert.equal(await client.library.getAudioInfo(), null);
  assert.equal(await client.library.getSleepTimer(), null);
  assert.equal(await client.library.setSleepTimer({ mode: 'off' }), null);

  responseCode = 400;
  await assert.rejects(() => client.library.getAudioInfo(), err => err instanceof NativeError && err.code === 400);
  await assert.rejects(() => client.library.getSleepTimer(), err => err instanceof NativeError && err.code === 400);
  await assert.rejects(() => client.library.setSleepTimer({ mode: 'minutes', minutes: 0 }), err => err instanceof NativeError && err.code === 400);
});

test('sleepTimerStore orders reads vs writes, handles busy/abort, marks 404 unsupported, and preserves confirmed state on errors', async () => {
  const staleRead = deferred<{ mode: 'off'; remainingMs: number; targetEpochMs: number } | null>();
  const overlapRead = deferred<{ mode: 'off'; remainingMs: number; targetEpochMs: number } | null>();
  const delayedWrite = deferred<{ mode: 'minutes'; remainingMs: number; targetEpochMs: number } | null>();
  let readCall = 0;
  let writeCall = 0;
  const store = createSleepTimerStore({
    getSleepTimer: () => (++readCall === 1 ? staleRead.promise : overlapRead.promise),
    setSleepTimer: async params => {
      writeCall++;
      if (params.mode === 'minutes') {
        if (writeCall === 1) return { mode: 'minutes', remainingMs: params.minutes * 60000, targetEpochMs: 999999 };
        return delayedWrite.promise;
      }
      if (params.mode === 'end_of_track') throw new NativeError(500, 'backend error');
      return null;
    },
  });

  // Deduplicated read: aborting a second consumer must not invalidate the first consumer's read (ST-R4).
  const readAbort = new AbortController();
  const readPromise = store.refresh();
  const secondRead = store.refresh(readAbort.signal);
  readAbort.abort();
  assert.equal(readPromise, secondRead);

  const armed = await store.setTimer({ mode: 'minutes', minutes: 15 });
  assert.deepEqual(armed, { status: 'updated', state: { mode: 'minutes', remainingMs: 900000, targetEpochMs: 999999 } });
  assert.equal(store.getSnapshot().timer?.mode, 'minutes');

  // Late stale read cannot overwrite confirmed write.
  staleRead.resolve({ mode: 'off', remainingMs: 0, targetEpochMs: 0 });
  await readPromise;
  assert.equal(store.getSnapshot().timer?.mode, 'minutes');

  // Overlapping read while write is busy is skipped; concurrent write returns explicit busy (ST-R1, ST-R2).
  const pendingWriteAbort = new AbortController();
  const pendingWrite = store.setTimer({ mode: 'minutes', minutes: 30 }, pendingWriteAbort.signal);
  assert.equal(store.getSnapshot().busy, true);
  assert.equal((await store.setTimer({ mode: 'off' })).status, 'busy');
  await store.refresh();
  assert.equal(readCall, 1);

  // Fulfilled-but-aborted write still releases busy flag (ST-R3).
  pendingWriteAbort.abort();
  delayedWrite.resolve({ mode: 'minutes', remainingMs: 1800000, targetEpochMs: 1234567 });
  const abortedResult = await pendingWrite;
  assert.equal(abortedResult.status, 'busy');
  assert.equal(store.getSnapshot().busy, false);

  await assert.rejects(() => store.setTimer({ mode: 'end_of_track' }), err => err instanceof NativeError && err.code === 500);
  assert.equal(store.getSnapshot().timer?.mode, 'minutes');
  assert.equal(store.getSnapshot().busy, false);

  const unsupported = await store.setTimer({ mode: 'off' });
  assert.equal(unsupported.status, 'unsupported');
  assert.equal(store.getSnapshot().supported, false);
  assert.equal(store.getSnapshot().timer, null);
});

test('demo transport supports equalizer, audio info, sleep timer, and versioned queueMove', async () => {
  const transport = createDemoTransport();
  const client = createNativeClient(transport);

  await client.library.setExclusiveMode(true);
  const idleInfo = await client.library.getAudioInfo();
  assert.ok(idleInfo);
  assert.equal(idleInfo.exclusiveMode, false);

  const eq = await client.library.setEqualizer([4, 0, -2]);
  assert.deepEqual(eq.equalizer, [4, 0, -2]);
  const info = await client.library.getAudioInfo();
  assert.ok(info);
  assert.equal(info.equalizerActive, true);
  assert.deepEqual(info.equalizer, [4, 0, -2]);

  const sleep15 = await client.library.setSleepTimer({ mode: 'minutes', minutes: 15 });
  assert.ok(sleep15 && sleep15.mode === 'minutes' && sleep15.remainingMs > 0);
  const sleepEnd = await client.library.setSleepTimer({ mode: 'end_of_track' });
  assert.ok(sleepEnd && sleepEnd.mode === 'end_of_track');
  const sleepOff = await client.library.setSleepTimer({ mode: 'off' });
  assert.ok(sleepOff && sleepOff.mode === 'off');

  const beforePlay = await client.library.getState();
  await client.library.playPlaylist(beforePlay.playlists[0].id);
  const ready = await client.library.getState();
  assert.ok(ready.queue && ready.queue.length >= 2 && ready.queueVersion);
  assert.notEqual(ready.queueVersion, beforePlay.queueVersion);

  const playingInfo = await client.library.getAudioInfo();
  assert.ok(playingInfo);
  assert.equal(playingInfo.exclusiveMode, true);

  await assert.rejects(
    () => client.library.queueMove(0, 1, 'stale-version'),
    (error: unknown) => (error as { code?: number }).code === 409,
  );

  const firstId = ready.queue[0].id;
  const secondId = ready.queue[1].id;
  const moved = await client.library.queueMove(0, 1, ready.queueVersion);
  assert.notEqual(moved.version, ready.queueVersion);

  const after = await client.library.getState();
  assert.equal(after.queue?.[0].id, secondId);
  assert.equal(after.queue?.[1].id, firstId);

  // Re-playing another playlist must advance queueVersion so stale indices cannot slip past 409.
  await client.library.playPlaylist(beforePlay.playlists[0].id);
  const replayed = await client.library.getState();
  assert.notEqual(replayed.queueVersion, after.queueVersion);
});

test('demo transport fires minutes sleep timer autonomously while paused and emits library.changed', async () => {
  const transport = createDemoTransport();
  const client = createNativeClient(transport);
  const libraryEvents: string[] = [];
  const subId = transport.cefQuery!({
    request: JSON.stringify({ version: 1, command: 'changes.subscribe', params: { domain: 'library' } }),
    persistent: true,
    onSuccess: reply => { libraryEvents.push(reply); },
    onFailure: () => { },
  });

  const originalSetTimeout = globalThis.setTimeout;
  const originalClearTimeout = globalThis.clearTimeout;
  const scheduled: Array<{ id: number; fn: () => void; ms: number; cleared: boolean }> = [];
  let nextTimerId = 1;
  globalThis.setTimeout = ((fn: () => void, ms?: number) => {
    const entry = { id: nextTimerId++, fn, ms: ms ?? 0, cleared: false };
    scheduled.push(entry);
    return entry.id as unknown as ReturnType<typeof setTimeout>;
  }) as typeof setTimeout;
  globalThis.clearTimeout = ((id: ReturnType<typeof setTimeout>) => {
    const entry = scheduled.find(item => item.id === (id as unknown as number));
    if (entry) entry.cleared = true;
  }) as typeof clearTimeout;
  try {
    const initial = await client.library.getState();
    await client.library.playPlaylist(initial.playlists[0].id);
    await client.player.pause();
    await client.library.setSleepTimer({ mode: 'minutes', minutes: 1 });

    // Assert autonomous timeout fires before calling getSleepTimer() (TEST-R1).
    const activeTimer = scheduled.find(item => !item.cleared && item.ms === 60_000);
    assert.ok(activeTimer, 'expected scheduled 60s countdown timeout');
    activeTimer.fn();

    assert.equal(libraryEvents.length, 1);
    assert.match(libraryEvents[0], /"event":"library\.changed"/);
    const stateAfter = await client.library.getState();
    assert.equal(stateAfter.notice, '定时关闭时间已到，已暂停播放');
    const expired = await client.library.getSleepTimer();
    assert.equal(expired?.mode, 'off');
  } finally {
    globalThis.setTimeout = originalSetTimeout;
    globalThis.clearTimeout = originalClearTimeout;
    transport.cefQueryCancel!(subId);
    await client.library.setSleepTimer({ mode: 'off' });
  }
});
