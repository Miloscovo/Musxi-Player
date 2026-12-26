import assert from 'node:assert/strict';
import test from 'node:test';
import {
  ambientBackgroundKey,
  readAmbientBackground,
  writeAmbientBackground,
} from '../src/composables/ambientBackground.ts';
import {
  readVisualSettings,
  writeVisualSettings,
} from '../src/composables/appearancePreview.ts';
import {
  applyLowPowerToDocument,
  lowPowerModeKey,
  readLowPowerMode,
  resolveEffectiveVisualEffects,
  writeLowPowerMode,
} from '../src/composables/lowPowerMode.ts';
import {
  lyricsBackgroundKey,
  readLyricsBackground,
  writeLyricsBackground,
} from '../src/composables/lyricsBackground.ts';

function createMemoryStorage() {
  const map = new Map<string, string>();
  return {
    map,
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
}

test('lowPowerMode defaults to false and accepts only on/true', () => {
  for (const value of [null, '', 'off', 'false', '0', '1', 'yes', 'disabled']) {
    assert.equal(readLowPowerMode({ getItem: () => value }), false);
  }
  for (const value of ['on', 'true']) {
    assert.equal(
      readLowPowerMode({ getItem: key => (key === lowPowerModeKey ? value : null) }),
      true,
    );
  }
  assert.equal(readLowPowerMode(null), false);
  assert.equal(readLowPowerMode(undefined), false);
});

test('lowPowerMode round-trips through storage and tolerates throwing storage', () => {
  const storage = createMemoryStorage();
  assert.equal(readLowPowerMode(storage), false);

  writeLowPowerMode(storage, true);
  assert.equal(storage.map.get(lowPowerModeKey), 'on');
  assert.equal(readLowPowerMode(storage), true);

  writeLowPowerMode(storage, false);
  assert.equal(storage.map.get(lowPowerModeKey), 'off');
  assert.equal(readLowPowerMode(storage), false);

  const throwing = {
    getItem() {
      throw new Error('blocked');
    },
    setItem() {
      throw new Error('blocked');
    },
  };
  assert.equal(readLowPowerMode(throwing), false);
  assert.doesNotThrow(() => writeLowPowerMode(throwing, true));
  assert.doesNotThrow(() => writeLowPowerMode(null, true));
});

test('applyLowPowerToDocument sets and removes data-low-power hook cleanly', () => {
  const dataset: Record<string, string> = {};
  const doc = { documentElement: { dataset } } as unknown as Document;

  applyLowPowerToDocument(doc, true);
  assert.equal(dataset.lowPower, 'true');

  applyLowPowerToDocument(doc, false);
  assert.equal('lowPower' in dataset, false);

  assert.doesNotThrow(() => applyLowPowerToDocument(null, true));
  assert.doesNotThrow(() => applyLowPowerToDocument(undefined, false));
});

test('lowPowerMode non-destructively overrides effective effects and restores all saved preferences', () => {
  const storage = createMemoryStorage();
  const originalVisual = {
    appearance: { mode: 'dark' as const, tone: 'pink' as const, transparent: true },
    transparency: 72,
    wallpaperEnabled: true,
    playerTransparent: true,
    liquidGlass: true,
  };
  writeVisualSettings(storage, originalVisual, true);
  writeAmbientBackground(storage, true);
  writeLyricsBackground(storage, 'aurora');

  const snapshotBefore = new Map(storage.map);

  // Enable low-power mode: only musxi-low-power-mode changes.
  writeLowPowerMode(storage, true);
  for (const [key, value] of snapshotBefore.entries()) {
    assert.equal(storage.map.get(key), value, `saved preference ${key} must not change`);
  }
  assert.deepEqual(readVisualSettings(storage), originalVisual);
  assert.equal(readAmbientBackground(storage), true);
  assert.equal(readLyricsBackground(storage), 'aurora');

  const onEffects = resolveEffectiveVisualEffects(readLowPowerMode(storage), {
    liquidGlass: readVisualSettings(storage).liquidGlass,
    ambientBackground: readAmbientBackground(storage),
    lyricsBackground: readLyricsBackground(storage),
    dynamicWallpaperEnabled: true,
    systemReducedMotion: false,
  });
  assert.deepEqual(onEffects, {
    liquidGlass: false,
    ambientAurora: false,
    lyricsCoverBlur: false,
    lyricsAurora: false,
    lyricsSolidDarkFallback: true,
    dynamicWallpaperActive: false,
    reducedMotion: true,
  });

  // Disable low-power mode: every effective effect returns to original preferences.
  writeLowPowerMode(storage, false);
  const offEffects = resolveEffectiveVisualEffects(readLowPowerMode(storage), {
    liquidGlass: readVisualSettings(storage).liquidGlass,
    ambientBackground: readAmbientBackground(storage),
    lyricsBackground: readLyricsBackground(storage),
    dynamicWallpaperEnabled: true,
    systemReducedMotion: false,
  });
  assert.deepEqual(offEffects, {
    liquidGlass: true,
    ambientAurora: true,
    lyricsCoverBlur: false,
    lyricsAurora: true,
    lyricsSolidDarkFallback: false,
    dynamicWallpaperActive: true,
    reducedMotion: false,
  });
  assert.equal(storage.map.get(ambientBackgroundKey), 'on');
  assert.equal(storage.map.get(lyricsBackgroundKey), 'aurora');
});

test('resolveEffectiveVisualEffects maps cover and main lyrics backgrounds correctly', () => {
  assert.deepEqual(
    resolveEffectiveVisualEffects(true, {
      liquidGlass: true,
      ambientBackground: false,
      lyricsBackground: 'cover',
      dynamicWallpaperEnabled: false,
      systemReducedMotion: false,
    }),
    {
      liquidGlass: false,
      ambientAurora: false,
      lyricsCoverBlur: false,
      lyricsAurora: false,
      lyricsSolidDarkFallback: true,
      dynamicWallpaperActive: false,
      reducedMotion: true,
    },
  );
  assert.deepEqual(
    resolveEffectiveVisualEffects(false, {
      liquidGlass: false,
      ambientBackground: false,
      lyricsBackground: 'cover',
      dynamicWallpaperEnabled: false,
      systemReducedMotion: true,
    }),
    {
      liquidGlass: false,
      ambientAurora: false,
      lyricsCoverBlur: true,
      lyricsAurora: false,
      lyricsSolidDarkFallback: false,
      dynamicWallpaperActive: false,
      reducedMotion: true,
    },
  );
  assert.equal(
    resolveEffectiveVisualEffects(true, {
      liquidGlass: false,
      ambientBackground: true,
      lyricsBackground: 'main',
      dynamicWallpaperEnabled: false,
      systemReducedMotion: false,
    }).lyricsSolidDarkFallback,
    false,
  );
});
