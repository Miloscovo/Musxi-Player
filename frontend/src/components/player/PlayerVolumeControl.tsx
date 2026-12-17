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
  const volumeInput = useRef<HTMLInputElement>(null);

  const wheelVolume = useRef<number | null>(hasState ? volumePercent : null);
  wheelVolume.current = hasState ? volumePercent : null;

  useEffect(() => {
    const input = volumeInput.current;
    if (input && connected) {
      return bindWheelRange(
        input,
        playerStore.setVolume,
        setVolumeDraft,
        () => wheelVolume.current,
        5,
        1,
      );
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

  return <div className="volume-control">
    <PlayerControl variant="unstyled" className="icon volume-button" aria-label={volumePercent === 0 ? '取消静音' : '静音'} aria-pressed={volumePercent === 0} disabled={busy || !connected}
      onClick={onMute}>
      <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 9h4l5-4v14l-5-4H3z" fill="currentColor"/>
      <path d={volumePercent === 0 ? 'm16 9 6 6m0-6-6 6' : 'M16 8a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14'} fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round"/></svg>
    </PlayerControl>
    <input ref={volumeInput} type="range" min="0" max="100" value={volumeDraft ?? volumePercent}
      style={{ '--volume': `${volumeDraft ?? volumePercent}%` } as CSSProperties}
      disabled={!connected} onInput={event => setVolumeDraft(Number(event.currentTarget.value))} aria-label="音量" />
    <span id="volume" className="sr-only">{volumePercent}%</span>
  </div>;
});
