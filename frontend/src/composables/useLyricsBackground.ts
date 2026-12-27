import { useCallback, useEffect, useState } from 'react';
import {
  lyricsBackgroundKey,
  readLyricsBackground,
  writeLyricsBackground,
  type LyricsBackground,
} from './lyricsBackground';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function useLyricsBackground(): [LyricsBackground, (value: LyricsBackground) => void] {
  const [value, setValue] = useState<LyricsBackground>(() =>
    readLyricsBackground(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (detail === 'main' || detail === 'cover' || detail === 'aurora') {
        setValue(detail);
        return;
      }
      setValue(readLyricsBackground(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === lyricsBackgroundKey) {
        setValue(readLyricsBackground(getLocalStorage()));
      }
    };
    window.addEventListener(lyricsBackgroundKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(lyricsBackgroundKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: LyricsBackground) => {
    writeLyricsBackground(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<LyricsBackground>(lyricsBackgroundKey, { detail: next }));
  }, []);

  return [value, update];
}
