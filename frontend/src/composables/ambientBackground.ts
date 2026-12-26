export const ambientBackgroundKey = 'musxi-ambient-background';

export function readAmbientBackground(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): boolean {
  try {
    const value = storage?.getItem(ambientBackgroundKey);
    return value === 'on' || value === 'true';
  } catch {
    return false;
  }
}

export function writeAmbientBackground(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  enabled: boolean,
): void {
  try {
    storage?.setItem(ambientBackgroundKey, enabled ? 'on' : 'off');
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}
