import assert from 'node:assert/strict';
import test from 'node:test';
import {
  detectLyricsInterlude,
  interludeDotLevels,
} from '../src/composables/lyricsInterlude.ts';
import type { LyricsLine } from '../src/native/library.ts';

test('detectLyricsInterlude returns intro only when first line starts >= 4.5s', () => {
  const shortIntro: LyricsLine[] = [{ timeMs: 3200, text: 'Hello' }];
  assert.equal(detectLyricsInterlude(shortIntro, -1, 1000), null);

  const longIntro: LyricsLine[] = [{ timeMs: 8000, text: 'Hello' }];
  const intro = detectLyricsInterlude(longIntro, -1, 3875);
  assert.ok(intro);
  assert.equal(intro.kind, 'intro');
  assert.equal(intro.afterIndex, -1);
  assert.ok(Math.abs(intro.progress - 0.5) < 0.01);

  // Hides right before singing starts
  assert.equal(detectLyricsInterlude(longIntro, -1, 7800), null);
});

test('detectLyricsInterlude uses word endTimeMs when word timestamps are present', () => {
  const lines: LyricsLine[] = [
    {
      timeMs: 1000,
      text: '你好',
      words: [
        { textStart: 0, textEnd: 1, startTimeMs: 1000, endTimeMs: 1600 },
        { textStart: 1, textEnd: 2, startTimeMs: 1600, endTimeMs: 2500 },
      ],
    },
    { timeMs: 9000, text: '世界' },
  ];
  // Still singing words
  assert.equal(detectLyricsInterlude(lines, 0, 2200), null);

  // Inside 6.5s gap after last word
  const mid = detectLyricsInterlude(lines, 0, 5625);
  assert.ok(mid);
  assert.equal(mid.kind, 'interlude');
  assert.equal(mid.afterIndex, 0);
  assert.ok(mid.progress > 0.45 && mid.progress < 0.55);

  // Too close to next line
  assert.equal(detectLyricsInterlude(lines, 0, 8800), null);
});

test('detectLyricsInterlude stays conservative on line-only LRC', () => {
  const lines: LyricsLine[] = [
    { timeMs: 1000, text: 'Line 1' },
    { timeMs: 7000, text: 'Line 2' }, // 6s gap < 7.5s threshold
    { timeMs: 17000, text: 'Line 3' }, // 10s gap >= 7.5s threshold
  ];
  assert.equal(detectLyricsInterlude(lines, 0, 5000), null);
  // Before lead delay (3s past line start)
  assert.equal(detectLyricsInterlude(lines, 1, 9500), null);
  // After lead delay inside long gap
  const gap = detectLyricsInterlude(lines, 1, 13000);
  assert.ok(gap);
  assert.equal(gap.kind, 'interlude');
  assert.equal(gap.afterIndex, 1);
});

test('interludeDotLevels lights dots progressively and fades out cleanly', () => {
  assert.deepEqual(interludeDotLevels(0), [0, 0, 0]);
  const p1 = interludeDotLevels(0.5);
  assert.equal(p1[0], 1);
  assert.ok(p1[1] > 0.45 && p1[1] < 0.6);
  assert.equal(p1[2], 0);
  const tail = interludeDotLevels(0.96);
  assert.ok(tail[0] > 0 && tail[0] < 0.6);
  assert.deepEqual(interludeDotLevels(1), [0, 0, 0]);
});
