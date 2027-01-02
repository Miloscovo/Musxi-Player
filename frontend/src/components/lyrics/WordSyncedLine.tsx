import { memo, useEffect, useLayoutEffect, useRef } from 'react';
import type { LyricsWord } from '../../native/library';
import { sampleWordProgress, wordVisualAtIndex } from '../../composables/wordLyrics';
import { playerStore } from '../../stores/playerStore';

export interface WordPositionSource {
  get: () => number;
  getInterpolated?: () => number;
  subscribe: (listener: (positionMs: number) => void) => () => void;
}

export interface WordSyncedLineProps {
  text: string;
  words: readonly LyricsWord[];
  active: boolean;
  playing: boolean;
  animate: boolean;
  externalPositionMs?: number;
  positionSource?: WordPositionSource;
  /** Keep last painted word states without advancing or tearing down spans (e.g. AnimatePresence exit). */
  frozen?: boolean;
}

const FRAME_INTERVAL_MS = 32; // ~30fps cap for low-end / CEF OSR smoothness

/**
 * Apple Music-style active-line word-by-word sweep renderer.
 * - Inactive or degraded lines render plain text (zero extra DOM nodes).
 * - Uses `sampleWordProgress` + `wordVisualAtIndex` (Android LyricsWordTimeline semantics, 1% quantized).
 * - Drives CSS `--wp` and `data-state` directly via throttled bounded-interpolated rAF (playing)
 *   or direct subscription (paused), causing zero React re-renders.
 */
const WordSyncedLine = memo(function WordSyncedLine({
  text,
  words,
  active,
  playing,
  animate,
  externalPositionMs,
  positionSource,
  frozen = false,
}: WordSyncedLineProps) {
  const spanRefs = useRef<Array<HTMLSpanElement | null>>([]);
  const lastStateRef = useRef<string[]>([]);
  const lastProgressRef = useRef<number[]>([]);
  const lastActiveIndexRef = useRef(-1);

  const activeWordMode = active && animate && words.length > 0;

  const paintAt = (positionMs: number) => {
    const { index, progress } = sampleWordProgress(words, positionMs);
    const prevIndex = lastActiveIndexRef.current;
    const incremental = prevIndex >= 0 && index >= prevIndex;
    const start = incremental ? Math.max(0, prevIndex) : 0;
    const end = incremental ? Math.min(words.length - 1, Math.max(prevIndex, index)) : words.length - 1;
    for (let i = start; i <= end; i++) {
      const el = spanRefs.current[i];
      if (!el) continue;
      const visual = wordVisualAtIndex(i, index, progress);
      if (lastStateRef.current[i] !== visual.state) {
        lastStateRef.current[i] = visual.state;
        el.dataset.state = visual.state;
      }
      if (lastProgressRef.current[i] !== visual.progress) {
        lastProgressRef.current[i] = visual.progress;
        el.style.setProperty('--wp', String(visual.progress));
      }
    }
    lastActiveIndexRef.current = index;
  };

  useLayoutEffect(() => {
    spanRefs.current.length = words.length;
    lastStateRef.current = [];
    lastProgressRef.current = [];
    lastActiveIndexRef.current = -1;
    if (!activeWordMode || frozen) return;
    paintAt(
      positionSource
        ? (positionSource.getInterpolated?.() ?? positionSource.get())
        : (externalPositionMs ?? playerStore.getInterpolatedPositionMs()),
    );
  }, [activeWordMode, text, words]);

  useEffect(() => {
    if (!activeWordMode || frozen) return;
    if (positionSource) {
      const readPos = () => positionSource.getInterpolated?.() ?? positionSource.get();
      if (!playing) {
        paintAt(positionSource.get());
        return positionSource.subscribe(paintAt);
      }
      let rafId = 0;
      let lastPaint = 0;
      const tick = (now: number) => {
        if (now - lastPaint >= FRAME_INTERVAL_MS) {
          lastPaint = now;
          paintAt(readPos());
        }
        rafId = requestAnimationFrame(tick);
      };
      paintAt(readPos());
      rafId = requestAnimationFrame(tick);
      return () => {
        cancelAnimationFrame(rafId);
      };
    }
    if (externalPositionMs !== undefined) {
      paintAt(externalPositionMs);
      return;
    }
    if (!playing) {
      paintAt(playerStore.getPositionMs());
      return playerStore.subscribeClock(() => {
        paintAt(playerStore.getPositionMs());
      });
    }
    let rafId = 0;
    let lastPaint = 0;
    const tick = (now: number) => {
      if (now - lastPaint >= FRAME_INTERVAL_MS) {
        lastPaint = now;
        paintAt(playerStore.getInterpolatedPositionMs());
      }
      rafId = requestAnimationFrame(tick);
    };
    paintAt(playerStore.getInterpolatedPositionMs());
    rafId = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(rafId);
    };
  }, [activeWordMode, playing, frozen, words, externalPositionMs, positionSource]);

  if (!activeWordMode) {
    return <>{text || '♪'}</>;
  }

  return (
    <span className="lyric-word-line">
      {words.map((word, index) => (
        <span
          key={index}
          ref={el => {
            spanRefs.current[index] = el;
          }}
          className="lyric-word"
          data-state="upcoming"
        >
          {text.slice(word.textStart, word.textEnd)}
        </span>
      ))}
    </span>
  );
});

export default WordSyncedLine;
