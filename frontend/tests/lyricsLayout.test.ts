import assert from 'node:assert/strict';
import test from 'node:test';
import {
  LYRICS_CENTERED_FALLBACK_BREAKPOINT,
  lyricsLayoutKey,
  readLyricsLayout,
  resolveEffectiveLyricsLayout,
  writeLyricsLayout,
} from '../src/composables/lyricsLayout.ts';

test('lyricsLayout defaults to split, persists valid choices, and tolerates throwing storage', () => {
  for (const value of [null, '', 'invalid', 'split']) {
    assert.equal(readLyricsLayout({ getItem: () => value }), 'split');
  }
  assert.equal(
    readLyricsLayout({ getItem: key => (key === lyricsLayoutKey ? 'centered' : null) }),
    'centered',
  );

  const map = new Map<string, string>();
  const storage = {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
  writeLyricsLayout(storage, 'centered');
  assert.equal(map.get(lyricsLayoutKey), 'centered');
  assert.equal(readLyricsLayout(storage), 'centered');

  const throwing = {
    getItem: () => {
      throw new Error('blocked');
    },
    setItem: () => {
      throw new Error('blocked');
    },
  };
  assert.equal(readLyricsLayout(throwing), 'split');
  assert.doesNotThrow(() => writeLyricsLayout(throwing, 'centered'));
});

test('resolveEffectiveLyricsLayout falls back to centered on narrow screens or hidden cover', () => {
  assert.equal(LYRICS_CENTERED_FALLBACK_BREAKPOINT, 860);
  assert.equal(
    resolveEffectiveLyricsLayout('split', { viewportWidth: 1280, playerStyle: 'vinyl' }),
    'split',
  );
  assert.equal(
    resolveEffectiveLyricsLayout('split', { viewportWidth: 860, playerStyle: 'square' }),
    'split',
  );
  assert.equal(
    resolveEffectiveLyricsLayout('centered', { viewportWidth: 1280, playerStyle: 'vinyl' }),
    'centered',
  );
  assert.equal(
    resolveEffectiveLyricsLayout('split', { viewportWidth: 859, playerStyle: 'vinyl' }),
    'centered',
  );
  assert.equal(
    resolveEffectiveLyricsLayout('split', { viewportWidth: 1280, playerStyle: 'none' }),
    'centered',
  );
});
