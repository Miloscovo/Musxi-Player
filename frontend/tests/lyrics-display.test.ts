import { test } from 'node:test';
import assert from 'node:assert/strict';
import { lyricFontWeightValue, readLyricsDisplay } from '../src/composables/lyricsDisplay.ts';

const defaults = {
  alignment: 'center',
  fontSize: 20,
  colorMode: 'theme',
  blurInactive: false,
  lyricWeight: 'bold',
  translationWeight: 'medium',
} as const;

test('main lyrics default to centered 20px and restore supported display preferences', () => {
  const read = (value: string | null) => readLyricsDisplay({ getItem: () => value });
  assert.deepEqual(read(null), defaults);
  assert.deepEqual(read('{"alignment":"left","fontSize":32}'), { ...defaults, alignment: 'left', fontSize: 32 });
  assert.deepEqual(read('{"alignment":"right","fontSize":15}'), defaults);
  assert.deepEqual(read('{"fontSize":33}'), defaults);
  assert.deepEqual(read('{"fontSize":20.5}'), defaults);
  assert.deepEqual(read('{"colorMode":"cover"}'), { ...defaults, colorMode: 'cover' });
  assert.deepEqual(read('{"colorMode":"unknown"}'), defaults);
  assert.deepEqual(
    read('{"blurInactive":true,"lyricWeight":"medium","translationWeight":"regular"}'),
    { ...defaults, blurInactive: true, lyricWeight: 'medium', translationWeight: 'regular' },
  );
  assert.deepEqual(
    read('{"blurInactive":"yes","lyricWeight":"heavy","translationWeight":400}'),
    defaults,
  );
  assert.deepEqual(read('null'), defaults);
  assert.deepEqual(read('broken'), defaults);
  assert.deepEqual(readLyricsDisplay({ getItem: () => { throw Error('unavailable'); } }), defaults);
  assert.equal(lyricFontWeightValue('regular'), 400);
  assert.equal(lyricFontWeightValue('medium'), 500);
  assert.equal(lyricFontWeightValue('bold'), 700);
});
