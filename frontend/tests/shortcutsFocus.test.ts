import { test } from 'node:test';
import assert from 'node:assert/strict';
import { isTextEditingElement, shouldPassThroughRecordingKey } from '../src/composables/useShortcuts.ts';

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
