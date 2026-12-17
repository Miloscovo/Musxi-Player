package tech.musxi.player.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import tech.musxi.player.ui.components.DialogOverlayLayer
import tech.musxi.player.ui.components.DialogOverlayState
import tech.musxi.player.ui.components.GlassHost
import tech.musxi.player.ui.components.GlassLayer
import tech.musxi.player.ui.components.LocalDialogOverlay
import tech.musxi.player.ui.components.LocalMenuOverlay
import tech.musxi.player.ui.components.LocalShimmerPaused
import tech.musxi.player.ui.components.MenuOverlayLayer
import tech.musxi.player.ui.components.MenuOverlayState
import tech.musxi.player.ui.components.readableWidth
import tech.musxi.player.ui.localaudio.LocalSelectionBarHost
import tech.musxi.player.ui.localaudio.LocalSelectionBarOverlay
import tech.musxi.player.ui.player.MiniPlayerUi
import tech.musxi.player.ui.player.PlayerMenusState
import tech.musxi.player.ui.player.PlayerProgress
import tech.musxi.player.ui.player.fadesWithPlayer
import tech.musxi.player.ui.theme.LocalNowPlayingAccent
import tech.musxi.player.ui.theme.Space

/**
 * Resolves a single Back press while the full player is active, peeling one layer at a time:
 * open player sheet -> narrow-screen lyrics mode -> full player collapse.
 */
internal fun handlePlayerBack(
    menus: PlayerMenusState,
    isWideWindow: Boolean,
    lyricsMode: Boolean,
    showPlayer: Boolean,
    onExitLyrics: () -> Unit,
    onCollapsePlayer: () -> Unit,
) {
    when {
        menus.dismissTopSheet() -> Unit
        !isWideWindow && lyricsMode && showPlayer -> onExitLyrics()
        else -> onCollapsePlayer()
    }
}

/**
 * Tracks the settled height of the bottom dock (two frames without size change) so list bottom
 * padding does not jump frame-by-frame during dock fold/unfold or notice animations (audit H2).
 */
@Composable
internal fun rememberSettledDockInset(
    dockHeightNow: IntState,
    dockFolded: Boolean,
): Dp {
    var dockFullHeight by remember { mutableIntStateOf(0) }
    val dockFoldedNow = rememberUpdatedState(dockFolded)
    LaunchedEffect(dockHeightNow) {
        snapshotFlow { dockHeightNow.intValue to dockFoldedNow.value }
            .collectLatest { (height, folded) ->
                if (folded || height == 0) return@collectLatest
                if (dockFullHeight != 0) {
                    withFrameNanos { }
                    withFrameNanos { }
                }
                dockFullHeight = height
            }
    }
    return with(LocalDensity.current) { dockFullHeight.toDp() } + 16.dp
}

/**
 * Places [NoticePill] above player sheets when the player covers the screen, or tracking the
 * dock's live height in layout phase when the shell is visible.
 */
@Composable
internal fun BoxScope.ShellNoticeOverlay(
    notice: NoticeState,
    playerCovering: Boolean,
    dockHeightNow: IntState,
) {
    NoticePill(
        state = notice,
        modifier = if (playerCovering) {
            Modifier.align(Alignment.TopCenter)
                .padding(horizontal = Space.page)
                .windowInsetsPadding(WindowInsets.statusBars)
                // Below the player's 56dp top bar, clear of the playback controls.
                .padding(top = 64.dp)
        } else {
            Modifier.align(Alignment.BottomCenter)
                .padding(horizontal = Space.page)
                .windowInsetsPadding(WindowInsets.navigationBars)
                // Read while placing so the notice follows the dock without recomposing anything.
                .offset { IntOffset(0, -(dockHeightNow.intValue + 8.dp.roundToPx())) }
        },
    )
}

/**
 * Hosts the shell's four glass/overlay layers in strict z-order and BackHandler precedence:
 * 1. Pages inside [GlassHost] content (with menu/dialog/selection overlays provided to pages only)
 * 2. Top bar + floating dock / local selection bar
 * 3. Player + over-player sheets inside [GlassLayer] (player menus hoist to [playerMenuOverlay] in
 *    [GlassLayer] overlay so L1 player menus share real liquid glass, while sheets in [overPlayer]
 *    intentionally see no [LocalMenuOverlay] so L2 nested menus stay solid Popups)
 * 4. Shell menus ([MenuOverlayLayer]), centered dialogs ([DialogOverlayLayer]), and playlist dialogs
 */
@Composable
internal fun ShellOverlayLayout(
    transparencyEnabled: Boolean,
    nowPlaying: Color?,
    scrollChrome: ScrollChrome,
    swipe: SwipeSwitchState,
    menuOverlay: MenuOverlayState,
    dialogOverlay: DialogOverlayState,
    localSelectionOverlay: LocalSelectionBarHost,
    dockHeightNow: MutableIntState,
    dockHidden: Boolean,
    dockFolded: Boolean,
    localSelecting: Boolean,
    onLibraryTab: Boolean,
    interfaceWallpaperBar: Boolean,
    interfaceWallpaperFraming: Boolean,
    playerWallpaperBar: Boolean,
    playerWallpaperFraming: Boolean,
    playerActive: Boolean,
    playerProgress: PlayerProgress,
    miniPlayer: MiniPlayerUi,
    tab: ShellTab,
    badges: Set<ShellTab>,
    dockNotice: DockNoticeUi?,
    onSelectTab: (ShellTab) -> Unit,
    onMiniBounds: (Rect) -> Unit,
    onExpandPlayer: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onNoticeAction: () -> Unit,
    onPlayerBack: () -> Unit,
    onCancelPlayerWallpaperBar: () -> Unit,
    onCancelInterfaceWallpaperBar: () -> Unit,
    playerMenuOverlay: MenuOverlayState = remember { MenuOverlayState() },
    playerLayer: @Composable BoxScope.() -> Unit,
    overPlayer: @Composable BoxScope.() -> Unit,
    playlistDialogs: @Composable () -> Unit,
    pagesContent: @Composable BoxScope.() -> Unit,
) {
    val pages: @Composable BoxScope.() -> Unit = {
        CompositionLocalProvider(
            LocalNowPlayingAccent provides nowPlaying,
            LocalMenuOverlay provides menuOverlay,
            LocalDialogOverlay provides dialogOverlay,
            LocalSelectionBarOverlay provides localSelectionOverlay,
            LocalScrollChrome provides scrollChrome,
            LocalShimmerPaused provides playerProgress.covering,
        ) {
            Box(
                Modifier.fillMaxWidth().fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .nestedScroll(scrollChrome.connection)
                    .swipeSwitch(swipe),
            ) {
                Box(Modifier.fillMaxSize().swipeSwitchPage(swipe), content = pagesContent)
            }
        }
    }

    val chrome: @Composable BoxScope.() -> Unit = {
        val chromeHidden = playerProgress.covering
        val chromeSemantics = if (chromeHidden) Modifier.clearAndSetSemantics { } else Modifier
        ShellTopBar(
            scrollChrome,
            Modifier.align(Alignment.TopCenter).then(chromeSemantics).fadesWithPlayer(playerProgress),
        )
        CompositionLocalProvider(LocalNowPlayingAccent provides nowPlaying) {
            if (!dockHidden) Column(
                Modifier.align(Alignment.BottomCenter).readableWidth()
                    .padding(horizontal = Space.page)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .then(chromeSemantics)
                    .swipeSwitch(swipe, tabsOnly = true)
                    .onSizeChanged { dockHeightNow.intValue = it.height }
                    .fadesWithPlayer(playerProgress),
            ) {
                ShellDock(
                    mini = miniPlayer,
                    selected = tab,
                    onSelect = onSelectTab,
                    badges = badges,
                    onMiniBounds = onMiniBounds,
                    onExpand = onExpandPlayer,
                    onPlayPause = onPlayPause,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    notice = dockNotice,
                    onNoticeAction = onNoticeAction,
                    collapsed = dockFolded,
                    onExpandTabs = scrollChrome::expand,
                )
                Spacer(Modifier.height(8.dp))
            }
            val localSelectionBar = localSelectionOverlay.content
            if (localSelectionBar != null && localSelecting && onLibraryTab && !interfaceWallpaperBar) {
                CompositionLocalProvider(LocalMenuOverlay provides menuOverlay) {
                    Column(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .readableWidth()
                            .padding(horizontal = Space.page)
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .then(chromeSemantics)
                            .onSizeChanged { dockHeightNow.intValue = it.height }
                            .fadesWithPlayer(playerProgress),
                    ) {
                        Box(Modifier.fillMaxWidth(), content = localSelectionBar)
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    GlassHost(
        enabled = transparencyEnabled,
        overlay = {
            chrome()
            BackHandler(enabled = playerActive) { onPlayerBack() }
            BackHandler(enabled = playerActive && playerWallpaperBar && !playerWallpaperFraming) {
                onCancelPlayerWallpaperBar()
            }
            BackHandler(enabled = !playerActive && interfaceWallpaperBar && !interfaceWallpaperFraming) {
                onCancelInterfaceWallpaperBar()
            }
            GlassLayer(
                active = playerActive,
                overlay = {
                    overPlayer()
                    CompositionLocalProvider(LocalNowPlayingAccent provides nowPlaying) {
                        MenuOverlayLayer(playerMenuOverlay)
                    }
                },
                content = {
                    CompositionLocalProvider(LocalMenuOverlay provides playerMenuOverlay) {
                        playerLayer()
                    }
                },
            )
            MenuOverlayLayer(menuOverlay)
            DialogOverlayLayer(dialogOverlay)
            playlistDialogs()
        },
        content = pages,
    )
}
