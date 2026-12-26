import { useCallback, useEffect, useState } from 'react';
import {
  lowPowerModeKey,
  readLowPowerMode,
  writeLowPowerMode,
} from './lowPowerMode';

function getLocalStorage(): Storage | null {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function useLowPowerMode(): [boolean, (enabled: boolean) => void] {
  const [value, setValue] = useState<boolean>(() =>
    readLowPowerMode(getLocalStorage()),
  );

  useEffect(() => {
    const syncLocal = (event: Event) => {
      const detail = (event as CustomEvent<unknown>).detail;
      if (typeof detail === 'boolean') {
        setValue(detail);
        return;
      }
      setValue(readLowPowerMode(getLocalStorage()));
    };
    const syncStorage = (event: StorageEvent) => {
      if (!event.key || event.key === lowPowerModeKey) {
        setValue(readLowPowerMode(getLocalStorage()));
      }
    };
    window.addEventListener(lowPowerModeKey, syncLocal);
    window.addEventListener('storage', syncStorage);
    return () => {
      window.removeEventListener(lowPowerModeKey, syncLocal);
      window.removeEventListener('storage', syncStorage);
    };
  }, []);

  const update = useCallback((next: boolean) => {
    writeLowPowerMode(getLocalStorage(), next);
    setValue(next);
    window.dispatchEvent(new CustomEvent<boolean>(lowPowerModeKey, { detail: next }));
  }, []);

  return [value, update];
}
