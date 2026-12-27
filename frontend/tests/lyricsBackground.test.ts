import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import {
  lyricsBackgroundKey,
  readLyricsBackground,
  writeLyricsBackground,
} from '../src/composables/lyricsBackground.ts';

test('lyrics background defaults to aurora and restores valid main, cover or aurora settings', () => {
  for (const value of [null, '', 'invalid', 'aurora'])
    assert.equal(readLyricsBackground({ getItem: () => value }), 'aurora');
  assert.equal(readLyricsBackground({ getItem: key => key === lyricsBackgroundKey ? 'main' : null }), 'main');
  assert.equal(readLyricsBackground({ getItem: key => key === lyricsBackgroundKey ? 'cover' : null }), 'cover');
  assert.equal(readLyricsBackground({ getItem: key => key === lyricsBackgroundKey ? 'aurora' : null }), 'aurora');

  const map = new Map<string, string>();
  const storage = {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
  writeLyricsBackground(storage, 'main');
  assert.equal(map.get(lyricsBackgroundKey), 'main');
  assert.equal(readLyricsBackground(storage), 'main');

  const throwing = {
    getItem: () => {
      throw new Error('blocked');
    },
    setItem: () => {
      throw new Error('blocked');
    },
  };
  assert.equal(readLyricsBackground(throwing), 'aurora');
  assert.doesNotThrow(() => writeLyricsBackground(throwing, 'aurora'));
});
