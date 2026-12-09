package tech.musxi.player.ui

import android.content.ComponentName
import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricsState
import tech.musxi.core.lyrics.LyricsStatus
import tech.musxi.playback.MusxiPlaybackService
import tech.musxi.playback.PlaybackState
import tech.musxi.player.MusxiApplication
import tech.musxi.player.ui.components.SheetTag
import tech.musxi.player.ui.player.PlayerCoverTag
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

/**
 * Integration regression guard for [MainShell] (audit H1, back-key priority chain, and overlay
 * placement) before and after decomposition.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = MainShellTest.TestApplication::class)
class MainShellTest {
    @get:Rule val compose = createComposeRule()

    private val app: MusxiApplication get() = RuntimeEnvironment.getApplication() as MusxiApplication
    private val main get() = shadowOf(Looper.getMainLooper())
    private var backDispatcher: OnBackPressedDispatcher? = null
    private var shellCompositions = 0

    class TestApplication : MusxiApplication() {
        override fun onCreate() {
            shadowOf(this).declareComponentUnbindable(ComponentName(this, MusxiPlaybackService::class.java))
            super.onCreate()
        }
    }

    @Before
    fun setUp() {
        shellCompositions = 0
        main.idleFor(Duration.ofSeconds(35))
        playbackMutable().value = PlaybackState(
            connected = true,
            playing = true,
            playWhenReady = true,
            mediaId = "netease:100",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            durationMs = 269_000L,
            queuePlatform = Platform.NETEASE,
            sourcePlatform = Platform.NETEASE,
            sourceKey = MediaKey(Platform.NETEASE, "100"),
            hasNext = true,
            hasPrevious = true,
        )
        main.idle()
    }

    @After
    fun tearDown() {
        app.lockScreenLyrics.close()
    }

    @Suppress("UNCHECKED_CAST")
    private fun playbackMutable(): MutableStateFlow<PlaybackState> =
        ReflectionHelpers.getField(app.playback, "mutable")

    @Suppress("UNCHECKED_CAST")
    private fun lyricsMutable(): MutableStateFlow<LyricsState> =
        ReflectionHelpers.getField(app.lyrics, "mutable")

    private fun mountShell(dark: Boolean = false) {
        compose.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            MusxiTheme(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                MainShell(app = app, dark = dark, onCompose = { shellCompositions++ })
            }
        }
        compose.waitForIdle()
    }

    private fun seedTimedLyrics(activeIndex: Int = 0) {
        lyricsMutable().value = LyricsState(
            sourceKey = MediaKey(Platform.NETEASE, "100"),
            queueKey = MediaKey(Platform.NETEASE, "100"),
            status = LyricsStatus.TIMED,
            lines = listOf(
                LyricLine(0L, "故事的小黄花"),
                LyricLine(5_000L, "从出生那年就飘着"),
                LyricLine(10_000L, "童年的荡秋千"),
            ),
            activeIndex = activeIndex,
        )
        compose.waitForIdle()
    }

    private fun pressBack() {
        compose.runOnUiThread { backDispatcher!!.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    fun backKeyPeelsOneLayerAtATimeInPriorityOrder() {
        mountShell()
        seedTimedLyrics(activeIndex = 0)

        // Navigate into 我的 -> 歌词与锁屏 -> 锁屏歌词 so the underlying tab stack has depth 3.
        compose.onNodeWithText("我的").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("歌词与锁屏").performClick()
        compose.waitForIdle()
        // Scroll the bottom footer into view first so "锁屏歌词" clears the floating ShellDock.
        compose.onNodeWithText("锁屏歌词与状态栏歌词相互独立", substring = true).performScrollTo()
        compose.waitForIdle()
        compose.onNodeWithText("锁屏歌词").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("显示方式").assertIsDisplayed()

        // Expand full player from the mini player row, enter lyrics mode, and open the queue sheet.
        compose.onNodeWithText("晴天").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(PlayerCoverTag).assertIsDisplayed()

        compose.onNodeWithContentDescription("歌词").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("故事的小黄花").assertIsDisplayed()

        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SheetTag).assertIsDisplayed()

        // 1st Back: closes only the Queue sheet, keeping lyrics mode and full player open.
        pressBack()
        compose.onNodeWithTag(SheetTag).assertDoesNotExist()
        compose.onNodeWithText("故事的小黄花").assertIsDisplayed()

        // 2nd Back: exits lyrics mode back to the full player cover without collapsing the player.
        pressBack()
        compose.onNodeWithTag(PlayerCoverTag).assertIsDisplayed()
        compose.onNodeWithText("故事的小黄花").assertDoesNotExist()

        // 3rd Back: collapses the full player back to the 我的 -> 歌词与锁屏 -> 锁屏歌词 sub-page.
        pressBack()
        compose.onNodeWithText("显示方式").assertIsDisplayed()
        compose.onNodeWithTag(PlayerCoverTag).assertDoesNotExist()

        // 4th Back: pops 锁屏歌词 back to 歌词与锁屏.
        pressBack()
        compose.onNodeWithText("显示方式").assertDoesNotExist()
        compose.onNodeWithText("显示与排版").assertIsDisplayed()

        // 5th Back: pops 歌词与锁屏 back to 我的 root.
        pressBack()
        compose.onNodeWithText("显示与排版").assertDoesNotExist()
        compose.onNodeWithText("外观与壁纸").assertIsDisplayed()
    }

    @Test
    fun dialogTakesBackBeforeUnderlyingPageStack() {
        mountShell()

        compose.onNodeWithText("本地音频").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("新建文件夹").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("输入名称").assertIsDisplayed()

        pressBack()
        compose.onNodeWithText("输入名称").assertDoesNotExist()
        compose.onNodeWithText("暂无本地音频").assertIsDisplayed()
    }

    @Test
    fun noticePillRemainsVisibleAbovePlayerSheetsAndSwitchesPlacement() {
        mountShell()

        // Open full player and trigger a notice via sleep timer while service is unbound in Robolectric.
        compose.onNodeWithText("晴天").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("更多").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("定时停止").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("播完当前歌曲后停止").performClick()
        compose.waitForIdle()

        // PlaybackService is unbound in Robolectric, so stopAfterCurrentTrack fails and shows NoticePill.
        val noticeNode = compose.onNodeWithText("当前没有可以播完的歌曲，请开始播放后再试")
        noticeNode.assertIsDisplayed()
        val playerNoticeTop = noticeNode.getUnclippedBoundsInRoot().top.value

        // Open Queue sheet while notice is visible: notice stays displayed above the sheet at TopCenter.
        compose.onNodeWithContentDescription("播放队列").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SheetTag).assertIsDisplayed()
        noticeNode.assertIsDisplayed()
        assertTrue(
            "Player notice should stay near top above the queue sheet (top=$playerNoticeTop dp)",
            playerNoticeTop < 160f,
        )

        // Collapse sheet and player, then trigger a dock-level notice while collapsed.
        pressBack()
        pressBack()
        compose.onAllNodesWithText("当前没有可以播完的歌曲，请开始播放后再试").fetchSemanticsNodes()
            .takeIf { it.isNotEmpty() }?.let {
                noticeNode.performClick()
                compose.waitForIdle()
            }
        compose.onNodeWithText("我的").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("本地音频与存储").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("为已导入音频补取封面").performClick()
        compose.waitForIdle()
        val bottomNotice = compose.onNodeWithText("已导入的本地音频均已有封面")
        bottomNotice.assertIsDisplayed()
        val dockNoticeTop = bottomNotice.getUnclippedBoundsInRoot().top.value
        assertTrue(
            "Collapsed shell notice should sit near the bottom dock (top=$dockNoticeTop dp)",
            dockNoticeTop > 500f,
        )
    }

    @Test
    fun lyricsActiveLineSwitchDoesNotRecomposeMainShell() {
        mountShell()
        seedTimedLyrics(activeIndex = 0)
        val compositionsWhileCollapsed = shellCompositions

        // H1 guard #1: while player is collapsed, active line and word updates do not recompose MainShell.
        lyricsMutable().value = lyricsMutable().value.copy(
            activeIndex = 1,
            activeWordIndex = 2,
            activeWordProgress = 0.4f,
        )
        compose.waitForIdle()
        assertEquals(
            "MainShell must not recompose when lyrics activeIndex changes while collapsed",
            compositionsWhileCollapsed,
            shellCompositions,
        )

        lyricsMutable().value = lyricsMutable().value.copy(
            activeIndex = 2,
            activeWordIndex = 1,
            activeWordProgress = 0.8f,
        )
        compose.waitForIdle()
        assertEquals(
            "MainShell must not recompose on subsequent lyrics activeIndex ticks while collapsed",
            compositionsWhileCollapsed,
            shellCompositions,
        )

        // Open full player and switch into lyrics mode.
        compose.onNodeWithText("晴天").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("歌词").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("故事的小黄花").assertIsDisplayed()

        // Settle initial lyrics layout before recording baseline composition count.
        val compositionsInLyricsMode = shellCompositions

        // H1 guard #2: while full player is open in lyrics mode, advancing activeIndex & word sweep
        // must still NOT recompose MainShell itself (only the inner player lyrics scope reads lyricsActiveLine).
        lyricsMutable().value = lyricsMutable().value.copy(
            activeIndex = 0,
            activeWordIndex = 0,
            activeWordProgress = 0.25f,
        )
        compose.waitForIdle()
        lyricsMutable().value = lyricsMutable().value.copy(
            activeIndex = 1,
            activeWordIndex = 1,
            activeWordProgress = 0.75f,
        )
        compose.waitForIdle()
        assertEquals(
            "MainShell must not recompose when lyrics activeIndex advances in lyrics mode",
            compositionsInLyricsMode,
            shellCompositions,
        )

        // Document change (lines updated) IS observed by MainShell and updates the displayed lyrics.
        lyricsMutable().value = lyricsMutable().value.copy(
            lines = listOf(
                LyricLine(0L, "刮风这天我试过握着你手"),
                LyricLine(5_000L, "但偏偏雨渐渐大到我看你不见"),
            ),
            activeIndex = 0,
        )
        compose.waitForIdle()
        compose.onNodeWithText("刮风这天我试过握着你手").assertIsDisplayed()
    }
}
