import type { LyricsWord } from '../native/library.ts';

export const wordLyricsKey = 'musxi-word-lyrics';
export const MAX_WORDS_PER_LINE = 4096;
export const MAX_WORD_TIME_MS = 86_400_000;

export interface WordPosition {
  index: number;
  progress: number;
}

export function readWordLyrics(
  storage: Pick<Storage, 'getItem'> | null | undefined,
): boolean {
  try {
    const value = storage?.getItem(wordLyricsKey);
    if (value === null || value === undefined) return true;
    return value !== 'off' && value !== 'false';
  } catch {
    return true;
  }
}

export function writeWordLyrics(
  storage: Pick<Storage, 'setItem'> | null | undefined,
  enabled: boolean,
): void {
  try {
    storage?.setItem(wordLyricsKey, enabled ? 'on' : 'off');
  } catch {
    // Ignore storage errors under restricted file:// contexts.
  }
}

function splitsSurrogate(text: string, index: number): boolean {
  if (index <= 0 || index >= text.length) return false;
  const prev = text.charCodeAt(index - 1);
  const curr = text.charCodeAt(index);
  return prev >= 0xd800 && prev <= 0xdbff && curr >= 0xdc00 && curr <= 0xdfff;
}

export function isValidLineWords(text: string, words: readonly LyricsWord[]): boolean {
  if (!words.length) return true;
  if (words.length > MAX_WORDS_PER_LINE) return false;
  let covered = 0;
  let prevStart = -1;
  for (const word of words) {
    if (
      !Number.isInteger(word.textStart) ||
      !Number.isInteger(word.textEnd) ||
      !Number.isFinite(word.startTimeMs) ||
      !Number.isFinite(word.endTimeMs) ||
      word.textStart !== covered ||
      word.textEnd <= word.textStart ||
      word.textEnd > text.length ||
      word.startTimeMs < 0 ||
      word.startTimeMs > MAX_WORD_TIME_MS ||
      word.endTimeMs < word.startTimeMs ||
      word.endTimeMs > MAX_WORD_TIME_MS ||
      word.startTimeMs < prevStart ||
      splitsSurrogate(text, word.textStart) ||
      splitsSurrogate(text, word.textEnd)
    ) {
      return false;
    }
    covered = word.textEnd;
    prevStart = word.startTimeMs;
  }
  return covered === text.length;
}

/**
 * Pure sampling aligned with Android LyricsWordTimeline.sample:
 * - Binary search the last word whose startTimeMs <= positionMs.
 * - Gaps hold the latest started word at progress 1.
 * - Zero-duration words finish immediately at startTimeMs.
 */
export function sampleWordProgress(
  words: readonly LyricsWord[],
  positionMs: number,
): WordPosition {
  if (!words.length) return { index: -1, progress: 0 };
  let low = 0;
  let high = words.length - 1;
  let index = -1;
  while (low <= high) {
    const mid = (low + high) >> 1;
    if (words[mid].startTimeMs <= positionMs) {
      index = mid;
      low = mid + 1;
    } else {
      high = mid - 1;
    }
  }
  if (index < 0) return { index: -1, progress: 0 };
  const word = words[index];
  const duration = word.endTimeMs - word.startTimeMs;
  const progress =
    duration <= 0
      ? 1
      : Math.min(1, Math.max(0, (positionMs - word.startTimeMs) / duration));
  return { index, progress };
}

export function wordProgressAt(word: LyricsWord, positionMs: number): number {
  if (positionMs < word.startTimeMs) return 0;
  const duration = word.endTimeMs - word.startTimeMs;
  if (duration <= 0) return 1;
  if (positionMs >= word.endTimeMs) return 1;
  return (positionMs - word.startTimeMs) / duration;
}

export function wordStateAt(
  word: LyricsWord,
  positionMs: number,
): 'upcoming' | 'active' | 'done' {
  if (positionMs < word.startTimeMs) return 'upcoming';
  if (positionMs >= word.endTimeMs) return 'done';
  return 'active';
}

export interface WordVisualState {
  state: 'upcoming' | 'active' | 'done';
  progress: number;
}

/**
 * Pure per-word visual state derived from `sampleWordProgress` using 1% quantization
 * to minimize CEF OSR dirty-rect repaints. Shared by both renderer and unit tests.
 */
export function wordVisualAtIndex(
  wordIndex: number,
  sampleIndex: number,
  sampleProgress: number,
): WordVisualState {
  if (sampleIndex < 0 || wordIndex > sampleIndex) return { state: 'upcoming', progress: 0 };
  if (wordIndex < sampleIndex) return { state: 'done', progress: 1 };
  const quantized = Math.round(sampleProgress * 100) / 100;
  return { state: quantized >= 1 ? 'done' : 'active', progress: quantized >= 1 ? 1 : quantized };
}

/**
 * Computes per-word visual state directly from `sampleWordProgress` so overlapping
 * words highlight only the latest started word (matching Android LyricsWordTimeline).
 */
export function computeWordStates(
  words: readonly LyricsWord[],
  positionMs: number,
): WordVisualState[] {
  const { index, progress } = sampleWordProgress(words, positionMs);
  return words.map((_word, i) => wordVisualAtIndex(i, index, progress));
}
