import { useMemo } from 'react';
import { libraryStore, useLibrarySelector } from '../stores/libraryStore';

export function useLibrary() {
  const snapshot = useLibrarySelector(s => s);
  const actions = useMemo(() => ({
    refresh: () => libraryStore.refresh(),
    getQueuePage: libraryStore.getQueuePage,
    loadNextPage: libraryStore.loadNextPage,
    discover: libraryStore.discover,
    search: libraryStore.search,
    sourceCollections: libraryStore.sourceCollections,
    open: libraryStore.open,
    play: libraryStore.play,
    playDiscovery: libraryStore.playDiscovery,
    playPlaylist: libraryStore.playPlaylist,
    setPlaybackOrder: libraryStore.setPlaybackOrder,
    qualities: libraryStore.qualities,
    setQuality: libraryStore.setQuality,
    setPlatform: libraryStore.setPlatform,
    queueNext: libraryStore.queueNext,
    queueRemove: libraryStore.queueRemove,
    queueMove: libraryStore.queueMove,
    queueClear: libraryStore.queueClear,
    recentRemove: libraryStore.recentRemove,
    recentClear: libraryStore.recentClear,
    importLocal: libraryStore.importLocal,
    rescanLocal: libraryStore.rescanLocal,
    removeLocalFolder: libraryStore.removeLocalFolder,
    removeLocalTrack: libraryStore.removeLocalTrack,
    skip: libraryStore.skip,
    menu: libraryStore.menu,
    favorite: libraryStore.favorite,
    add: libraryStore.add,
    login: libraryStore.login,
    logout: libraryStore.logout,
    pairStart: libraryStore.pairStart,
    pairStop: libraryStore.pairStop,
    sync: libraryStore.sync,
    cancel: libraryStore.cancel,
  }), []);

  return {
    state: snapshot.state,
    error: snapshot.error,
    pending: snapshot.pending,
    page: snapshot.page,
    ...actions,
  };
}
