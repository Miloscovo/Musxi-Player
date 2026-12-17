import type { LibraryState, Track, TrackPage, TrackSnapshot } from '../native/library.ts';
import { effectivePageSize } from '../stores/pagination.ts';

type ReadPage = (page: number) => Promise<LibraryState | TrackPage | null>;

// Only a complete, verified prefix can carry filter results across arrays.
// Symbols avoid retaining earlier arrays through a chain of page appends.
const origins = new WeakMap<Track[], { id: symbol; parent?: symbol }>();

export function createPlaylistFilter(query: string) {
  let cached: { id: symbol; length: number; matches: Track[] } | undefined;
  return (rows: Track[]) => {
    if (!query) return rows;
    const origin = origins.get(rows);
    if (cached && origin?.id === cached.id) return cached.matches;
    const prefix = cached && origin?.parent === cached.id ? cached : undefined;
    const added: Track[] = [];
    for (let i = prefix?.length ?? 0; i < rows.length; i++) {
      const song = rows[i];
      if (!song.name.toLocaleLowerCase().includes(query) && !song.artist.toLocaleLowerCase().includes(query)
          && !(song.album ?? '').toLocaleLowerCase().includes(query)) continue;
      added.push(song);
    }
    const matches = (prefix?.matches.length ?? 0) + added.length === rows.length ? rows
      : !prefix ? added : added.length ? prefix.matches.concat(added) : prefix.matches;
    cached = origin ? { id: origin.id, length: rows.length, matches } : undefined;
    return matches;
  };
}

// Keep loaded pages together so a confirmed edit can replace, rather than append to, the list.
export class PlaylistPages {
  private pages = new Map<number, Track[]>();
  private previous: LibraryState | null = null;
  private dirty = false;
  private attempt = 0;

  async update(value: LibraryState, page: number, read: ReadPage, batchDeadline = 0) {
    const attempt = ++this.attempt;
    const pageSize = effectivePageSize(value);
    const last = Math.max(1, Math.min(page, Math.ceil(value.trackCount / pageSize)));
    if (value.trackSnapshot) {
      const tracks = await this.versionedRows(value, value.trackSnapshot, page, last, read, attempt, batchDeadline);
      if (!tracks || attempt !== this.attempt) return null;
      const state = { ...value, tracks };
      this.pages.clear(); this.previous = state; this.dirty = false;
      return { state, page: Math.max(1, Math.ceil(tracks.length / pageSize)) };
    }
    // Older hosts only expose operation and loading transitions.
    const same = this.previous?.playlistId === value.playlistId;
    const edited = value.operation.status === 'completed' && ['song_update', 'tracks'].includes(value.operation.kind)
      && (this.previous?.operation.id !== value.operation.id || this.previous?.operation.status !== 'completed');
    this.dirty = same && (this.dirty || !!this.previous?.trackSnapshot || edited || this.previous!.trackCount !== value.trackCount
      || !!this.previous!.playlistLoading && !value.playlistLoading);
    const pages = this.dirty ? new Map<number, Track[]>() : new Map(same ? this.pages : []);
    if (this.dirty) {
      for (let index = 1; index <= last; index++) {
        const snapshot = index === page ? value : await read(index);
        if (attempt !== this.attempt || !snapshot || !('operation' in snapshot) || snapshot.trackSnapshot
          || snapshot.playlistId !== value.playlistId || snapshot.trackCount !== value.trackCount
          || snapshot.operation.id !== value.operation.id || snapshot.operation.status !== value.operation.status) return null;
        pages.set(index, snapshot.tracks);
      }
    } else pages.set(page, value.tracks);
    const state = { ...value, tracks: [...pages].sort(([a], [b]) => a - b).flatMap(([, tracks]) => tracks) };
    this.pages = pages; this.previous = state; this.dirty = false;
    return { state, page: last };
  }

  private async versionedRows(value: LibraryState, version: TrackSnapshot, page: number, last: number, read: ReadPage, attempt: number, batchDeadline: number) {
    const pageSize = effectivePageSize(value);
    const previous = this.previous;
    const before = previous?.trackSnapshot;
    let reusable = 0;
    if (previous && before && previous.playlistId === value.playlistId && before.session === version.session) {
      if (version.revision < before.revision) return null;
      if (version.revision === before.revision && previous.trackCount === value.trackCount) {
        if (previous.tracks.length === Math.min(last * pageSize, value.trackCount)) return previous.tracks;
        reusable = previous.tracks.length;
      } else if (version.revision === before.revision + 1) {
        reusable = Math.min(previous.tracks.length, version.unchangedPrefix);
      }
    }
    // A partially filled page may have gained rows since the previous read.
    const kept = Math.min(last, Math.floor(reusable / pageSize));
    const added: Track[] = [];
    // Bound automatic filtering work. A slow bridge returns control after the current request.
    const limit = batchDeadline && kept === page - 1
      ? Math.min(page + 7, Math.ceil(value.trackCount / pageSize)) : last;
    for (let index = kept + 1; index <= last; index++) {
      const result = index === page ? value : await read(index);
      if (attempt !== this.attempt || !result || result.playlistId !== value.playlistId
        || result.trackSnapshot?.session !== version.session || result.trackSnapshot.revision !== version.revision
        || ('page' in result && result.page !== index) || ('trackCount' in result && result.trackCount !== value.trackCount)
        || result.tracks.length !== Math.max(0, Math.min(pageSize, value.trackCount - (index - 1) * pageSize))) return null;
      added.push(...result.tracks);
      if (index === last && last < limit && performance.now() < batchDeadline) last++;
    }
    const complete = previous && kept * pageSize === previous.tracks.length;
    const rows = !previous || !kept ? added
      : complete ? previous.tracks.concat(added) : previous.tracks.slice(0, kept * pageSize).concat(added);
    const parent = complete ? origins.get(previous.tracks)?.id : undefined;
    origins.set(rows, { id: Symbol(), parent });
    return rows;
  }
}
