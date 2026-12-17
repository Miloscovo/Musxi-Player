import type { LibraryState, Track } from '../native/library.ts';
import type { PlayerState } from '../native/types.ts';
import type { PlaybackIdentity } from '../native/adapter/identity.ts';

type PlaybackTarget =
  | Pick<PlayerState, 'opened' | 'trackId' | 'sourceTrackId'>
  | Pick<PlaybackIdentity, 'sourceTrackId'>;

export function isCurrentSong(song: Pick<Track, 'id' | 'name' | 'artist' | 'platforms'>,
  playback: PlaybackTarget | null | undefined, now?: LibraryState['now']) {
  if (!playback) return false;
  const activeTrackId = 'opened' in playback
    ? (playback.opened ? (playback.sourceTrackId || playback.trackId) : '')
    : playback.sourceTrackId;
  if (!activeTrackId) return false;
  if (song.id === activeTrackId) return true;
  return !!now?.platform && now.platform !== 'local' && (song.platforms?.length ?? 0) > 1
    && !!song.platforms?.includes(now.platform) && song.name === now.name && song.artist === now.artist;
}
