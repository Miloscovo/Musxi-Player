import type { LibraryState, Track } from '../library.ts';
import type { PlayerState } from '../types.ts';

export interface QueueSelection {
  readonly id: string;
  readonly index: number;
}

export interface PlaybackIdentity {
  readonly sourceTrackId: string;
  readonly queueSelection: QueueSelection | null;
  readonly hasNativeQueueEntryId: boolean;
}

type PlayerIdentitySource = Pick<PlayerState, 'opened' | 'trackId' | 'sourceTrackId' | 'queueEntryId'>;
type LibraryIdentitySource = Pick<LibraryState, 'queueSelection' | 'queueCurrentId' | 'queueSnapshot' | 'queue'>;
type MetadataSource = Pick<LibraryState, 'now' | 'queueCurrentId'>;

export function resolvePlaybackIdentity(
  player: PlayerIdentitySource | null | undefined,
  library: LibraryIdentitySource | null | undefined,
): PlaybackIdentity {
  const sourceTrackId = player?.opened ? (player.sourceTrackId || player.trackId) : '';

  if (player?.opened && player.queueEntryId) {
    const librarySelectedId = library?.queueSelection?.id;
    const snapshotIndex = library?.queueSnapshot && library.queueSnapshot.currentIndex >= 0
      ? library.queueSnapshot.currentIndex
      : -1;
    const queueIndex = library?.queue?.findIndex(track => track.entryId === player.queueEntryId) ?? -1;
    const resolvedIndex = queueIndex >= 0
      ? queueIndex
      : librarySelectedId === player.queueEntryId && library?.queueSelection
        ? library.queueSelection.index
        : snapshotIndex;
    return Object.freeze({
      sourceTrackId,
      queueSelection: Object.freeze({ id: player.queueEntryId, index: resolvedIndex }),
      hasNativeQueueEntryId: true,
    });
  }

  if (library?.queueSelection !== undefined) {
    return Object.freeze({
      sourceTrackId,
      queueSelection: library.queueSelection ? Object.freeze({ ...library.queueSelection }) : null,
      hasNativeQueueEntryId: true,
    });
  }

  const currentId = library?.queueCurrentId || '';
  const hasSnapshotIndex = !!library?.queueSnapshot && library.queueSnapshot.currentIndex >= 0;
  let queueSelection: QueueSelection | null = null;
  if (hasSnapshotIndex) {
    queueSelection = Object.freeze({ id: currentId, index: library!.queueSnapshot!.currentIndex });
  } else if (currentId && library?.queue) {
    const index = library.queue.findIndex(track => track.id === currentId);
    if (index >= 0) {
      queueSelection = Object.freeze({ id: currentId, index });
    }
  }

  return Object.freeze({
    sourceTrackId,
    queueSelection,
    hasNativeQueueEntryId: false,
  });
}

export function queueRowKey(track: Pick<Track, 'id' | 'entryId'>, globalIndex: number): string {
  return track.entryId || `${track.id}:${globalIndex}`;
}

export function isSelectedQueueRow(
  track: Pick<Track, 'id' | 'entryId'>,
  globalIndex: number,
  identity: PlaybackIdentity,
  legacyCurrentId?: string,
): boolean {
  if (identity.queueSelection) {
    if (track.entryId && identity.hasNativeQueueEntryId) {
      return track.entryId === identity.queueSelection.id;
    }
    return globalIndex === identity.queueSelection.index;
  }
  if (identity.hasNativeQueueEntryId) {
    return false;
  }
  return !!legacyCurrentId && track.id === legacyCurrentId;
}

export function resolveTrackMetadata(
  idOrIdentity: string | Pick<PlaybackIdentity, 'sourceTrackId'>,
  library: MetadataSource | null | undefined,
): LibraryState['now'] | undefined {
  const targetId = typeof idOrIdentity === 'string' ? idOrIdentity : idOrIdentity.sourceTrackId;
  if (!targetId || !library) return undefined;
  if (library.now.sourceTrackId !== undefined) {
    return library.now.sourceTrackId === targetId ? library.now : undefined;
  }
  if (library.queueCurrentId !== undefined && library.queueCurrentId !== targetId) {
    return undefined;
  }
  return library.now;
}
