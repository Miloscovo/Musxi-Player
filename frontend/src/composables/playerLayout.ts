export const playerLayoutKey = 'musxi-player-layout';

export type PlayerLayout = 'floating' | 'topbar';

export function readPlayerLayout(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): PlayerLayout {
  try {
    const value = storage?.getItem(playerLayoutKey);
    return value === 'topbar' ? 'topbar' : 'floating';
  } catch {
    return 'floating';
  }
}

export function writePlayerLayout(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  value: PlayerLayout,
): void {
  try {
    storage?.setItem(playerLayoutKey, value);
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}

export function resolveEffectivePlayerLayout(
  preference: PlayerLayout,
  context: { compact: boolean; lyricsOpen: boolean },
): PlayerLayout {
  if (context.compact || context.lyricsOpen) {
    return 'floating';
  }
  return preference;
}
