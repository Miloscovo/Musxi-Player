import { useMemo } from 'react';
import type { LibraryState, Track } from '../native/library.ts';

interface Collection {
  state: LibraryState | null;
  view: 'library' | 'search' | 'recent' | 'settings' | 'extensions';
  showTracks: boolean;
  requestedPlaylist: string;
  playlistOpenRejected: boolean;
  playlistQuery: string;
  searchRows: Track[];
}

const empty: Track[] = [];

export function collectionRows({ state, view, showTracks, requestedPlaylist, playlistOpenRejected, searchRows }: Collection) {
  const playlist = view === 'library' && showTracks;
  const waitingForPlaylist = playlist && !!requestedPlaylist && state?.playlistId !== requestedPlaylist;
  if (view === 'recent') return { rows: state?.recent ?? empty, waitingForPlaylist };
  if (view === 'search') return { rows: searchRows, waitingForPlaylist };
  const rows = playlist && !waitingForPlaylist && !playlistOpenRejected ? state?.tracks ?? empty : empty;
  return { rows, waitingForPlaylist };
}

export function useCollectionRows(collection: Collection) {
  const { rows, waitingForPlaylist } = collectionRows(collection);
  const playlistFilter = collection.view === 'search' ? '' : collection.playlistQuery.trim().toLocaleLowerCase();
  const filtered = useMemo(() => !playlistFilter ? rows : rows.filter(song =>
    [song.name, song.artist, song.album ?? ''].some(value => value.toLocaleLowerCase().includes(playlistFilter))),
  [playlistFilter, rows]);
  return { rows: filtered, waitingForPlaylist, playlistFilter };
}
