import { memo, useEffect, useRef, useState, type CSSProperties } from 'react';
import PlayerControl from '../PlayerControl';
import { bindWheelRange } from '../../composables/wheelRange';
import { playerStore, usePlayerMeta } from '../../stores/playerStore';

export default memo(function PlayerVolumeControl({ onMute }: { onMute: () => void }) {
  const { hasState, volumePercent, connected, busy } = usePlayerMeta(meta => ({
    hasState: meta.state !== null,
    volumePercent: meta.state?.volumePercent ?? 0,
    connected: meta.connected,
    busy: meta.busy,
  }));
  const [volumeDraft, setVolumeDraft] = useState<number | null>(null);
  const [wheelBubbleVisible, setWheelBubbleVisible] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);
  const volumeInput = useRef<HTMLInputElement>(null);
  const bubbleTimer = useRef<number | undefined>(undefined);

  const wheelVolume = useRef<number | null>(hasState ? volumePercent : null);
  wheelVolume.current = hasState ? volumePercent : null;

  useEffect(() => () => {
    if (bubbleTimer.current !== undefined) window.clearTimeout(bubbleTimer.current);
  }, []);

  useEffect(() => {
    const input = volumeInput.current;
    const container = containerRef.current;
    if (input && connected) {
      const hideWheelBubble = () => {
        if (bubbleTimer.current !== undefined) {
          window.clearTimeout(bubbleTimer.current);
          bubbleTimer.current = undefined;
        }
        setWheelBubbleVisible(false);
      };
      const stopWheel = bindWheelRange(
        input,
        playerStore.setVolume,
        setVolumeDraft,
        () => wheelVolume.current,
        5,
        1,
        { invert: true, container, onCancel: hideWheelBubble },
      );
      const showWheelBubble = (event: Event) => {
        const wheelEvent = event as WheelEvent;
        if (input.disabled || !wheelEvent.deltaY || wheelEvent.ctrlKey || wheelEvent.metaKey) return;
        setWheelBubbleVisible(true);
        if (bubbleTimer.current !== undefined) window.clearTimeout(bubbleTimer.current);
        bubbleTimer.current = window.setTimeout(() => {
          bubbleTimer.current = undefined;
          setWheelBubbleVisible(false);
        }, 650);
      };
      container?.addEventListener('wheel', showWheelBubble, { passive: true });
      return () => {
        container?.removeEventListener('wheel', showWheelBubble);
        hideWheelBubble();
        stopWheel();
      };
    }
  }, [hasState, connected]);

  useEffect(() => {
    const volumeElement = volumeInput.current;
    async function volumeChanged() {
      if (!volumeElement) return;
      try {
        await playerStore.setVolume(Number(volumeElement.value));
      } finally {
        setVolumeDraft(null);
      }
    }
    // Native change fires on commit, unlike React onChange for range inputs.
    volumeElement?.addEventListener('change', volumeChanged);
    return () => {
      volumeElement?.removeEventListener('change', volumeChanged);
    };
  }, [hasState]);

  if (!hasState) return null;

  const effectiveVolume = Math.round(Math.min(100, Math.max(0, volumeDraft ?? volumePercent)));
  const isMuted = effectiveVolume === 0;
  const showBubble = volumeDraft !== null || wheelBubbleVisible;

  return <div ref={containerRef} className="volume-control" data-dragging={volumeDraft !== null ? 'true' : undefined}>
    <PlayerControl variant="unstyled" className="icon volume-button" aria-label={volumePercent === 0 ? '取消静音' : '静音'} aria-pressed={volumePercent === 0} disabled={busy || !connected}
      onClick={onMute}>
      <svg viewBox="0 0 24 24" aria-hidden="true">
        <path d="M3 9h4l5-4v14l-5-4H3z" fill="currentColor" />
        {isMuted ? (
          <path d="m16 9 6 6m0-6-6 6" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" />
        ) : effectiveVolume < 50 ? (
          <path d="M16 8.5a5.5 5.5 0 0 1 0 7" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" />
        ) : (
          <path d="M16 8.5a5.5 5.5 0 0 1 0 7m3-10.5a9.5 9.5 0 0 1 0 14" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" />
        )}
      </svg>
    </PlayerControl>
    <input ref={volumeInput} type="range" min="0" max="100" value={volumeDraft ?? volumePercent}
      style={{ '--volume': `${effectiveVolume}%` } as CSSProperties}
      disabled={!connected} onInput={event => setVolumeDraft(Number(event.currentTarget.value))} aria-label="音量" />
    {showBubble && <span className="volume-bubble" aria-hidden="true">{effectiveVolume}%</span>}
    <span id="volume" className="sr-only">{volumePercent}%</span>
  </div>;
});
