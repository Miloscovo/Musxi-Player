import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  handleShortcutKeyDown,
  isTextEditingElement,
  shouldPassThroughRecordingKey,
  type ShortcutDispatchEvent,
} from '../src/composables/useShortcuts.ts';
import { emptyShortcuts, type ShortcutAction } from '../src/native/shortcuts.ts';

function mockElement(spec: { tagName: string; type?: string; contentEditable?: string; role?: string }): Element {
  const attrs = new Map<string, string>();
  if (spec.type !== undefined) attrs.set('type', spec.type);
  if (spec.contentEditable !== undefined) attrs.set('contenteditable', spec.contentEditable);
  if (spec.role !== undefined) attrs.set('role', spec.role);
  return {
    tagName: spec.tagName.toUpperCase(),
    getAttribute: (name: string) => attrs.get(name.toLowerCase()) ?? null,
    parentElement: null,
  } as unknown as Element;
}

function mockDispatchElement(spec: { tagName: string; type?: string; contentEditable?: string; role?: string }): Element {
  const base = mockElement(spec);
  return {
    ...base,
    closest: (selector: string) => {
      const tag = spec.tagName.toUpperCase();
      const role = (spec.role ?? '').toLowerCase();
      if (selector === '[role=dialog]') return role === 'dialog' ? {} : null;
      if (selector === 'button, [role=menuitem]') return (tag === 'BUTTON' || role === 'menuitem') ? {} : null;
      return isTextEditingElement(base) ? {} : null;
    },
  } as unknown as Element;
}

test('isTextEditingElement matches text inputs and editable roles while allowing buttons and ranges', () => {
  assert.equal(isTextEditingElement(null), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'text' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'search' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'textarea' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'select' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', contentEditable: 'true' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'textbox' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'combobox' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'searchbox' })), true);

  assert.equal(isTextEditingElement(mockElement({ tagName: 'button' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'button' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'submit' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'reset' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'checkbox' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'radio' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'input', type: 'range' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'button', role: 'switch' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'dialog' })), false);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'menuitem' })), false);
});

test('shouldPassThroughRecordingKey allows unmodified Tab and Shift+Tab while intercepting other keys', () => {
  assert.equal(shouldPassThroughRecordingKey({ key: 'Tab', ctrlKey: false, altKey: false, metaKey: false }), true);
  assert.equal(shouldPassThroughRecordingKey({ key: 'Tab', ctrlKey: false, altKey: false, metaKey: false, shiftKey: true } as KeyboardEvent), true);

  assert.equal(shouldPassThroughRecordingKey({ key: 'Tab', ctrlKey: true, altKey: false, metaKey: false }), false);
  assert.equal(shouldPassThroughRecordingKey({ key: 'Tab', ctrlKey: false, altKey: true, metaKey: false }), false);
  assert.equal(shouldPassThroughRecordingKey({ key: 'Tab', ctrlKey: false, altKey: false, metaKey: true }), false);
  assert.equal(shouldPassThroughRecordingKey({ key: 'k', ctrlKey: false, altKey: false, metaKey: false }), false);
  assert.equal(shouldPassThroughRecordingKey({ key: 'Escape', ctrlKey: false, altKey: false, metaKey: false }), false);
  assert.equal(shouldPassThroughRecordingKey({ key: ' ', ctrlKey: false, altKey: false, metaKey: false }), false);
});

test('isTextEditingElement also catches Popover Select listbox/option and bare contenteditable', () => {
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', role: 'listbox' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'button', role: 'option' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', contentEditable: '' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', contentEditable: 'plaintext-only' })), true);
  assert.equal(isTextEditingElement(mockElement({ tagName: 'div', contentEditable: 'false' })), false);
});

function createKeyEvent(
  overrides: Partial<ShortcutDispatchEvent>,
  target: Element,
): ShortcutDispatchEvent {
  const event: ShortcutDispatchEvent = {
    code: 'End',
    key: 'End',
    ctrlKey: false,
    altKey: false,
    shiftKey: false,
    metaKey: false,
    isComposing: false,
    defaultPrevented: false,
    repeat: false,
    target,
    preventDefault() {
      event.defaultPrevented = true;
    },
    ...overrides,
  };
  return event;
}

test('handleShortcutKeyDown prevents default on repeat without re-executing while keeping guards intact', () => {
  const state = emptyShortcuts();
  state.bindings.playPause = { key: 35, modifiers: 0 }; // End
  state.bindings.next = { key: 13, modifiers: 0 };      // Enter

  const run = (event: ShortcutDispatchEvent, nextState = state) => {
    const executed: ShortcutAction[] = [];
    const result = handleShortcutKeyDown(event, {
      loaded: true,
      recording: null,
      busy: false,
      state: nextState,
      overlayEnabled: false,
      onExecute: action => { executed.push(action); },
    });
    return { result, executed, defaultPrevented: event.defaultPrevented };
  };

  // Text input repeat: not prevented, not executed.
  const textRes = run(createKeyEvent({ repeat: true }, mockDispatchElement({ tagName: 'input', type: 'text' })));
  assert.equal(textRes.defaultPrevented, false);
  assert.deepEqual(textRes.executed, []);

  // Dialog repeat: not prevented, not executed.
  const dialogRes = run(createKeyEvent({ repeat: true }, mockDispatchElement({ tagName: 'div', role: 'dialog' })));
  assert.equal(dialogRes.defaultPrevented, false);
  assert.deepEqual(dialogRes.executed, []);

  // Button Enter repeat: not prevented, not executed.
  const buttonRes = run(createKeyEvent({ key: 'Enter', code: 'Enter', repeat: true }, mockDispatchElement({ tagName: 'button' })));
  assert.equal(buttonRes.defaultPrevented, false);
  assert.deepEqual(buttonRes.executed, []);

  // Unbound key repeat on range: not prevented, not executed.
  const unboundRes = run(createKeyEvent({ key: 'PageUp', code: 'PageUp', repeat: true }, mockDispatchElement({ tagName: 'input', type: 'range' })));
  assert.equal(unboundRes.defaultPrevented, false);
  assert.deepEqual(unboundRes.executed, []);

  // Global shortcut repeat on range: prevented, not executed.
  const globalState = { ...state, global: true };
  const globalFirst = run(createKeyEvent({ repeat: false }, mockDispatchElement({ tagName: 'input', type: 'range' })), globalState);
  assert.equal(globalFirst.defaultPrevented, true);
  assert.deepEqual(globalFirst.executed, []);

  const globalRepeat = run(createKeyEvent({ repeat: true }, mockDispatchElement({ tagName: 'input', type: 'range' })), globalState);
  assert.equal(globalRepeat.defaultPrevented, true);
  assert.deepEqual(globalRepeat.executed, []);
});
