import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  createUpdateFocusRouteTracker,
  scheduleUpdateFocusEffect,
} from '../src/composables/updateFocusRequest.ts';

interface ChildState {
  unsupported: boolean;
  hasState: boolean;
  isDownloading: boolean;
  progressDismissed: boolean;
}

function createFocusSimulator(initialState: ChildState, initialShowUpdates = 1) {
  let showUpdates = initialShowUpdates;
  let consumedUpdateFocus = 0;
  let childState = { ...initialState };
  let lastDeps: unknown[] | null = null;
  let cleanup: (() => void) | undefined;
  let nextFrameId = 0;
  const frames = new Map<number, FrameRequestCallback>();
  const completedRef = { current: 0 };
  const events: string[] = [];
  let scrolls = 0;
  let consumes = 0;
  let clearDeferredCalls = 0;
  let cleanups = 0;
  let targetPresent = true;

  function render() {
    const effectiveFocus = showUpdates > consumedUpdateFocus ? showUpdates : 0;
    const deps = [
      effectiveFocus,
      childState.unsupported,
      childState.hasState,
      childState.isDownloading,
      childState.progressDismissed,
    ];
    const changed = !lastDeps || deps.some((value, index) => value !== lastDeps![index]);
    if (!changed) return;
    if (cleanup) {
      cleanups += 1;
      cleanup();
      cleanup = undefined;
    }
    lastDeps = deps;
    cleanup = scheduleUpdateFocusEffect({
      focusRequest: effectiveFocus,
      completedRef,
      unsupported: childState.unsupported,
      hasState: childState.hasState,
      isDownloading: childState.isDownloading,
      progressDismissed: childState.progressDismissed,
      clearDeferred: () => {
        clearDeferredCalls += 1;
        events.push('clearDeferred');
        childState = { ...childState, progressDismissed: false };
      },
      findTarget: () => (targetPresent && childState.hasState && childState.isDownloading && !childState.progressDismissed
        ? {
            scrollIntoView: () => {
              scrolls += 1;
              events.push('scroll');
            },
          }
        : null),
      onConsume: requestId => {
        consumes += 1;
        consumedUpdateFocus = Math.max(consumedUpdateFocus, requestId);
        events.push(`consume:${requestId}`);
      },
      scheduleFrame: cb => {
        const id = ++nextFrameId;
        frames.set(id, cb);
        return id;
      },
      cancelFrame: id => {
        frames.delete(id);
      },
    });
  }

  function flushFrame() {
    const batch = [...frames.entries()];
    frames.clear();
    for (const [, cb] of batch) cb(performance.now());
  }

  function unmount() {
    if (cleanup) {
      cleanups += 1;
      cleanup();
      cleanup = undefined;
    }
  }

  return {
    render,
    flushFrame,
    unmount,
    events,
    get scrolls() { return scrolls; },
    get consumes() { return consumes; },
    get cleanups() { return cleanups; },
    get clearDeferredCalls() { return clearDeferredCalls; },
    get consumedUpdateFocus() { return consumedUpdateFocus; },
    get pendingFrames() { return frames.size; },
    setShowUpdates(next: number) { showUpdates = next; },
    setChildState(patch: Partial<ChildState>) { childState = { ...childState, ...patch }; },
    setTargetPresent(present: boolean) { targetPresent = present; },
  };
}

test('parent re-render before outer RAF preserves pending scroll and consumes strictly after scroll', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: true,
    progressDismissed: false,
  }, 1);

  sim.render();
  assert.equal(sim.consumes, 0);
  assert.equal(sim.scrolls, 0);
  assert.equal(sim.pendingFrames, 1);

  // Parent re-renders before outer RAF executes.
  sim.render();
  assert.equal(sim.cleanups, 0);
  assert.equal(sim.pendingFrames, 1);

  sim.flushFrame(); // outer RAF schedules inner RAF
  assert.equal(sim.scrolls, 0);
  assert.equal(sim.consumes, 0);
  assert.equal(sim.pendingFrames, 1);

  sim.flushFrame(); // inner RAF scrolls then consumes
  assert.deepEqual(sim.events, ['scroll', 'consume:1']);
  assert.equal(sim.scrolls, 1);
  assert.equal(sim.consumes, 1);

  // Subsequent parent re-render transitions focusRequest to 0 with no extra scroll.
  sim.render();
  sim.flushFrame();
  assert.equal(sim.scrolls, 1);
  assert.equal(sim.consumes, 1);
});

test('parent re-render between outer and inner RAF preserves single scroll and consume', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: true,
    progressDismissed: false,
  }, 1);

  sim.render();
  sim.flushFrame(); // outer RAF done, inner RAF queued
  assert.equal(sim.consumes, 0);
  assert.equal(sim.scrolls, 0);

  // Parent re-renders between outer and inner RAF.
  sim.render();
  assert.equal(sim.cleanups, 0);
  assert.equal(sim.pendingFrames, 1);

  sim.flushFrame(); // inner RAF executes
  assert.deepEqual(sim.events, ['scroll', 'consume:1']);
  assert.equal(sim.scrolls, 1);
  assert.equal(sim.consumes, 1);

  sim.render();
  assert.equal(sim.scrolls, 1);
  assert.equal(sim.consumes, 1);
});

test('same-page deferred install clears deferred state first, then scrolls and consumes on next commit', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: true,
    progressDismissed: true,
  }, 1);

  sim.render();
  assert.equal(sim.clearDeferredCalls, 1);
  assert.equal(sim.consumes, 0);
  assert.equal(sim.scrolls, 0);

  // Next render sees progressDismissed === false and schedules double-RAF.
  sim.render();
  assert.equal(sim.pendingFrames, 1);
  sim.flushFrame();
  sim.flushFrame();
  assert.deepEqual(sim.events, ['clearDeferred', 'scroll', 'consume:1']);
  assert.equal(sim.scrolls, 1);
  assert.equal(sim.consumes, 1);
});

test('superseded request cancels previous RAF and completes only the newest request', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: true,
    progressDismissed: false,
  }, 1);

  sim.render();
  sim.flushFrame(); // request 1 waiting on inner RAF
  sim.setShowUpdates(2);
  sim.render(); // supersedes request 1
  assert.equal(sim.cleanups, 1);
  assert.equal(sim.scrolls, 0);
  assert.equal(sim.consumes, 0);

  sim.flushFrame();
  sim.flushFrame();
  assert.deepEqual(sim.events, ['scroll', 'consume:2']);
  assert.equal(sim.consumedUpdateFocus, 2);
});

test('non-downloading available scenario consumes immediately without scheduling RAF', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: false,
    progressDismissed: false,
  }, 1);

  sim.render();
  assert.equal(sim.pendingFrames, 0);
  assert.equal(sim.scrolls, 0);
  assert.equal(sim.consumes, 1);
  assert.deepEqual(sim.events, ['consume:1']);
});

test('loading state waits until state arrives before scrolling and consuming once', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: false,
    isDownloading: false,
    progressDismissed: false,
  }, 1);

  sim.render();
  assert.equal(sim.pendingFrames, 0);
  assert.equal(sim.consumes, 0);
  assert.equal(sim.scrolls, 0);

  sim.setChildState({ hasState: true, isDownloading: true });
  sim.render();
  assert.equal(sim.pendingFrames, 1);
  sim.flushFrame();
  sim.flushFrame();
  assert.deepEqual(sim.events, ['scroll', 'consume:1']);
});

test('unmount before RAF cancels scroll and leaves request unconsumed', () => {
  const sim = createFocusSimulator({
    unsupported: false,
    hasState: true,
    isDownloading: true,
    progressDismissed: false,
  }, 1);

  sim.render();
  sim.flushFrame();
  sim.unmount();
  sim.flushFrame();
  assert.equal(sim.scrolls, 0);
  assert.equal(sim.consumes, 0);
  assert.equal(sim.cleanups, 1);
});

function createRouteFocusHarness() {
  const tracker = createUpdateFocusRouteTracker();
  let route: 'library' | 'settings-playback' | 'settings-updates' = 'library';
  let showUpdates = 0;
  let nextFrameId = 0;
  const frames = new Map<number, FrameRequestCallback>();
  let cleanup: (() => void) | undefined;
  const completedRef = { current: 0 };
  const events: string[] = [];
  let scrolls = 0;

  function render() {
    const isUpdates = route === 'settings-updates';
    tracker.syncRoute(isUpdates, showUpdates);
    if (cleanup) {
      cleanup();
      cleanup = undefined;
    }
    if (!isUpdates) return;
    cleanup = scheduleUpdateFocusEffect({
      focusRequest: tracker.pendingRequest(showUpdates),
      completedRef,
      unsupported: false,
      hasState: true,
      isDownloading: true,
      progressDismissed: false,
      clearDeferred: () => {},
      findTarget: () => ({
        scrollIntoView: () => {
          scrolls += 1;
          events.push('scroll');
        },
      }),
      onConsume: requestId => {
        tracker.consume(requestId);
        events.push(`consume:${requestId}`);
      },
      scheduleFrame: cb => {
        const id = ++nextFrameId;
        frames.set(id, cb);
        return id;
      },
      cancelFrame: id => {
        frames.delete(id);
      },
    });
  }

  function flushFrame() {
    const batch = [...frames.entries()];
    frames.clear();
    for (const [, cb] of batch) cb(performance.now());
  }

  return {
    tracker,
    events,
    render,
    flushFrame,
    get scrolls() { return scrolls; },
    get showUpdates() { return showUpdates; },
    requestUpdates() {
      showUpdates += 1;
      route = 'settings-updates';
      render();
    },
    navigate(next: 'library' | 'settings-playback' | 'settings-updates') {
      route = next;
      render();
    },
  };
}

test('leaving updates via primary sidebar cancels pending request and prevents replay on return', () => {
  const h = createRouteFocusHarness();
  h.requestUpdates();
  h.flushFrame(); // outer RAF fires before user clicks sidebar
  h.navigate('library');
  assert.equal(h.scrolls, 0);
  assert.equal(h.tracker.pendingRequest(h.showUpdates), 0);

  // Manually returning to settings restores settings/updates without replaying stale scroll.
  h.navigate('settings-updates');
  h.flushFrame();
  h.flushFrame();
  assert.equal(h.scrolls, 0);
  assert.deepEqual(h.events, []);
});

test('leaving updates via settings tab cancels pending request and prevents replay on return', () => {
  const h = createRouteFocusHarness();
  h.requestUpdates();
  h.flushFrame();
  h.navigate('settings-playback');
  assert.equal(h.scrolls, 0);
  assert.equal(h.tracker.pendingRequest(h.showUpdates), 0);

  h.navigate('settings-updates');
  h.flushFrame();
  h.flushFrame();
  assert.equal(h.scrolls, 0);
});

test('new update focus request after sidebar exit still scrolls and consumes once', () => {
  const h = createRouteFocusHarness();
  h.requestUpdates();
  h.flushFrame();
  h.navigate('library');
  assert.equal(h.scrolls, 0);

  h.requestUpdates(); // showUpdates = 2
  h.flushFrame();
  h.flushFrame();
  assert.equal(h.scrolls, 1);
  assert.deepEqual(h.events, ['scroll', 'consume:2']);
  assert.equal(h.tracker.pendingRequest(h.showUpdates), 0);
});
