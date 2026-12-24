export const lyricsBackgroundKey = 'musxi-lyrics-background';
export type LyricsBackground = 'main' | 'cover' | 'aurora';

export function readLyricsBackground(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): LyricsBackground {
  try {
    const value = storage?.getItem(lyricsBackgroundKey);
    return value === 'main' || value === 'cover' || value === 'aurora' ? value : 'aurora';
  } catch {
    return 'aurora';
  }
}

export function writeLyricsBackground(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  value: LyricsBackground,
): void {
  try {
    storage?.setItem(lyricsBackgroundKey, value);
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}
