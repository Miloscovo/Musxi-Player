import type { RefObject } from 'react';
import type { Virtualizer } from '@tanstack/react-virtual';
import { Button } from '../../components/ui/button';
import { EmptyState } from '../../components/ui/empty-state';
import { Skeleton } from '../../components/ui/skeleton';
import type { useLibrary } from '../../composables/useLibrary';
import type { LibraryState, Track } from '../../native/library';
import type { PlayerState } from '../../native/types';
import type { PlayerMetaSnapshot } from '../../stores/playerStore';
import LibraryTrackRow from '../LibraryTrackRow';

export interface TrackListContainerProps {
  ariaLabel?: string;
  view: 'library' | 'search' | 'recent';
  isLocal: boolean;
  library: ReturnType<typeof useLibrary>;
  state: LibraryState | null;
  error: string;
  busy: boolean;
  rows: Track[];
  songScroll: RefObject<HTMLDivElement | null>;
  songList: RefObject<HTMLDivElement | null>;
  virtualSongs: Virtualizer<HTMLDivElement, Element>;
  listOffset: number;
  scrollbarVisible: boolean;
  onScroll: () => void;
  playback?: PlayerMetaSnapshot | PlayerState | null;
  onResume?: () => void;
  signIn?: () => void;
  menuId: string;
  onMenu: (id: string) => Promise<void>;
  onCloseMenu: (id: string) => void;
  discoveryDetail: Track | null;
  onRetryDiscovery?: (list: Track) => void;
  songsLoading: boolean;
  trackSkeletonCount: number;
  showPlaylistError: boolean;
  emptyTracksLabel: string;
}

export default function TrackListContainer({
  ariaLabel,
  view,
  isLocal,
  library,
  state,
  error,
  busy,
  rows,
  songScroll,
  songList,
  virtualSongs,
  listOffset,
  scrollbarVisible,
  onScroll,
  playback,
  onResume,
  signIn,
  menuId,
  onMenu,
  onCloseMenu,
  discoveryDetail,
  onRetryDiscovery,
  songsLoading,
  trackSkeletonCount,
  showPlaylistError,
  emptyTracksLabel,
}: TrackListContainerProps) {
  return (
    <div className="track-table" role="table" aria-label={ariaLabel}>
      <div className="track-table-head track-row" role="row">
        <span role="columnheader" aria-label="序号"/>
        <span aria-hidden="true"/>
        <span role="columnheader">歌曲</span>
        <span role="columnheader">歌手</span>
        <span role="columnheader">专辑</span>
        <span role="columnheader">时长</span>
        <span aria-hidden="true"/>
      </div>
      <div ref={songScroll} className={`song-scroll${scrollbarVisible ? ' scrollbar-visible' : ''}`} onScroll={onScroll}>
        <div ref={songList} className="song-list" role="rowgroup" style={{ position: 'relative', height: virtualSongs.getTotalSize() }}>
          {virtualSongs.getVirtualItems().map(item => {
            const song = rows[item.index];
            return (
              <LibraryTrackRow
                key={song.id}
                song={song}
                index={item.index}
                offset={item.start - listOffset}
                measureElement={virtualSongs.measureElement}
                view={view}
                isLocal={isLocal}
                library={library}
                playback={playback}
                onResume={onResume}
                signIn={signIn}
                menuSelected={menuId === song.id}
                menu={onMenu}
                closeMenu={onCloseMenu}
              />
            );
          })}
        </div>
        {discoveryDetail && !songsLoading && ((state?.playlistId === discoveryDetail.id && state.playlistIncomplete) || error) && (
          <div className="discovery-status" role="status">
            <span>{error || '歌单未完整加载'}</span>
            <Button variant="ghost" disabled={busy} onClick={() => onRetryDiscovery?.(discoveryDetail)}>重试</Button>
          </div>
        )}
        {!rows.length && (songsLoading ? (
          <div className="track-loading" role="status" aria-label="正在加载歌曲列表">
            {Array.from({ length: trackSkeletonCount }, (_, index) => (
              <div key={index} className="song track-row track-skeleton" aria-hidden="true">
                <Skeleton className="track-index"/><Skeleton className="cover"/><Skeleton className="track-name"/><Skeleton className="track-artist"/>
                <Skeleton className="track-album"/><Skeleton className="track-duration"/><span className="song-actions"/>
              </div>
            ))}
          </div>
        ) : (
          <EmptyState
            className="empty-tracks tw:my-3 tw:min-h-[110px] tw:border-0 tw:bg-transparent"
            role={showPlaylistError ? 'status' : undefined}
            title={emptyTracksLabel}
          />
        ))}
        {view === 'search' && rows.length > 0 && state?.searchMore && state?.operation?.kind === 'search' && state.operation.status === 'pending' && (
          <div className="search-loading-more" role="status">正在加载更多结果…</div>
        )}
      </div>
    </div>
  );
}
