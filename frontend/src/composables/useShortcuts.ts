import { useCallback, useEffect, useRef, useState } from 'react';
import { native } from '../native/client.ts';
import { emptyShortcuts, shortcutActions, type ShortcutAction, type ShortcutSettings } from '../native/shortcuts.ts';
import { recordedKey, sameBinding } from './shortcutKeys.ts';
import { useKeyboardNavigationMode } from './useKeyboardNavigationMode.ts';

export const TEXT_EDITING_SELECTOR =
  'input:not([type=button]):not([type=submit]):not([type=reset]):not([type=checkbox]):not([type=radio]):not([type=range]), textarea, select, [contenteditable=""], [contenteditable="true"], [contenteditable="plaintext-only"], [role="textbox"], [role="combobox"], [role="searchbox"], [role="listbox"], [role="option"]';

const NON_TEXT_INPUT_TYPES = new Set(['button', 'submit', 'reset', 'checkbox', 'radio', 'range']);
const TEXT_EDITING_ROLES = new Set(['textbox', 'combobox', 'searchbox', 'listbox', 'option']);

export function isTextEditingElement(element: Element | null): boolean {
  if (!element) return false;
  if (typeof element.closest === 'function') {
    return !!element.closest(TEXT_EDITING_SELECTOR);
  }
  let cur: Element | null = element;
  while (cur) {
    const tag = cur.tagName?.toUpperCase() ?? '';
    if (tag === 'TEXTAREA' || tag === 'SELECT') return true;
    if (tag === 'INPUT') {
      const inputType = (cur.getAttribute?.('type') ?? 'text').toLowerCase();
      if (!NON_TEXT_INPUT_TYPES.has(inputType)) return true;
    }
    const editable = cur.getAttribute?.('contenteditable');
    if (editable === '' || editable === 'true' || editable === 'plaintext-only') return true;
    const role = (cur.getAttribute?.('role') ?? '').toLowerCase();
    if (TEXT_EDITING_ROLES.has(role)) return true;
    cur = cur.parentElement ?? null;
  }
  return false;
}

export function shouldPassThroughRecordingKey(
  event: Pick<KeyboardEvent, 'key' | 'ctrlKey' | 'altKey' | 'metaKey'>,
): boolean {
  return event.key === 'Tab' && !event.ctrlKey && !event.altKey && !event.metaKey;
}

function editingControl() { return document.hasFocus() && isTextEditingElement(document.activeElement); }
export function useShortcuts(overlayEnabled = false) {
  useKeyboardNavigationMode();
  const [state, setState] = useState(emptyShortcuts);
  const [loaded, setLoaded] = useState(false);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  const [recording, setRecording] = useState<ShortcutAction | null>(null);
  const [ready, setReady] = useState(false);
  const locked = useRef(false);
  const mounted = useRef(true);
  const suspendSeq = useRef(0);
  const recordRef = useRef(recording); recordRef.current = recording;
  const overlayEnabledRef = useRef(overlayEnabled); overlayEnabledRef.current = overlayEnabled;
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);
  const fail = (e: unknown) => { if (mounted.current) setError(e instanceof Error ? e.message : '快捷键操作失败'); };
  const applySuspend = useCallback(async (suspended: boolean, editing: boolean) => {
    const seq = ++suspendSeq.current;
    const next = await native.shortcuts.suspend(suspended, editing);
    if (mounted.current && seq === suspendSeq.current) {
      setState(next);
    }
    return next;
  }, []);
  const execute = useCallback(async (action: ShortcutAction) => {
    if (action.startsWith('overlay') && !overlayEnabledRef.current) return;
    try { await native.shortcuts.execute(action); } catch (e) { fail(e); }
  }, []);
  useEffect(() => {
    let active = true;
    native.shortcuts.getState().then(value => { if (active) { setState(value); setLoaded(true); } }).catch(e => { if (active) fail(e); });
    return () => { active = false; };
  }, [overlayEnabled]);
  useEffect(() => {
    function sync() {
      void applySuspend(!!recordRef.current, editingControl()).catch(fail);
    }
    document.addEventListener('focusin', sync); document.addEventListener('focusout', sync);
    window.addEventListener('focus', sync); window.addEventListener('blur', sync);
    return () => {
      document.removeEventListener('focusin', sync); document.removeEventListener('focusout', sync);
      window.removeEventListener('focus', sync); window.removeEventListener('blur', sync);
      ++suspendSeq.current;
      void native.shortcuts.suspend(false, false).catch(() => { });
    };
  }, [applySuspend]);
  useEffect(() => {
    function keyboard(event: KeyboardEvent) {
      if (!loaded || recording || busy || event.defaultPrevented || event.repeat || event.isComposing) return;
      if (!(event.target instanceof Element)) return;
      const target = event.target;
      const binding = recordedKey(event);
      if (!binding || (target.closest('button, [role=menuitem]') && [13, 32].includes(binding.key))) return;
      const match = shortcutActions.find(([id]) => (overlayEnabled || !id.startsWith('overlay')) && sameBinding(binding, state.bindings[id]));
      if (!match) return;
      const overlay = match[0].startsWith('overlay');
      if (!overlay && (isTextEditingElement(target) || !!target.closest('[role=dialog]'))) return;
      document.documentElement.dataset.keyboardNavigation = 'false';
      // The native listener owns global actions even when it lets the key reach CEF.
      if (state.global && (!state.suspended || overlay) && !state.failed.includes(match[0])) { event.preventDefault(); return; }
      event.preventDefault(); void execute(match[0]);
    }
    window.addEventListener('keydown', keyboard);
    return () => window.removeEventListener('keydown', keyboard);
  }, [state, loaded, recording, busy, execute, overlayEnabled]);
  async function save(settings: ShortcutSettings) {
    if (locked.current) return false;
    locked.current = true; setBusy(true); setError('');
    try {
      const next = await native.shortcuts.setSettings(settings);
      if (mounted.current) setState(next);
      return true;
    }
    catch (e) { fail(e); try { const next = await native.shortcuts.getState(); if (mounted.current) setState(next); } catch { /* Keep last confirmed settings. */ } return false; }
    finally { locked.current = false; if (mounted.current) setBusy(false); }
  }
  async function begin(action: ShortcutAction) {
    if (locked.current || (action.startsWith('overlay') && !overlayEnabledRef.current)) return;
    setReady(false); setError(''); recordRef.current = action; setRecording(action);
    try { await applySuspend(true, false); if (mounted.current && recordRef.current === action) setReady(true); }
    catch (e) { fail(e); if (mounted.current) { recordRef.current = null; setRecording(null); } }
  }
  async function cancel() {
    recordRef.current = null; setRecording(null); setReady(false);
    try { await applySuspend(false, editingControl()); } catch (e) { fail(e); }
  }
  useEffect(() => {
    if (!overlayEnabled && recordRef.current?.startsWith('overlay')) void cancel();
  }, [overlayEnabled]);
  return { state, loaded, error, setError, busy, recording, ready, begin, cancel, save, execute };
}
export type ShortcutsController = ReturnType<typeof useShortcuts>;
