import type { LyricsBackground } from './lyricsBackground.ts';

export const lowPowerModeKey = 'musxi-low-power-mode';

export interface LowPowerVisualPreferences {
  liquidGlass: boolean;
  ambientBackground: boolean;
  lyricsBackground: LyricsBackground;
  dynamicWallpaperEnabled: boolean;
  systemReducedMotion: boolean;
}

export interface EffectiveVisualEffects {
  liquidGlass: boolean;
  ambientAurora: boolean;
  lyricsCoverBlur: boolean;
  lyricsAurora: boolean;
  lyricsSolidDarkFallback: boolean;
  dynamicWallpaperActive: boolean;
  reducedMotion: boolean;
}

export function readLowPowerMode(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): boolean {
  try {
    const value = storage?.getItem(lowPowerModeKey);
    return value === 'on' || value === 'true';
  } catch {
    return false;
  }
}

export function writeLowPowerMode(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  enabled: boolean,
): void {
  try {
    storage?.setItem(lowPowerModeKey, enabled ? 'on' : 'off');
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}

/**
 * Sets or removes the unified `data-low-power="true"` hook on `documentElement`.
 * Future word-by-word lyrics can read this attribute to fall back to line highlight.
 */
export function applyLowPowerToDocument(
  doc: Document | null | undefined,
  enabled: boolean,
): void {
  const root = doc?.documentElement;
  if (!root) return;
  if (enabled) {
    root.dataset.lowPower = 'true';
  } else {
    delete root.dataset.lowPower;
  }
}

export function resolveEffectiveVisualEffects(
  lowPowerMode: boolean,
  prefs: LowPowerVisualPreferences,
): EffectiveVisualEffects {
  const lyricsDarkBackdrop =
    prefs.lyricsBackground === 'cover' || prefs.lyricsBackground === 'aurora';
  return {
    liquidGlass: !lowPowerMode && prefs.liquidGlass,
    ambientAurora: !lowPowerMode && prefs.ambientBackground,
    lyricsCoverBlur: !lowPowerMode && prefs.lyricsBackground === 'cover',
    lyricsAurora: !lowPowerMode && prefs.lyricsBackground === 'aurora',
    lyricsSolidDarkFallback: lowPowerMode && lyricsDarkBackdrop,
    dynamicWallpaperActive: !lowPowerMode && prefs.dynamicWallpaperEnabled,
    reducedMotion: lowPowerMode || prefs.systemReducedMotion,
  };
}
