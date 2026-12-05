package tech.musxi.player.ui.lockscreen

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.settings.LockScreenLyricsLayout
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.design.lyricsTimed
import tech.musxi.player.ui.player.playerPalette
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LockScreenPageLayoutTest {
    @get:Rule val compose = createComposeRule()

    private fun sampleUi() = LockScreenUi(
        time = "21:47",
        date = "12月3日 星期四",
        title = "晴天",
        subtitle = "周杰伦",
        coverSeed = "sunny-day",
        coverUrl = null,
        playing = true,
        buffering = false,
        hasPrevious = true,
        hasNext = true,
        durationMs = 269_000L,
        lyrics = lyricsTimed(),
    )

    @Test fun topHeaderStagePlacesSongAboveLyricsAndGivesTallerLyricsViewport() {
        var layout by mutableStateOf(LockScreenLyricsLayout.IMMERSIVE_MULTILINE)
        val ui = sampleUi()
        val palette = playerPalette(seed = ui.coverSeed, dark = true)

        compose.setContent {
            MusxiTheme {
                LockScreenPage(
                    ui = ui,
                    palette = palette,
                    actions = LockScreenActions(),
                    layout = layout,
                    dark = true,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(LockScreenCompactHeaderTag).assertDoesNotExist()
        compose.onNodeWithTag(LockScreenSongLineTag).assertIsDisplayed()
        val immersiveBody = compose.onNodeWithTag(LockScreenBodyTag).getUnclippedBoundsInRoot()
        val immersiveTitle = compose.onNodeWithText(ui.title).getUnclippedBoundsInRoot()
        assertTrue(
            "expected song title below lyrics container in IMMERSIVE_MULTILINE, " +
                "title.top=${immersiveTitle.top} body.bottom=${immersiveBody.bottom}",
            immersiveTitle.top >= immersiveBody.bottom,
        )

        layout = LockScreenLyricsLayout.TOP_HEADER_STAGE
        compose.waitForIdle()

        compose.onNodeWithTag(LockScreenSongLineTag).assertDoesNotExist()
        compose.onNodeWithTag(LockScreenCompactHeaderTag).assertIsDisplayed()
        val stageClock = compose.onNodeWithTag(LockScreenClockTag).getUnclippedBoundsInRoot()
        val stageHeader = compose.onNodeWithTag(LockScreenCompactHeaderTag).getUnclippedBoundsInRoot()
        val stageBody = compose.onNodeWithTag(LockScreenBodyTag).getUnclippedBoundsInRoot()
        val stageTitle = compose.onNodeWithText(ui.title).getUnclippedBoundsInRoot()
        assertTrue(
            "expected compact song header below clock, header.top=${stageHeader.top} clock.bottom=${stageClock.bottom}",
            stageHeader.top >= stageClock.bottom,
        )
        assertTrue(
            "expected song title above lyrics container in TOP_HEADER_STAGE, " +
                "title.bottom=${stageTitle.bottom} body.top=${stageBody.top}",
            stageTitle.bottom <= stageBody.top,
        )
        assertTrue(
            "expected TOP_HEADER_STAGE lyrics container (${stageBody.height}) to be taller than " +
                "IMMERSIVE_MULTILINE (${immersiveBody.height})",
            stageBody.height > immersiveBody.height,
        )
    }

    @Test fun tappingUnlockHandleTriggersSoftExitAndInvokesOnUnlockOnce() {
        var unlocks = 0
        val ui = sampleUi()
        val palette = playerPalette(seed = ui.coverSeed, dark = true)

        compose.setContent {
            MusxiTheme {
                LockScreenPage(
                    ui = ui,
                    palette = palette,
                    actions = LockScreenActions(onUnlock = { unlocks++ }),
                    dark = true,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("关闭锁屏歌词，返回系统锁屏").performClick()
        compose.onNodeWithTag(LockScreenUnlockHandleTag).performClick()
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        assertEquals(1, unlocks)
    }

    @Test fun systemBackTriggersSoftExitAndInvokesOnUnlock() {
        var unlocks = 0
        var dispatcher: OnBackPressedDispatcher? = null
        val ui = sampleUi()
        val palette = playerPalette(seed = ui.coverSeed, dark = true)

        compose.setContent {
            dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MusxiTheme {
                LockScreenPage(
                    ui = ui,
                    palette = palette,
                    actions = LockScreenActions(onUnlock = { unlocks++ }),
                    dark = true,
                )
            }
        }
        compose.waitForIdle()

        compose.runOnUiThread {
            dispatcher?.onBackPressed()
        }
        compose.mainClock.advanceTimeBy(400L)
        compose.waitForIdle()

        assertEquals(1, unlocks)
    }
}
