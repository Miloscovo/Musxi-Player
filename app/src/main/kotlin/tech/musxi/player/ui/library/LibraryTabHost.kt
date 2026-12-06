package tech.musxi.player.ui.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.musxi.core.account.AccountState
import tech.musxi.core.account.Platform
import tech.musxi.core.library.EditablePlaylist
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.PlaylistDeletionResult
import tech.musxi.core.library.PlaylistManagementInfo
import tech.musxi.core.library.SongSummary
import tech.musxi.core.recommendation.RecommendationState
import tech.musxi.playback.LocalAudioQueueState
import tech.musxi.playback.PlaybackQueueState
import tech.musxi.playback.PlaybackState
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.components.SongActionsUi
import tech.musxi.player.ui.localaudio.LocalAudioController
import tech.musxi.player.ui.localaudio.LocalAudioFolderRoute
import tech.musxi.player.ui.localaudio.LocalAudioHomeRoute
import tech.musxi.player.ui.localaudio.rememberLocalLibraryStatus
import tech.musxi.player.ui.nav.NavStackHost
import tech.musxi.player.ui.nav.NavStackState
import tech.musxi.player.ui.shell.ShellTab

/**
 * Remembers the library tab's playlist management controller and binds its lifecycle/account sync
 * effects so catalog pages and menus stay consistent with active accounts and navigation depth.
 */
@Composable
internal fun rememberPlaylistManagementController(
    app: MusxiApplication,
    libraryViewModel: LibraryViewModel,
    libraryNav: NavStackState,
    platform: Platform?,
    librarySegmentLocal: Boolean,
    connectedGenerations: Map<Platform, Long?>,
    onLibraryTab: Boolean,
    onNotice: (String) -> Unit,
): PlaylistManagementController {
    val controller = remember {
        PlaylistManagementController(
            actions = object : PlaylistManagementActions {
                override fun capabilities(platform: Platform) = app.playlists.capabilities(platform)
                override fun info(key: MediaKey, result: (Result<PlaylistManagementInfo>) -> Unit) =
                    app.playlists.managementInfo(key, result)
                override fun create(platform: Platform, name: String, result: (Result<EditablePlaylist>) -> Unit) =
                    app.playlists.createPlaylist(platform, name, result)
                override fun rename(target: EditablePlaylist, name: String, result: (Result<Unit>) -> Unit) =
                    app.playlists.renamePlaylist(target, name, result)
                override fun delete(target: EditablePlaylist, result: (Result<PlaylistDeletionResult>) -> Unit) =
                    app.playlists.deletePlaylist(target, result)
                override fun refresh(platform: Platform) {
                    app.playlists.catalog(platform).refresh()
                }
            },
            onNotice = onNotice,
            onDeleted = { key ->
                if (libraryViewModel.tracks.value.playlist?.key == key && libraryNav.stack.top == "playlist") {
                    libraryNav.pop()
                }
            },
        )
    }
    LaunchedEffect(libraryNav.depth) { controller.pageChanged() }
    LaunchedEffect(platform, connectedGenerations, librarySegmentLocal) {
        platform?.let { current ->
            if (librarySegmentLocal) controller.dismissMenu()
            else controller.sync(current, connectedGenerations[current])
        }
    }
    LifecycleStartEffect(onLibraryTab && libraryNav.depth == 1 && !librarySegmentLocal, platform) {
        val currentPlatform = libraryViewModel.playlists.value.filter.platform
        if (onLibraryTab && libraryNav.depth == 1 && !librarySegmentLocal && currentPlatform != null) {
            app.playlists.catalog(currentPlatform).open()
        }
        onStopOrDispose { currentPlatform?.let { app.playlists.catalog(it).cancel() } }
    }
    return controller
}

/**
 * Hosts the "曲库" tab stack: root library (platform playlists or 本地音频 home), local folder
 * detail, recommendations list, and playlist track list.
 */
@Composable
internal fun LibraryTabHost(
    app: MusxiApplication,
    dark: Boolean,
    libraryViewModel: LibraryViewModel,
    libraryNav: NavStackState,
    libraryList: LazyListState,
    localHomeList: LazyListState,
    localController: LocalAudioController,
    playlists: PlaylistUiState,
    tracks: TrackListUiState,
    playlistSearch: PlaylistSearchUi,
    managementBusy: Set<Platform>,
    playlistManagement: PlaylistManagementController,
    accounts: Map<Platform, AccountState>,
    recommendationStates: Map<Platform, RecommendationState>,
    recommendationPlatform: Platform?,
    recommendationListPlatform: Platform?,
    onRecommendationListPlatformChange: (Platform?) -> Unit,
    librarySegmentLocal: Boolean,
    onLibrarySegmentLocalChange: (Boolean) -> Unit,
    localFolderId: String?,
    onLocalFolderIdChange: (String?) -> Unit,
    onLocalSelectingChange: (Boolean) -> Unit,
    playback: PlaybackState,
    queue: PlaybackQueueState,
    localQueue: LocalAudioQueueState,
    localPlaying: Boolean,
    playerActive: Boolean,
    pendingSongId: String?,
    onPendingSongIdChange: (String?) -> Unit,
    contentInset: Dp,
    onPlayRecommendations: (Platform, Int, String?) -> Unit,
    onRefreshRecommendations: (Platform) -> Unit,
    onOpenAccount: () -> Unit,
    onExpandPlayer: () -> Unit,
    onNotice: (String) -> Unit,
    onCueCompletion: (String) -> Unit,
    songActionsFor: (SongSummary) -> SongActionsUi,
    onEnqueueFromSearch: (SongSummary, Boolean) -> Unit,
    onToggleFavoriteFromMenu: (SongSummary) -> Unit,
    onManagePlaylists: (SongSummary, MediaKey?) -> Unit,
) {
    NavStackHost(libraryNav, backEnabled = !playerActive) { key ->
        when (key) {
            "local-folder" -> LocalAudioFolderRoute(
                controller = localController,
                folderId = localFolderId,
                bottomInset = contentInset,
                nowPlayingAudioId = if (localPlaying) playback.localAudio?.id else null,
                onBack = { libraryNav.pop() },
                onNotice = onNotice,
                onSelectionChange = onLocalSelectingChange,
                onCueCompletion = onCueCompletion,
            )
            "recommendations" -> {
                val platform = recommendationListPlatform ?: playlists.filter.platform ?: Platform.NETEASE
                val recTracks = remember(platform, recommendationStates) {
                    recommendationTracksOf(platform, recommendationStates[platform])
                }
                TrackListContent(
                    state = recTracks,
                    dark = dark,
                    onBack = { libraryNav.pop() },
                    onPlayAll = { onPlayRecommendations(platform, 0, null) },
                    onSongClick = { song ->
                        val index = recTracks.items.indexOfFirst { it.key == song.key }
                        if (index >= 0) onPlayRecommendations(platform, index, song.key.stableId)
                    },
                    onLoadMore = {},
                    onRetry = { app.recommendations.open(platform) },
                    onPullRefresh = { onRefreshRecommendations(platform) },
                    nowPlayingId = playback.mediaId,
                    pendingSongId = pendingSongId,
                    bottomInset = contentInset,
                    songActions = songActionsFor,
                    onPlayNext = { song -> onEnqueueFromSearch(song, true) },
                    onAddToQueue = { song -> onEnqueueFromSearch(song, false) },
                    onToggleFavorite = onToggleFavoriteFromMenu,
                    onManagePlaylists = { song -> onManagePlaylists(song, null) },
                )
            }
            "playlist" -> TrackListContent(
                state = tracks,
                dark = dark,
                search = playlistSearch,
                onOpenSearch = libraryViewModel::openPlaylistSearch,
                onSearch = libraryViewModel::searchPlaylist,
                onCloseSearch = libraryViewModel::closePlaylistSearch,
                onFillForSearch = libraryViewModel::fillPlaylistForSearch,
                onCancelFill = libraryViewModel::cancelPlaylistFill,
                onBack = { libraryNav.pop() },
                onPlayAll = {
                    val playlist = tracks.playlist
                    val first = tracks.items.firstOrNull()
                    if (playlist != null && first != null) {
                        app.queuePlayback.playPlaylist(
                            playlist.key,
                            libraryViewModel.songKeyOf(first),
                            tracks.items,
                        )
                    }
                },
                onSongClick = { song ->
                    val playlist = tracks.playlist
                    if (playlist != null) {
                        onPendingSongIdChange(song.key.stableId)
                        app.queuePlayback.playPlaylist(
                            playlist.key,
                            libraryViewModel.songKeyOf(song),
                            tracks.items,
                        )
                    }
                },
                onLoadMore = libraryViewModel::loadMoreTracks,
                onRetry = libraryViewModel::retryTracks,
                onPullRefresh = libraryViewModel::refreshTracks,
                nowPlayingId = playback.mediaId,
                pendingSongId = pendingSongId,
                bottomInset = contentInset,
                songActions = songActionsFor,
                onPlayNext = { song -> onEnqueueFromSearch(song, true) },
                onAddToQueue = { song -> onEnqueueFromSearch(song, false) },
                onToggleFavorite = onToggleFavoriteFromMenu,
                onManagePlaylists = { song -> onManagePlaylists(song, tracks.playlist?.key) },
            )
            else -> {
                val libraryJournals by app.playbackJournal.state.collectAsStateWithLifecycle()
                LibraryContent(
                    state = playlists,
                    onSelectFilter = { picked ->
                        val fromLocal = librarySegmentLocal
                        onLibrarySegmentLocalChange(false)
                        if (!fromLocal || picked.platform != playlists.filter.platform) {
                            libraryViewModel.selectFilter(picked)
                        }
                    },
                    localSelected = librarySegmentLocal,
                    onSelectLocal = { onLibrarySegmentLocalChange(true) },
                    localStatus = rememberLocalLibraryStatus(localController),
                    localListState = localHomeList,
                    localContent = { header ->
                        LocalAudioHomeRoute(
                            header = header,
                            controller = localController,
                            bottomInset = contentInset,
                            nowPlayingFolderId = if (localPlaying) localQueue.folderId else null,
                            onOpenFolder = { id ->
                                if (libraryNav.push("local-folder")) onLocalFolderIdChange(id)
                            },
                            onOpenUnfiled = {
                                if (libraryNav.push("local-folder")) onLocalFolderIdChange(null)
                            },
                            onNotice = onNotice,
                            localPlaying = localPlaying,
                            listState = localHomeList,
                        )
                    },
                    onLoadMore = { libraryViewModel.loadPlaylists() },
                    onOpenPlaylist = { p ->
                        if (libraryNav.push("playlist")) libraryViewModel.openPlaylist(p)
                    },
                    onOpenAccount = onOpenAccount,
                    onRefresh = libraryViewModel::retryPlaylists,
                    onPullRefresh = libraryViewModel::refreshPlaylists,
                    bottomInset = contentInset,
                    home = remember(
                        libraryJournals,
                        accounts,
                        queue.songs.isNotEmpty(),
                        playlists.filter,
                        recommendationPlatform,
                        recommendationStates,
                    ) {
                        val platform = playlists.filter.platform
                        libraryHomeUiOf(
                            journal = platform?.let { libraryJournals[it] },
                            accountName = platform?.let { accounts[it]?.profile?.displayName },
                            playingQueue = queue.songs.isNotEmpty(),
                        ).copy(
                            recommendation = recommendationPlatform?.let {
                                recommendationCardOf(recommendationStates[it])
                            },
                        )
                    },
                    onOpenRecommendation = {
                        val platform = recommendationPlatform
                        if (platform != null && libraryNav.push("recommendations")) {
                            onRecommendationListPlatformChange(platform)
                        }
                    },
                    onPlayRecommendation = {
                        recommendationPlatform?.let { onPlayRecommendations(it, 0, null) }
                    },
                    onRetryRecommendation = {
                        recommendationPlatform?.let(app.recommendations::open)
                    },
                    nowPlayingId = playback.mediaId,
                    onResume = {
                        playlists.filter.platform?.let { app.playbackJournal.restore(it) }
                        onExpandPlayer()
                    },
                    onPlayRecent = { song -> app.queuePlayback.playSong(song) },
                    onRemoveRecent = { song ->
                        playlists.filter.platform?.let { app.playbackJournal.removeRecent(it, song.key) }
                    },
                    listState = libraryList,
                    canCreatePlaylist = playlists.filter.platform?.let { app.playlists.capabilities(it).create } == true,
                    onCreatePlaylist = playlistManagement::openCreate,
                    management = playlistManagement.menu,
                    onPlaylistMenu = playlistManagement::openMenu,
                    onDismissManagement = playlistManagement::dismissMenu,
                    onRenamePlaylist = playlistManagement::openRename,
                    onDeletePlaylist = playlistManagement::openDelete,
                    onMovePlaylist = { key, before, revision ->
                        libraryViewModel.movePlaylist(key, before, revision, onNotice)
                    },
                    onMoveToStart = {
                        val key = playlistManagement.menu?.playlist?.key ?: return@LibraryContent
                        libraryViewModel.movePlaylistToStart(key, playlists.revision, onNotice)
                        playlistManagement.dismissMenu()
                    },
                    onMoveToEnd = {
                        val key = playlistManagement.menu?.playlist?.key ?: return@LibraryContent
                        if (!playlists.complete) onNotice("请先加载完整歌单列表")
                        else libraryViewModel.movePlaylist(key, null, playlists.revision, onNotice)
                        playlistManagement.dismissMenu()
                    },
                    onResetOrder = {
                        libraryViewModel.resetPlaylistOrder(playlists.revision, onNotice)
                        playlistManagement.dismissMenu()
                    },
                    managementEnabled = playlists.filter.platform !in managementBusy,
                )
            }
        }
    }
}
