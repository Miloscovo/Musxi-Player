import { memo, useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react';
import { Button } from '../ui/button';
import { formatPlaybackTime, playbackTimes } from '../../composables/playbackTime';
import { bindWheelRange } from '../../composables/wheelRange';
import { playerStore, usePlayerMeta, usePlayerPosition } from '../../stores/playerStore';

export default memo(function PlayerSeekBar() {
  const { hasState, opened, durationMs, trackId, rawTrackId, pending, connected } = usePlayerMeta(meta => ({
    hasState: meta.state !== null,
    opened: !!meta.state?.opened,
    durationMs: meta.state?.durationMs ?? 0,
    trackId: meta.state?.opened ? meta.state.trackId : '',
    rawTrackId: meta.state?.trackId,
    pending: !!meta.state?.pending,
    connected: meta.connected,
  }));
  const positionMs = usePlayerPosition();
  const [seekDraft, setSeekDraft] = useState<number | null>(null);
  const [hoverSeek, setHoverSeek] = useState<{ x: number; ms: number } | null>(null);
  const [showRemaining, setShowRemaining] = useState(false);
  const seekInput = useRef<HTMLInputElement>(null);

  useLayoutEffect(() => {
    setSeekDraft(null);
    setHoverSeek(null);
  }, [trackId]);

  const wheelState = useRef({ pending, positionMs });
  wheelState.current = { pending, positionMs };

  useEffect(() => {
    const input = seekInput.current;
    if (input && connected) {
      return bindWheelRange(
        input,
        playerStore.seek,
        setSeekDraft,
        () => (wheelState.current.pending ? null : wheelState.current.positionMs),
        5000,
        1000,
      );
    }
  }, [hasState, connected, rawTrackId]);

  useEffect(() => {
    const seekElement = seekInput.current;
    async function seekChanged() {
      if (!seekElement) return;
      try {
        await playerStore.seek(Number(seekElement.value));
      } finally {
        setSeekDraft(null);
      }
    }
    // Native change fires on commit, unlike React onChange for range inputs.
    seekElement?.addEventListener('change', seekChanged);
    return () => {
      seekElement?.removeEventListener('change', seekChanged);
    };
  }, [hasState]);

  const displayedPosition = seekDraft ?? positionMs;
  const times = playbackTimes(opened, durationMs, displayedPosition);

  return <div className="player-progress">
    <span className="player-time elapsed" aria-label="已播放">{times.elapsed}</span>
    <div className="seek-track">
      {hasState && <input ref={seekInput} className="seek-bar" type="range" min="0" max={Math.max(0, durationMs - 1)}
        value={displayedPosition} aria-valuetext={formatPlaybackTime(displayedPosition)}
        style={{ '--progress': `${durationMs ? displayedPosition / durationMs * 100 : 0}%` } as CSSProperties}
        disabled={!connected || !opened || !durationMs}
        onPointerMove={event => {
          // Hover bubble: time under the pointer (or the dragged value while seeking).
          const box = event.currentTarget.getBoundingClientRect();
          if (!durationMs || !box.width) return;
          const ratio = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
          setHoverSeek({ x: ratio * 100, ms: seekDraft ?? ratio * durationMs });
        }}
        onPointerLeave={() => setHoverSeek(null)}
        onInput={event => setSeekDraft(Number(event.currentTarget.value))} aria-label="歌曲进度" />}
      {hoverSeek && durationMs ? <span className="seek-bubble" aria-hidden="true"
        style={{ left: `${seekDraft !== null ? seekDraft / durationMs * 100 : hoverSeek.x}%` }}>
        {formatPlaybackTime(seekDraft ?? hoverSeek.ms)}</span> : null}
    </div>
    <Button variant="unstyled" className="player-time total" onClick={() => setShowRemaining(value => !value)}
      title={showRemaining ? '点击显示总时长' : '点击显示剩余时长'} aria-label={showRemaining ? `剩余时长 ${times.remaining}` : `总时长 ${times.total}`}>
      {showRemaining ? `-${times.remaining}` : times.total}</Button>
  </div>;
});
