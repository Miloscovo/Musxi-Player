import { useCallback, useEffect, useState } from 'react';
import {
  readWordLyrics,
  wordLyricsKey,
  writeWordLyrics,
} from './wordLyrics';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function useWordLyrics(): [boolean, (enabled: boolean) => void] {
  const [value, setValue] = useState<boolean>(() =>
    readWordLyrics(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (typeof detail === 'boolean') {
        setValue(detail);
        return;
      }
      setValue(readWordLyrics(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === wordLyricsKey) {
        setValue(readWordLyrics(getLocalStorage()));
      }
    };
    window.addEventListener(wordLyricsKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(wordLyricsKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: boolean) => {
    writeWordLyrics(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<boolean>(wordLyricsKey, { detail: next }));
  }, []);

  return [value, update];
}

/**
 * Watches the unified `data-low-power="true"` attribute on `<html>` so word-by-word
 * animations automatically degrade to line highlight both on standalone `e98ad8e`
 * and when merged with PR 3's low-power toggle.
 */
export function useDocumentLowPower(): boolean {
  const [lowPower, setLowPower] = useState<boolean>(() => {
    if (typeof document === 'undefined') return false;
    return document.documentElement.dataset.lowPower === 'true';
  });

  useEffect(() => {
    if (typeof document === 'undefined' || typeof MutationObserver === 'undefined') return;
    const root = document.documentElement;
    const sync = () => setLowPower(root.dataset.lowPower === 'true');
    sync();
    const observer = new MutationObserver(sync);
    observer.observe(root, { attributes: true, attributeFilter: ['data-low-power'] });
    return () => observer.disconnect();
  }, []);

  return lowPower;
}
