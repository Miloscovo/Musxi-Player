import { memo, useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react';
import { Button } from '../ui/button';
import { formatPlaybackTime, playbackTimes } from '../../composables/playbackTime';
import { createSeekBarController, normalizeSeekMs } from '../../composables/seekInteraction';
import { matchesActiveShortcut } from '../../composables/useShortcuts';
import { bindWheelRange } from '../../composables/wheelRange';
import { playerStore, usePlayerMeta, usePlayerPosition } from '../../stores/playerStore';

export interface PlayerSeekBarProps {
  variant?: 'dock' | 'inline';
  trackId?: string;
  externalPositionMs?: number;
  durationMs?: number;
  canSeek?: boolean;
  onSeek?: (positionMs: number) => void | Promise<void>;
}

export default memo(function PlayerSeekBar({
  variant = 'dock',
  trackId: externalTrackId,
  externalPositionMs,
  durationMs: externalDurationMs,
  canSeek: externalCanSeek,
  onSeek: externalOnSeek,
}: PlayerSeekBarProps = {}) {
  const isInline = variant === 'inline';
  const meta = usePlayerMeta(m => ({
    hasState: m.state !== null,
    opened: !!m.state?.opened,
    durationMs: m.state?.durationMs ?? 0,
    trackId: m.state?.opened ? m.state.trackId : '',
    rawTrackId: m.state?.trackId,
    pending: !!m.state?.pending,
    connected: m.connected,
  }));
  const storePositionMs = usePlayerPosition(externalPositionMs === undefined);
  const hasState = isInline ? true : meta.hasState;
  const opened = isInline ? !!(externalTrackId ?? meta.trackId) : meta.opened;
  const durationMs = externalDurationMs ?? meta.durationMs;
  const trackId = externalTrackId ?? meta.trackId;
  const rawTrackId = externalTrackId ?? meta.rawTrackId;
  const pending = isInline ? false : meta.pending;
  const connected = isInline ? true : meta.connected;
  const positionMs = externalPositionMs ?? storePositionMs;

  const [seekDraft, setSeekDraft] = useState<number | null>(null);
  const [showRemaining, setShowRemaining] = useState(false);
  const [inputGeneration, setInputGeneration] = useState(0);
  const restoreFocusRef = useRef(false);
  const seekInput = useRef<HTMLInputElement>(null);
  const trackRef = useRef<HTMLDivElement>(null);
  const bubbleRef = useRef<HTMLSpanElement>(null);
  const rectRef = useRef<{ left: number; width: number } | null>(null);
  const hoverMsRef = useRef<number | null>(null);
  const trackIdRef = useRef(trackId);
  trackIdRef.current = trackId;
  const seekSeqRef = useRef(0);
  const seekMax = Math.max(0, durationMs - 1);
  const seekMaxRef = useRef(seekMax);
  seekMaxRef.current = seekMax;
  const cancelWheelRef = useRef<(() => void) | null>(null);
  const displayedPositionRef = useRef(0);
  const canSeekRef = useRef(false);
  const commitSeekRef = useRef<(value: number, clearDraft?: boolean) => Promise<void>>(async () => {});
  const externalOnSeekRef = useRef(externalOnSeek);
  externalOnSeekRef.current = externalOnSeek;
  const controllerRef = useRef<ReturnType<typeof createSeekBarController> | null>(null);
  if (!controllerRef.current) {
    controllerRef.current = createSeekBarController({
      getTrackId: () => trackIdRef.current,
      getMaxMs: () => seekMaxRef.current,
      getDisplayedMs: () => displayedPositionRef.current,
      canSeek: () => canSeekRef.current,
      cancelWheel: () => cancelWheelRef.current?.(),
      setDraft: setSeekDraft,
      bumpSeq: () => { ++seekSeqRef.current; },
      commit: ms => { void commitSeekRef.current(ms, true); },
      isAppShortcut: event => matchesActiveShortcut({
        code: event.code ?? '',
        key: event.key,
        keyCode: event.keyCode,
        ctrlKey: !!event.ctrlKey,
        altKey: !!event.altKey,
        shiftKey: !!event.shiftKey,
        metaKey: !!event.metaKey,
        isComposing: !!event.isComposing,
      }),
    });
  }

  function isolateInvalidatedInput() {
    if (document.activeElement === seekInput.current) {
      restoreFocusRef.current = true;
    }
    setInputGeneration(generation => generation + 1);
  }

  useLayoutEffect(() => {
    const invalidatedActiveDrag = controllerRef.current?.handleTrackChange(trackId);
    rectRef.current = null;
    hoverMsRef.current = null;
    if (trackRef.current) delete trackRef.current.dataset.hovering;
    if (invalidatedActiveDrag) isolateInvalidatedInput();
  }, [trackId]);

  useLayoutEffect(() => {
    if (!restoreFocusRef.current) return;
    restoreFocusRef.current = false;
    const input = seekInput.current;
    if (input && !input.disabled) {
      input.focus({ preventScroll: true });
    }
  }, [inputGeneration]);

  useEffect(() => {
    const track = trackRef.current;
    if (!track) return;
    const invalidate = () => { rectRef.current = null; };
    const observer = new ResizeObserver(invalidate);
    observer.observe(track);
    window.addEventListener('resize', invalidate);
    return () => {
      observer.disconnect();
      window.removeEventListener('resize', invalidate);
    };
  }, []);

  useEffect(() => {
    if (seekDraft === null || !seekMax || !trackRef.current) return;
    const ratio = Math.min(1, Math.max(0, seekDraft / seekMax));
    trackRef.current.style.setProperty('--hover-x', `${ratio * 100}%`);
    if (bubbleRef.current) bubbleRef.current.textContent = formatPlaybackTime(seekDraft);
  }, [seekDraft, seekMax]);

  const wheelState = useRef({ pending, positionMs });
  wheelState.current = { pending, positionMs };

  useEffect(() => {
    const input = seekInput.current;
    if (input && connected) {
      return bindWheelRange(
        input,
        value => commitSeekRef.current(value, false),
        setSeekDraft,
        () => (wheelState.current.pending ? null : wheelState.current.positionMs),
        5000,
        1000,
        { cancelRef: cancelWheelRef },
      );
    }
  }, [hasState, connected, rawTrackId, inputGeneration]);

  const commitSeek = async (value: number, clearDraft = true) => {
    const originTrack = trackIdRef.current;
    const seq = ++seekSeqRef.current;
    const normalized = normalizeSeekMs(value, seekMaxRef.current);
    try {
      if (externalOnSeekRef.current) await externalOnSeekRef.current(normalized);
      else await playerStore.seek(normalized);
    } finally {
      if (clearDraft && seekSeqRef.current === seq && trackIdRef.current === originTrack) {
        setSeekDraft(null);
      }
    }
  };
  commitSeekRef.current = commitSeek;

  useLayoutEffect(() => {
    const seekElement = seekInput.current;
    function seekChanged() {
      if (!seekElement) return;
      controllerRef.current?.handleNativeChange(Number(seekElement.value));
    }
    // Native change fires on commit, unlike React onChange for range inputs.
    seekElement?.addEventListener('change', seekChanged);
    return () => {
      seekElement?.removeEventListener('change', seekChanged);
    };
  }, [hasState, inputGeneration]);

  const displayedPosition = Math.min(seekMax, Math.max(0, seekDraft ?? positionMs));
  const progressRatio = seekMax > 0 ? Math.min(1, Math.max(0, displayedPosition / seekMax)) : 0;
  const progressPercent = progressRatio * 100;
  const times = playbackTimes(opened, durationMs, displayedPosition);
  const canSeek = externalCanSeek ?? (connected && opened && durationMs > 0);
  displayedPositionRef.current = displayedPosition;
  canSeekRef.current = canSeek;

  function cacheRect(target: HTMLElement) {
    const box = target.getBoundingClientRect();
    rectRef.current = { left: box.left, width: box.width };
  }

  return <div className={isInline ? 'player-progress lyrics-inline-seek-unified' : 'player-progress'}>
    <span className="player-time elapsed" aria-label="已播放">{times.elapsed}</span>
    <div
      ref={trackRef}
      className="seek-track"
      data-dragging={seekDraft !== null ? 'true' : undefined}
      style={{ '--progress': `${progressPercent}%`, '--progress-ratio': String(progressRatio) } as CSSProperties}
    >
      <div className="seek-visual" aria-hidden="true">
        <div className="seek-visual-track">
          <div className="seek-visual-fill" />
        </div>
        <div className="seek-visual-thumb" />
      </div>
      {hasState && <input key={inputGeneration} ref={seekInput} className="seek-bar" type="range" min="0" max={seekMax} step={1}
        value={displayedPosition} aria-valuetext={formatPlaybackTime(displayedPosition)}
        disabled={!canSeek}
        onPointerEnter={event => {
          if (!durationMs) return;
          cacheRect(event.currentTarget);
        }}
        onPointerDown={event => {
          if (!durationMs) return;
          controllerRef.current?.handlePointerDown();
          cacheRect(event.currentTarget);
        }}
        onPointerMove={event => {
          if (!durationMs || !trackRef.current) return;
          if (!rectRef.current) cacheRect(event.currentTarget);
          const { left, width } = rectRef.current!;
          if (!width) return;
          const ratio = Math.min(1, Math.max(0, (event.clientX - left) / width));
          const hoverMs = Math.round(ratio * seekMax);
          hoverMsRef.current = hoverMs;
          trackRef.current.style.setProperty('--hover-x', `${ratio * 100}%`);
          trackRef.current.dataset.hovering = 'true';
          if (bubbleRef.current) {
            bubbleRef.current.textContent = formatPlaybackTime(seekDraft ?? hoverMs);
          }
        }}
        onPointerCancel={() => {
          const cancelledActiveDrag = controllerRef.current?.handlePointerCancel();
          rectRef.current = null;
          hoverMsRef.current = null;
          if (trackRef.current) delete trackRef.current.dataset.hovering;
          if (cancelledActiveDrag) isolateInvalidatedInput();
        }}
        onPointerLeave={() => {
          rectRef.current = null;
          hoverMsRef.current = null;
          if (trackRef.current) delete trackRef.current.dataset.hovering;
        }}
        onKeyDown={event => {
          if (controllerRef.current?.handleKeyDown(event)) {
            event.preventDefault();
          }
        }}
        onInput={event => {
          controllerRef.current?.handleInput(Number(event.currentTarget.value));
        }} aria-label="歌曲进度" />}
      {durationMs > 0 && <span ref={bubbleRef} className="seek-bubble" aria-hidden="true">{formatPlaybackTime(seekDraft ?? hoverMsRef.current ?? displayedPosition)}</span>}
    </div>
    <Button variant="unstyled" className="player-time total" onClick={() => setShowRemaining(value => !value)}
      title={showRemaining ? '点击显示总时长' : '点击显示剩余时长'} aria-label={showRemaining ? `剩余时长 ${times.remaining}` : `总时长 ${times.total}`}>
      {showRemaining ? `-${times.remaining}` : times.total}</Button>
  </div>;
});
