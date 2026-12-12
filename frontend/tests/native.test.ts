import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createNativeClient } from '../src/native/client.ts';
import { request, type CefTransport } from '../src/native/transport.ts';
import { subscribe } from '../src/native/events.ts';
const state = { opened: true, playing: false, positionMs: 1200, durationMs: 3000, volumePercent: 72, trackId: 'track-1' };
test('getState validates protocol and returns immutable native snapshot', async () => {
  const host: CefTransport = { cefQuery(q) {
    assert.deepEqual(JSON.parse(q.request), { version: 1, command: 'player.getState', params: {} });
    q.onSuccess(JSON.stringify({ version: 1, result: state })); return 1;
  }, cefQueryCancel() {} };
  const result = await createNativeClient(host).player.getState();
  assert.deepEqual(result, state); assert.ok(Object.isFrozen(result));
});
test('malformed envelopes and state fields are rejected', async () => {
  for (const reply of ['broken', { version: 2, result: state }, { version: 1, result: { ...state, playing: 1 } },
    { version: 1, result: { ...state, volumePercent: 101 } }, { version: 1, result: { ...state, positionMs: -1 } }]) {
    await assert.rejects(createNativeClient({ cefQuery(q) { q.onSuccess(typeof reply === 'string' ? reply : JSON.stringify(reply)); return 1; }, cefQueryCancel() {} }).player.getState(), { code: 502 });
  }
});
test('missing native host is explicit, never mock playback', async () => {
  await assert.rejects(createNativeClient({}).player.getState(), { code: 503 });
});
test('native errors retain their code', async () => {
  await assert.rejects(request({ cefQuery(q) { q.onFailure(403, 'Untrusted frame'); return 1; }, cefQueryCancel() {} }, 'player.getState', {}), { code: 403 });
});
test('abort cancels CEF query and late responses cannot resolve it', async () => {
  let callback: ((text: string) => void) | undefined;
  const cancelled: number[] = [];
  const controller = new AbortController();
  const pending = request({ cefQuery(q) { callback = q.onSuccess; return 42; }, cefQueryCancel(id) { cancelled.push(id); } }, 'player.getState', {}, { signal: controller.signal });
  controller.abort(); callback?.(JSON.stringify({ version: 1, result: state }));
  await assert.rejects(pending, { code: 499 }); assert.deepEqual(cancelled, [42]);
});
test('timeout cancels native work', async () => {
  const cancelled: number[] = [];
  await assert.rejects(request({ cefQuery() { return 7; }, cefQueryCancel(id) { cancelled.push(id); } }, 'player.getState', {}, {}, 10), { code: 408 });
  assert.deepEqual(cancelled, [7]);
});
test('pre-aborted requests never dispatch', async () => {
  const controller = new AbortController(); controller.abort();
  await assert.rejects(request({ cefQuery() { assert.fail('dispatched'); }, cefQueryCancel() {} }, 'player.getState', {}, { signal: controller.signal }), { code: 499 });
});
test('typed commands map to the native protocol', async () => {
  const seen: unknown[] = [];
  const client = createNativeClient({ cefQuery(q) { seen.push(JSON.parse(q.request)); q.onSuccess(JSON.stringify({ version: 1, result: state })); return 1; }, cefQueryCancel() {} });
  await client.player.pause(); await client.player.resume(); await client.player.seek(200); await client.player.setVolume(30);
  assert.deepEqual(seen, [
    { version: 1, command: 'player.pause', params: {} }, { version: 1, command: 'player.resume', params: {} },
    { version: 1, command: 'player.seek', params: { positionMs: 200 } }, { version: 1, command: 'player.setVolume', params: { volumePercent: 30 } }
  ]);
});
test('subscriptions validate events, cancel once and ignore late callbacks', () => {
  let receive!: (reply: string) => void;
  const cancelled: number[] = []; const events: unknown[] = [];
  const stop = subscribe({ cefQuery(q) { assert.equal(q.persistent, true); receive = q.onSuccess; return 9; }, cefQueryCancel(id) { cancelled.push(id); } }, e => events.push(e), e => assert.fail(e.message));
  const event = { version: 1, event: 'player.volumeChanged', state };
  receive(JSON.stringify(event)); stop(); stop(); receive(JSON.stringify(event));
  assert.deepEqual(events, [event]); assert.deepEqual(cancelled, [9]);
});
test('player events ignore old revisions and reconnect from a fresh snapshot after a gap', () => {
  let receive!: (reply: string) => void;
  const seen: number[] = [], codes: number[] = [], cancelled: number[] = [];
  const connect = () => subscribe({
    cefQuery(q) { receive = q.onSuccess; return 7; }, cefQueryCancel(id) { cancelled.push(id); }
  }, e => seen.push(e.revision!), e => codes.push(e.code));
  const send = (revision: number) => receive(JSON.stringify({ version: 1, event: 'player.stateChanged', state, revision }));
  connect();
  for (const revision of [5, 5, 4, 6, 8, 9]) send(revision);
  assert.deepEqual(codes, [409]); assert.deepEqual(cancelled, [7]);
  const stop = connect(); send(0); send(1); stop();
  assert.deepEqual(seen, [5, 6, 0, 1]);
});
test('malformed subscription response reports an error and cancels', () => {
  let receive!: (reply: string) => void; const codes: number[] = []; const cancelled: number[] = [];
  subscribe({ cefQuery(q) { receive = q.onSuccess; return 4; }, cefQueryCancel(id) { cancelled.push(id); } }, () => assert.fail('invalid event delivered'), e => codes.push(e.code));
  receive(JSON.stringify({ version: 1, event: 'player.unknown', state }));
  assert.deepEqual(codes, [502]); assert.deepEqual(cancelled, [4]);
});

test('domain revisions detect gaps, reconnect and reject cross-domain or late events', t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const queries: Parameters<NonNullable<CefTransport['cefQuery']>>[0][] = [];
  const cancelled: number[] = [], seen: boolean[] = [];
  const client = createNativeClient({
    cefQuery(q) { queries.push(q); return queries.length; },
    cefQueryCancel(id) { cancelled.push(id); }
  });
  const stop = client.watchChanges('lyrics', online => seen.push(online));
  assert.deepEqual(JSON.parse(queries[0].request), { version: 1, command: 'changes.subscribe', params: { domain: 'lyrics' } });
  const send = (index: number, revision: number, event = 'lyrics.changed') =>
    queries[index].onSuccess(JSON.stringify({ version: 1, event, revision }));
  send(0, 5); send(0, 5); send(0, 4); send(0, 7); send(0, 8);
  assert.deepEqual(seen, [true, false]);
  t.mock.timers.tick(1500);
  send(1, 0); send(1, 1, 'extensions.changed');
  stop(); stop(); t.mock.timers.tick(30000);
  assert.deepEqual(seen, [true, false, true, false]);
  assert.deepEqual(cancelled, [1, 2]);
  assert.equal(queries.length, 2);
});

test('old hosts poll until a subscription becomes available and stop on unmount', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  let attempts = 0;
  const seen: boolean[] = [];
  const client = createNativeClient({
    cefQuery(q) {
      if (++attempts === 1) q.onFailure(400, 'Persistent command not allowed');
      else q.onSuccess(JSON.stringify({ version: 1, event: 'library.changed', revision: 3 }));
      return attempts;
    }, cefQueryCancel() {}
  });
  const stop = client.observeChanges('library', async (_, connected) => {
    seen.push(connected); return connected ? 10000 : 800;
  });
  await Promise.resolve(); t.mock.timers.tick(800);
  await Promise.resolve(); t.mock.timers.tick(29200);
  await Promise.resolve(); await Promise.resolve();
  assert.equal(attempts, 2);
  assert.deepEqual(seen, [false, false, false, true]);
  stop(); t.mock.timers.tick(60000);
  assert.equal(seen.length, 4);
});

test('notifications during a snapshot read coalesce and teardown aborts the final read', async () => {
  let send!: (text: string) => void;
  const client = createNativeClient({ cefQuery(q) { send = q.onSuccess; return 1; }, cefQueryCancel() {} });
  const signals: AbortSignal[] = [];
  let finish!: () => void;
  const stop = client.observeChanges('extensions', async signal => {
    signals.push(signal);
    await new Promise<void>(resolve => { finish = resolve; });
    return 500;
  });
  for (const revision of [10, 11, 12]) send(JSON.stringify({ version: 1, event: 'extensions.changed', revision }));
  assert.equal(signals.length, 1);
  finish(); await Promise.resolve(); await Promise.resolve();
  assert.equal(signals.length, 2);
  stop(); finish();
  assert.equal(signals[1].aborted, true);
});

test('silent initial subscription falls back, times out and recovers with a new watermark', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const queries: Parameters<NonNullable<CefTransport['cefQuery']>>[0][] = [];
  const cancelled: number[] = [], online: boolean[] = [];
  const client = createNativeClient({
    cefQuery(query) { queries.push(query); return queries.length; },
    cefQueryCancel(id) { cancelled.push(id); }
  });
  const stop = client.observeChanges('library', async (_, connected) => {
    online.push(connected);
    return connected ? 10000 : 800;
  });
  t.mock.timers.tick(120); await Promise.resolve();
  assert.deepEqual(online, [false]);
  t.mock.timers.tick(4880); await Promise.resolve(); await Promise.resolve();
  assert.deepEqual(cancelled, [1]);
  t.mock.timers.tick(1500); await Promise.resolve();
  const initial = JSON.stringify({ version: 1, event: 'library.changed', revision: 0 });
  queries[0].onSuccess(initial);
  assert.ok(!online.includes(true));
  queries[1].onSuccess(initial); await Promise.resolve();
  assert.equal(online.at(-1), true);
  const count = online.length;
  t.mock.timers.tick(9999);
  assert.equal(online.length, count);
  t.mock.timers.tick(1);
  assert.equal(online.length, count + 1);
  stop();
  assert.deepEqual(cancelled, [1, 2]);
});
