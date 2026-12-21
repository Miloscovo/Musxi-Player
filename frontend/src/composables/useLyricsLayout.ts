import { useEffect, useState } from 'react';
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
    const syncLocal = () => setValue(readLyricsLayout(getLocalStorage()));
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === lyricsLayoutKey) {
        syncLocal();
      }
    };
    window.addEventListener(lyricsLayoutKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(lyricsLayoutKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = (next: LyricsLayout) => {
    writeLyricsLayout(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new Event(lyricsLayoutKey));
  };

  return [value, update];
}
