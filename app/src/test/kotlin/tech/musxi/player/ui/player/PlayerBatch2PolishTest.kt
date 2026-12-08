package tech.musxi.player.ui.player

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class PlayerBatch2PolishTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun fadesWithPlayerUnplacesHiddenChromeWhileKeepingMeasuredSizeStable() {
        lateinit var progress: PlayerProgress
        var measuredHeight by mutableIntStateOf(0)
        var clicks = 0

        compose.setContent {
            val scope = rememberCoroutineScope()
            progress = remember { PlayerProgress(0f, scope) }
            MusxiTheme {
                Box(
                    Modifier
                        .onSizeChanged { measuredHeight = it.height }
                        .fadesWithPlayer(progress),
                ) {
                    Box(
                        Modifier
                            .size(120.dp, 64.dp)
                            .testTag("chrome-target")
                            .clickable { clicks++ },
                    )
                }
            }
        }
        compose.waitForIdle()
        val heightAtRest = measuredHeight
        assertTrue("Expected positive dock height at rest, got $heightAtRest", heightAtRest > 0)
        compose.onNodeWithTag("chrome-target").performClick()
        assertEquals(1, clicks)

        // Expand player fully open: hidden chrome is unplaced (not displayed) while measured size stays steady.
        compose.runOnIdle { progress.expand() }
        compose.waitForIdle()
        assertEquals("Measured height must not collapse to 0 when unplaced", heightAtRest, measuredHeight)
        compose.onNodeWithTag("chrome-target").assertIsNotDisplayed()

        // Collapse back: chrome is placed again and accepts clicks.
        compose.runOnIdle { progress.collapse() }
        compose.waitForIdle()
        compose.onNodeWithTag("chrome-target").assertIsDisplayed().performClick()
        assertEquals(2, clicks)
    }

    @Test
    fun keepScreenOnActivatesOnlyWhenSettledOpenOnPlayingLyrics() {
        lateinit var progress: PlayerProgress
        var lyricsShown by mutableStateOf(false)
        var wideTwoPane by mutableStateOf(false)
        var playing by mutableStateOf(true)
        var hostView: View? = null

        compose.setContent {
            val scope = rememberCoroutineScope()
            progress = remember { PlayerProgress(0f, scope) }
            hostView = LocalView.current
            MusxiTheme {
                PlayerSurface(
                    progress = progress,
                    mini = MiniPlayerUi(visible = true, title = "晴天", subtitle = "周杰伦", playing = playing),
                    ui = PlayerUi(title = "晴天", artist = "周杰伦", playing = playing),
                    dark = false,
                    miniRect = null,
                    nowPlaying = null,
                    previous = null,
                    next = null,
                    coverShown = !lyricsShown || wideTwoPane,
                    lyricsShown = lyricsShown,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                ) { }
            }
        }
        compose.waitForIdle()
        val view = requireNotNull(hostView)
        assertFalse("Collapsed player must not keep screen on", view.keepScreenOn)

        compose.runOnIdle { progress.expand() }
        compose.waitForIdle()
        assertFalse("Cover view must not keep screen on", view.keepScreenOn)

        compose.runOnIdle { lyricsShown = true }
        compose.waitForIdle()
        assertTrue("Settled full-screen playing lyrics should keep screen on", view.keepScreenOn)

        compose.runOnIdle { wideTwoPane = true }
        compose.waitForIdle()
        assertTrue("An interactive cover on a wide lyrics page must not release keepScreenOn", view.keepScreenOn)

        compose.runOnIdle { playing = false }
        compose.waitForIdle()
        assertFalse("Paused lyrics must release keepScreenOn", view.keepScreenOn)

        compose.runOnIdle { playing = true }
        compose.runOnIdle { progress.collapse() }
        compose.waitForIdle()
        assertFalse("Closing the player must release keepScreenOn", view.keepScreenOn)

        // Verify pause cover scale token is restrained (> 0.90 and < 1.0).
        assertTrue(Motion.Scale.PausedCover in 0.90f..0.98f)
    }
}
