import type { LibraryState, Track, TrackPage, TrackSnapshot } from '../native/library.ts';
import { trackPageLength, trackPageSize } from '../native/library.ts';

type ReadPage = (page: number) => Promise<LibraryState | TrackPage | null>;

// Keep loaded pages together so a confirmed edit can replace, rather than append to, the list.
export class PlaylistPages {
  private pages = new Map<number, Track[]>();
  private previous: LibraryState | null = null;
  private dirty = false;
  private attempt = 0;

  async update(value: LibraryState, page: number, read: ReadPage) {
    const attempt = ++this.attempt;
    const last = Math.max(1, Math.min(page, Math.ceil(value.trackCount / trackPageSize)));
    if (value.trackSnapshot) {
      const tracks = await this.versionedRows(value, value.trackSnapshot, page, last, read, attempt);
      if (!tracks || attempt !== this.attempt) return null;
      const state = { ...value, tracks };
      this.pages.clear(); this.previous = state; this.dirty = false;
      return { state, page: last };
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

  private async versionedRows(value: LibraryState, version: TrackSnapshot, page: number, last: number, read: ReadPage, attempt: number) {
    const previous = this.previous;
    const before = previous?.trackSnapshot;
    let reusable = 0;
    if (previous && before && previous.playlistId === value.playlistId && before.session === version.session) {
      if (version.revision < before.revision) return null;
      if (version.revision === before.revision && previous.trackCount === value.trackCount) {
        if (previous.tracks.length === Math.min(last * trackPageSize, value.trackCount)) return previous.tracks;
        reusable = previous.tracks.length;
      } else if (version.revision === before.revision + 1) {
        reusable = Math.min(previous.tracks.length, version.unchangedPrefix);
      }
    }
    // A partially filled page may have gained rows since the previous read.
    const kept = Math.min(last, Math.floor(reusable / trackPageSize));
    const rows = previous && kept ? previous.tracks.slice(0, kept * trackPageSize) : [];
    for (let index = kept + 1; index <= last; index++) {
      const result = index === page ? value : await read(index);
      if (attempt !== this.attempt || !result || result.playlistId !== value.playlistId
        || result.trackSnapshot?.session !== version.session || result.trackSnapshot.revision !== version.revision
        || ('page' in result && result.page !== index) || ('trackCount' in result && result.trackCount !== value.trackCount)
        || result.tracks.length !== trackPageLength(value.trackCount, index)) return null;
      rows.push(...result.tracks);
    }
    return rows;
  }
}
