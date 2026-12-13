import { useEffect, useState } from 'react';
import { native } from '../native/client';
import type { Lyrics } from '../native/library';
import { lyricsSource, reuseLyrics } from './lyrics';
import { useTrackMetadata } from './useTrackMetadata';

interface Track { id: string; lyrics: Lyrics | null; failed: boolean }

export function useDesktopTrack(id: string, active = true) {
  const now = useTrackMetadata(id, active);
  const [track, setTrack] = useState<Track>({ id: '', lyrics: null, failed: false });
  useEffect(() => {
    if (!id || !active) return;
    return native.observeChanges('lyrics', async (signal, connected) => {
      try {
        const value = await native.library.lyrics(lyricsSource(id), id, signal);
        if (signal.aborted) return;
        if (value.id !== id) return 500;
        if (value.status === 'ready') setTrack(current => {
          const lyrics = reuseLyrics(current.id === id ? current.lyrics : null, value);
          return current.lyrics === lyrics && !current.failed ? current : { id, lyrics, failed: false };
        });
        const delay = value.status === 'pending' ? 250 : value.translationPending ? 500 : 4000;
        return connected ? (delay < 4000 ? 1500 : 10000) : delay;
      } catch {
        if (signal.aborted) return;
        setTrack(current => current.id === id && current.lyrics ? current : { id, lyrics: null, failed: true });
        return 1500;
      }
    });
  }, [id, active]);
  return { lyrics: track.id === id ? track.lyrics : null, failed: track.id === id && track.failed, cover: now?.cover ?? '' };
}
