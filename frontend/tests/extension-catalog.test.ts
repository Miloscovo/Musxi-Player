import assert from 'node:assert/strict';
import { test } from 'node:test';
import { catalogDelay, catalogMode, newerSnapshot } from '../src/composables/useExtensionCatalog.ts';
import { createNativeClient } from '../src/native/client.ts';

test('library and discovery share one subscription mode and inactive views release it', () => {
  assert.equal(catalogMode('library'), 'sources');
  assert.equal(catalogMode('search'), catalogMode('library'));
  assert.equal(catalogMode('extensions'), 'packages');
  assert.equal(catalogMode('settings'), null);
  assert.equal(catalogMode('recent'), null);
});

test('a late list cannot undo a newer action, while same-revision progress can advance', () => {
  const action = { revision: 9, extensions: [] };
  const progress = { ...action };
  assert.equal(newerSnapshot(null, action), action);
  assert.equal(newerSnapshot(action, { ...action, revision: 8 }), action);
  assert.equal(newerSnapshot(action, progress), progress);
});

test('source discovery falls back to polling and package downloads retain their fast cadence', () => {
  const snapshot = { revision: 1, extensions: [] };
  assert.equal(catalogDelay(snapshot, false, false, true), undefined);
  assert.equal(catalogDelay(snapshot, false, false, false), 1500);
  assert.equal(catalogDelay(snapshot, true, false, true), 10000);
  assert.equal(catalogDelay(snapshot, true, false, false), 1500);
  assert.equal(catalogDelay(snapshot, true, true, true), 1500);
  assert.equal(catalogDelay(snapshot, true, true, false), 500);
});

test('manual refresh and extension events share one pending read and stop together', async () => {
  let notify!: (text: string) => void;
  let subscriptions = 0, cancellations = 0;
  const client = createNativeClient({
    cefQuery(q) { notify = q.onSuccess; return ++subscriptions; },
    cefQueryCancel() { cancellations++; },
  });
  const signals: AbortSignal[] = [];
  let finish!: () => void;
  const stop = client.observeChanges('extensions', async signal => {
    signals.push(signal);
    await new Promise<void>(resolve => { finish = resolve; });
  });
  try {
    const first = stop.refresh();
    notify(JSON.stringify({ version: 1, event: 'extensions.changed', revision: 1 }));
    await stop.refresh();
    assert.equal(signals.length, 1);
    finish();
    await first;
    assert.equal(signals.length, 2);
    assert.equal(subscriptions, 1);
  } finally { stop(); finish(); }
  await stop.refresh();
  assert.equal(signals.length, 2);
  assert.equal(signals[1].aborted, true);
  assert.equal(cancellations, 1);
});
