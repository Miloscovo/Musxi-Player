import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createDemoPlayer } from '../src/demo/data.ts';
import { grantPage, permits, playbackFeed, type PlaybackSample } from '../src/composables/pageAccess.ts';
import { createExtensionsClient, pageFeatures } from '../src/native/extensions.ts';

const item = { id: 'org.example.listening', name: 'Demo', version: '1.1.0', source: 'unverified' as const,
  permissions: ['ui.page', ...pageFeatures] };
async function read(identity: string, permissions = item.permissions, optional: string[] = ['filter', ...pageFeatures]) {
  const result = [{ package: { ...item, permissions }, previous: null, pageIdentity: identity,
    page: { version: 1, required: ['list'], optional, rows: [{ title: 'Title', detail: 'Note' }] } }];
  const client = createExtensionsClient({
    cefQuery(q) { q.onSuccess(JSON.stringify({ version: 1, result })); return 1; }, cefQueryCancel() {},
  });
  return (await client.packages.list())[0];
}

test('page commands require both declarations, current installation and explicit feature selection', async () => {
  const id = 'a'.repeat(64);
  const row = await read(id);
  assert.equal(permits(undefined, row, 'ui.menu'), false);
  const grant = grantPage(item, row.page!, ['ui.menu', 'playback.events']);
  assert.equal(permits(grant, row, 'ui.menu'), true);
  assert.equal(permits(grant, row, 'ui.toolbar'), false);
  assert.equal(permits(grant, row, 'playback.events'), true);
  assert.equal(grantPage(item, row.page!, []), undefined);
  for (const changed of [await read(''), await read('b'.repeat(64)), await read(id, ['ui.page']),
    await read(id, item.permissions, ['ui.menu']), await read(id, item.permissions, ['filter']),
    { ...row, package: { ...item, version: '2.0.0' } }, { ...row, package: { ...item, id: 'org.other' } }])
    assert.equal(permits(grant, changed, 'ui.menu'), false);
});

const player = { ...createDemoPlayer(), trackId: 'private', opened: true, playing: true, error: 'hidden' };

test('playback coalesces positions and resets threshold on track change without leaking player data', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const samples: PlaybackSample[] = [];
  const feed = playbackFeed(sample => { samples.push(sample); }, () => assert.fail());
  feed.update(player);
  t.mock.timers.tick(1); await Promise.resolve();
  for (let i = 1; i < 34; i++) feed.update({ ...player, positionMs: i * 1000 });
  t.mock.timers.tick(999);
  assert.equal(samples.length, 1);
  t.mock.timers.tick(1); await Promise.resolve();
  assert.deepEqual(samples[1], { state: 'playing', seconds: 33, reached30: true, session: 1 });
  feed.update({ ...player, playing: false, trackId: 'next' });
  t.mock.timers.tick(1000); await Promise.resolve();
  assert.deepEqual(samples[2], { state: 'paused', seconds: 0, reached30: false, session: 2 });
  feed.update(null); feed.stop(); t.mock.timers.tick(5000);
  assert.equal(samples.length, 3);
});

test('a slow or failed page cannot queue unlimited events or stop another page', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let release!: () => void;
  const pending = new Promise<void>(resolve => { release = resolve; });
  let failed = 0, good = 0;
  const positions: number[] = [];
  const slow = playbackFeed(sample => { positions.push(sample.seconds); return pending; }, () => assert.fail());
  const broken = playbackFeed(() => { throw Error('offline'); }, () => failed++);
  const other = playbackFeed(() => { good++; }, () => assert.fail());
  for (let i = 0; i < 5; i++) {
    for (const feed of [slow, broken, other]) feed.update({ ...player, positionMs: i * 1000 });
    t.mock.timers.tick(1100); await Promise.resolve();
  }
  assert.deepEqual(positions, [0]);
  release(); await Promise.resolve(); t.mock.timers.tick(1000);
  assert.deepEqual(positions, [0, 4]);
  assert.equal(failed, 1);
  assert.equal(good, 5);
  slow.stop(); other.stop();
});
