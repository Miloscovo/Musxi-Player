package tech.musxi.player.ui.player

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.musxi.accounts.NeteaseWebLoginSession
import tech.musxi.core.account.Platform
import tech.musxi.core.library.CreatedPlaylistSongResult
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.PlaylistChangeStatus
import tech.musxi.core.library.PlaylistMembershipResult
import tech.musxi.core.library.SongPlaylistMembership
import tech.musxi.core.library.SongSummary
import tech.musxi.core.localaudio.LocalAudioFormatInfo
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.lyrics.LrcParser
import tech.musxi.core.playback.SourceAudioQuality
import tech.musxi.core.playback.SourcePlayability
import tech.musxi.core.playback.SourceSelectionState
import tech.musxi.core.settings.AppSettings
import tech.musxi.playback.LocalAudioQueueState
import tech.musxi.playback.PlaybackOutputs
import tech.musxi.playback.PlaybackQueueState
import tech.musxi.playback.PlaybackState
import tech.musxi.playback.displayName
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.account.AboutUpdateUi
import tech.musxi.player.ui.account.AccountViewModel
import tech.musxi.player.ui.account.NeteaseWebLoginSheetHost
import tech.musxi.player.ui.account.UpdateActions
import tech.musxi.player.ui.account.UpdateSheet
import tech.musxi.player.ui.library.LibraryViewModel
import tech.musxi.player.ui.localaudio.CoverCropHost
import tech.musxi.player.ui.localaudio.CoverCropOverlay
import tech.musxi.player.ui.model.formatDuration
import tech.musxi.player.ui.playlist.MembershipEditor
import tech.musxi.player.ui.playlist.MembershipMode
import tech.musxi.player.ui.playlist.MembershipSource
import tech.musxi.player.ui.playlist.PlaylistMembershipSheet
import tech.musxi.player.ui.shell.NoticeState
import tech.musxi.player.ui.shell.ShellNoticeOverlay
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.displayName
import tech.musxi.core.wallpaper.WallpaperState
import tech.musxi.player.ui.wallpaper.WallpaperHost
import tech.musxi.player.ui.wallpaper.WallpaperKind
import tech.musxi.player.ui.wallpaper.WallpaperFrameOverlay
import tech.musxi.player.ui.wallpaper.WallpaperPreviewBar
import tech.musxi.player.ui.wallpaper.rememberPrefersDark
import tech.musxi.player.ui.wallpaper.rememberWallpaperLook
import tech.musxi.player.ui.wallpaper.windowRatio

private class MembershipSeenRef(
    var platform: Platform? = null,
    var generation: Long? = null,
)

/**
 * Remembers the shell-owned playlist membership editor and reloads when the open song's account
 * generation changes while the sheet is visible.
 */
@Composable
internal fun rememberMembershipEditor(
    app: MusxiApplication,
    libraryViewModel: LibraryViewModel,
    connectedGenerations: Map<Platform, Long?>,
    onNotice: (String, Haptic?) -> Unit,
): MembershipEditor {
    val editor = remember {
        MembershipEditor(
            source = object : MembershipSource {
                override fun read(
                    song: MediaKey,
                    result: (Result<SongPlaylistMembership>) -> Unit,
                ) = app.playlists.membershipFor(song, result)

                override fun update(
                    song: SongSummary,
                    snapshot: SongPlaylistMembership,
                    desired: Map<MediaKey, Boolean>,
                    result: (Result<PlaylistMembershipResult>) -> Unit,
                ) = app.playlists.updateMembership(song, snapshot, desired, result)

                override fun canCreate(platform: Platform): Boolean = app.playlists.capabilities(platform).create

                override fun create(
                    song: SongSummary,
                    name: String,
                    result: (Result<CreatedPlaylistSongResult>) -> Unit,
                ) = app.playlists.createPlaylistAndAdd(song, name, result)
            },
            onSettled = { settled ->
                val platform = settled.song.key.platform
                val sameAccount = settled.accountGeneration == null ||
                    app.accounts.states.value[platform]?.generation == settled.accountGeneration
                if (sameAccount) {
                    libraryViewModel.applyMembership(settled.song.key, settled.results, settled.startedAtMs)
                }
                val allSaved = settled.results.isNotEmpty() && settled.results.all {
                    it.status == PlaylistChangeStatus.APPLIED ||
                        it.status == PlaylistChangeStatus.UNCHANGED
                }
                settled.notice?.let { onNotice(it, if (allSaved) Haptic.CONFIRM else null) }
            },
        )
    }
    val membershipPlatform = editor.state?.song?.key?.platform
    val membershipGeneration = membershipPlatform?.let { connectedGenerations[it] }
    val seenMembership = remember { MembershipSeenRef() }
    LaunchedEffect(membershipPlatform, membershipGeneration) {
        if (membershipPlatform == null) {
            seenMembership.generation = null
            seenMembership.platform = null
        } else {
            val samePlatform = seenMembership.platform == membershipPlatform
            val before = seenMembership.generation
            seenMembership.generation = membershipGeneration
            seenMembership.platform = membershipPlatform
            if (samePlatform && before != membershipGeneration) editor.accountChanged()
        }
    }
    return editor
}

/**
 * Draws the continuous mini/full player surface inside [GlassLayer]'s content slot.
 *
 * [playbackProgress] and [lyricsActiveLine] are intentionally passed as [State] objects and only
 * dereferenced inside callbacks or the inner lyrics branch so position ticks and active-line
 * transitions never recompose the shell (audit H1 / spec section 12).
 */
@Composable
internal fun PlayerLayerHost(
    app: MusxiApplication,
    dark: Boolean,
    dockHidden: Boolean,
    playerActive: Boolean,
    playerProgress: PlayerProgress,
    miniPlayer: MiniPlayerUi,
    playerUi: PlayerUi,
    miniRect: Rect?,
    dockFolded: Boolean,
    nowPlaying: Color?,
    previousCover: CoverRef?,
    nextCover: CoverRef?,
    lyricsShown: Boolean,
    wideTwoPane: Boolean,
    miniProgress: () -> Float,
    livePlayerProgress: () -> PlaybackProgress,
    playbackProgress: State<PlaybackProgress>,
    playback: PlaybackState,
    localPlaying: Boolean,
    localLibrary: LocalAudioLibraryState?,
    localQueueFolderId: String? = null,
    coverCropHost: CoverCropHost,
    wallpaperLook: WallpaperLook?,
    currentSong: SongSummary?,
    favorite: FavoriteUi?,
    favoriteController: FavoriteIntentController,
    lyricsUi: LyricsUi,
    lyricsActiveLine: State<Int>,
    settings: AppSettings,
    lyricsPlayhead: LyricsPlayhead,
    lyricsOffsetMs: Long = 0L,
    onAdjustLyricsOffset: (Long) -> Unit = {},
    onResetLyricsOffset: () -> Unit = {},
    showTranslation: Boolean,
    menus: PlayerMenusState,
    outputs: PlaybackOutputs,
    sleepTimer: tech.musxi.core.playback.SleepTimerState,
    sleepTimerUi: SleepTimerUi,
    notice: NoticeState,
    onToggleLyricsMode: () -> Unit,
    onClearLyricsBrowsing: () -> Unit,
    onUserScrollLyrics: () -> Unit,
    onToggleTranslation: () -> Unit,
    onReloginLyrics: () -> Unit,
    onSelectOutput: (String) -> Unit,
    onOpenSystemOutput: () -> Unit,
    onMoreAction: (MoreAction) -> Unit,
    onManagePlaylists: (SongSummary) -> Unit,
    onFindSources: () -> Unit,
) {
    if (!dockHidden || playerActive) {
        val currentPlayback = androidx.compose.runtime.rememberUpdatedState(playback)
        val shareColor = rememberCoverColor(playerUi.coverUrl)
        fun openLyricsShare(index: Int?) {
            val live = app.playback.state.value
            val visible = currentPlayback.value
            val document = app.lyrics.state.value
            if (live.mediaId == null || live.mediaId != visible.mediaId || live.sourceKey != visible.sourceKey ||
                document.queueKey?.stableId != live.mediaId || document.sourceKey != live.sourceKey ||
                document.lines != lyricsUi.lines || document.plainText != lyricsUi.plainText) return
            val lines = shareableLyricLines(lyricsUi)
            if (lines.isEmpty()) return
            val palette = playerPalette(playerUi.coverSeed, dark, shareColor)
            menus.openLyricsShare(LyricsShareSheetInput(
                title = currentSong?.title ?: visible.title,
                artist = currentSong?.artists?.joinToString(" / ") ?: visible.artist,
                coverSeed = playerUi.coverSeed,
                coverUrl = playerUi.coverUrl,
                lines = lines,
                initialSelectedIndex = index,
                initialShowTranslation = showTranslation,
                coverTopColor = palette.backdropTop,
                coverBottomColor = palette.backdropBottom,
                accentColor = palette.accent,
            ))
        }
        PlayerSurface(
            progress = playerProgress,
            mini = miniPlayer,
            ui = playerUi,
            dark = dark,
            miniRect = miniRect,
            miniCompact = dockFolded,
            nowPlaying = nowPlaying,
            previous = previousCover,
            next = nextCover,
            coverShown = !lyricsShown || wideTwoPane,
            lyricsShown = lyricsShown,
            currentSlot = app.playback::currentGestureSlot,
            onPlayPause = { app.playback.toggle() },
            onPrevious = { app.playback.previous() },
            onNext = { app.playback.next() },
            miniProgress = miniProgress,
            coverActions = playback.localAudio?.id?.takeIf { localPlaying }?.let { id ->
                val custom = localLibrary?.items?.firstOrNull { it.id == id }?.artworkCustom == true
                val folderId = localQueueFolderId ?: localLibrary?.members?.firstOrNull { it.audioId == id }?.folderId
                val folder = folderId?.let { fid -> localLibrary?.folders?.firstOrNull { it.id == fid } }
                val folderAudioIds = remember(folderId, localLibrary?.members) {
                    folderId?.let { fid ->
                        localLibrary?.members?.filter { it.folderId == fid }?.sortedBy { it.position }?.map { it.audioId }
                    }.orEmpty()
                }
                val folderHasCustom = remember(folderAudioIds, localLibrary?.items) {
                    if (folderAudioIds.size <= 1) false else {
                        val members = folderAudioIds.toHashSet()
                        localLibrary?.items?.any { it.artworkCustom && it.id in members } == true
                    }
                }
                remember(id, custom, folder?.id, folder?.name, folderAudioIds, folderHasCustom, coverCropHost) {
                    CoverActions(
                        custom = custom,
                        onChange = {
                            coverCropHost.pick(
                                audioId = id,
                                folderName = folder?.name,
                                folderAudioIds = folderAudioIds,
                                defaultApplyToFolder = false,
                                wholeFolderId = folder?.id,
                            )
                        },
                        onRestore = { coverCropHost.restore(id) },
                        folderName = folder?.name,
                        folderHasCustom = folderHasCustom,
                        onChangeFolder = if (folderAudioIds.size > 1) {
                            {
                                coverCropHost.pick(
                                    audioId = id,
                                    folderName = folder?.name,
                                    folderAudioIds = folderAudioIds,
                                    defaultApplyToFolder = true,
                                    wholeFolderId = folder?.id,
                                )
                            }
                        } else null,
                        onApplyCurrentToFolder = if (custom && folderAudioIds.size > 1) {
                            { coverCropHost.applyExistingToFolder(id, folderAudioIds, folder?.name) }
                        } else null,
                        onRestoreFolder = if (folderHasCustom) {
                            { coverCropHost.restoreFolder(folderAudioIds, folder?.name) }
                        } else null,
                    )
                }
            },
            wallpaper = wallpaperLook,
        ) { surface ->
            fun positionNow(): Long {
                val p = playbackProgress.value
                if (!p.canExtrapolate || p.sampledAtElapsedMs <= 0L) return p.positionMs
                val elapsed = SystemClock.elapsedRealtime() - p.sampledAtElapsedMs
                return p.positionMs + (elapsed * p.speed).toLong().coerceAtLeast(0L)
            }
            val localItemId = playback.localAudio?.id
            val localItem = if (localPlaying && localItemId != null) {
                localLibrary?.items?.firstOrNull { it.id == localItemId } ?: playback.localAudio
            } else null
            var localFormatHeader by remember(localItemId) { mutableStateOf<LocalAudioFormatInfo?>(null) }
            DisposableEffect(localItemId, localPlaying) {
                localFormatHeader = null
                val job = if (localPlaying && localItemId != null) {
                    app.localAudio.inspectFormat(localItemId) { result ->
                        result.getOrNull()?.takeIf { it.audioId == localItemId }?.let { localFormatHeader = it }
                    }
                } else null
                onDispose { job?.cancel() }
            }
            val localFormatBadge = remember(localItem, localFormatHeader) {
                localFormatBadgeOf(localItem, localFormatHeader)
            }
            val localFormatSubtitle = remember(localFormatHeader, playback.mediaId) {
                audioFormatRows(
                    local = localFormatHeader,
                    playback = null,
                    currentMediaId = playback.mediaId,
                    outputLive = false,
                ).rows.firstOrNull()?.second
            }
            val localBookmarks = localLibrary?.bookmarks?.filter { it.audioId == localItemId }.orEmpty()
            val qualityAudioInfo = if (menus.showQuality && !localPlaying) {
                app.playback.audioInfo.collectAsStateWithLifecycle().value
            } else null
            val qualitySubtitle = remember(qualityAudioInfo, playback.mediaId) {
                audioFormatRows(
                    local = null,
                    playback = qualityAudioInfo,
                    currentMediaId = playback.mediaId,
                    outputLive = false,
                ).rows.firstOrNull()?.second
            }
            val timedLyrics = !localPlaying && lyricsUi.phase == LyricsPhase.TIMED
            val baseDocumentOffsetMs = lyricsUi.offsetMs
            val totalLyricsOffset = baseDocumentOffsetMs + lyricsOffsetMs
            val activeLyricsLineState = remember(lyricsUi, lyricsOffsetMs, totalLyricsOffset, lyricsActiveLine, playbackProgress) {
                derivedStateOf {
                    if (lyricsOffsetMs == 0L || lyricsUi.phase != LyricsPhase.TIMED) {
                        lyricsActiveLine.value
                    } else {
                        LrcParser.activeIndex(lyricsUi.lines, playbackProgress.value.positionMs - totalLyricsOffset)
                    }
                }
            }
            FullPlayer(
                ui = playerUi,
                dark = dark,
                liveProgress = livePlayerProgress,
                seekSlot = app.playback.currentGestureSlot(),
                currentSeekSlot = app.playback::currentGestureSlot,
                localActions = if (!localPlaying || localItemId == null) null else LocalPlayerActions(
                    onSkip = { delta ->
                        app.playback.seekTo(skipTarget(positionNow(), delta, playback.durationMs))
                    },
                    onSelectSpeed = { value ->
                        app.playback.setPlaybackSpeed(value) { r ->
                            if (r.isSuccess) notice.show("这一条以后都用 ${speedLabel(value)} 播放", Haptic.CONFIRM)
                            else notice.show("未能设置播放速度，请重试")
                        }
                    },
                    speed = playback.playbackSpeed,
                    onAddBookmark = {
                        val at = positionNow()
                        app.localAudio.addBookmark(localItemId, at, nextBookmarkName(localBookmarks.size)) { r ->
                            notice.show(
                                if (r.isSuccess) "已在 ${formatDuration(at)} 添加书签" else "未能保存书签，请重试",
                                if (r.isSuccess) Haptic.CONFIRM else null,
                            )
                        }
                    },
                    onShowBookmarks = { menus.showBookmarks = true },
                    bookmarkCount = localBookmarks.size,
                    bookmarkPositionsMs = localBookmarks.map { it.positionMs },
                    formatBadge = localFormatBadge,
                    formatSubtitle = localFormatSubtitle,
                ),
                onCollapse = { playerProgress.collapse() },
                onPlayPause = { app.playback.toggle() },
                onPrevious = { app.playback.previous() },
                onNext = { app.playback.next() },
                onSeek = { fraction ->
                    val duration = playback.durationMs
                    if (duration > 0) {
                        app.playback.seekTo((duration * fraction).toLong())
                    }
                },
                onShowLyrics = onToggleLyricsMode,
                favorite = favorite,
                onToggleFavorite = { favoriteController.toggle(currentSong, favorite, notice::show) },
                onShowQueue = { menus.showQueue = true },
                onCollectTo = currentSong?.let { song ->
                    {
                        if (favorite?.enabled == false) notice.show("当前账号不能修改收藏")
                        else onManagePlaylists(song)
                    }
                },
                // Read active line via derivedStateOf so position ticks recompose only when the line index changes (audit H1).
                lyrics = if (lyricsShown) {
                    val activeLine = activeLyricsLineState.value
                    remember(lyricsUi, activeLine, totalLyricsOffset) {
                        lyricsUi.copy(activeIndex = activeLine, offsetMs = totalLyricsOffset)
                    }
                } else null,
                lyricsAccentCurrent = settings.lyricsColorMode == tech.musxi.core.settings.LyricsColorMode.COVER,
                lyricsFontSize = settings.lyricsFontSize,
                lyricsAlignment = settings.lyricsAlignment,
                lyricsMainFontWeight = settings.lyricsMainFontWeight,
                lyricsTranslationFontWeight = settings.lyricsTranslationFontWeight,
                lyricsInactiveBlur = settings.lyricsInactiveBlur,
                lyricsPlayhead = lyricsPlayhead,
                lyricsOffsetDeltaMs = lyricsOffsetMs,
                onAdjustLyricsOffset = onAdjustLyricsOffset.takeIf { timedLyrics },
                onResetLyricsOffset = onResetLyricsOffset.takeIf { timedLyrics },
                onSeekLine = { timeMs ->
                    val live = app.playback.state.value
                    val document = app.lyrics.state.value
                    // Compare against the unadjusted document offset; lyricsUi copy passed down includes local lyricsOffsetMs.
                    if (live.mediaId != null && live.mediaId == playback.mediaId && live.sourceKey == playback.sourceKey &&
                        document.queueKey?.stableId == live.mediaId && document.sourceKey == live.sourceKey &&
                        document.lines == lyricsUi.lines && document.offsetMs == baseDocumentOffsetMs) {
                        app.playback.seekTo(timeMs)
                        onClearLyricsBrowsing()
                    }
                },
                onToggleTranslation = onToggleTranslation,
                onRefreshTranslation = { app.lyrics.refreshTranslation() },
                onReturnToCurrent = onClearLyricsBrowsing,
                onRetryLyrics = { app.lyrics.refresh() },
                onReloginLyrics = onReloginLyrics,
                onUserScrollLyrics = onUserScrollLyrics,
                onShowPlayMode = { menus.showPlayMode = true },
                onShowQuality = { menus.showQuality = true },
                onShowOutput = { menus.showOutput = true },
                playModeMenuOpen = menus.showPlayMode,
                onDismissPlayMode = { menus.showPlayMode = false },
                onSelectPlayMode = { mode ->
                    app.playback.setPlaybackMode(mode.repeat, mode.shuffle) { result ->
                        if (result.isFailure) notice.show("播放模式保存失败，请重试")
                    }
                    menus.showPlayMode = false
                },
                qualityMenu = menus.qualityMenuUi(localPlaying, subtitle = qualitySubtitle),
                onDismissQuality = { menus.showQuality = false },
                onSelectQuality = { id ->
                    menus.showQuality = false
                    app.playback.setQuality(id) { result ->
                        if (result.isFailure) notice.show("音质切换失败，已保留原音质")
                    }
                },
                outputMenu = menus.outputMenuUi(outputs),
                onDismissOutput = { menus.showOutput = false },
                onSelectOutput = onSelectOutput,
                onOpenSystemOutput = onOpenSystemOutput,
                moreMenu = sleepTimerUi.moreMenuUi(
                    visible = menus.showMore,
                    artist = playback.artist,
                    album = playback.album,
                    timer = sleepTimer,
                    localPlaying = localPlaying,
                ),
                onSleepFinishTrackChange = sleepTimerUi::updateFinishTrack,
                sleepTimerActive = sleepTimer.active,
                onShowMore = {
                    sleepTimerUi.refreshClock()
                    menus.showMore = true
                },
                onDismissMore = { menus.showMore = false },
                onMoreAction = onMoreAction,
                onManagePlaylists = if (currentSong != null) {
                    { onManagePlaylists(currentSong) }
                } else null,
                onMatchLyrics = if (currentSong != null) {
                    { menus.showLyricsMatch = true }
                } else null,
                onShareLyrics = if (shareableLyricLines(lyricsUi).isNotEmpty()) {
                    {
                        val active = if (lyricsOffsetMs == 0L || !timedLyrics) lyricsActiveLine.value
                        else LrcParser.activeIndex(lyricsUi.lines, lyricsPlayhead.positionNow() - totalLyricsOffset)
                        openLyricsShare(active.takeIf { it >= 0 })
                    }
                } else null,
                onShareLyricLine = ::openLyricsShare,
                onOpenSongInfo = { menus.showSongInfo = true },
                onFindSources = if (currentSong != null) {
                    onFindSources
                } else null,
                surface = surface,
            )
        }
    }
}

/**
 * Hosts every sheet, login/crop overlay, wallpaper preview bar, and [NoticePill] above the
 * player layer inside [GlassLayer]'s overlay slot.
 */
@Composable
internal fun BoxScope.PlayerOverlaysHost(
    app: MusxiApplication,
    context: Context,
    activity: Activity?,
    dark: Boolean,
    playerActive: Boolean,
    playerCovering: Boolean,
    localPlaying: Boolean,
    playback: PlaybackState,
    playbackProgress: State<PlaybackProgress>,
    currentSong: SongSummary?,
    selection: SourceSelectionState,
    sourcePanel: SourcePanelUi,
    menus: PlayerMenusState,
    localLibrary: LocalAudioLibraryState?,
    localQueue: LocalAudioQueueState,
    localFolderName: String?,
    queue: PlaybackQueueState,
    queueUi: QueueUi,
    submitQueueCommand: (((Result<Unit>) -> Unit) -> Unit) -> Unit,
    membership: MembershipEditor,
    onManagePlaylists: (SongSummary) -> Unit,
    aboutUpdate: AboutUpdateUi,
    showUpdateSheet: Boolean,
    onDismissUpdateSheet: () -> Unit,
    updateActions: UpdateActions,
    neteaseWebSession: NeteaseWebLoginSession?,
    onCloseNeteaseWeb: () -> Unit,
    accountViewModel: AccountViewModel,
    coverCropHost: CoverCropHost,
    wallpaperHost: WallpaperHost,
    wallpaperState: WallpaperState,
    wallpaperLook: WallpaperLook?,
    interfaceWallpaperHost: WallpaperHost,
    interfaceWallpaperState: WallpaperState,
    notice: NoticeState,
    dockHeightNow: androidx.compose.runtime.IntState,
    onFindSources: () -> Unit,
    outputs: PlaybackOutputs,
) {
    if (playerActive && !localPlaying) {
        SourcePanel(
            ui = sourcePanel,
            dark = dark,
            onPick = { index -> app.sourceSelection.select(selection.revision, index) },
            onCancel = { app.sourceSelection.cancel(selection.revision) },
            onSkip = { app.playback.next() },
            onRetry = { if (sourcePanel.manual) onFindSources() else app.playback.resume() },
            onInspectCandidate = { index ->
                val candidate = selection.candidates.getOrNull(index)
                val audio = candidate?.audio
                if (audio != null && !audio.loading && audio.error == null &&
                    audio.playability == SourcePlayability.UNKNOWN &&
                    audio.quality == SourceAudioQuality.UNKNOWN
                ) {
                    app.inspectAlternativeSource(selection.revision, index) { }
                }
            },
        )
    }

    val lyricsMatchVisible = menus.showLyricsMatch && playerActive
    val matchState by app.lyricsMatch.state.collectAsStateWithLifecycle()
    val matchUi = if (lyricsMatchVisible) {
        lyricsMatchUiOf(
            matchState,
            title = currentSong?.title ?: playback.title,
            artist = currentSong?.artists?.joinToString(" / ") ?: playback.artist,
        )
    } else {
        LyricsMatchUi()
    }
    LyricsMatchSheetOverlay(
        visible = lyricsMatchVisible,
        ui = matchUi,
        onSearch = { _, platform, keywords -> app.lyricsMatch.search(platform, keywords, 1) },
        onPreview = app.lyricsMatch::preview,
        onBind = { original, candidate -> app.lyricsMatch.bind(original, candidate, 0L) },
        onUnbind = app.lyricsMatch::reset,
        onDismiss = { menus.showLyricsMatch = false },
    )

    LyricsShareSheet(
        visible = menus.showLyricsShare && playerActive,
        input = menus.lyricsShareInput,
        onDismiss = menus::dismissLyricsShare,
        onNotice = notice::show,
    )

    val songInfoVisible = menus.showSongInfo && playerActive
    val localItem = if (songInfoVisible && localPlaying) {
        playback.localAudio?.let { item -> localQueue.items.firstOrNull { it.id == item.id } ?: item }
    } else null
    val songInfoRows = if (!songInfoVisible) {
        emptyList()
    } else if (localPlaying) {
        if (localItem != null) {
            localAudioInfoRows(localItem, playback.durationMs, localFolderName)
        } else {
            listOf(
                "作者" to playback.artist,
                "时长" to if (playback.durationMs > 0) formatDuration(playback.durationMs) else "",
            ).filter { it.second.isNotBlank() }
        }
    } else {
        listOf(
            "歌手" to playback.artist,
            "专辑" to playback.album,
            "时长" to if (playback.durationMs > 0) formatDuration(playback.durationMs) else "",
            "歌单平台" to playback.queuePlatform?.displayName.orEmpty(),
            "实际音源" to playback.sourcePlatform?.displayName.orEmpty(),
            "音质" to playback.qualityName.orEmpty(),
        ).filter { it.second.isNotBlank() }
    }
    val audioInfo = if (songInfoVisible) app.playback.audioInfo.collectAsStateWithLifecycle().value else null
    val localHeaderId = localItem?.id
    var localHeader by remember { mutableStateOf<LocalAudioFormatInfo?>(null) }
    DisposableEffect(localHeaderId) {
        localHeader = null
        val job = localHeaderId?.let { id ->
            app.localAudio.inspectFormat(id) { result ->
                result.getOrNull()?.takeIf { it.audioId == id }?.let { localHeader = it }
            }
        }
        onDispose { job?.cancel() }
    }
    val formatRows = if (!songInfoVisible) {
        AudioFormatRows(emptyList())
    } else {
        audioFormatRows(
            local = localHeader?.takeIf { it.audioId == localHeaderId },
            playback = audioInfo,
            currentMediaId = playback.mediaId,
            outputLive = playback.connected && !playback.stopped && !playback.ended,
        )
    }
    val infoContext = LocalContext.current
    val infoScope = rememberCoroutineScope()
    var savingCover by remember(songInfoVisible, playback.coverUrl) { mutableStateOf(false) }
    val resolvedInfoCover = hdCoverUrl(playback.coverUrl) ?: playback.coverUrl
    SongInfoSheet(
        visible = songInfoVisible,
        title = playback.title,
        rows = songInfoRows,
        onDismiss = { menus.showSongInfo = false },
        heading = if (localPlaying) "音频信息" else "歌曲信息",
        format = formatRows,
        activeOutputDevice = outputs.devices.firstOrNull { it.selected }?.displayName(),
        outputInferred = outputs.inferred,
        coverUrl = resolvedInfoCover,
        coverSeed = playback.title,
        savingCover = savingCover,
        onSaveCover = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !resolvedInfoCover.isNullOrBlank()) {
            {
                if (!savingCover) {
                    savingCover = true
                    infoScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching {
                                val bmp = SingletonImageLoader.get(infoContext).execute(
                                    ImageRequest.Builder(infoContext)
                                        .data(resolvedInfoCover)
                                        .allowHardware(false)
                                        .build(),
                                ).image?.toBitmap() ?: error("未能加载封面")
                                saveLyricsCardToGallery(infoContext, bmp, playback.title.ifBlank { "cover" }) { }
                                    .getOrThrow()
                            }
                        }
                        savingCover = false
                        notice.show(
                            if (saved.isSuccess) "已保存高清封面至 Pictures/Musxi" else "保存封面失败，请稍后重试",
                            if (saved.isSuccess) Haptic.CONFIRM else null,
                        )
                    }
                }
            }
        } else null,
        onCopyRow = { label, value ->
            val clipboard = infoContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
            notice.show("已复制$label：$value", Haptic.CONFIRM)
        },
    )

    val bookmarkItemId = playback.localAudio?.id
    val itemBookmarks = localLibrary?.bookmarks?.filter { it.audioId == bookmarkItemId }
        ?.sortedBy { it.positionMs }.orEmpty()
    LocalBookmarkSheet(
        visible = menus.showBookmarks && playerActive && localPlaying,
        audioId = bookmarkItemId,
        bookmarks = itemBookmarks,
        onDismiss = { menus.showBookmarks = false },
        onJump = { bookmark ->
            if (app.playback.state.value.localAudio?.id == bookmark.audioId) app.playback.seekTo(bookmark.positionMs)
            menus.showBookmarks = false
        },
        onDelete = { bookmark, done ->
            app.localAudio.removeBookmark(bookmark.id) { r ->
                done(r.isSuccess)
                if (r.isFailure) notice.show("未能删除书签，请重试")
            }
        },
        onRename = { bookmark, name, done ->
            app.localAudio.renameBookmark(bookmark.id, name) { r ->
                done(r.isSuccess)
                if (r.isFailure) notice.show("未能保存书签名称，请重试")
            }
        },
        onAdd = if (bookmarkItemId != null) {
            {
                val p = playbackProgress.value
                val at = if (!p.canExtrapolate || p.sampledAtElapsedMs <= 0L) p.positionMs
                else p.positionMs + ((SystemClock.elapsedRealtime() - p.sampledAtElapsedMs) * p.speed).toLong().coerceAtLeast(0L)
                app.localAudio.addBookmark(bookmarkItemId, at, nextBookmarkName(itemBookmarks.size)) { r ->
                    notice.show(
                        if (r.isSuccess) "已在 ${formatDuration(at)} 添加书签" else "未能保存书签，请重试",
                        if (r.isSuccess) Haptic.CONFIRM else null,
                    )
                }
            }
        } else null,
    )

    QueueSheet(
        visible = menus.showQueue && playerActive,
        ui = queueUi,
        onDismiss = { menus.showQueue = false },
        onSelect = { index ->
            submitQueueCommand { done ->
                if (localPlaying) {
                    app.playback.jumpToLocalQueueIndex(index, localQueue.revision, fromStart = false, callback = done)
                } else {
                    app.playback.jumpToQueueIndex(index, queue.revision, done)
                }
            }
        },
        onRemove = { index ->
            submitQueueCommand { done ->
                if (localPlaying) app.playback.removeLocalQueueItem(index, localQueue.revision, done)
                else app.playback.removeQueueItem(index, queue.revision, done)
            }
        },
        onMove = { from, to, expectedRevision ->
            submitQueueCommand { done ->
                if (localPlaying) app.playback.moveLocalQueueItem(from, to, expectedRevision, done)
                else app.playback.moveQueueItem(from, to, expectedRevision, done)
            }
        },
        onClear = {
            submitQueueCommand { done ->
                if (localPlaying) {
                    app.playback.clearLocalQueue(localQueue.revision) { result ->
                        if (result.isSuccess) menus.showQueue = false
                        done(result)
                    }
                } else {
                    app.playback.clearQueue(queue.revision, done)
                }
            }
        },
        actions = run {
            val latestQueueUi = rememberUpdatedState(queueUi)
            val latestQueue = rememberUpdatedState(queue)
            remember(localPlaying) {
                QueueRowActions(
                    onPlayNext = { index ->
                        val ui = latestQueueUi.value
                        val target = if (index < ui.currentIndex) ui.currentIndex else ui.currentIndex + 1
                        if (target != index && ui.currentIndex >= 0) {
                            submitQueueCommand { done ->
                                if (localPlaying) app.playback.moveLocalQueueItem(index, target, ui.revision, done)
                                else app.playback.moveQueueItem(index, target, ui.revision, done)
                            }
                        }
                    },
                    onAddToPlaylist = if (localPlaying) null else ({ index ->
                        latestQueue.value.songs.getOrNull(index)?.let(onManagePlaylists)
                    }),
                )
            }
        },
    )

    PlaylistMembershipSheet(
        ui = membership.state,
        dark = dark,
        onToggle = membership::toggle,
        onSave = membership::save,
        onRetry = membership::retry,
        onDismiss = membership::close,
        onStartCreate = membership::startCreate,
        onCancelCreate = membership::cancelCreate,
        onCreate = membership::create,
    )

    UpdateSheet(
        visible = showUpdateSheet,
        release = aboutUpdate.release,
        actions = updateActions,
        onDismiss = onDismissUpdateSheet,
    )

    NeteaseWebLoginSheetHost(
        session = neteaseWebSession,
        activity = activity,
        dark = dark,
        onDismiss = onCloseNeteaseWeb,
        onUseScanner = if (Build.VERSION.SDK_INT >= 29) {
            {
                val reauth = neteaseWebSession?.reauthenticate == true
                onCloseNeteaseWeb()
                if (reauth) {
                    accountViewModel.reauthenticateNeteaseScanner { intent ->
                        runCatching { context.startActivity(intent) }
                    }
                } else {
                    accountViewModel.connectNeteaseScanner { intent ->
                        runCatching { context.startActivity(intent) }
                    }
                }
                notice.show("登录二维码已存入相册，请在网易云扫一扫里从相册选择")
            }
        } else null,
    )

    CoverCropOverlay(coverCropHost)

    if (wallpaperHost.bar && playerCovering) {
        val ratio = windowRatio()
        val preferDark = rememberPrefersDark(wallpaperLook, ratio)
        WallpaperPreviewBar(
            strength = wallpaperHost.liveStrength ?: wallpaperState.effectivePreferences.strength,
            preferDark = preferDark && !dark,
            working = wallpaperHost.working,
            onStrength = { wallpaperHost.liveStrength = it },
            onStrengthDone = wallpaperHost::commitStrength,
            onAdjust = wallpaperHost::adjustFromBar,
            onCancel = wallpaperHost::cancelBar,
            onApply = wallpaperHost::apply,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    WallpaperFrameOverlay(wallpaperHost)

    if (interfaceWallpaperHost.bar && !playerActive) {
        val interfaceLook = rememberWallpaperLook(interfaceWallpaperHost, interfaceWallpaperState)
        val ratio = windowRatio()
        val preferDark = rememberPrefersDark(interfaceLook, ratio, WallpaperKind.INTERFACE)
        WallpaperPreviewBar(
            strength = interfaceWallpaperHost.liveStrength ?: interfaceWallpaperState.effectivePreferences.strength,
            preferDark = preferDark && !dark,
            working = interfaceWallpaperHost.working,
            onStrength = { interfaceWallpaperHost.liveStrength = it },
            onStrengthDone = interfaceWallpaperHost::commitStrength,
            onAdjust = interfaceWallpaperHost::adjustFromBar,
            onCancel = interfaceWallpaperHost::cancelBar,
            onApply = interfaceWallpaperHost::apply,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    WallpaperFrameOverlay(interfaceWallpaperHost)

    ShellNoticeOverlay(
        notice = notice,
        playerCovering = playerCovering,
        dockHeightNow = dockHeightNow,
    )
}
