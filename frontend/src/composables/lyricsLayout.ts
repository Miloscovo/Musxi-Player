import type { PlayerStyle } from './playerStyle.ts';

export const lyricsLayoutKey = 'musxi-lyrics-layout';
export type LyricsLayout = 'split' | 'centered';

export const LYRICS_CENTERED_FALLBACK_BREAKPOINT = 860;

export function readLyricsLayout(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): LyricsLayout {
  try {
    const value = storage?.getItem(lyricsLayoutKey);
    return value === 'centered' ? 'centered' : 'split';
  } catch {
    return 'split';
  }
}

export function writeLyricsLayout(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  value: LyricsLayout,
): void {
  try {
    storage?.setItem(lyricsLayoutKey, value);
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}

export function resolveEffectiveLyricsLayout(
  preference: LyricsLayout,
  context: { viewportWidth: number; playerStyle: PlayerStyle },
): LyricsLayout {
  if (context.playerStyle === 'none') return 'centered';
  if (context.viewportWidth <= LYRICS_CENTERED_FALLBACK_BREAKPOINT) return 'centered';
  return preference;
}
