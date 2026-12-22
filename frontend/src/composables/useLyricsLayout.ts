import { useCallback, useEffect, useState } from 'react';
import {
  lyricsLayoutKey,
  readLyricsLayout,
  writeLyricsLayout,
  type LyricsLayout,
} from './lyricsLayout';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function useLyricsLayout(): [LyricsLayout, (value: LyricsLayout) => void] {
  const [value, setValue] = useState<LyricsLayout>(() =>
    readLyricsLayout(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (detail === 'split' || detail === 'centered') {
        setValue(detail);
        return;
      }
      setValue(readLyricsLayout(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === lyricsLayoutKey) {
        setValue(readLyricsLayout(getLocalStorage()));
      }
    };
    window.addEventListener(lyricsLayoutKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(lyricsLayoutKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: LyricsLayout) => {
    writeLyricsLayout(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<LyricsLayout>(lyricsLayoutKey, { detail: next }));
  }, []);

  return [value, update];
}
