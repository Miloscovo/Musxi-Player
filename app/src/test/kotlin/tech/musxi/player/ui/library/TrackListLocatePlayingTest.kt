package tech.musxi.player.ui.library

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.PlaylistKind
import tech.musxi.core.library.PlaylistSummary
import tech.musxi.core.library.SongSummary
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class TrackListLocatePlayingTest {
    @get:Rule val compose = createComposeRule()

    private val playlist = PlaylistSummary(MediaKey(Platform.NETEASE, "pl-1"), "测试长歌单", null, 40, PlaylistKind.CREATED)
    private val songs = (0 until 40).map { i ->
        SongSummary(
            key = MediaKey(Platform.NETEASE, "s-$i"),
            title = "Track $i",
            artists = listOf("Artist $i"),
            album = "Album",
            durationMs = 200_000L,
        )
    }
    private val playingSong = songs[25]

    @Test
    fun locateButtonAppearsOnScrollScrollsToPlayingAndAutoHides() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                TrackListContent(
                    state = TrackListUiState(playlist = playlist, items = songs, accountVerified = true),
                    dark = false,
                    onBack = {},
                    onPlayAll = {},
                    onSongClick = {},
                    onLoadMore = {},
                    onRetry = {},
                    nowPlayingId = playingSong.key.stableId,
                )
            }
        }
        compose.waitForIdle()

        // Initially at the top before any scroll: button is hidden even though #25 is off-screen.
        compose.onNodeWithContentDescription("定位当前播放").assertDoesNotExist()
        compose.onNodeWithText("Track 25").assertDoesNotExist()

        // Slight scroll reveals the floating locate button while #25 stays off-screen.
        compose.onNode(hasScrollAction()).performTouchInput {
            swipeUp(startY = centerY + 120f, endY = centerY - 120f, durationMillis = 200)
        }
        val locate = compose.onNodeWithContentDescription("定位当前播放").assertIsDisplayed()
        val bounds = locate.getUnclippedBoundsInRoot()
        assertTrue("Expected >=48dp width, got ${bounds.width}", bounds.width >= 48.dp)
        assertTrue("Expected >=48dp height, got ${bounds.height}", bounds.height >= 48.dp)

        // Clicking it jumps to Track 25 and hides the button.
        locate.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Track 25").assertIsDisplayed()
        compose.onNodeWithContentDescription("定位当前播放").assertDoesNotExist()

        // Scrolling away again brings the button back, and idle 3s auto-hides it.
        compose.onNode(hasScrollAction()).performTouchInput {
            swipeDown(startY = top + 100f, endY = bottom - 100f, durationMillis = 200)
        }
        compose.onNode(hasScrollAction()).performTouchInput {
            swipeDown(startY = top + 100f, endY = bottom - 100f, durationMillis = 200)
        }
        compose.onNodeWithContentDescription("定位当前播放").assertIsDisplayed()

        compose.mainClock.advanceTimeBy(3_200L)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("定位当前播放").assertDoesNotExist()
    }

    @Test
    fun locateButtonStopsTakingActionsAsSoonAsPlayingTrackLeavesTheList() {
        val nowPlaying = mutableStateOf(playingSong.key.stableId)
        compose.setContent {
            MusxiTheme {
                TrackListContent(
                    state = TrackListUiState(playlist = playlist, items = songs, accountVerified = true),
                    dark = false, onBack = {}, onPlayAll = {}, onSongClick = {}, onLoadMore = {}, onRetry = {},
                    nowPlayingId = nowPlaying.value,
                )
            }
        }
        val list = compose.onNode(hasScrollAction())
        list.performTouchInput { swipeUp(startY = centerY + 120f, endY = centerY - 120f, durationMillis = 200) }
        val button = compose.onNodeWithContentDescription("定位当前播放").getUnclippedBoundsInRoot()
        val listBounds = list.getUnclippedBoundsInRoot()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                nowPlaying.value = "netease:outside"
                Snapshot.sendApplyNotifications()
            }
            // Allow the parent and retained exit content to apply the state change without
            // finishing the exit animation.
            compose.mainClock.advanceTimeBy(80L)
            compose.onNodeWithContentDescription("定位当前播放").assertDoesNotExist()
            list.performTouchInput {
                click(Offset(
                    ((button.left + button.right) / 2 - listBounds.left).toPx(),
                    ((button.top + button.bottom) / 2 - listBounds.top).toPx(),
                ))
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.waitForIdle()
    }

    @Test
    fun locateButtonStaysHiddenDuringPlaylistSearch() {
        compose.setContent {
            MusxiTheme(accent = Accent.MIST, mode = ThemeMode.LIGHT) {
                TrackListContent(
                    state = TrackListUiState(playlist = playlist, items = songs, accountVerified = true),
                    dark = false,
                    onBack = {},
                    onPlayAll = {},
                    onSongClick = {},
                    onLoadMore = {},
                    onRetry = {},
                    nowPlayingId = playingSong.key.stableId,
                    search = PlaylistSearchUi(
                        open = true,
                        query = "Track",
                        answered = "Track",
                        results = songs.take(20),
                        searched = 40,
                        total = 40,
                        complete = true,
                    ),
                    onSearch = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performTouchInput {
            swipeUp(startY = centerY + 120f, endY = centerY - 120f, durationMillis = 200)
        }
        compose.onNodeWithContentDescription("定位当前播放").assertDoesNotExist()
    }
}
