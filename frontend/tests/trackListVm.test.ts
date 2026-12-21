import assert from 'node:assert/strict';
import test from 'node:test';
import {
  computeTrackListLayout,
  createDebouncedScheduler,
  resolveTrackListWidth,
} from '../src/viewmodels/trackListVm.ts';

function wait(ms: number): Promise<void> {
  return new Promise(resolve => setTimeout(resolve, ms));
}

test('createDebouncedScheduler coalesces rapid triggers and supports cancel and flushNow', async () => {
  let calls = 0;
  const scheduler = createDebouncedScheduler(25, () => {
    calls += 1;
  });

  scheduler.schedule();
  scheduler.schedule();
  scheduler.schedule();
  await wait(55);
  assert.equal(calls, 1);

  scheduler.schedule();
  scheduler.cancel();
  await wait(55);
  assert.equal(calls, 1);

  scheduler.schedule();
  scheduler.flushNow();
  assert.equal(calls, 2);
  await wait(55);
  assert.equal(calls, 2);
});

test('computeTrackListLayout calculates offset and skeleton rows across compact and wide viewports', () => {
  const scrollEl = {
    getBoundingClientRect: () => ({ top: 100 }),
    scrollTop: 20,
    clientHeight: 700,
  };
  const listEl = {
    getBoundingClientRect: () => ({ top: 112 }),
    paddingTop: 8,
  };
  // offset = 112 - 100 + 20 + 8 = 40; available = 700 - 40 = 660
  const compact = computeTrackListLayout(scrollEl, listEl, 1000);
  assert.deepEqual(compact, {
    offset: 40,
    skeletonRows: Math.floor(660 / 70),
  });

  const breakpointEdge = computeTrackListLayout(scrollEl, listEl, 1100);
  assert.deepEqual(breakpointEdge, {
    offset: 40,
    skeletonRows: Math.floor(660 / 70),
  });

  const wide = computeTrackListLayout(scrollEl, listEl, 1280);
  assert.deepEqual(wide, {
    offset: 40,
    skeletonRows: Math.floor(660 / 61),
  });

  const tiny = computeTrackListLayout({ ...scrollEl, clientHeight: 50 }, listEl, 1280);
  assert.equal(tiny.skeletonRows, 1);
});

test('resolveTrackListWidth switches between viewport and container modes with fallback', () => {
  assert.equal(resolveTrackListWidth(820, 1280, 'viewport'), 1280);
  assert.equal(resolveTrackListWidth(820, 1280), 1280);
  assert.equal(resolveTrackListWidth(820, 1280, 'container'), 820);
  assert.equal(resolveTrackListWidth(0, 1280, 'container'), 1280);
  assert.equal(resolveTrackListWidth(-10, 1280, 'container'), 1280);
});
