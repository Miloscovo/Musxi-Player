import assert from 'node:assert/strict';
import test from 'node:test';
import { createDemoTransport } from '../src/demo/context.ts';
import { createNativeClient } from '../src/native/client.ts';
import { parseAudioInfo, parsePlaybackSettings, parseSleepTimer } from '../src/native/library.ts';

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

test('demo transport supports equalizer, audio info, sleep timer, and versioned queueMove', async () => {
  const client = createNativeClient(createDemoTransport());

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

  const initial = await client.library.getState();
  await client.library.playPlaylist(initial.playlists[0].id);
  const ready = await client.library.getState();
  assert.ok(ready.queue && ready.queue.length >= 2 && ready.queueVersion);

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
});
