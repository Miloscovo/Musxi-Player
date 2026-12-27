import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import {
  computeWordStates,
  isValidLineWords,
  readWordLyrics,
  sampleWordProgress,
  wordLyricsKey,
  wordProgressAt,
  wordStateAt,
  wordVisualAtIndex,
  writeWordLyrics,
} from '../src/composables/wordLyrics.ts';
import { parseLyrics } from '../src/native/library.ts';

test('wordLyrics preference defaults to true, round-trips, and tolerates errors', () => {
  const map = new Map<string, string>();
  const storage = {
    getItem: (k: string) => map.get(k) ?? null,
    setItem: (k: string, v: string) => {
      map.set(k, v);
    },
  };
  assert.equal(readWordLyrics(storage), true);
  assert.equal(readWordLyrics(null), true);

  writeWordLyrics(storage, false);
  assert.equal(map.get(wordLyricsKey), 'off');
  assert.equal(readWordLyrics(storage), false);

  writeWordLyrics(storage, true);
  assert.equal(map.get(wordLyricsKey), 'on');
  assert.equal(readWordLyrics(storage), true);

  const throwing = {
    getItem() {
      throw new Error('blocked');
    },
    setItem() {
      throw new Error('blocked');
    },
  };
  assert.equal(readWordLyrics(throwing), true);
  assert.doesNotThrow(() => writeWordLyrics(throwing, false));
});

test('sampleWordProgress matches Android LyricsWordTimeline semantics', () => {
  const words = [
    { textStart: 0, textEnd: 3, startTimeMs: 1000, endTimeMs: 1400 },
    { textStart: 3, textEnd: 5, startTimeMs: 2000, endTimeMs: 2000 }, // zero-duration
    { textStart: 5, textEnd: 7, startTimeMs: 2200, endTimeMs: 2800 },
    { textStart: 7, textEnd: 9, startTimeMs: 2500, endTimeMs: 3000 }, // overlap
  ];

  assert.deepEqual(sampleWordProgress([], 1000), { index: -1, progress: 0 });
  assert.deepEqual(sampleWordProgress(words, 999), { index: -1, progress: 0 });
  assert.deepEqual(sampleWordProgress(words, 1000), { index: 0, progress: 0 });
  assert.deepEqual(sampleWordProgress(words, 1200), { index: 0, progress: 0.5 });
  // Gap retains last started word with progress 1.
  assert.deepEqual(sampleWordProgress(words, 1700), { index: 0, progress: 1 });
  // Zero-duration completes immediately at start.
  assert.deepEqual(sampleWordProgress(words, 2000), { index: 1, progress: 1 });
  // Overlapping words pick the latest started.
  assert.deepEqual(sampleWordProgress(words, 2500), { index: 3, progress: 0 });
  assert.deepEqual(sampleWordProgress(words, 2750), { index: 3, progress: 0.5 });
  assert.deepEqual(sampleWordProgress(words, 5000), { index: 3, progress: 1 });

  assert.equal(wordStateAt(words[0], 999), 'upcoming');
  assert.equal(wordStateAt(words[0], 1100), 'active');
  assert.equal(wordStateAt(words[0], 1400), 'done');
  assert.equal(wordProgressAt(words[1], 2000), 1);
});

test('isValidLineWords checks contiguous UTF-16 ranges and rejects surrogate splits', () => {
  const emoji = 'Hi😀!';
  // UTF-16 lengths: 'Hi' (2), '😀' (2 -> indices 2..4), '!' (1 -> 4..5)
  assert.equal(
    isValidLineWords(emoji, [
      { textStart: 0, textEnd: 2, startTimeMs: 0, endTimeMs: 200 },
      { textStart: 2, textEnd: 4, startTimeMs: 200, endTimeMs: 400 },
      { textStart: 4, textEnd: 5, startTimeMs: 400, endTimeMs: 600 },
    ]),
    true,
  );
  // Splitting surrogate pair at index 3 must be rejected.
  assert.equal(
    isValidLineWords(emoji, [
      { textStart: 0, textEnd: 3, startTimeMs: 0, endTimeMs: 300 },
      { textStart: 3, textEnd: 5, startTimeMs: 300, endTimeMs: 600 },
    ]),
    false,
  );
  // Gap in text coverage.
  assert.equal(
    isValidLineWords('Hello', [
      { textStart: 0, textEnd: 2, startTimeMs: 0, endTimeMs: 200 },
      { textStart: 3, textEnd: 5, startTimeMs: 200, endTimeMs: 400 },
    ]),
    false,
  );
  // Decreasing start time.
  assert.equal(
    isValidLineWords('Hello', [
      { textStart: 0, textEnd: 2, startTimeMs: 300, endTimeMs: 500 },
      { textStart: 2, textEnd: 5, startTimeMs: 200, endTimeMs: 600 },
    ]),
    false,
  );
});

test('parseLyrics validates optional word timings strictly', () => {
  const base = {
    status: 'ready',
    source: 'queue',
    id: 'qq:abc',
    platform: 'qq',
    origin: 'online',
    kind: 'synced',
  };
  const valid = parseLyrics({
    ...base,
    lines: [
      {
        timeMs: 1000,
        text: 'Hello',
        words: [
          { textStart: 0, textEnd: 3, startTimeMs: 1000, endTimeMs: 1400 },
          { textStart: 3, textEnd: 5, startTimeMs: 1400, endTimeMs: 1900 },
        ],
      },
    ],
  });
  assert.equal(valid.lines[0].words?.length, 2);

  assert.throws(() =>
    parseLyrics({
      ...base,
      lines: [
        {
          timeMs: 1000,
          text: 'Hello',
          words: [{ textStart: 0, textEnd: 4, startTimeMs: 1000, endTimeMs: 1400 }],
        },
      ],
    }),
  );

  // Surrogate-pair split must also be rejected by parseLyrics.
  assert.throws(() =>
    parseLyrics({
      ...base,
      lines: [
        {
          timeMs: 1000,
          text: 'Hi😀!',
          words: [
            { textStart: 0, textEnd: 3, startTimeMs: 1000, endTimeMs: 1300 },
            { textStart: 3, textEnd: 5, startTimeMs: 1300, endTimeMs: 1600 },
          ],
        },
      ],
    }),
  );
});

test('computeWordStates highlights only the latest started word on overlaps and handles reverse seek', () => {
  const words = [
    { textStart: 0, textEnd: 2, startTimeMs: 1000, endTimeMs: 1400 },
    { textStart: 2, textEnd: 4, startTimeMs: 2200, endTimeMs: 2800 },
    { textStart: 4, textEnd: 6, startTimeMs: 2500, endTimeMs: 3000 }, // overlaps word 1
    { textStart: 6, textEnd: 8, startTimeMs: 3100, endTimeMs: 3100 }, // zero-duration
  ];
  assert.deepEqual(computeWordStates(words, 2600), [
    { state: 'done', progress: 1 },
    { state: 'done', progress: 1 },
    { state: 'active', progress: 0.2 },
    { state: 'upcoming', progress: 0 },
  ]);
  // Zero-duration completes immediately; reverse seek clears prior progress.
  assert.deepEqual(computeWordStates(words, 3100), [
    { state: 'done', progress: 1 },
    { state: 'done', progress: 1 },
    { state: 'done', progress: 1 },
    { state: 'done', progress: 1 },
  ]);
  assert.deepEqual(computeWordStates(words, 900), [
    { state: 'upcoming', progress: 0 },
    { state: 'upcoming', progress: 0 },
    { state: 'upcoming', progress: 0 },
    { state: 'upcoming', progress: 0 },
  ]);
});

test('style.css scopes .lyrics-lines selectors to direct children and avoids drop-shadow on .lyric-word', () => {
  const css = fs.readFileSync(new URL('../src/style.css', import.meta.url), 'utf8');
  const overlayCss = fs.readFileSync(new URL('../src/fullscreen-app-overlay.css', import.meta.url), 'utf8');
  assert.doesNotMatch(css, /\.lyrics-lines\s+:is\(button,span\)/);
  assert.doesNotMatch(css, /\.lyrics-lines:not\(\.synced\)\s+span\b/);
  assert.match(css, /\.lyrics-lines\s*>\s*li\s*>\s*:is\(button,span\)/);
  // Ensure CEF OSR blur-rasterization hotspot (filter: drop-shadow) is not used on word spans.
  assert.doesNotMatch(css, /\.lyric-word\[data-state="active"\][^}]*drop-shadow/);
  assert.doesNotMatch(overlayCss, /\.lyric-word[^}]*drop-shadow/);
  // Verify 1% quantization helper matches renderer contract.
  assert.deepEqual(wordVisualAtIndex(1, 1, 0.346), { state: 'active', progress: 0.35 });
  assert.deepEqual(wordVisualAtIndex(0, 1, 0.346), { state: 'done', progress: 1 });
  assert.deepEqual(wordVisualAtIndex(2, 1, 0.346), { state: 'upcoming', progress: 0 });
});
