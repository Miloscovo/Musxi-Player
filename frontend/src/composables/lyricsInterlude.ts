import type { LyricsLine } from '../native/library.ts';

export interface LyricsInterlude {
  readonly active: boolean;
  readonly kind: 'intro' | 'interlude';
  /** Normalized progress in [0, 1] across the current intro/interlude span. */
  readonly progress: number;
  readonly startMs: number;
  readonly endMs: number;
  /** Index of the preceding line for an interlude, or -1 for an intro. */
  readonly afterIndex: number;
}

export const INTRO_MIN_DURATION_MS = 4500;
export const WORD_INTERLUDE_MIN_GAP_MS = 5000;
export const LINE_INTERLUDE_MIN_GAP_MS = 7500;
export const LINE_INTERLUDE_LEAD_DELAY_MS = 3000;
export const INTERLUDE_HIDE_BEFORE_NEXT_MS = 250;

function clamp01(value: number): number {
  if (!Number.isFinite(value)) return 0;
  return Math.min(1, Math.max(0, value));
}

/**
 * Conservatively detects intro or instrumental interlude gaps so the
 * Apple Music-style 3-dot indicator only shows when there is genuine breathing room.
 * - Intro: before line 0 when first line starts >= 4.5s into the track.
 * - Interlude with word timestamps: uses last word's endTimeMs -> next line timeMs (>= 5s gap).
 * - Interlude with line-only LRC: requires >= 7.5s gap and at least 3s past the active line start
 *   so dots never appear while a line is likely still being sung.
 */
export function detectLyricsInterlude(
  lines: readonly LyricsLine[],
  activeIndex: number,
  positionMs: number,
): LyricsInterlude | null {
  if (!lines.length || !Number.isFinite(positionMs) || positionMs < 0) {
    return null;
  }

  // Intro before the first lyric line
  if (activeIndex < 0) {
    const first = lines[0];
    if (first.timeMs < INTRO_MIN_DURATION_MS) return null;
    if (positionMs >= first.timeMs - INTERLUDE_HIDE_BEFORE_NEXT_MS) return null;
    const endMs = Math.max(1, first.timeMs - INTERLUDE_HIDE_BEFORE_NEXT_MS);
    return {
      active: true,
      kind: 'intro',
      progress: clamp01(positionMs / endMs),
      startMs: 0,
      endMs: first.timeMs,
      afterIndex: -1,
    };
  }

  const next = lines[activeIndex + 1];
  if (!next) return null;
  const current = lines[activeIndex];
  if (positionMs >= next.timeMs - INTERLUDE_HIDE_BEFORE_NEXT_MS) return null;

  const words = current.words;
  if (words && words.length > 0) {
    const lastWordEnd = words[words.length - 1].endTimeMs;
    const gap = next.timeMs - lastWordEnd;
    if (gap < WORD_INTERLUDE_MIN_GAP_MS) return null;
    if (positionMs < lastWordEnd) return null;
    const visibleEnd = next.timeMs - INTERLUDE_HIDE_BEFORE_NEXT_MS;
    const span = Math.max(1, visibleEnd - lastWordEnd);
    return {
      active: true,
      kind: 'interlude',
      progress: clamp01((positionMs - lastWordEnd) / span),
      startMs: lastWordEnd,
      endMs: next.timeMs,
      afterIndex: activeIndex,
    };
  }

  // Line-only fallback: be stricter to avoid overlapping normal singing tails.
  const lineGap = next.timeMs - current.timeMs;
  if (lineGap < LINE_INTERLUDE_MIN_GAP_MS) return null;
  const startMs = current.timeMs + LINE_INTERLUDE_LEAD_DELAY_MS;
  if (positionMs < startMs) return null;
  const visibleEnd = next.timeMs - INTERLUDE_HIDE_BEFORE_NEXT_MS;
  if (visibleEnd <= startMs) return null;
  return {
    active: true,
    kind: 'interlude',
    progress: clamp01((positionMs - startMs) / (visibleEnd - startMs)),
    startMs,
    endMs: next.timeMs,
    afterIndex: activeIndex,
  };
}

/**
 * Returns per-dot intensity in [0, 1] for 3 progressive breathing dots.
 */
export function interludeDotLevels(progress: number): [number, number, number] {
  const p = clamp01(progress);
  const fadeOut = p > 0.92 ? clamp01((1 - p) / 0.08) : 1;
  const dot = (start: number, end: number) => clamp01((p - start) / (end - start)) * fadeOut;
  return [dot(0, 0.33), dot(0.33, 0.66), dot(0.66, 0.92)];
}
