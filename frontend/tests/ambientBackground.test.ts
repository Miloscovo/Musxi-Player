import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import {
  ambientBackgroundKey,
  readAmbientBackground,
  writeAmbientBackground,
} from '../src/composables/ambientBackground.ts';

test('ambient background defaults to false and round-trips on/off values', () => {
  for (const value of [null, '', 'invalid', 'off', 'false']) {
    assert.equal(readAmbientBackground({ getItem: () => value }), false);
  }
  for (const value of ['on', 'true']) {
    assert.equal(readAmbientBackground({ getItem: key => key === ambientBackgroundKey ? value : null }), true);
  }

  const map = new Map<string, string>();
  const storage = {
    getItem: (key: string) => map.get(key) ?? null,
    setItem: (key: string, value: string) => {
      map.set(key, value);
    },
  };
  writeAmbientBackground(storage, true);
  assert.equal(map.get(ambientBackgroundKey), 'on');
  assert.equal(readAmbientBackground(storage), true);
  writeAmbientBackground(storage, false);
  assert.equal(map.get(ambientBackgroundKey), 'off');
  assert.equal(readAmbientBackground(storage), false);

  const throwing = {
    getItem: () => {
      throw new Error('blocked');
    },
    setItem: () => {
      throw new Error('blocked');
    },
  };
  assert.equal(readAmbientBackground(throwing), false);
  assert.doesNotThrow(() => writeAmbientBackground(throwing, true));
});
