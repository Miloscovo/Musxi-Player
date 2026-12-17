package tech.musxi.player.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tech.musxi.accounts.NeteaseWebLogin
import tech.musxi.accounts.NeteaseWebLoginSession
import tech.musxi.core.account.AccountPhase
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.pairing.PcPairingOutcome
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.core.playback.SourceSelectionPhase
import tech.musxi.core.settings.LyricsColorMode
import tech.musxi.playback.OutputFailure
import tech.musxi.playback.OutputSelectionException
import tech.musxi.playback.PlaybackState
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.account.AccountPageActions
import tech.musxi.player.ui.account.AccountViewModel
import tech.musxi.player.ui.account.UpdateActions
import tech.musxi.player.ui.account.aboutUpdateUiOf
import tech.musxi.player.ui.account.isTrustedReleasePage
import tech.musxi.player.ui.account.justUpdatedNotice
import tech.musxi.player.ui.account.shouldAutoPromptUpdate
import tech.musxi.player.ui.components.DialogOverlayState
import tech.musxi.player.ui.components.LocalPageBackdrop
import tech.musxi.player.ui.components.LocalPageBarsHidden
import tech.musxi.player.ui.components.LocalPlaybackActive
import tech.musxi.player.ui.components.MenuOverlayState
import tech.musxi.player.ui.components.ShimmerHost
import tech.musxi.player.ui.components.SongActionsUi
import tech.musxi.player.ui.components.WideWidthBreakpoint
import tech.musxi.player.ui.library.LibraryFilter
import tech.musxi.player.ui.library.LibraryLock
import tech.musxi.player.ui.library.LibraryLockStore
import tech.musxi.player.ui.library.LibraryTabHost
import tech.musxi.player.ui.library.LibraryViewModel
import tech.musxi.player.ui.library.PlaylistDeleteDialogHost
import tech.musxi.player.ui.library.PlaylistNameDialogHost
import tech.musxi.player.ui.library.libraryLockPrefs
import tech.musxi.player.ui.library.recommendationPlayFailureText
import tech.musxi.player.ui.library.recommendationRefreshNotice
import tech.musxi.player.ui.library.rememberPlaylistManagementController
import tech.musxi.player.ui.localaudio.AppLocalAudioController
import tech.musxi.player.ui.localaudio.LOCAL_ARTWORK_AUTO
import tech.musxi.player.ui.localaudio.LOCAL_ARTWORK_OFF
import tech.musxi.player.ui.localaudio.LocalTaskViewModel
import tech.musxi.player.ui.localaudio.LocalCoverCropHost
import tech.musxi.player.ui.localaudio.LocalSelectionBarHost
import tech.musxi.player.ui.localaudio.localArtworkFillText
import tech.musxi.player.ui.localaudio.rememberCoverCropHost
import tech.musxi.player.ui.me.lyricsColorModeOf
import tech.musxi.player.ui.me.meUiOf
import tech.musxi.player.ui.me.translationPreferenceOf
import tech.musxi.player.ui.nav.rememberNavStackState
import tech.musxi.player.ui.pairing.PcPairingConfirmSheet
import tech.musxi.player.ui.player.BindFavoriteResync
import tech.musxi.player.ui.player.CoverRef
import tech.musxi.player.ui.player.FavoriteIntentController
import tech.musxi.player.ui.player.LyricsPlayhead
import tech.musxi.player.ui.player.MoreAction
import tech.musxi.player.ui.player.PlaybackProgress
import tech.musxi.player.ui.player.PlayerLayerHost
import tech.musxi.player.ui.player.PlayerOverlaysHost
import tech.musxi.player.ui.player.PlayerStatus
import tech.musxi.player.ui.player.SleepTimerClockEffect
import tech.musxi.player.ui.player.activeLineOnly
import tech.musxi.player.ui.player.documentOnly
import tech.musxi.player.ui.player.isLocalPlayback
import tech.musxi.player.ui.player.localFolderNameOf
import tech.musxi.player.ui.player.localNeighbourCover
import tech.musxi.player.ui.player.localQueueUiOf
import tech.musxi.player.ui.player.lyricsDocumentOf
import tech.musxi.player.ui.player.lyricsUiOf
import tech.musxi.player.ui.player.miniPlayerUi
import tech.musxi.player.ui.player.playbackProgressOf
import tech.musxi.player.ui.player.playerPaletteFor
import tech.musxi.player.ui.player.playerUiOf
import tech.musxi.player.ui.player.positionOnly
import tech.musxi.player.ui.player.rememberCoverColor
import tech.musxi.player.ui.player.rememberMembershipEditor
import tech.musxi.player.ui.player.rememberPlayerMenusState
import tech.musxi.player.ui.player.rememberPlayerProgress
import tech.musxi.player.ui.player.rememberSleepTimerUi
import tech.musxi.player.ui.player.slowPlaybackStateOf
import tech.musxi.player.ui.player.sourcePanelUiOf
import tech.musxi.player.ui.player.translationShown
import tech.musxi.player.ui.player.withoutPosition
import tech.musxi.player.ui.search.RecentSearches
import tech.musxi.player.ui.search.SearchPhase
import tech.musxi.player.ui.search.SearchScreen
import tech.musxi.player.ui.search.SearchViewModel
import tech.musxi.player.ui.shell.MePcPairingKey
import tech.musxi.player.ui.shell.MeRootKey
import tech.musxi.player.ui.shell.MeTab
import tech.musxi.player.ui.shell.MeTabActions
import tech.musxi.player.ui.shell.NoticeState
import tech.musxi.player.ui.shell.ScrollChrome
import tech.musxi.player.ui.shell.ShellOverlayLayout
import tech.musxi.player.ui.shell.ShellTab
import tech.musxi.player.ui.shell.SwipeDir
import tech.musxi.player.ui.shell.SwipeTarget
import tech.musxi.player.ui.shell.cacheClearNotice
import tech.musxi.player.ui.shell.dockNoticeOf
import tech.musxi.player.ui.shell.handlePlayerBack
import tech.musxi.player.ui.shell.rememberSettledDockInset
import tech.musxi.player.ui.shell.rememberSwipeSwitchState
import tech.musxi.player.ui.shell.swipeTarget
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.LocalMusxi
import tech.musxi.player.ui.theme.SystemBarIcons
import tech.musxi.player.ui.theme.displayName
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.rememberReducedMotion
import tech.musxi.player.ui.wallpaper.LocalWallpaperHosts
import tech.musxi.player.ui.wallpaper.WallpaperHosts
import tech.musxi.player.ui.wallpaper.WallpaperKind
import tech.musxi.player.ui.wallpaper.rememberInterfaceBackdrop
import tech.musxi.player.ui.wallpaper.rememberWallpaperHost
import tech.musxi.player.ui.wallpaper.rememberWallpaperLook
import tech.musxi.player.widget.ShellLaunchAction
import tech.musxi.player.widget.WidgetResumeSource
import tech.musxi.player.widget.DesktopPlaybackResult
import tech.musxi.player.widget.localWidgetResumeOf
import tech.musxi.player.widget.pickLatestWidgetResume
import tech.musxi.player.widget.widgetSnapshotOf

/**
 * Shell for the real Compose front end: coordinates app state, navigation stacks, and the four
 * layered hosts ([ShellOverlayLayout], [LibraryTabHost], [PlayerLayerHost], [PlayerOverlaysHost]).
 */
@Composable
fun MainShell(
    app: MusxiApplication,
    dark: Boolean,
    launchRequest: Pair<Long, ShellLaunchAction>? = null,
    onConsumeLaunchRequest: (Long) -> Unit = {},
) = MainShell(
    app = app,
    dark = dark,
    onCompose = null,
    launchRequest = launchRequest,
    onConsumeLaunchRequest = onConsumeLaunchRequest,
)

@Composable
internal fun MainShell(
    app: MusxiApplication,
    dark: Boolean,
    onCompose: (() -> Unit)?,
    launchRequest: Pair<Long, ShellLaunchAction>? = null,
    onConsumeLaunchRequest: (Long) -> Unit = {},
) {
    if (onCompose != null) SideEffect(onCompose)

    val notice = remember { NoticeState() }
    val accounts by app.accounts.states.collectAsStateWithLifecycle()
    val settings by app.settings.collectAsStateWithLifecycle()
    val cacheState by app.cache.state.collectAsStateWithLifecycle()
    val libraryViewModel: LibraryViewModel = viewModel { LibraryViewModel(app) }
    val accountViewModel: AccountViewModel = viewModel { AccountViewModel(app.accounts) }
    val searchViewModel: SearchViewModel = viewModel {
        SearchViewModel(
            app.searchBrowser,
            RecentSearches(app.getSharedPreferences("search_history", Context.MODE_PRIVATE)),
        )
    }
    val accountState by accountViewModel.state.collectAsStateWithLifecycle()
    val searchState by searchViewModel.state.collectAsStateWithLifecycle()
    val playlists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    LaunchedEffect(playlists.filter.platform) {
        val platform = playlists.filter.platform ?: return@LaunchedEffect
        val search = searchViewModel.state.value
        if (search.phase == SearchPhase.IDLE && search.keywords.isBlank()) {
            searchViewModel.selectPlatform(platform)
        }
    }
    val tracks by libraryViewModel.tracks.collectAsStateWithLifecycle()
    val managementBusy by app.playlists.busyPlatforms.collectAsStateWithLifecycle()
    val playlistSearch by libraryViewModel.playlistSearch.collectAsStateWithLifecycle()

    val libraryNav = rememberNavStackState(root = "library", maxDepth = 2)
    val libraryList = rememberLazyListState()
    val localHomeList = rememberLazyListState()
    val meNav = rememberNavStackState(root = MeRootKey, maxDepth = 4)
    val meScroll = rememberScrollState()
    val shellScope = rememberCoroutineScope()

    val localController = remember(app) { AppLocalAudioController(app) }
    tech.musxi.player.ui.localaudio.LocalTransferCancellationNotice(localController, notice::show)
    val localTasks: LocalTaskViewModel = viewModel { LocalTaskViewModel(localController) }
    LaunchedEffect(localTasks, notice) { localTasks.notices.collect { notice.show(it) } }
    val coverCropHost = rememberCoverCropHost(localController, notice::show)
    var librarySegmentLocal by rememberSaveable { mutableStateOf(false) }
    var localFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var localSelecting by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (libraryNav.stack.top == "playlist" && libraryViewModel.tracks.value.playlist == null) libraryNav.popToRoot()
    }
    LaunchedEffect(settings.recommendationsEnabled) {
        if (!settings.recommendationsEnabled && libraryNav.stack.top == "recommendations") libraryNav.popToRoot()
    }
    LaunchedEffect(libraryNav.depth) {
        if (libraryNav.depth == 1) libraryViewModel.closePlaylist()
    }

    // Spec section 12: split position-only playback reports from structural state so ticks never recompose the shell.
    val playbackFlows = remember(app) {
        val source = app.playback.state
        PlaybackFlows(
            slow = source.withoutPosition(),
            progress = source.positionOnly(),
            initialSlow = slowPlaybackStateOf(source.value),
            initialProgress = playbackProgressOf(source.value),
        )
    }
    val playback by playbackFlows.slow.collectAsStateWithLifecycle(playbackFlows.initialSlow)
    val playbackProgress = playbackFlows.progress.collectAsStateWithLifecycle(playbackFlows.initialProgress)
    val miniProgress: () -> Float = remember(playbackProgress) { { playbackProgress.value.fraction } }
    val livePlayerProgress: () -> PlaybackProgress = remember(playbackProgress) { { playbackProgress.value } }

    val localPlaying = isLocalPlayback(playback)
    val outputs by app.playback.outputs.collectAsStateWithLifecycle()
    val selection by app.sourceSelection.state.collectAsStateWithLifecycle()
    val favorites by app.favorites.state.collectAsStateWithLifecycle()
    val connectedGenerations = Platform.entries.associateWith { platform ->
        accounts[platform]?.takeIf { it.phase == AccountPhase.CONNECTED }?.generation
    }
    BindFavoriteResync(
        connectedGenerations = connectedGenerations,
        favorites = favorites,
        readState = { platform -> app.favorites.state.value[platform] },
        onRefresh = app.favorites::refresh,
    )

    val queue by app.playback.queueState.collectAsStateWithLifecycle()
    val queuedLocal by app.playback.localQueueState.collectAsStateWithLifecycle()
    val localLibrary = if (localPlaying) localController.library.collectAsStateWithLifecycle().value else null
    val localQueue = remember(queuedLocal, localLibrary) {
        val fresh = localLibrary?.items?.associateBy { it.id }.orEmpty()
        if (fresh.isEmpty()) queuedLocal else queuedLocal.copy(items = queuedLocal.items.map { fresh[it.id] ?: it })
    }
    val localFolderName = localFolderNameOf(localQueue.folderId, localLibrary?.folders.orEmpty())
    val miniPlayer = remember(playback, localFolderName) { miniPlayerUi(playback, localFolderName) }
    val queueLoad by app.queuePlayback.state.collectAsStateWithLifecycle()
    var pendingSongId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingSongId, playback.mediaId, queueLoad.error, queueLoad.loading) {
        val pending = pendingSongId ?: return@LaunchedEffect
        if (playback.mediaId == pending || (!queueLoad.loading && queueLoad.error != null)) pendingSongId = null
    }

    val menus = rememberPlayerMenusState()
    var queueBusy by remember { mutableStateOf(false) }
    val currentSong = remember(playback) {
        val platform = playback.queuePlatform
        val id = playback.mediaId?.substringAfter(':', missingDelimiterValue = "")
        if (platform == null || id.isNullOrBlank()) {
            null
        } else {
            SongSummary(
                key = MediaKey(platform, id),
                title = playback.title,
                artists = listOf(playback.artist).filter { it.isNotBlank() },
                album = playback.album,
                durationMs = playback.durationMs,
            )
        }
    }
    val favoriteController = remember(app) {
        FavoriteIntentController(generationFor = { platform ->
            app.accounts.states.value[platform]?.takeIf { it.phase == AccountPhase.CONNECTED }?.generation
        })
    }
    val favorite = remember(currentSong, favorites, favoriteController.intent, favoriteController.failures, connectedGenerations) {
        favoriteController.uiFor(favorites, currentSong)
    }
    LaunchedEffect(favoriteController.intent, favorites, connectedGenerations) {
        favoriteController.drive(
            readState = { platform -> app.favorites.state.value[platform] },
            submit = app.favorites::setLiked,
            onNotice = notice::show,
        )
    }

    val localArtworkMode = settings.localArtworkMode
    val localCover: (LocalAudioItem) -> String? = remember(localArtworkMode, localController) {
        { item -> localController.displayArtworkFile(item)?.let { Uri.fromFile(it).toString() } }
    }
    val queueUi = remember(queue, localQueue, localPlaying, playback.queueIndex, queueBusy, playback.connected, accounts, localCover, localFolderName) {
        if (localPlaying) return@remember localQueueUiOf(
            state = localQueue,
            editing = !queueBusy && playback.connected,
            cover = localCover,
            folderName = localFolderName,
        )
        tech.musxi.player.ui.player.QueueUi(
            items = queue.songs.map { song ->
                tech.musxi.player.ui.player.QueueRowUi(
                    key = song.key.stableId,
                    title = song.title,
                    artist = song.artists.joinToString(" / ").ifBlank { "未知歌手" },
                    durationMs = song.durationMs,
                    coverUrl = song.coverUrl,
                )
            },
            currentIndex = playback.queueIndex,
            editing = !queueBusy && playback.connected && queue.songs.firstOrNull()?.let {
                accounts[it.key.platform]?.phase == AccountPhase.CONNECTED
            } == true,
            revision = queue.revision,
            upcoming = queue.upcoming,
        )
    }
    val swapSearching = selection.phase == SourceSelectionPhase.SEARCHING
    val playerUi = remember(playback, swapSearching, localFolderName) {
        playerUiOf(playback, swapSearching, localFolderName)
    }
    val previousCover = remember(queue, localQueue, localPlaying, playback.queueIndex, playerUi.shuffle, localCover, localFolderName) {
        if (localPlaying) localNeighbourCover(
            state = localQueue,
            index = playback.queueIndex,
            step = -1,
            shuffle = playerUi.shuffle,
            cover = localCover,
            folderName = localFolderName,
            includeLocalCover = true,
        )
        else if (playerUi.shuffle) null else queue.songs.getOrNull(playback.queueIndex - 1)?.let { CoverRef(it.title, it.coverUrl) }
    }
    val nextCover = remember(queue, localQueue, localPlaying, playback.queueIndex, playerUi.shuffle, localCover, localFolderName) {
        if (localPlaying) localNeighbourCover(
            state = localQueue,
            index = playback.queueIndex,
            step = 1,
            shuffle = playerUi.shuffle,
            cover = localCover,
            folderName = localFolderName,
            includeLocalCover = true,
        )
        else if (playerUi.shuffle) null else queue.songs.getOrNull(playback.queueIndex + 1)?.let { CoverRef(it.title, it.coverUrl) }
    }
    val nowPlayingCover = rememberCoverColor(playback.coverUrl)
    val nowPlaying = remember(playback.title, playerUi, dark, nowPlayingCover) {
        if (playback.title.isBlank()) null else playerPaletteFor(playerUi, dark, nowPlayingCover).accent
    }
    val sourcePanel = remember(selection) { sourcePanelUiOf(selection, SystemClock.elapsedRealtime()) }

    var tab by rememberSaveable { mutableStateOf(ShellTab.LIBRARY) }
    var showPlayer by rememberSaveable { mutableStateOf(false) }

    val recommendationStates by app.recommendations.state.collectAsStateWithLifecycle()
    val recommendationPlatform = playlists.filter.platform.takeIf { settings.recommendationsEnabled && !librarySegmentLocal }
    val recommendationAccountPhase = recommendationPlatform?.let { accounts[it]?.phase }
    LifecycleStartEffect(recommendationPlatform, recommendationAccountPhase, tab == ShellTab.LIBRARY) {
        if (tab == ShellTab.LIBRARY) recommendationPlatform?.let(app.recommendations::open)
        onStopOrDispose { }
    }
    var recommendationListPlatform by rememberSaveable { mutableStateOf<Platform?>(null) }
    var recommendationRefreshAsked by remember { mutableStateOf<Platform?>(null) }
    LaunchedEffect(recommendationRefreshAsked, recommendationStates) {
        val platform = recommendationRefreshAsked ?: return@LaunchedEffect
        val state = recommendationStates[platform] ?: return@LaunchedEffect
        if (state.loading) return@LaunchedEffect
        recommendationRefreshAsked = null
        recommendationRefreshNotice(state)?.let { notice.show(it) }
    }
    fun refreshRecommendations(platform: Platform) {
        recommendationRefreshAsked = platform
        app.recommendations.refresh(platform)
    }
    fun playRecommendations(platform: Platform, index: Int, songId: String? = null) {
        val revision = recommendationStates[platform]?.revision ?: return
        if (songId != null) pendingSongId = songId
        app.recommendations.play(platform, index, revision) { result ->
            result.onFailure {
                if (songId != null && pendingSongId == songId) pendingSongId = null
                notice.show(recommendationPlayFailureText(it))
            }
        }
    }

    var lyricsMode by rememberSaveable { mutableStateOf(false) }
    var wideLyricsHidden by rememberSaveable { mutableStateOf(false) }
    var lyricsBrowsing by remember { mutableStateOf(false) }
    var lyricsTouchedAt by remember { mutableLongStateOf(0L) }
    val isWideWindow = LocalConfiguration.current.screenWidthDp >= WideWidthBreakpoint.value.toInt()
    fun collapsePlayer() {
        showPlayer = false
        menus.collapseAll()
    }
    val playerProgress = rememberPlayerProgress(
        expanded = showPlayer,
        onExpandedChange = { open -> if (open) showPlayer = true else collapsePlayer() },
    )
    val playerActive = showPlayer || playerProgress.busy
    val playerCovering = playerProgress.covering

    val wallpaperHost = rememberWallpaperHost(
        kind = WallpaperKind.PLAYER,
        repo = app.wallpaper,
        onNotice = notice::show,
        onOpenPreview = { showPlayer = true },
        onClosePreview = { playerProgress.collapse() },
    )
    val interfaceWallpaperHost = rememberWallpaperHost(
        kind = WallpaperKind.INTERFACE,
        repo = app.interfaceWallpaper,
        onNotice = notice::show,
        onOpenPreview = {
            if (showPlayer) playerProgress.collapse()
            tab = ShellTab.LIBRARY
            libraryNav.popToRoot()
        },
        onClosePreview = { tab = ShellTab.ME },
    )
    val wallpaperHosts = remember(wallpaperHost, interfaceWallpaperHost) {
        wallpaperHost.other = interfaceWallpaperHost
        interfaceWallpaperHost.other = wallpaperHost
        WallpaperHosts(interfaceWallpaperHost, wallpaperHost)
    }
    val wallpaperState by app.wallpaper.state.collectAsStateWithLifecycle()
    val interfaceWallpaperState by app.interfaceWallpaper.state.collectAsStateWithLifecycle()
    LaunchedEffect(playerActive) { if (!playerActive) wallpaperHost.previewLeft() }
    var miniRect by remember { mutableStateOf<Rect?>(null) }
    LaunchedEffect(playerActive) {
        if (!playerActive) {
            lyricsMode = false
            wideLyricsHidden = false
            lyricsBrowsing = false
        }
    }
    LaunchedEffect(localPlaying) {
        if (localPlaying) {
            lyricsMode = false
            lyricsBrowsing = false
            menus.onLocalPlaybackStarted()
        }
    }
    val wideTwoPane = isWideWindow && !localPlaying && !wideLyricsHidden
    val lyricsShown = if (isWideWindow) wideTwoPane else (lyricsMode && !localPlaying)

    // Audit H1: shell collects only the lyrics document; activeIndex travels via State to PlayerLayerHost.
    val lyricsFlows = remember(app) { app.lyrics.state.documentOnly() to app.lyrics.state.activeLineOnly() }
    val lyricsState by lyricsFlows.first.collectAsStateWithLifecycle(remember(app) { lyricsDocumentOf(app.lyrics.state.value) })
    val lyricsActiveLine = lyricsFlows.second.collectAsStateWithLifecycle(remember(app) { app.lyrics.state.value.activeIndex })
    var translationOverride by rememberSaveable(lyricsState.sourceKey?.stableId, settings.lyricsTranslationPreference) {
        mutableStateOf<Boolean?>(null)
    }
    val showTranslation = remember(
        lyricsState.lines, lyricsState.plainText, translationOverride, settings.lyricsTranslationPreference,
    ) {
        translationShown(settings.lyricsTranslationPreference, translationOverride, lyricsState.lines, lyricsState.plainText)
    }
    val lyricsUi = remember(lyricsState, lyricsBrowsing, showTranslation) {
        lyricsUiOf(lyricsState, lyricsBrowsing, showTranslation)
    }
    var lyricsOffsetMs by remember(playback.mediaId, lyricsState.sourceKey) { mutableLongStateOf(0L) }
    val lyricsPlayhead = remember { LyricsPlayhead() }
    LaunchedEffect(playbackProgress) {
        snapshotFlow { playbackProgress.value }.collect { sample ->
            lyricsPlayhead.update(sample.positionMs, sample.sampledAtElapsedMs, sample.speed, sample.canExtrapolate)
        }
    }
    LaunchedEffect(lyricsState.sourceKey) { lyricsBrowsing = false }
    LaunchedEffect(lyricsTouchedAt) {
        if (lyricsTouchedAt > 0) {
            delay(3_000)
            lyricsBrowsing = false
        }
    }

    val context = LocalContext.current
    val libraryLockStore = remember(context) { LibraryLockStore(libraryLockPrefs(context)) }
    var libraryLock by remember { mutableStateOf(libraryLockStore.load()) }
    var appliedLock by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(libraryLock) {
        val lock = libraryLock
        if (appliedLock == lock.name) return@LaunchedEffect
        appliedLock = lock.name
        val platform = lock.platform
        when {
            lock == LibraryLock.LOCAL -> librarySegmentLocal = true
            platform != null -> {
                librarySegmentLocal = false
                libraryViewModel.selectFilter(LibraryFilter.entries.first { it.platform == platform })
            }
        }
    }
    // Only library navigation depends on applying the lock. Restarting a desktop
    // restore here can submit a second queue while the first one starts playing.
    val waitingForLibraryLock = launchRequest?.second == ShellLaunchAction.OPEN_LOCAL_AUDIO &&
        appliedLock != libraryLock.name
    LaunchedEffect(launchRequest, waitingForLibraryLock) {
        val (token, action) = launchRequest ?: return@LaunchedEffect
        when (action) {
            ShellLaunchAction.OPEN_SEARCH -> {
                collapsePlayer()
                tab = ShellTab.SEARCH
            }
            ShellLaunchAction.OPEN_LOCAL_AUDIO -> {
                if (waitingForLibraryLock) return@LaunchedEffect
                collapsePlayer()
                tab = ShellTab.LIBRARY
                librarySegmentLocal = true
                localFolderId = null
                if (libraryNav.depth > 1 && !libraryNav.popToRoot()) {
                    kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                        snapshotFlow { libraryNav.settled }.first { it }
                        libraryNav.popToRoot()
                    }
                }
            }
            ShellLaunchAction.OPEN_PLAYER, ShellLaunchAction.RESUME_PLAYER -> {
                when (app.desktopQueueRestore.open(action == ShellLaunchAction.RESUME_PLAYER)) {
                    DesktopPlaybackResult.READY -> showPlayer = true
                    DesktopPlaybackResult.UNAVAILABLE -> notice.show("暂无可继续播放的曲目，请在曲库中选择或恢复队列")
                    DesktopPlaybackResult.SUPERSEDED -> Unit
                }
            }
            ShellLaunchAction.SCAN_PC_LOGIN -> {
                collapsePlayer()
                tab = ShellTab.ME
                if (meNav.stack.top != MePcPairingKey) {
                    if (meNav.depth > 1 && !meNav.popToRoot()) {
                        kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                            snapshotFlow { meNav.settled }.first { it }
                            meNav.popToRoot()
                        }
                    }
                    if (!meNav.settled) {
                        kotlinx.coroutines.withTimeoutOrNull(1_500L) {
                            snapshotFlow { meNav.settled }.first { it }
                        }
                    }
                    meNav.push(MePcPairingKey)
                }
            }
        }
        onConsumeLaunchRequest(token)
    }

    val updateState by app.updates.state.collectAsStateWithLifecycle()
    val aboutUpdate = remember(updateState) { aboutUpdateUiOf(updateState) }
    var showUpdateSheet by rememberSaveable { mutableStateOf(false) }
    var promptedUpdateVersions by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    fun recordUpdatePrompt(version: String) {
        promptedUpdateVersions = ArrayList((promptedUpdateVersions.filterNot { it == version } + version).takeLast(8))
    }
    val updateActions = remember(app, context) {
        UpdateActions(
            onCheck = { app.updates.check() },
            onShowRelease = {
                app.updates.state.value.latest?.version?.let(::recordUpdatePrompt)
                app.updates.refreshNetworkState()
                showUpdateSheet = true
            },
            onOpenRelease = { url ->
                if (isTrustedReleasePage(url)) runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
            onIgnore = { version -> app.updates.ignore(version) },
            onClearIgnore = { app.updates.clearIgnore() },
            onDownload = { version -> app.updates.startDownload(version) },
            onCancelDownload = { app.updates.cancelDownload() },
            onInstall = { app.updates.install() },
            onOpenInstallSettings = { app.updates.openInstallPermissionSettings() },
            onSetAutoCheck = { enabled -> app.updates.setAutoCheck(enabled) },
            onSetIncludePrerelease = { enabled -> app.updates.setIncludePrerelease(enabled) },
            onRefreshNetwork = { app.updates.refreshNetworkState() },
        )
    }
    LaunchedEffect(updateState.justUpdatedFrom) {
        if (updateState.justUpdatedFrom != null) {
            notice.show(justUpdatedNotice(updateState.current.versionName))
            app.updates.consumeJustUpdated()
        }
    }
    val appVersion = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    val currentQueueTicket = app.playback.currentQueueTicket()
    LaunchedEffect(menus.showQuality, localPlaying, currentQueueTicket, playback.mediaId, playback.sourceKey, queue.queueEpoch) {
        if (!menus.showQuality || localPlaying) return@LaunchedEffect
        menus.beginQualityLoad()
        val expectedKey = playback.sourceKey
        val expectedEpoch = queue.queueEpoch
        val expectedTicket = currentQueueTicket
        app.playback.qualities(expectedKey) { result ->
            if (menus.showQuality && app.playback.currentQueueTicket() == expectedTicket &&
                app.playback.state.value.sourceKey == expectedKey && app.playback.queueState.value.queueEpoch == expectedEpoch
            ) {
                menus.completeQualityLoad(result)
            }
        }
    }
    fun openOutputSwitcher() {
        if (!app.playback.openOutputSwitcher(context)) notice.show("无法打开系统输出设置")
    }

    val sleepTimer by app.playback.sleepTimer.collectAsStateWithLifecycle()
    val sleepTimerUi = rememberSleepTimerUi(context)
    SleepTimerClockEffect(menus.showMore, sleepTimer, sleepTimerUi)

    fun searchFromPlayer(keywords: String) {
        val term = keywords.trim()
        if (term.isEmpty()) return
        menus.showMore = false
        showPlayer = false
        lyricsMode = false
        lyricsBrowsing = false
        tab = ShellTab.SEARCH
        searchViewModel.onKeywordsChange(term)
        val platform = playback.queuePlatform
        if (platform != null && searchViewModel.state.value.platform != platform) {
            searchViewModel.selectPlatform(platform)
        } else {
            searchViewModel.search()
        }
    }
    fun startSleepTimer(minutes: Int) {
        val finish = sleepTimerUi.finishTrack
        app.playback.startSleepTimer(minutes, finishTrack = finish) { result ->
            notice.show(sleepTimerUi.startNotice(minutes, finish, localPlaying, result.isSuccess))
        }
    }
    fun stopAfterCurrentTrack() {
        app.playback.stopAfterCurrentTrack { result ->
            notice.show(sleepTimerUi.stopAfterCurrentNotice(localPlaying, result.isSuccess))
        }
    }
    fun findSources() {
        app.playback.findAlternativeSources { result ->
            if (result.isFailure) notice.show("当前暂无法切换音源，请稍后重试")
        }
    }
    fun handleMoreAction(action: MoreAction) {
        menus.showMore = false
        val songText = listOf(playback.title, playback.artist).filter { it.isNotBlank() }.joinToString(" - ")
        when (action) {
            MoreAction.SLEEP_OFF -> app.playback.cancelSleepTimer { result ->
                notice.show(sleepTimerUi.cancelNotice(result.isSuccess))
            }
            MoreAction.SLEEP_15 -> startSleepTimer(15)
            MoreAction.SLEEP_30 -> startSleepTimer(30)
            MoreAction.SLEEP_45 -> startSleepTimer(45)
            MoreAction.SLEEP_60 -> startSleepTimer(60)
            MoreAction.SLEEP_90 -> startSleepTimer(90)
            MoreAction.SLEEP_END_OF_TRACK -> stopAfterCurrentTrack()
            MoreAction.SEARCH_ARTIST -> if (!localPlaying) {
                searchFromPlayer(playback.artist.split('、', '/', ',').firstOrNull().orEmpty())
            }
            MoreAction.SEARCH_ALBUM -> if (!localPlaying) searchFromPlayer(playback.album)
            MoreAction.COPY -> if (songText.isNotEmpty()) {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("song", songText))
                if (Build.VERSION.SDK_INT < 33) notice.show("已复制")
            }
            MoreAction.SHARE -> if (songText.isNotEmpty()) {
                runCatching {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, songText)
                    context.startActivity(Intent.createChooser(send, if (localPlaying) "分享" else "分享歌曲"))
                }
            }
            MoreAction.INFO -> menus.showSongInfo = true
        }
    }
    LaunchedEffect(queueLoad.error) {
        val message = queueLoadMessage(queueLoad.error) ?: return@LaunchedEffect
        notice.show(message)
    }

    val activity = remember(context) { context.findActivity() }
    var neteaseWebSession by remember { mutableStateOf<NeteaseWebLoginSession?>(null) }
    fun closeNeteaseWeb() {
        neteaseWebSession?.close()
        neteaseWebSession = null
    }
    DisposableEffect(activity) { onDispose { closeNeteaseWeb() } }
    fun openNeteaseWeb(reauthenticate: Boolean) {
        if (activity?.takeUnless { it.isFinishing || it.isDestroyed } == null) return
        closeNeteaseWeb()
        neteaseWebSession = NeteaseWebLogin.startSession(
            accounts = app.accounts,
            reauthenticate = reauthenticate,
            closed = { neteaseWebSession = null },
        )
        if (neteaseWebSession == null) notice.show("网易云登录正在进行，请先完成或取消")
    }
    fun connect(platform: Platform) {
        if (platform == Platform.NETEASE) {
            openNeteaseWeb(reauthenticate = false)
        } else {
            val accepted = accountViewModel.connect(platform) { intent -> context.startActivity(intent) }
            if (!accepted) notice.show("${platform.displayName}登录正在进行，请先完成或取消")
        }
    }
    var reconnectAfterClear by remember { mutableStateOf<Platform?>(null) }
    LaunchedEffect(reconnectAfterClear, accounts) {
        val platform = reconnectAfterClear ?: return@LaunchedEffect
        if (accounts[platform]?.phase == AccountPhase.DISCONNECTED) {
            reconnectAfterClear = null
            connect(platform)
        }
    }

    val settingsWrites = remember { Mutex() }
    fun saveSetting(change: () -> Unit) {
        shellScope.launch {
            val saved = settingsWrites.withLock {
                withContext(Dispatchers.IO) { runCatching { change() }.isSuccess }
            }
            if (!saved) notice.show("未能保存设置，请稍后重试")
        }
    }
    val lockScreenState by app.lockScreenLyrics.state.collectAsStateWithLifecycle()
    fun openSystemSettings(intent: Intent, fallback: (() -> Intent)? = null) {
        val opened = runCatching { context.startActivity(intent) }.isSuccess ||
            (fallback != null && runCatching { context.startActivity(fallback()) }.isSuccess)
        if (!opened) notice.show("无法打开系统设置，请手动前往应用信息调整权限")
    }

    val meTabActions = remember(app, notice, context, localTasks) {
        MeTabActions(
            onSetAutoSwitchSource = { on -> saveSetting { app.settingsRepository.setAutoSwitchSource(on) } },
            onSetRelaxDuration = { on -> saveSetting { app.settingsRepository.setRelaxSourceDuration(on) } },
            onSetRecommendations = { on -> saveSetting { app.settingsRepository.setRecommendationsEnabled(on) } },
            onSelectLibraryLock = { lock ->
                libraryLockStore.save(lock)
                libraryLock = lock
            },
            onSetFollowCover = { on -> saveSetting { app.settingsRepository.setLyricsColorMode(lyricsColorModeOf(on)) } },
            onSetShowTranslation = { on ->
                saveSetting { app.settingsRepository.setLyricsTranslationPreference(translationPreferenceOf(on)) }
            },
            onSetTransparency = { on -> saveSetting { app.settingsRepository.setTransparencyEnabled(on) } },
            onSetThemeMode = { mode -> saveSetting { app.settingsRepository.setThemeMode(mode) } },
            onSetDefaultQuality = { quality -> saveSetting { app.settingsRepository.setDefaultQuality(quality) } },
            onSetLyricsFontSize = { size -> saveSetting { app.settingsRepository.setLyricsFontSize(size) } },
            onSelectLyricsAlignment = { alignment -> saveSetting { app.settingsRepository.setLyricsAlignment(alignment) } },
            onSetLyricsMainFontWeight = { weight -> saveSetting { app.settingsRepository.setLyricsMainFontWeight(weight) } },
            onSetLyricsTranslationFontWeight = { weight ->
                saveSetting { app.settingsRepository.setLyricsTranslationFontWeight(weight) }
            },
            onSetLyricsInactiveBlur = { blur -> saveSetting { app.settingsRepository.setLyricsInactiveBlur(blur) } },
            onSelectLockScreenLyricsMode = { mode -> saveSetting { app.settingsRepository.setLockScreenLyricsMode(mode) } },
            onSelectLockScreenLyricsLayout = { layout ->
                saveSetting { app.settingsRepository.setLockScreenLyricsLayout(layout) }
            },
            onSetStatusBarLyricsEnabled = { enabled ->
                saveSetting { app.settingsRepository.setStatusBarLyricsEnabled(enabled) }
            },
            onOpenOverlayPermission = {
                openSystemSettings(
                    intent = app.lockScreenLyrics.overlayPermissionIntent(),
                    fallback = { app.lockScreenLyrics.applicationSettingsIntent() },
                )
            },
            onOpenAppPermissionSettings = { openSystemSettings(app.lockScreenLyrics.applicationSettingsIntent()) },
            onRefreshLockScreenPermissions = { app.lockScreenLyrics.refreshPermissions() },
            onSetAccent = { accent -> saveSetting { app.settingsRepository.setAccent(accent.name) } },
            onSetLocalArtwork = { on ->
                saveSetting { app.settingsRepository.setLocalArtworkMode(if (on) LOCAL_ARTWORK_AUTO else LOCAL_ARTWORK_OFF) }
            },
            onFillLocalArtwork = localTasks::fillMissing,
            onClearCache = { app.cache.clear { result -> notice.show(cacheClearNotice(result)) } },
        )
    }
    val latestAccounts = rememberUpdatedState(accounts)
    val accountPageActions = remember(app, notice, context, accountViewModel) {
        AccountPageActions(
            onConnect = ::connect,
            onCancel = { platform ->
                if (platform == Platform.NETEASE) closeNeteaseWeb()
                accountViewModel.cancel(platform)
            },
            onRetry = accountViewModel::retry,
            onRelogin = { platform ->
                if (platform == Platform.NETEASE) closeNeteaseWeb()
                if (latestAccounts.value[platform]?.profile != null) {
                    if (platform == Platform.NETEASE) {
                        openNeteaseWeb(reauthenticate = true)
                    } else {
                        val accepted = accountViewModel.reauthenticateOfficial(platform) { intent ->
                            context.startActivity(intent)
                        }
                        if (!accepted) notice.show("${platform.displayName}登录正在进行，请先完成或取消")
                    }
                } else {
                    reconnectAfterClear = platform
                    accountViewModel.relogin(platform)
                }
            },
            onReverify = accountViewModel::reverify,
            onSignOut = { platform ->
                if (platform == Platform.NETEASE) closeNeteaseWeb()
                accountViewModel.disconnect(platform)
            },
            onConnectNeteaseScanner = if (Build.VERSION.SDK_INT >= 29) {
                {
                    accountViewModel.connectNeteaseScanner { intent ->
                        runCatching { context.startActivity(intent) }
                    }
                    notice.show("登录二维码已存入相册，请在网易云扫一扫里从相册选择")
                }
            } else null,
        )
    }

    val accent = LocalMusxi.current.accent
    val artworkFill by localController.artworkFill.collectAsStateWithLifecycle()
    val artworkFillText = localArtworkFillText(artworkFill, localTasks.active)
    val statusBarLyricsStatus by app.statusBarLyricsStatus.collectAsStateWithLifecycle()
    val meUi = remember(accounts, settings, accent, cacheState, artworkFillText, libraryLock, statusBarLyricsStatus) {
        meUiOf(
            accounts = listOf(Platform.NETEASE, Platform.QQ, Platform.KUGOU).mapNotNull { accounts[it] },
            settings = settings,
            accent = accent,
            cache = cacheState,
            localArtworkFill = artworkFillText,
            statusBarLyricsStatus = statusBarLyricsStatus,
        ).copy(libraryLock = libraryLock)
    }
    LaunchedEffect(tab == ShellTab.ME) {
        if (tab == ShellTab.ME) app.cache.refresh()
    }

    val queueEditable = rememberUpdatedState(queueUi.editing)
    val queueIsLocal = rememberUpdatedState(localPlaying)
    fun submitQueueCommand(command: ((Result<Unit>) -> Unit) -> Unit) {
        if (!queueEditable.value) return
        queueBusy = true
        val failure = if (queueIsLocal.value) "队列操作未完成，请重试" else "队列操作未完成，请确认连接后重试"
        command { result ->
            queueBusy = false
            if (result.isFailure) notice.show(failure)
        }
    }
    fun enqueueFromSearch(song: SongSummary, playNext: Boolean) {
        if (localPlaying) {
            notice.show("正在播放本地音频，不能混入平台歌曲", Haptic.REJECT)
            return
        }
        val queuePlatform = queue.songs.firstOrNull()?.key?.platform
        if (queue.songs.isEmpty()) {
            app.queuePlayback.playSong(song)
            return
        }
        if (queuePlatform != song.key.platform) {
            notice.show(
                "当前队列来自${queuePlatform?.displayName ?: "其他平台"}，不能混入${song.key.platform.displayName}的歌曲",
                Haptic.REJECT,
            )
            return
        }
        app.playback.enqueue(song, queue.revision, playNext) { result ->
            if (result.isSuccess) notice.show(if (playNext) "将在下一首播放" else "已加入播放队列", Haptic.CONFIRM)
            else notice.show("未能加入播放队列，请稍后重试")
        }
    }
    fun songActionsFor(song: SongSummary): SongActionsUi {
        val state = favorites[song.key.platform]
        return SongActionsUi(
            liked = state?.keys?.contains(song.key) == true,
            canFavorite = state != null && state.synced && state.canWrite,
            favoriteNote = when {
                state == null || !state.synced -> "收藏同步中"
                !state.canWrite -> "当前账号不能修改收藏"
                else -> null
            },
        )
    }
    fun toggleFavoriteFromMenu(song: SongSummary) {
        val liked = favorites[song.key.platform]?.keys?.contains(song.key) == true
        app.favorites.enqueueLiked(song, !liked) { result ->
            if (result.isSuccess) notice.show(if (liked) "已取消收藏" else "已收藏", if (liked) Haptic.UNLIKE else Haptic.LIKE)
            else notice.show("收藏未生效，请稍后重试")
        }
    }

    val membership = rememberMembershipEditor(app, libraryViewModel, connectedGenerations, notice::show)
    fun managePlaylists(song: SongSummary, from: MediaKey? = null) {
        membership.open(song, pinned = from)
    }
    val playlistManagement = rememberPlaylistManagementController(
        app = app,
        libraryViewModel = libraryViewModel,
        libraryNav = libraryNav,
        platform = playlists.filter.platform,
        librarySegmentLocal = librarySegmentLocal,
        connectedGenerations = connectedGenerations,
        onLibraryTab = tab == ShellTab.LIBRARY,
        onNotice = notice::show,
    )

    if (!playerCovering) SystemBarIcons(MaterialTheme.colorScheme.background)
    CompositionLocalProvider(
        LocalPlaybackActive provides playback.playing,
        LocalPageBarsHidden provides playerCovering,
        LocalCoverCropHost provides coverCropHost,
        LocalWallpaperHosts provides wallpaperHosts,
        LocalPageBackdrop provides rememberInterfaceBackdrop(interfaceWallpaperHost, interfaceWallpaperState),
    ) {
        ShimmerHost {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val dockHeightNow = remember { mutableIntStateOf(0) }
            val scrollChrome = remember { ScrollChrome() }
            LaunchedEffect(tab, libraryNav.depth, meNav.depth, librarySegmentLocal) { scrollChrome.expand() }
            val dockFolded = scrollChrome.collapsed && miniPlayer.visible && !showPlayer
            val contentInset = rememberSettledDockInset(dockHeightNow, dockFolded)
            val onPcPairingRoute = tab == ShellTab.ME && meNav.stack.top == MePcPairingKey
            val dockHidden = (localSelecting && tab == ShellTab.LIBRARY) || interfaceWallpaperHost.bar || onPcPairingRoute

            var pcPairingRequest by remember { mutableStateOf<PcPairingRequest?>(null) }
            var pcPairingSubmitting by remember { mutableStateOf(false) }
            var pcPairingOutcome by remember { mutableStateOf<PcPairingOutcome?>(null) }
            var pcPairingError by remember { mutableStateOf<String?>(null) }
            var pcPairingExiting by remember { mutableStateOf(false) }
            LaunchedEffect(onPcPairingRoute, pcPairingSubmitting) {
                if (!onPcPairingRoute && !pcPairingSubmitting) {
                    pcPairingRequest = null
                    pcPairingOutcome = null
                    pcPairingError = null
                    pcPairingExiting = false
                }
            }

            val menuOverlay = remember { MenuOverlayState() }
            val playerMenuOverlay = remember { MenuOverlayState() }
            val dialogOverlay = remember { DialogOverlayState() }
            val localSelectionOverlay = remember { LocalSelectionBarHost() }
            val dialogOpen = dialogOverlay.open ||
                pcPairingRequest != null ||
                playlistManagement.naming != null ||
                playlistManagement.deleting != null
            val updatePromptBlocked = showUpdateSheet ||
                playerActive ||
                dialogOpen ||
                menuOverlay.open ||
                playerMenuOverlay.open ||
                onPcPairingRoute ||
                neteaseWebSession != null ||
                membership.state != null ||
                coverCropHost.request != null ||
                wallpaperHost.bar ||
                wallpaperHost.framing != null ||
                interfaceWallpaperHost.bar ||
                interfaceWallpaperHost.framing != null
            LaunchedEffect(
                aboutUpdate.developmentBuild,
                aboutUpdate.badge,
                aboutUpdate.release?.version,
                promptedUpdateVersions,
                updatePromptBlocked,
            ) {
                val version = aboutUpdate.release?.version
                if (version != null && shouldAutoPromptUpdate(aboutUpdate, promptedUpdateVersions, updatePromptBlocked)) {
                    recordUpdatePrompt(version)
                    app.updates.refreshNetworkState()
                    showUpdateSheet = true
                }
            }

            val swipe = rememberSwipeSwitchState()
            val swipeHaptics = rememberHaptics()
            val platformFilters = remember { LibraryFilter.entries.filter { it.platform != null } }
            val librarySegment = if (librarySegmentLocal) platformFilters.size else {
                platformFilters.indexOfFirst { it.platform == (playlists.filter.platform ?: Platform.NETEASE) }.coerceAtLeast(0)
            }
            val shellDensity = LocalDensity.current
            val imeInsets = WindowInsets.ime
            val imeUp by remember(imeInsets, shellDensity) { derivedStateOf { imeInsets.getBottom(shellDensity) > 0 } }
            val swipeReduced = rememberReducedMotion()
            val locked = libraryLock != LibraryLock.NONE
            fun swipeTo(dir: SwipeDir) = swipeTarget(
                tab, librarySegment, platformFilters.size + 1, dir, tabsOnly = swipe.tabsOnly || locked,
            )
            SideEffect {
                scrollChrome.density = shellDensity.density
                swipe.enabled = !playerActive && !imeUp && !dockHidden && !dialogOpen && when (tab) {
                    ShellTab.LIBRARY -> libraryNav.depth == 1
                    ShellTab.SEARCH -> true
                    ShellTab.ME -> meNav.depth == 1
                }
                swipe.reduced = swipeReduced
                swipe.dockEnabled = !playerActive && !dockHidden && !dialogOpen
                swipe.canGo = { dir -> swipeTo(dir) != null }
                swipe.leavesTab = { dir -> swipeTo(dir) is SwipeTarget.Tab }
                swipe.onCommit = { swipeHaptics(Haptic.TICK) }
                swipe.go = { dir ->
                    when (val to = swipeTo(dir)) {
                        is SwipeTarget.Tab -> tab = to.tab
                        is SwipeTarget.Segment -> if (to.index >= platformFilters.size) {
                            librarySegmentLocal = true
                        } else {
                            val picked = platformFilters[to.index]
                            val fromLocal = librarySegmentLocal
                            librarySegmentLocal = false
                            if (!fromLocal || picked.platform != playlists.filter.platform) libraryViewModel.selectFilter(picked)
                        }
                        null -> Unit
                    }
                }
            }

            val dockReason = selection.original?.key?.platform?.let { selection.failureReasons[it] }
                ?: playback.failureReason?.reason
            val dockFailed = playerUi.status == PlayerStatus.FAILED && !swapSearching
            val dockNotice = dockNoticeOf(
                phase = selection.phase,
                mode = selection.mode,
                playerOpen = showPlayer,
                reason = dockReason,
                playbackFailed = dockFailed,
                local = localPlaying,
            )
            val wallpaperLook = rememberWallpaperLook(wallpaperHost, wallpaperState)

            ShellOverlayLayout(
                transparencyEnabled = settings.transparencyEnabled,
                nowPlaying = nowPlaying,
                scrollChrome = scrollChrome,
                swipe = swipe,
                menuOverlay = menuOverlay,
                playerMenuOverlay = playerMenuOverlay,
                dialogOverlay = dialogOverlay,
                localSelectionOverlay = localSelectionOverlay,
                dockHeightNow = dockHeightNow,
                dockHidden = dockHidden,
                dockFolded = dockFolded,
                localSelecting = localSelecting,
                onLibraryTab = tab == ShellTab.LIBRARY,
                interfaceWallpaperBar = interfaceWallpaperHost.bar,
                interfaceWallpaperFraming = interfaceWallpaperHost.framing != null,
                playerWallpaperBar = wallpaperHost.bar,
                playerWallpaperFraming = wallpaperHost.framing != null,
                playerActive = playerActive,
                playerProgress = playerProgress,
                miniPlayer = miniPlayer,
                tab = tab,
                badges = if (aboutUpdate.badge) setOf(ShellTab.ME) else emptySet(),
                dockNotice = dockNotice,
                onSelectTab = { picked ->
                    if (picked != tab) {
                        tab = picked
                    } else if (picked == ShellTab.LIBRARY) {
                        libraryNav.reselect {
                            shellScope.launch { (if (librarySegmentLocal) localHomeList else libraryList).animateScrollToItem(0) }
                        }
                    } else if (picked == ShellTab.ME) {
                        meNav.reselect { shellScope.launch { meScroll.animateScrollTo(0) } }
                    }
                },
                onMiniBounds = { bounds -> if (miniRect != bounds) miniRect = bounds },
                onExpandPlayer = { showPlayer = true },
                onPlayPause = { app.playback.toggle() },
                onPrevious = { app.playback.previous() },
                onNext = { app.playback.next() },
                onNoticeAction = { if (dockNotice?.findsSources == true) findSources() else showPlayer = true },
                onPlayerBack = {
                    handlePlayerBack(
                        menus = menus,
                        isWideWindow = isWideWindow,
                        lyricsMode = lyricsMode,
                        showPlayer = showPlayer,
                        onExitLyrics = { lyricsMode = false },
                        onCollapsePlayer = { playerProgress.collapse() },
                    )
                },
                onCancelPlayerWallpaperBar = wallpaperHost::cancelBar,
                onCancelInterfaceWallpaperBar = interfaceWallpaperHost::cancelBar,
                playerLayer = {
                    PlayerLayerHost(
                        app = app,
                        dark = dark,
                        dockHidden = dockHidden,
                        playerActive = playerActive,
                        playerProgress = playerProgress,
                        miniPlayer = miniPlayer,
                        playerUi = playerUi,
                        miniRect = miniRect,
                        dockFolded = dockFolded,
                        nowPlaying = nowPlaying,
                        previousCover = previousCover,
                        nextCover = nextCover,
                        lyricsShown = lyricsShown,
                        wideTwoPane = wideTwoPane,
                        miniProgress = miniProgress,
                        livePlayerProgress = livePlayerProgress,
                        playbackProgress = playbackProgress,
                        playback = playback,
                        localPlaying = localPlaying,
                        localLibrary = localLibrary,
                        localQueueFolderId = localQueue.folderId,
                        coverCropHost = coverCropHost,
                        wallpaperLook = wallpaperLook,
                        currentSong = currentSong,
                        favorite = favorite,
                        favoriteController = favoriteController,
                        lyricsUi = lyricsUi,
                        lyricsActiveLine = lyricsActiveLine,
                        settings = settings,
                        lyricsPlayhead = lyricsPlayhead,
                        lyricsOffsetMs = lyricsOffsetMs,
                        onAdjustLyricsOffset = { delta ->
                            lyricsOffsetMs = (lyricsOffsetMs + delta).coerceIn(-10_000L, 10_000L)
                        },
                        onResetLyricsOffset = { lyricsOffsetMs = 0L },
                        showTranslation = showTranslation,
                        menus = menus,
                        outputs = outputs,
                        sleepTimer = sleepTimer,
                        sleepTimerUi = sleepTimerUi,
                        notice = notice,
                        onToggleLyricsMode = {
                            if (isWideWindow) {
                                wideLyricsHidden = !wideLyricsHidden
                                lyricsBrowsing = false
                            } else if (lyricsMode) {
                                lyricsMode = false
                                lyricsBrowsing = false
                            } else {
                                lyricsMode = true
                            }
                        },
                        onClearLyricsBrowsing = { lyricsBrowsing = false },
                        onUserScrollLyrics = {
                            lyricsBrowsing = true
                            lyricsTouchedAt = SystemClock.elapsedRealtime()
                        },
                        onToggleTranslation = { translationOverride = !showTranslation },
                        onReloginLyrics = {
                            showPlayer = false
                            lyricsMode = false
                            tab = ShellTab.ME
                        },
                        onSelectOutput = { id ->
                            app.playback.selectOutput(id) { result ->
                                val error = result.exceptionOrNull() as? OutputSelectionException
                                if (error?.category == OutputFailure.SYSTEM_SWITCHER_REQUIRED) {
                                    menus.showOutput = false
                                    openOutputSwitcher()
                                } else if (result.isFailure) {
                                    notice.show("输出切换未完成，请使用系统媒体输出")
                                }
                            }
                        },
                        onOpenSystemOutput = {
                            menus.showOutput = false
                            openOutputSwitcher()
                        },
                        onMoreAction = ::handleMoreAction,
                        onManagePlaylists = { song -> managePlaylists(song) },
                        onFindSources = ::findSources,
                    )
                },
                overPlayer = {
                    PlayerOverlaysHost(
                        app = app,
                        context = context,
                        activity = activity,
                        dark = dark,
                        playerActive = playerActive,
                        playerCovering = playerCovering,
                        localPlaying = localPlaying,
                        playback = playback,
                        playbackProgress = playbackProgress,
                        currentSong = currentSong,
                        selection = selection,
                        sourcePanel = sourcePanel,
                        menus = menus,
                        localLibrary = localLibrary,
                        localQueue = localQueue,
                        localFolderName = localFolderName,
                        queue = queue,
                        queueUi = queueUi,
                        submitQueueCommand = ::submitQueueCommand,
                        membership = membership,
                        onManagePlaylists = { song -> managePlaylists(song) },
                        aboutUpdate = aboutUpdate,
                        showUpdateSheet = showUpdateSheet,
                        onDismissUpdateSheet = { showUpdateSheet = false },
                        updateActions = updateActions,
                        neteaseWebSession = neteaseWebSession,
                        onCloseNeteaseWeb = ::closeNeteaseWeb,
                        accountViewModel = accountViewModel,
                        coverCropHost = coverCropHost,
                        wallpaperHost = wallpaperHost,
                        wallpaperState = wallpaperState,
                        wallpaperLook = wallpaperLook,
                        interfaceWallpaperHost = interfaceWallpaperHost,
                        interfaceWallpaperState = interfaceWallpaperState,
                        notice = notice,
                        dockHeightNow = dockHeightNow,
                        onFindSources = ::findSources,
                        outputs = outputs,
                    )
                    val pairingHaptics = rememberHaptics()
                    PcPairingConfirmSheet(
                        request = pcPairingRequest,
                        accountRows = meUi.accounts,
                        submitting = pcPairingSubmitting,
                        outcome = pcPairingOutcome,
                        errorMessage = pcPairingError,
                        onDismiss = {
                            pcPairingRequest = null
                            pcPairingOutcome = null
                            pcPairingError = null
                        },
                        onConfirm = { selectedPlatforms ->
                            val current = pcPairingRequest ?: return@PcPairingConfirmSheet
                            pcPairingSubmitting = true
                            pcPairingError = null
                            pcPairingOutcome = null
                            app.accounts.submitPcPairing(current, selectedPlatforms) { result ->
                                pcPairingSubmitting = false
                                result.onSuccess { res ->
                                    pcPairingOutcome = res
                                    if (!res.ok) {
                                        pcPairingError = res.error.ifBlank { "电脑端未验证通过所选账号，请重试" }
                                    } else {
                                        pairingHaptics(Haptic.CONFIRM)
                                    }
                                }.onFailure { err ->
                                    pcPairingError = err.message ?: "连接电脑端失败，请重试"
                                }
                            }
                        },
                        onDone = {
                            pcPairingExiting = true
                            pcPairingRequest = null
                            pcPairingOutcome = null
                            pcPairingError = null
                            notice.show("已将登录状态同步到电脑端")
                            if (meNav.stack.top == MePcPairingKey) {
                                shellScope.launch {
                                    withFrameNanos { }
                                    if (meNav.stack.top == MePcPairingKey) {
                                        meNav.pop()
                                    }
                                }
                            }
                        },
                    )
                },
                playlistDialogs = {
                    PlaylistNameDialogHost(
                        ui = playlistManagement.naming,
                        onDismiss = playlistManagement::dismissNaming,
                        onConfirm = playlistManagement::submitName,
                    )
                    PlaylistDeleteDialogHost(
                        ui = playlistManagement.deleting,
                        onDismiss = playlistManagement::dismissDelete,
                        onConfirm = playlistManagement::confirmDelete,
                    )
                },
            ) {
                when (tab) {
                    ShellTab.LIBRARY -> LibraryTabHost(
                        app = app,
                        dark = dark,
                        libraryViewModel = libraryViewModel,
                        libraryNav = libraryNav,
                        libraryList = libraryList,
                        localHomeList = localHomeList,
                        localController = localController,
                        playlists = playlists,
                        tracks = tracks,
                        playlistSearch = playlistSearch,
                        managementBusy = managementBusy,
                        playlistManagement = playlistManagement,
                        accounts = accounts,
                        recommendationStates = recommendationStates,
                        recommendationPlatform = recommendationPlatform,
                        recommendationListPlatform = recommendationListPlatform,
                        onRecommendationListPlatformChange = { recommendationListPlatform = it },
                        librarySegmentLocal = librarySegmentLocal,
                        onLibrarySegmentLocalChange = { librarySegmentLocal = it },
                        localFolderId = localFolderId,
                        onLocalFolderIdChange = { localFolderId = it },
                        onLocalSelectingChange = { localSelecting = it },
                        playback = playback,
                        queue = queue,
                        localQueue = localQueue,
                        localPlaying = localPlaying,
                        playerActive = playerActive,
                        pendingSongId = pendingSongId,
                        onPendingSongIdChange = { pendingSongId = it },
                        contentInset = contentInset,
                        onPlayRecommendations = ::playRecommendations,
                        onRefreshRecommendations = ::refreshRecommendations,
                        onOpenAccount = { tab = ShellTab.ME },
                        onExpandPlayer = { showPlayer = true },
                        onNotice = notice::show,
                        onCueCompletion = localTasks::showNotice,
                        songActionsFor = ::songActionsFor,
                        onEnqueueFromSearch = ::enqueueFromSearch,
                        onToggleFavoriteFromMenu = ::toggleFavoriteFromMenu,
                        onManagePlaylists = ::managePlaylists,
                    )
                    ShellTab.SEARCH -> SearchScreen(
                        state = searchState,
                        onKeywordsChange = searchViewModel::onKeywordsChange,
                        onPlatformSelect = searchViewModel::selectPlatform,
                        onSearch = searchViewModel::search,
                        onLoadMore = searchViewModel::loadMore,
                        onRetry = searchViewModel::retry,
                        onSongClick = { song -> app.queuePlayback.playSong(song) },
                        bottomInset = contentInset,
                        onRecentClick = searchViewModel::searchRecent,
                        onRecentRemove = searchViewModel::removeRecent,
                        onRecentClear = searchViewModel::clearRecent,
                        nowPlayingId = playback.mediaId,
                        onPlayNext = { song -> enqueueFromSearch(song, playNext = true) },
                        onAddToQueue = { song -> enqueueFromSearch(song, playNext = false) },
                        songActions = ::songActionsFor,
                        onToggleFavorite = ::toggleFavoriteFromMenu,
                        onManagePlaylists = { song -> managePlaylists(song) },
                    )
                    ShellTab.ME -> {
                        LaunchedEffect(Unit) {
                            app.playbackJournal.accountChanged()
                            app.localAudioPlayback.ensureJournalLoaded()
                        }
                        val onlineJournals by app.playbackJournal.state.collectAsStateWithLifecycle()
                        val localSavedQueue by app.localAudioPlayback.savedQueue.collectAsStateWithLifecycle()
                        val localLibrarySnapshot by app.localAudio.state.collectAsStateWithLifecycle()
                        val localArtPath = remember(playback.localAudio, settings.localArtworkMode) {
                            playback.localAudio?.let(app.localAudio::displayArtworkFile)?.absolutePath
                        }
                        val widgetPreview = remember(playback, lyricsState, localArtPath, onlineJournals, localSavedQueue,
                            localLibrarySnapshot.items, localLibrarySnapshot.progress, settings.localArtworkMode) {
                            val localResume = localWidgetResumeOf(localSavedQueue, localLibrarySnapshot) { item ->
                                app.localAudio.displayArtworkFile(item)?.absolutePath
                            }
                            val resume = pickLatestWidgetResume(onlineJournals, localResume)
                            widgetSnapshotOf(playback, lyricsState, localArtworkPath = localArtPath, resume = resume)
                        }
                        MeTab(
                            nav = meNav,
                            scrollState = meScroll,
                            ui = meUi,
                            accountRows = accountState.rows,
                            dark = dark,
                            actions = meTabActions,
                            accountActions = accountPageActions,
                            appVersion = appVersion,
                            update = aboutUpdate,
                            updateActions = updateActions,
                            bottomInset = contentInset,
                            backEnabled = !playerActive,
                            lockScreenState = lockScreenState,
                            widgetPreview = widgetPreview,
                            onNotice = notice::show,
                            pcPairingSheetOpen = pcPairingRequest != null,
                            pcPairingExiting = pcPairingExiting,
                            onPcPairingScanned = { parsed ->
                                pcPairingOutcome = null
                                pcPairingError = null
                                pcPairingRequest = parsed
                            },
                        )
                    }
                }
            }
        }
        }
    }
}

/** One sentence per queue-load failure; null when there is nothing to say. */
internal fun queueLoadMessage(error: String?): String? = when (error) {
    null -> null
    "account_unavailable", "account_changed", "expired" -> "账号未连接或已过期，请到「我的」重新连接"
    "network", "http", "timeout" -> "网络异常，未能开始播放"
    "rate", "risk", "limit" -> "请求过于频繁，请稍后重试"
    "player" -> "播放服务暂不可用，请稍后重试"
    else -> "未能开始播放，请重试"
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The two halves of the playback state the shell collects, built once per app (see MainShell). */
private class PlaybackFlows(
    val slow: Flow<PlaybackState>,
    val progress: Flow<PlaybackProgress>,
    val initialSlow: PlaybackState,
    val initialProgress: PlaybackProgress,
)
