package tech.musxi.player.ui.shell

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.DialogOverlayState
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.components.MenuOverlayState
import tech.musxi.player.ui.components.MusxiConfirmDialog
import tech.musxi.player.ui.components.MusxiDialog
import tech.musxi.player.ui.components.MusxiDialogButton
import tech.musxi.player.ui.components.MusxiSheet
import tech.musxi.player.ui.localaudio.LocalSelectionBarHost
import tech.musxi.player.ui.player.MiniPlayerUi
import tech.musxi.player.ui.player.PlayerMenusState
import tech.musxi.player.ui.player.rememberPlayerProgress
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class ShellChromeTest {
    @get:Rule val compose = createComposeRule()

    private var backDispatcher: OnBackPressedDispatcher? = null

    private fun pressBack() {
        compose.runOnUiThread { backDispatcher!!.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun backKeyPriorityChainAndWideLyricsBehaviorFollowShellContract() {
        var playlistDialogOpen by mutableStateOf(false)
        var pageDialogOpen by mutableStateOf(true)
        var pageMenuOpen by mutableStateOf(true)
        var sheetOverPlayerOpen by mutableStateOf(true)
        var playerWallpaperBar by mutableStateOf(true)
        var interfaceWallpaperBar by mutableStateOf(true)
        var isWideWindow by mutableStateOf(false)
        var lyricsMode by mutableStateOf(true)
        var playerExpanded by mutableStateOf(true)
        var tabBackCount = 0

        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MusxiTheme {
                val menus = remember { PlayerMenusState() }
                val progress = rememberPlayerProgress(
                    expanded = playerExpanded,
                    onExpandedChange = { playerExpanded = it },
                )
                val scrollChrome = remember { ScrollChrome() }
                val swipe = rememberSwipeSwitchState()
                val menuOverlay = remember { MenuOverlayState() }
                val dialogOverlay = remember { DialogOverlayState() }
                val selectionHost = remember { LocalSelectionBarHost() }
                val dockHeightNow = remember { mutableIntStateOf(0) }

                ShellOverlayLayout(
                    transparencyEnabled = false,
                    nowPlaying = null,
                    scrollChrome = scrollChrome,
                    swipe = swipe,
                    menuOverlay = menuOverlay,
                    dialogOverlay = dialogOverlay,
                    localSelectionOverlay = selectionHost,
                    dockHeightNow = dockHeightNow,
                    dockHidden = false,
                    dockFolded = false,
                    localSelecting = false,
                    onLibraryTab = true,
                    interfaceWallpaperBar = interfaceWallpaperBar,
                    interfaceWallpaperFraming = false,
                    playerWallpaperBar = playerWallpaperBar,
                    playerWallpaperFraming = false,
                    playerActive = playerExpanded || progress.busy,
                    playerProgress = progress,
                    miniPlayer = MiniPlayerUi(visible = true, title = "晴天"),
                    tab = ShellTab.LIBRARY,
                    badges = emptySet(),
                    dockNotice = null,
                    onSelectTab = {},
                    onMiniBounds = {},
                    onExpandPlayer = { playerExpanded = true },
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onNoticeAction = {},
                    onPlayerBack = {
                        handlePlayerBack(
                            menus = menus,
                            isWideWindow = isWideWindow,
                            lyricsMode = lyricsMode,
                            showPlayer = playerExpanded,
                            onExitLyrics = { lyricsMode = false },
                            onCollapsePlayer = { progress.collapse() },
                        )
                    },
                    onCancelPlayerWallpaperBar = { playerWallpaperBar = false },
                    onCancelInterfaceWallpaperBar = { interfaceWallpaperBar = false },
                    playerLayer = {
                        if (playerExpanded) Text("PlayerLayer")
                    },
                    overPlayer = {
                        MusxiSheet(
                            visible = sheetOverPlayerOpen,
                            onDismiss = { sheetOverPlayerOpen = false },
                        ) {
                            Text("OverPlayerSheet")
                        }
                    },
                    playlistDialogs = {
                        MusxiConfirmDialog(
                            visible = playlistDialogOpen,
                            title = "PlaylistDialog",
                            body = "body",
                            confirmLabel = "确认",
                            onDismiss = { playlistDialogOpen = false },
                            onConfirm = {},
                        )
                    },
                ) {
                    BackHandler(enabled = !(playerExpanded || progress.busy)) {
                        tabBackCount++
                    }
                    Box(Modifier.fillMaxSize()) {
                        Text("PageContent")
                        AnchoredMenu(
                            expanded = pageMenuOpen,
                            onDismiss = { pageMenuOpen = false },
                        ) {
                            MenuItem("PageMenuItem", onClick = {})
                        }
                        MusxiDialog(
                            visible = pageDialogOpen,
                            onDismiss = { pageDialogOpen = false },
                            title = "PageDialog",
                        ) {
                            MusxiDialogButton("确定", onClick = { pageDialogOpen = false })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // Open PlaylistDialog after page/menu/sheet overlays are mounted to mirror real user flow.
        playlistDialogOpen = true
        compose.waitForIdle()

        // 1. PlaylistDialog (composed last in overlay) wins over everything else.
        compose.onNodeWithText("PlaylistDialog").assertIsDisplayed()
        pressBack()
        assertFalse(playlistDialogOpen)

        // 2. DialogOverlayLayer wins over MenuOverlayLayer and overPlayer sheet.
        compose.onNodeWithText("PageDialog").assertIsDisplayed()
        pressBack()
        assertFalse(pageDialogOpen)

        // 3. MenuOverlayLayer wins over overPlayer sheet and player BackHandlers.
        compose.onNodeWithText("PageMenuItem").assertIsDisplayed()
        pressBack()
        assertFalse(pageMenuOpen)

        // 4. Sheet inside overPlayer GlassLayer wins over player BackHandlers.
        compose.onNodeWithText("OverPlayerSheet").assertIsDisplayed()
        pressBack()
        assertFalse(sheetOverPlayerOpen)

        // 5. Player wallpaper preview bar wins over player lyrics/collapse.
        assertTrue(playerWallpaperBar)
        pressBack()
        assertFalse(playerWallpaperBar)

        // 6. Narrow-screen lyrics mode closes before collapsing the player.
        assertTrue(lyricsMode)
        assertTrue(playerExpanded)
        pressBack()
        assertFalse(lyricsMode)
        assertTrue(playerExpanded)

        // 7. Full player collapses next.
        pressBack()
        assertFalse(playerExpanded)

        // 8. Interface wallpaper preview bar cancels before reaching tab navigation.
        assertTrue(interfaceWallpaperBar)
        pressBack()
        assertFalse(interfaceWallpaperBar)
        assertEquals(0, tabBackCount)

        // 9. Underlying tab stack receives Back once all overlays are cleared.
        pressBack()
        assertEquals(1, tabBackCount)

        // Wide window: Back collapses the player directly without clearing lyricsMode.
        playerExpanded = true
        isWideWindow = true
        lyricsMode = true
        compose.waitForIdle()
        pressBack()
        assertFalse(playerExpanded)
        assertTrue(lyricsMode)
    }

    @Test
    fun zOrderPlacesMenuAndDialogAbovePlayerAndSwallowsUnderlyingClicks() {
        var pageClicks = 0
        var playerClicks = 0
        var menuOpen by mutableStateOf(true)
        var dialogOpen by mutableStateOf(true)

        compose.setContent {
            MusxiTheme {
                val scrollChrome = remember { ScrollChrome() }
                val swipe = rememberSwipeSwitchState()
                val menuOverlay = remember { MenuOverlayState() }
                val dialogOverlay = remember { DialogOverlayState() }
                val selectionHost = remember { LocalSelectionBarHost() }
                val dockHeightNow = remember { mutableIntStateOf(0) }
                val progress = rememberPlayerProgress(expanded = true, onExpandedChange = {})

                ShellOverlayLayout(
                    transparencyEnabled = false,
                    nowPlaying = null,
                    scrollChrome = scrollChrome,
                    swipe = swipe,
                    menuOverlay = menuOverlay,
                    dialogOverlay = dialogOverlay,
                    localSelectionOverlay = selectionHost,
                    dockHeightNow = dockHeightNow,
                    dockHidden = false,
                    dockFolded = false,
                    localSelecting = false,
                    onLibraryTab = true,
                    interfaceWallpaperBar = false,
                    interfaceWallpaperFraming = false,
                    playerWallpaperBar = false,
                    playerWallpaperFraming = false,
                    playerActive = true,
                    playerProgress = progress,
                    miniPlayer = MiniPlayerUi(visible = true, title = "晴天"),
                    tab = ShellTab.LIBRARY,
                    badges = emptySet(),
                    dockNotice = null,
                    onSelectTab = {},
                    onMiniBounds = {},
                    onExpandPlayer = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onNoticeAction = {},
                    onPlayerBack = {},
                    onCancelPlayerWallpaperBar = {},
                    onCancelInterfaceWallpaperBar = {},
                    playerLayer = {
                        Box(Modifier.fillMaxSize().clickable { playerClicks++ }) {
                            Text("PlayerBody")
                        }
                    },
                    overPlayer = {},
                    playlistDialogs = {},
                ) {
                    Box(Modifier.fillMaxSize().clickable { pageClicks++ }) {
                        AnchoredMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                            MenuItem("MenuEntry", onClick = {})
                        }
                        MusxiDialog(
                            visible = dialogOpen,
                            onDismiss = { dialogOpen = false },
                            title = "OverlayDialog",
                        ) {
                            MusxiDialogButton("关闭", onClick = { dialogOpen = false })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Tap outside the centered dialog card hits the dialog scrim, not the player or page beneath.
        compose.onNodeWithText("OverlayDialog").assertIsDisplayed()
        compose.onNodeWithText("PlayerBody").performTouchInput { click(Offset(10f, 10f)) }
        compose.waitForIdle()
        assertFalse(dialogOpen)
        assertEquals(0, playerClicks)
        assertEquals(0, pageClicks)

        // Menu remains above player and dismisses on scrim tap without clicking player/page.
        compose.onNodeWithText("MenuEntry").assertIsDisplayed()
        compose.onNodeWithText("PlayerBody").performTouchInput { click(Offset(10f, 10f)) }
        compose.waitForIdle()
        assertFalse(menuOpen)
        assertEquals(0, playerClicks)
        assertEquals(0, pageClicks)

        // Now player sits on top of page and captures taps without leaking to page.
        compose.onNodeWithText("PlayerBody").performClick()
        compose.waitForIdle()
        assertEquals(1, playerClicks)
        assertEquals(0, pageClicks)
    }

    @Test
    fun playerAnchoredMenuHoistsIntoPlayerGlassOverlayAndBeatsPlayerBack() {
        var playerMenuOpen by mutableStateOf(true)
        var sheetOverPlayerOpen by mutableStateOf(true)
        var sheetMenuOpen by mutableStateOf(false)
        var playerExpanded by mutableStateOf(true)
        var playerClicks = 0
        var pageClicks = 0
        lateinit var playerMenuOverlay: MenuOverlayState
        lateinit var pageMenuOverlay: MenuOverlayState

        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MusxiTheme {
                val menus = remember { PlayerMenusState() }
                val progress = rememberPlayerProgress(
                    expanded = playerExpanded,
                    onExpandedChange = { playerExpanded = it },
                )
                val scrollChrome = remember { ScrollChrome() }
                val swipe = rememberSwipeSwitchState()
                pageMenuOverlay = remember { MenuOverlayState() }
                playerMenuOverlay = remember { MenuOverlayState() }
                val dialogOverlay = remember { DialogOverlayState() }
                val selectionHost = remember { LocalSelectionBarHost() }
                val dockHeightNow = remember { mutableIntStateOf(0) }

                ShellOverlayLayout(
                    transparencyEnabled = true,
                    nowPlaying = null,
                    scrollChrome = scrollChrome,
                    swipe = swipe,
                    menuOverlay = pageMenuOverlay,
                    playerMenuOverlay = playerMenuOverlay,
                    dialogOverlay = dialogOverlay,
                    localSelectionOverlay = selectionHost,
                    dockHeightNow = dockHeightNow,
                    dockHidden = false,
                    dockFolded = false,
                    localSelecting = false,
                    onLibraryTab = true,
                    interfaceWallpaperBar = false,
                    interfaceWallpaperFraming = false,
                    playerWallpaperBar = false,
                    playerWallpaperFraming = false,
                    playerActive = playerExpanded || progress.busy,
                    playerProgress = progress,
                    miniPlayer = MiniPlayerUi(visible = true, title = "晴天"),
                    tab = ShellTab.LIBRARY,
                    badges = emptySet(),
                    dockNotice = null,
                    onSelectTab = {},
                    onMiniBounds = {},
                    onExpandPlayer = { playerExpanded = true },
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    onNoticeAction = {},
                    onPlayerBack = {
                        handlePlayerBack(
                            menus = menus,
                            isWideWindow = false,
                            lyricsMode = false,
                            showPlayer = playerExpanded,
                            onExitLyrics = {},
                            onCollapsePlayer = { progress.collapse() },
                        )
                    },
                    onCancelPlayerWallpaperBar = {},
                    onCancelInterfaceWallpaperBar = {},
                    playerLayer = {
                        if (playerExpanded) {
                            Box(Modifier.fillMaxSize().clickable { playerClicks++ }) {
                                Text("PlayerBody")
                                Box(Modifier.size(48.dp)) {
                                    AnchoredMenu(
                                        expanded = playerMenuOpen,
                                        onDismiss = { playerMenuOpen = false },
                                    ) {
                                        MenuItem("PlayerMenuItem", onClick = {})
                                    }
                                }
                            }
                        }
                    },
                    overPlayer = {
                        MusxiSheet(
                            visible = sheetOverPlayerOpen,
                            onDismiss = { sheetOverPlayerOpen = false },
                        ) {
                            Column {
                                Text("OverPlayerSheet")
                                Box(Modifier.size(48.dp)) {
                                    AnchoredMenu(
                                        expanded = sheetMenuOpen,
                                        onDismiss = { sheetMenuOpen = false },
                                    ) {
                                        MenuItem("SheetMenuItem", onClick = {})
                                    }
                                }
                            }
                        }
                    },
                    playlistDialogs = {},
                ) {
                    Box(Modifier.fillMaxSize().clickable { pageClicks++ }) {
                        Text("PageContent")
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. L1 menu inside playerLayer hoists into playerMenuOverlay (glass), beating overPlayer sheet & Back.
        assertTrue(playerMenuOverlay.open)
        assertFalse(pageMenuOverlay.open)
        compose.onNodeWithText("PlayerMenuItem").assertIsDisplayed()
        pressBack()
        assertFalse(playerMenuOpen)
        assertTrue(sheetOverPlayerOpen)
        assertTrue(playerExpanded)
        assertEquals(0, playerClicks)
        assertEquals(0, pageClicks)

        // 2. Menu inside overPlayer Sheet stays an L2 Popup (does not enter playerMenuOverlay or pageMenuOverlay).
        sheetMenuOpen = true
        compose.waitForIdle()
        compose.onNodeWithText("SheetMenuItem").assertIsDisplayed()
        assertFalse(playerMenuOverlay.open)
        assertFalse(pageMenuOverlay.open)
        sheetMenuOpen = false
        compose.waitForIdle()

        // 3. Remaining Back presses peel the sheet then collapse the player.
        pressBack()
        assertFalse(sheetOverPlayerOpen)
        pressBack()
        assertFalse(playerExpanded)
    }
}
