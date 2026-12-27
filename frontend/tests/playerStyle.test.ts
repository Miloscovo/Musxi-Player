import { strict as assert } from 'node:assert';
import { test } from 'node:test';
import { readPlayerStyle, playerStyleKey } from '../src/composables/playerStyle.ts';

test('player style defaults to square and restores valid selections', () => {
  for (const value of [null, '', 'invalid', 'square']) assert.equal(readPlayerStyle({ getItem: () => value }), 'square');
  for (const value of ['vinyl', 'none']) assert.equal(readPlayerStyle({ getItem: key => key === playerStyleKey ? value : null }), value);
});
