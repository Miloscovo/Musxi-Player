import assert from 'node:assert/strict';
import test from 'node:test';
import { settleSearch } from '../src/composables/useSearchResults.ts';
import { createDemoLibrary, demoSongs } from '../src/demo/data.ts';
import { createOperationGate } from '../src/viewmodels/searchVm.ts';

test('createOperationGate only marks the latest token current and invalidates stale tokens', () => {
  const gate = createOperationGate();
  assert.equal(gate.isCurrent(0), false);

  const first = gate.next();
  assert.equal(gate.isCurrent(first), true);

  const second = gate.next();
  assert.ok(second > first);
  assert.equal(gate.isCurrent(first), false);
  assert.equal(gate.isCurrent(second), true);

  const third = gate.next();
  assert.equal(gate.isCurrent(first), false);
  assert.equal(gate.isCurrent(second), false);
  assert.equal(gate.isCurrent(third), true);

  gate.invalidate();
  assert.equal(gate.isCurrent(first), false);
  assert.equal(gate.isCurrent(second), false);
  assert.equal(gate.isCurrent(third), false);
});

test('settleSearch preserves pending boundary and clears operation cleanly on completion or failure', () => {
  const [songA, songB] = demoSongs();
  const baseState = {
    ...createDemoLibrary(),
    busy: false,
    keywords: 'rain',
    search: [songA],
    searchMore: true,
    searchPage: 1,
    operation: { id: 'op-2', kind: 'search', status: 'pending' as const, error: '' },
  };
  const request = {
    query: 'rain',
    source: '',
    page: 1,
    rows: [],
    more: false,
    before: 'op-1',
    operation: 'op-2',
  };

  assert.equal(settleSearch(request, baseState), request);

  const completed = settleSearch(request, {
    ...baseState,
    operation: { ...baseState.operation, status: 'completed' },
  });
  assert.equal(completed.operation, null);
  assert.equal(completed.more, true);
  assert.deepEqual(completed.rows, [songA]);

  const failed = settleSearch(request, {
    ...baseState,
    search: [songB],
    operation: { ...baseState.operation, status: 'failed' },
  });
  assert.equal(failed.operation, null);
  assert.equal(failed.more, false);
  assert.deepEqual(failed.rows, []);
});
