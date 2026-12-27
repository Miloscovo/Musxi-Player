import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  createSeekBarController,
  createSeekDragGuard,
  normalizeSeekMs,
  resolveSeekKeyTarget,
  type SeekKeyEvent,
} from '../src/composables/seekInteraction.ts';
import {
  findMatchingShortcut,
  handleShortcutKeyDown,
  type ShortcutDispatchEvent,
  type ShortcutKeyEvent,
} from '../src/composables/useShortcuts.ts';
import { emptyShortcuts, type ShortcutAction, type ShortcutState } from '../src/native/shortcuts.ts';

function mockRangeElement(): EventTarget {
  return {
    tagName: 'INPUT',
    getAttribute: (name: string) => (name.toLowerCase() === 'type' ? 'range' : null),
    closest: () => null,
    parentElement: null,
  } as unknown as EventTarget;
}

function toShortcutEvent(event: SeekKeyEvent): ShortcutKeyEvent {
  return {
    code: event.code ?? '',
    key: event.key,
    keyCode: event.keyCode,
    ctrlKey: !!event.ctrlKey,
    altKey: !!event.altKey,
    shiftKey: !!event.shiftKey,
    metaKey: !!event.metaKey,
    isComposing: !!event.isComposing,
  };
}

function createDispatchEvent(event: SeekKeyEvent, target: EventTarget = mockRangeElement()): ShortcutDispatchEvent {
  const dispatchEvent: ShortcutDispatchEvent = {
    code: event.code ?? '',
    key: event.key,
    keyCode: event.keyCode,
    ctrlKey: !!event.ctrlKey,
    altKey: !!event.altKey,
    shiftKey: !!event.shiftKey,
    metaKey: !!event.metaKey,
    isComposing: !!event.isComposing,
    defaultPrevented: !!event.defaultPrevented,
    repeat: !!event.repeat,
    target,
    preventDefault() {
      dispatchEvent.defaultPrevented = true;
    },
  };
  return dispatchEvent;
}

function createSeekHarness(
  initialTrackId = 'track-a',
  initialMs = 30000,
  maxMs = 180000,
  shortcutState?: ShortcutState,
) {
  let trackId = initialTrackId;
  let positionMs = initialMs;
  let draft: number | null = null;
  let seq = 0;
  let wheelCancelled = 0;
  const commits: Array<{ trackId: string; ms: number }> = [];
  const dispatchedShortcuts: ShortcutAction[] = [];

  const controller = createSeekBarController({
    getTrackId: () => trackId,
    getMaxMs: () => maxMs,
    getDisplayedMs: () => draft ?? positionMs,
    canSeek: () => maxMs > 0,
    cancelWheel: () => { wheelCancelled += 1; },
    setDraft: value => { draft = value; },
    bumpSeq: () => { seq += 1; },
    commit: ms => { commits.push({ trackId, ms }); },
    isAppShortcut: shortcutState
      ? event => findMatchingShortcut(toShortcutEvent(event), shortcutState, false) !== null
      : undefined,
  });

  let lastDefaultPrevented = false;

  function dispatchKey(event: SeekKeyEvent) {
    const dispatchEvent = createDispatchEvent(event);
    const handledBySeekBar = controller.handleKeyDown(dispatchEvent);
    if (handledBySeekBar) dispatchEvent.preventDefault();
    if (shortcutState) {
      handleShortcutKeyDown(dispatchEvent, {
        loaded: true,
        recording: null,
        busy: false,
        state: shortcutState,
        overlayEnabled: false,
        onExecute: action => { dispatchedShortcuts.push(action); },
      });
    }
    lastDefaultPrevented = dispatchEvent.defaultPrevented;
    return handledBySeekBar;
  }

  return {
    controller,
    commits,
    dispatchedShortcuts,
    dispatchKey,
    get lastDefaultPrevented() { return lastDefaultPrevented; },
    get draft() { return draft; },
    get seq() { return seq; },
    get wheelCancelled() { return wheelCancelled; },
    switchTrack(nextTrackId: string, nextMs = 0) {
      trackId = nextTrackId;
      positionMs = nextMs;
      return controller.handleTrackChange(nextTrackId);
    },
  };
}

test('normalizeSeekMs clamps bounds and rounds fractional or invalid values to integers', () => {
  assert.equal(normalizeSeekMs(-50, 180000), 0);
  assert.equal(normalizeSeekMs(26929.375, 180000), 26929);
  assert.equal(normalizeSeekMs(26929.6, 180000), 26930);
  assert.equal(normalizeSeekMs(200000, 180000), 180000);
  assert.equal(normalizeSeekMs(Number.NaN, 180000), 0);
  assert.equal(normalizeSeekMs(Number.POSITIVE_INFINITY, 180000), 0);
  assert.equal(normalizeSeekMs(Number.NEGATIVE_INFINITY, 180000), 0);
  assert.equal(normalizeSeekMs(5000, 0), 0);
  assert.equal(normalizeSeekMs(5000, -100), 0);
  assert.equal(normalizeSeekMs(1234.4, 1234.4), 1234);
  assert.equal(normalizeSeekMs(1235, 1234.4), 1234);
});

test('resolveSeekKeyTarget handles Arrow, Home, End and leaves PageUp/PageDown/modifiers alone', () => {
  assert.equal(resolveSeekKeyTarget('ArrowLeft', 30000, 180000), 25000);
  assert.equal(resolveSeekKeyTarget('ArrowDown', 2000, 180000), 0);
  assert.equal(resolveSeekKeyTarget('ArrowRight', 30000, 180000), 35000);
  assert.equal(resolveSeekKeyTarget('ArrowUp', 178000, 180000), 180000);
  assert.equal(resolveSeekKeyTarget('Home', 30000, 180000), 0);
  assert.equal(resolveSeekKeyTarget('End', 30000, 180000), 180000);
  for (const key of ['PageUp', 'PageDown', 'Shift', 'Control', 'Alt', 'Escape', 'a']) {
    assert.equal(resolveSeekKeyTarget(key, 30000, 180000), null);
  }
});

test('createSeekDragGuard blocks trailing input and change after cancelDrag on active or invalidated drag', () => {
  const guard = createSeekDragGuard();
  guard.beginDrag('track-a');
  assert.equal(guard.canAcceptInput('track-a'), true);
  assert.equal(guard.consumeCommit('track-a'), true);
  // Non-pointer commit remains allowed when no drag is active.
  assert.equal(guard.consumeCommit('track-a'), true);

  guard.beginDrag('track-a');
  guard.cancelDrag();
  assert.equal(guard.canAcceptInput('track-a'), false);
  assert.equal(guard.consumeCommit('track-a'), false);

  guard.beginDrag('track-a');
  guard.onTrackChange('track-b');
  guard.cancelDrag();
  assert.equal(guard.canAcceptInput('track-b'), false);
  assert.equal(guard.consumeCommit('track-b'), false);
});

test('drag A -> switch to B blocks stale input and change', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.switchTrack('track-b', 0);
  h.controller.handleInput(70000);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, []);
  assert.equal(h.draft, null);
});

test('drag A -> modifier or unrelated key -> switch to B blocks stale input and change', () => {
  for (const key of ['Shift', 'Control', 'Alt', 'Escape', 'a']) {
    const h = createSeekHarness('track-a', 30000);
    h.controller.handlePointerDown();
    assert.equal(h.controller.handleKeyDown({ key }), false);
    h.switchTrack('track-b', 0);
    h.controller.handleInput(70000);
    h.controller.handleNativeChange(70000);
    assert.deepEqual(h.commits, [], `expected no commit after ${key} before track switch`);
  }
});

test('drag A -> switch to B -> Shift blocks stale input and change', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.switchTrack('track-b', 0);
  assert.equal(h.controller.handleKeyDown({ key: 'Shift' }), false);
  h.controller.handleInput(70000);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, []);
});

test('drag A -> switch to B -> valid keyboard seek -> stale pointer change preserves only keyboard seek', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.switchTrack('track-b', 30000);
  assert.equal(h.controller.handleKeyDown({ key: 'ArrowRight' }), true);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [{ trackId: 'track-b', ms: 35000 }]);
  assert.equal(h.wheelCancelled, 2);
});

test('drag A -> ArrowRight on A -> switch to B blocks stale pointer change on B', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  assert.equal(h.controller.handleKeyDown({ key: 'ArrowRight' }), true);
  h.switchTrack('track-b', 0);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [{ trackId: 'track-a', ms: 35000 }]);
});

test('drag A -> switch to B -> pointercancel -> trailing change is blocked', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.switchTrack('track-b', 0);
  h.controller.handlePointerCancel();
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, []);
});

test('drag A -> pointercancel on A -> trailing change is blocked', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.controller.handlePointerCancel();
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, []);
});

test('drag A -> switch to B -> fresh pointerdown on B commits normally', () => {
  const h = createSeekHarness('track-a', 30000);
  h.controller.handlePointerDown();
  h.switchTrack('track-b', 0);
  h.controller.handlePointerDown();
  h.controller.handleInput(70000);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [{ trackId: 'track-b', ms: 70000 }]);
});

test('ordinary End seeks to track end and unbound PageUp/PageDown cancel wheel without hijacking native step', () => {
  const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  assert.equal(h.dispatchKey({ key: 'End', code: 'End' }), true);
  assert.deepEqual(h.commits, [{ trackId: 'track-a', ms: 119999 }]);
  assert.deepEqual(h.dispatchedShortcuts, []);

  for (const key of ['PageUp', 'PageDown']) {
    const ph = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
    ph.controller.handlePointerDown();
    ph.switchTrack('track-b', 30000);
    assert.equal(ph.dispatchKey({ key, code: key }), false);
    ph.controller.handleNativeChange(70000);
    assert.deepEqual(ph.commits, []);
    assert.equal(ph.wheelCancelled, 2);
  }
});

test('bound app shortcuts using End, Home, and PageDown are not preempted by SeekBar', () => {
  const shortcuts = emptyShortcuts();
  shortcuts.bindings.playPause = { key: 35, modifiers: 2 }; // Ctrl + End
  shortcuts.bindings.previous = { key: 36, modifiers: 2 };  // Ctrl + Home
  shortcuts.bindings.next = { key: 34, modifiers: 1 };      // Alt + PageDown

  const cases: Array<[SeekKeyEvent, ShortcutAction]> = [
    [{ key: 'End', code: 'End', ctrlKey: true }, 'playPause'],
    [{ key: 'Home', code: 'Home', ctrlKey: true }, 'previous'],
    [{ key: 'PageDown', code: 'PageDown', altKey: true }, 'next'],
  ];

  for (const [event, expectedAction] of cases) {
    const h = createSeekHarness('track-a', 30000, 119999, shortcuts);
    assert.equal(h.dispatchKey(event), false);
    assert.deepEqual(h.commits, []);
    assert.deepEqual(h.dispatchedShortcuts, [expectedAction]);
  }
});

test('unmodified End bound to an app shortcut defers to app shortcut via isAppShortcut', () => {
  const shortcuts = emptyShortcuts();
  shortcuts.bindings.playPause = { key: 35, modifiers: 0 }; // unmodified End
  const h = createSeekHarness('track-a', 30000, 119999, shortcuts);
  assert.equal(h.dispatchKey({ key: 'End', code: 'End' }), false);
  assert.deepEqual(h.commits, []);
  assert.deepEqual(h.dispatchedShortcuts, ['playPause']);
});

test('modifier shortcut during cross-track drag does not clear stale pointer protection', () => {
  const shortcuts = emptyShortcuts();
  shortcuts.bindings.playPause = { key: 35, modifiers: 2 }; // Ctrl + End
  const h = createSeekHarness('track-a', 30000, 119999, shortcuts);
  h.controller.handlePointerDown();
  assert.equal(h.dispatchKey({ key: 'End', code: 'End', ctrlKey: true }), false);
  assert.equal(h.lastDefaultPrevented, true);
  assert.equal(h.switchTrack('track-b', 0), true);
  h.controller.handleInput(70000);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, []);
  assert.deepEqual(h.dispatchedShortcuts, ['playPause']);
});

test('normal PageUp and PageDown commit native input and change while cancelling wheel', () => {
  for (const [key, nextMs] of [['PageUp', 42000], ['PageDown', 18000]] as const) {
    const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
    assert.equal(h.dispatchKey({ key, code: key }), false);
    assert.equal(h.lastDefaultPrevented, false);
    h.controller.handleInput(nextMs);
    h.controller.handleNativeChange(nextMs);
    assert.deepEqual(h.commits, [{ trackId: 'track-a', ms: nextMs }]);
    assert.equal(h.wheelCancelled, 1);
  }
});

test('pointercancel without trailing change allows subsequent PageUp commit and reports active cancel', () => {
  const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  assert.equal(h.controller.handlePointerCancel(), false);
  h.controller.handlePointerDown();
  assert.equal(h.controller.handlePointerCancel(), true);
  assert.equal(h.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  assert.equal(h.lastDefaultPrevented, false);
  h.controller.handleInput(42000);
  h.controller.handleNativeChange(42000);
  assert.deepEqual(h.commits, [{ trackId: 'track-a', ms: 42000 }]);
});

test('drag A -> switch to B -> PageUp commits B keyboard value and still blocks stale A pointer change', () => {
  const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  assert.equal(h.switchTrack('track-a', 30000), false);
  h.controller.handlePointerDown();
  assert.equal(h.switchTrack('track-b', 30000), true);
  assert.equal(h.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  assert.equal(h.lastDefaultPrevented, false);
  h.controller.handleInput(42000);
  h.controller.handleNativeChange(42000);
  // Stale Track A pointer change arrives after the valid keyboard commit on Track B.
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [{ trackId: 'track-b', ms: 42000 }]);
});

test('drag A -> switch to B -> PageUp then fresh pointerdown on B commits normally', () => {
  const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  h.controller.handlePointerDown();
  assert.equal(h.switchTrack('track-b', 30000), true);
  assert.equal(h.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  h.controller.handleInput(42000);
  h.controller.handleNativeChange(42000);
  h.controller.handlePointerDown();
  h.controller.handleInput(70000);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [
    { trackId: 'track-b', ms: 42000 },
    { trackId: 'track-b', ms: 70000 },
  ]);
});

test('drag A -> switch to B -> PageUp at boundary or without input still blocks stale A pointer change', () => {
  const boundary = createSeekHarness('track-a', 119999, 119999, emptyShortcuts());
  boundary.controller.handlePointerDown();
  assert.equal(boundary.switchTrack('track-b', 119999), true);
  assert.equal(boundary.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  boundary.controller.handleNativeChange(70000);
  assert.deepEqual(boundary.commits, []);

  const noInput = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  noInput.controller.handlePointerDown();
  assert.equal(noInput.switchTrack('track-b', 30000), true);
  assert.equal(noInput.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  noInput.controller.handleNativeChange(70000);
  assert.deepEqual(noInput.commits, []);
});

test('drag A -> PageUp on A -> switch to B still blocks stale A pointer change', () => {
  const h = createSeekHarness('track-a', 30000, 119999, emptyShortcuts());
  h.controller.handlePointerDown();
  assert.equal(h.dispatchKey({ key: 'PageUp', code: 'PageUp' }), false);
  h.controller.handleInput(42000);
  h.controller.handleNativeChange(42000);
  assert.equal(h.switchTrack('track-b', 0), true);
  h.controller.handleNativeChange(70000);
  assert.deepEqual(h.commits, [{ trackId: 'track-a', ms: 42000 }]);
});

test('bound unmodified End prevents native default on both initial and repeat keydown without re-executing', () => {
  const shortcuts = emptyShortcuts();
  shortcuts.bindings.playPause = { key: 35, modifiers: 0 }; // unmodified End
  const h = createSeekHarness('track-a', 30000, 119999, shortcuts);
  assert.equal(h.dispatchKey({ key: 'End', code: 'End', repeat: false }), false);
  assert.equal(h.lastDefaultPrevented, true);
  assert.deepEqual(h.dispatchedShortcuts, ['playPause']);
  assert.deepEqual(h.commits, []);

  assert.equal(h.dispatchKey({ key: 'End', code: 'End', repeat: true }), false);
  assert.equal(h.lastDefaultPrevented, true);
  assert.deepEqual(h.dispatchedShortcuts, ['playPause']);
  assert.deepEqual(h.commits, []);
});
