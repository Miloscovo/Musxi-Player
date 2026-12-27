import assert from 'node:assert/strict';
import test from 'node:test';
import {
  QUEUE_DRAWER_OVERLAY_BREAKPOINT,
  TRACK_ROW_CONTAINER_COMPACT_BREAKPOINT,
  isCompactTrackRow,
  trackRowHeightForLayout,
} from '../src/styles/breakpoints.ts';
import {
  computeTrackListLayout,
  createDebouncedScheduler,
  remapTrackScrollTop,
  resolveTrackListWidth,
  createDebouncedValueControl,
} from '../src/viewmodels/trackListVm.ts';

test('drawer resize preserves the visible song and partial row across both height changes', () => {
  assert.equal(remapTrackScrollTop(12200, 0, 61, 70), 14000);
  assert.equal(remapTrackScrollTop(14000, 0, 70, 61), 12200);
  assert.equal(remapTrackScrollTop(12224, 7, 61, 70), 14024);
  assert.equal(remapTrackScrollTop(14069, 0, 70, 61), 12260);
  assert.equal(remapTrackScrollTop(4, 7, 70, 61), 4);
});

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

test('hybrid track row layout switches to compact height when drawer squeezes container below 780px', () => {
  assert.equal(TRACK_ROW_CONTAINER_COMPACT_BREAKPOINT, 780);
  assert.equal(QUEUE_DRAWER_OVERLAY_BREAKPOINT, 960);

  assert.equal(isCompactTrackRow(900, 1280), false);
  assert.equal(isCompactTrackRow(781, 1280), false);
  assert.equal(isCompactTrackRow(780, 1280), true);
  assert.equal(isCompactTrackRow(720, 1280), true);
  assert.equal(isCompactTrackRow(900, 1100), true);
  assert.equal(isCompactTrackRow(0, 1280), false);

  assert.equal(trackRowHeightForLayout(900, 1280, 'hybrid'), 61);
  assert.equal(trackRowHeightForLayout(720, 1280, 'hybrid'), 70);
  assert.equal(trackRowHeightForLayout(820, 1000, 'hybrid'), 70);
  assert.equal(trackRowHeightForLayout(720, 1280, 'viewport'), 61);
  assert.equal(trackRowHeightForLayout(720, 1280, 'container'), 70);
  assert.equal(trackRowHeightForLayout(820, 1000, 'container'), 61);
});

test('flushPlaylistFilter commits only the latest query and cannot revive a cleared or cancelled filter', () => {
  const applied: string[] = [];
  const { schedule, flush: flushPlaylistFilter, cancel } = createDebouncedValueControl<string>(150, query => applied.push(query));
  schedule('a');
  schedule('ab');
  assert.equal(applied.length, 0);
  flushPlaylistFilter();
  flushPlaylistFilter();
  assert.deepEqual(applied, ['ab']);
  schedule('abc');
  schedule('');
  assert.deepEqual(applied, ['ab', '']);
  schedule('next');
  cancel();
  flushPlaylistFilter();
  assert.deepEqual(applied, ['ab', '']);
});
