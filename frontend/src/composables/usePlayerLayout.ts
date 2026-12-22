import { useCallback, useEffect, useState } from 'react';
import {
  playerLayoutKey,
  readPlayerLayout,
  writePlayerLayout,
  type PlayerLayout,
} from './playerLayout';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function usePlayerLayout(): [PlayerLayout, (value: PlayerLayout) => void] {
  const [value, setValue] = useState<PlayerLayout>(() =>
    readPlayerLayout(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (detail === 'floating' || detail === 'topbar') {
        setValue(detail);
        return;
      }
      setValue(readPlayerLayout(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === playerLayoutKey) {
        setValue(readPlayerLayout(getLocalStorage()));
      }
    };
    window.addEventListener(playerLayoutKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(playerLayoutKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: PlayerLayout) => {
    writePlayerLayout(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<PlayerLayout>(playerLayoutKey, { detail: next }));
  }, []);

  return [value, update];
}
