package tech.musxi.player.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.design.libraryLoaded
import tech.musxi.player.ui.design.meSampleUi
import tech.musxi.player.ui.design.resultsState
import tech.musxi.player.ui.design.sampleMiniPlaying
import tech.musxi.player.ui.design.trackListSample
import tech.musxi.player.ui.library.LibraryContent
import tech.musxi.player.ui.library.TrackListContent
import tech.musxi.player.ui.me.MeActions
import tech.musxi.player.ui.me.MeScreen
import tech.musxi.player.ui.search.SearchScreen
import tech.musxi.player.ui.shell.ShellDock
import tech.musxi.player.ui.shell.ShellTab
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.ThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w800dp-h480dp-land-xhdpi", application = DesignTestApplication::class)
class WideWindowLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun assertReadableCentered(maxExpected: Dp = MaxReadableWidth) {
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val box = compose.onNodeWithTag("readable-content").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Expected width <= $maxExpected, got ${box.width}", box.width <= maxExpected + 0.5.dp)
        val leftGap = box.left
        val rightGap = root.width - box.right
        assertTrue(
            "Expected horizontally centred column (left=$leftGap, right=$rightGap)",
            abs(leftGap.value - rightGap.value) <= 1f,
        )
    }

    @Test fun libraryCapsAt600DpOnWideWindow() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                LibraryContent(state = libraryLoaded(), onSelectFilter = {})
            }
        }
        compose.waitForIdle()
        assertReadableCentered()
    }

    @Test fun trackListCapsAt600DpOnWideWindow() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                TrackListContent(
                    state = trackListSample(),
                    dark = false,
                    onBack = {},
                    onPlayAll = {},
                    onSongClick = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }
        compose.waitForIdle()
        assertReadableCentered()
    }

    @Test fun searchCapsAt600DpOnWideWindow() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                SearchScreen(
                    state = resultsState(),
                    onKeywordsChange = {},
                    onPlatformSelect = {},
                    onSearch = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }
        compose.waitForIdle()
        assertReadableCentered()
    }

    @Test fun meCapsAt600DpOnWideWindow() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.DARK) {
                MeScreen(ui = meSampleUi(Accent.MIST), actions = MeActions())
            }
        }
        compose.waitForIdle()
        assertReadableCentered()
    }

    @Test fun shellDockCapsAt600DpWhenUsingReadableWidth() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.BottomCenter).readableWidth().padding(horizontal = Space.page)) {
                        ShellDock(mini = sampleMiniPlaying(), selected = ShellTab.LIBRARY, onSelect = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val tabBounds = compose.onNodeWithText("曲库").getUnclippedBoundsInRoot()
        assertTrue("Expected dock tab inside centred 600dp region", tabBounds.left >= (root.width - MaxReadableWidth) / 2f - 1.dp)
        assertTrue("Expected dock tab inside centred 600dp region", tabBounds.right <= root.width - (root.width - MaxReadableWidth) / 2f + 1.dp)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    fun portraitPhoneRemainsFull360DpWidth() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                LibraryContent(state = libraryLoaded(), onSelectFilter = {})
            }
        }
        compose.waitForIdle()
        val box = compose.onNodeWithTag("readable-content").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Expected full 360dp width on portrait phone, got ${box.width}", box.width >= 359.dp && box.width <= 360.5.dp)
    }
}
