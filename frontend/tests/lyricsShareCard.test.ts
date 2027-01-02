import assert from 'node:assert/strict';
import test from 'node:test';
import {
  defaultShareSelection,
  toggleShareLineSelection,
  wrapCanvasText,
} from '../src/composables/lyricsShareCard.ts';
import type { LyricsLine } from '../src/native/library.ts';

test('defaultShareSelection picks up to 3 non-empty lines from active index', () => {
  const lines: LyricsLine[] = [
    { timeMs: 0, text: '第一句' },
    { timeMs: 2000, text: '   ' },
    { timeMs: 4000, text: '第三句' },
    { timeMs: 6000, text: '第四句' },
    { timeMs: 8000, text: '第五句' },
  ];
  assert.deepEqual(defaultShareSelection(lines, 0), [0, 2, 3]);
  assert.deepEqual(defaultShareSelection([], 0), []);
});

test('toggleShareLineSelection enforces [1, 4] bounds and sorted order', () => {
  assert.deepEqual(toggleShareLineSelection([2], 2), [2]);
  assert.deepEqual(toggleShareLineSelection([2], 0), [0, 2]);
  assert.deepEqual(toggleShareLineSelection([0, 1, 2, 3], 4), [0, 1, 2, 3]);
  assert.deepEqual(toggleShareLineSelection([0, 1, 2, 3], 1), [0, 2, 3]);
});

test('wrapCanvasText wraps characters strictly within maxWidth', () => {
  const mockCtx = {
    measureText: (s: string) => ({ width: s.length * 10 }) as TextMetrics,
  };
  assert.deepEqual(wrapCanvasText(mockCtx, '一二三四五六七', 35), ['一二三', '四五六', '七']);
  assert.deepEqual(wrapCanvasText(mockCtx, '   ', 100), []);
});
