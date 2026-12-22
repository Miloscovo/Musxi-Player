import assert from 'node:assert/strict';
import test from 'node:test';
import {
  playerLayoutKey,
  readPlayerLayout,
  resolveEffectivePlayerLayout,
  writePlayerLayout,
} from '../src/composables/playerLayout.ts';

test('playerLayout defaults to floating, persists valid values, and tolerates throwing storage', () => {
  for (const value of [null, '', 'invalid', 'floating']) {
    assert.equal(readPlayerLayout({ getItem: () => value }), 'floating');
  }
  assert.equal(
    readPlayerLayout({ getItem: key => (key === playerLayoutKey ? 'topbar' : null) }),
    'topbar',
  );

  const map = new Map<string, string>();
  const storage = {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
  writePlayerLayout(storage, 'topbar');
  assert.equal(map.get(playerLayoutKey), 'topbar');
  assert.equal(readPlayerLayout(storage), 'topbar');

  const throwing = {
    getItem: () => {
      throw new Error('blocked');
    },
    setItem: () => {
      throw new Error('blocked');
    },
  };
  assert.equal(readPlayerLayout(throwing), 'floating');
  assert.doesNotThrow(() => writePlayerLayout(throwing, 'topbar'));
});

test('resolveEffectivePlayerLayout forces floating during compact or fullscreen lyrics mode', () => {
  assert.equal(resolveEffectivePlayerLayout('topbar', { compact: false, lyricsOpen: false }), 'topbar');
  assert.equal(resolveEffectivePlayerLayout('floating', { compact: false, lyricsOpen: false }), 'floating');
  assert.equal(resolveEffectivePlayerLayout('topbar', { compact: true, lyricsOpen: false }), 'floating');
  assert.equal(resolveEffectivePlayerLayout('topbar', { compact: false, lyricsOpen: true }), 'floating');
  assert.equal(resolveEffectivePlayerLayout('topbar', { compact: true, lyricsOpen: true }), 'floating');
});
