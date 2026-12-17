import { useMemo } from 'react';
import { playerStore, usePlayerMeta, usePlayerPosition } from '../stores/playerStore';
import type { PlayerState } from '../native/types';

export function usePlayerState(enabled = true) {
  const meta = usePlayerMeta(m => m, enabled);
  const positionMs = usePlayerPosition(enabled);
  const state: PlayerState | null = useMemo(
    () => (meta.state ? { ...meta.state, positionMs } : null),
    [meta.state, positionMs],
  );
  return {
    state,
    error: meta.error,
    loading: meta.loading,
    busy: meta.busy,
    connected: meta.connected,
    refresh: playerStore.refresh,
    pause: playerStore.pause,
    resume: playerStore.resume,
    seek: playerStore.seek,
    setVolume: playerStore.setVolume,
  };

}
