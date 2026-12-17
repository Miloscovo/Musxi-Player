import { useEffect, useState } from 'react';
import { native } from '../native/client.ts';
import type { LibraryState } from '../native/library.ts';
import { resolveTrackMetadata, type PlaybackIdentity } from '../native/adapter/identity.ts';

type Metadata = Pick<LibraryState, 'now' | 'queueCurrentId'>;

// Older v1 hosts may omit queueCurrentId. An explicit empty id means no track.
export function matchingTrack(id: string | Pick<PlaybackIdentity, 'sourceTrackId'>, library: Metadata | null) {
  const matched = resolveTrackMetadata(id, library);
  return matched;
}

export function useTrackMetadata(id: string, active: boolean) {
  const [track, setTrack] = useState<{ id: string; now: Metadata['now'] } | null>(null);
  useEffect(() => {
    if (!active || !id) return;
    return native.observeChanges('library', async (signal, connected) => {
      const now = matchingTrack(id, await native.library.getState(1, signal, true));
      if (signal.aborted) return;
      if (!now) return 400;
      setTrack(previous => previous?.id === id && previous.now.name === now.name &&
        previous.now.artist === now.artist && previous.now.cover === now.cover ? previous : { id, now });
      return connected ? 10000 : 4000;
    });
  }, [id, active]);
  return track?.id === id ? track.now : undefined;
}
