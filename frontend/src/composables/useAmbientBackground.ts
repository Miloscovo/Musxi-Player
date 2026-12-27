import { useCallback, useEffect, useState } from 'react';
import {
  ambientBackgroundKey,
  readAmbientBackground,
  writeAmbientBackground,
} from './ambientBackground';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function useAmbientBackground(): [boolean, (enabled: boolean) => void] {
  const [value, setValue] = useState<boolean>(() =>
    readAmbientBackground(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (typeof detail === 'boolean') {
        setValue(detail);
        return;
      }
      setValue(readAmbientBackground(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === ambientBackgroundKey) {
        setValue(readAmbientBackground(getLocalStorage()));
      }
    };
    window.addEventListener(ambientBackgroundKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(ambientBackgroundKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: boolean) => {
    writeAmbientBackground(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<boolean>(ambientBackgroundKey, { detail: next }));
  }, []);

  return [value, update];
}
