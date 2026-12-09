package tech.musxi.player.ui.player

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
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
import tech.musxi.core.account.Platform
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricWord
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi", application = DesignTestApplication::class)
class PlayerTier1FeaturesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun timedLyricDisplayRowsAddsInterludesForWordGapsAndOpeningCreditsWithoutFalsePositives() {
        // 1. Word-by-word line ending >= 5s before next line inserts a synthetic interlude row.
        val wordGapLines = listOf(
            LyricLine(
                timeMs = 10_000L,
                text = "风吹过",
                words = listOf(LyricWord(0, 3, 10_000L, 12_000L)),
            ),
            LyricLine(timeMs = 18_500L, text = "下一句开唱"),
        )
        val wordRows = timedLyricDisplayRows(wordGapLines)
        assertEquals(4, wordRows.size) // leading 0..10s intro + line 0 + word gap 12..18.5s + line 1
        assertTrue(wordRows[2].interlude)
        assertEquals(0, wordRows[2].triggerAfterIndex)
        assertEquals(12_000L, wordRows[2].line.timeMs)
        assertEquals(18_500L, wordRows[2].nextTimeMs)
    }

    @Test
    fun timedLyricDisplayRowsHandlesCreditsLongIntroAndSkipsNormalSungLines() {
        val creditIntroLines = listOf(
            LyricLine(0L, "晴天 - 周杰伦"),
            LyricLine(1_200L, "作词：周杰伦"),
            LyricLine(2_400L, "作曲：周杰伦"),
            LyricLine(16_000L, "故事的小黄花"),
            LyricLine(25_000L, "从出生那年就飘着"),
        )
        val rows = timedLyricDisplayRows(creditIntroLines)
        val interludes = rows.filter { it.interlude }
        assertEquals(1, interludes.size)
        assertEquals(2, interludes.single().triggerAfterIndex)
        assertEquals(16_000L, interludes.single().nextTimeMs)

        // Plain LRC non-credit lines >= 6s apart do NOT guess interlude dots (avoids false positives on slow vocals).
        val slowPlainVocal = listOf(
            LyricLine(0L, "故事的小黄花"),
            LyricLine(9_000L, "从出生那年就飘着"),
        )
        assertTrue(timedLyricDisplayRows(slowPlainVocal).none { it.interlude })
    }

    @Test
    fun interludeDotAlphaLightsUpProgressivelyAcrossThreeThirds() {
        val early0 = interludeDotAlpha(dotIndex = 0, progress = 0.25f, pulseRad = 0f)
        val early2 = interludeDotAlpha(dotIndex = 2, progress = 0.25f, pulseRad = 0f)
        val late2 = interludeDotAlpha(dotIndex = 2, progress = 0.95f, pulseRad = 0f)
        assertTrue("First dot should be brighter early than third dot ($early0 vs $early2)", early0 > early2)
        assertTrue("Third dot should brighten near interlude end ($late2 vs $early2)", late2 > early2)
        for (dot in 0..2) {
            for (step in 0..10) {
                val a = interludeDotAlpha(dot, step / 10f, step * 0.6f)
                assertTrue("Alpha out of bounds: $a", a in 0.20f..0.82f)
            }
        }
    }

    @Test
    fun fluidCoverShaderGateEnforcesApiPowerSaveReducedMotionAndWallpaperBounds() {
        assertTrue(
            shouldUseFluidCoverShader(
                sdkInt = 33,
                hasWallpaper = false,
                powerSave = false,
                reducedMotion = false,
                liveIndicators = true,
            ),
        )
        assertFalse(shouldUseFluidCoverShader(32, false, false, false, true))
        assertFalse(shouldUseFluidCoverShader(35, true, false, false, true))
        assertFalse(shouldUseFluidCoverShader(35, false, true, false, true))
        assertFalse(shouldUseFluidCoverShader(35, false, false, true, true))
        assertFalse(shouldUseFluidCoverShader(35, false, false, false, false))
    }

    @Test
    fun shareLineSelectionKeepsOrderAndCapsAtFourLines() {
        var selected = emptyList<Int>()
        selected = toggleShareLineSelection(selected, 5)
        selected = toggleShareLineSelection(selected, 2)
        selected = toggleShareLineSelection(selected, 9)
        selected = toggleShareLineSelection(selected, 1)
        assertEquals(listOf(1, 2, 5, 9), selected)
        // Fifth line is ignored once at the 4-line cap.
        assertEquals(listOf(1, 2, 5, 9), toggleShareLineSelection(selected, 7))
        // Toggling an existing line removes it cleanly.
        assertEquals(listOf(1, 5, 9), toggleShareLineSelection(selected, 2))
    }

    @Test
    fun shareableLyricLinesSkipsBlankInterludesAndFallsBackToPlainText() {
        val timedUi = LyricsUi(
            phase = LyricsPhase.TIMED,
            lines = listOf(
                LyricLine(0L, "   "),
                LyricLine(5_000L, "故事的小黄花", translation = "Little yellow flower of the story"),
                LyricLine(12_000L, "从出生那年就飘着"),
            ),
            translation = TranslationUi(chip = TranslationChip.ON, hasText = true),
        )
        val timed = shareableLyricLines(timedUi)
        assertEquals(2, timed.size)
        assertEquals(1, timed[0].index)
        assertEquals("Little yellow flower of the story", timed[0].translation)

        val plainUi = LyricsUi(
            phase = LyricsPhase.PLAIN,
            plainText = "第一句\n\n第二句\n",
        )
        val plain = shareableLyricLines(plainUi)
        assertEquals(listOf("第一句", "第二句"), plain.map { it.text })
    }

    @Test
    fun renderLyricsCardBitmapProducesValidBitmapForAllThemes() {
        val cover = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        try {
            for (theme in LyricsCardTheme.entries) {
                val spec = LyricsShareCardSpec(
                    title = "晴天",
                    artist = "周杰伦",
                    lines = listOf(
                        LyricsShareLine(0, "故事的小黄花", "Little yellow flower"),
                        LyricsShareLine(1, "从出生那年就飘着", null),
                    ),
                    showTranslation = true,
                    theme = theme,
                    coverTopColor = Color(0xFF31445A),
                    coverBottomColor = Color(0xFF19222E),
                    accentColor = Color(0xFF7FA6C9),
                )
                val bmp = renderLyricsCardBitmap(spec, coverBitmap = cover, widthPx = 720)
                try {
                    assertEquals(720, bmp.width)
                    assertTrue("Expected positive height for $theme", bmp.height >= 660)
                } finally {
                    bmp.recycle()
                }
            }
        } finally {
            cover.recycle()
        }
    }

    @Test
    fun longPressingLyricLineInvokesShareCallback() {
        var sharedIndex: Int? = null
        val ui = LyricsUi(
            phase = LyricsPhase.TIMED,
            lines = listOf(
                LyricLine(0L, "第一句歌词"),
                LyricLine(5_000L, "第二句歌词"),
            ),
            activeIndex = 0,
        )
        compose.setContent {
            MusxiTheme {
                LyricsBlock(
                    ui = ui,
                    onShareLyricLine = { sharedIndex = it },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("第二句歌词").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(1, sharedIndex)
    }

    @Test
    fun lyricsShareSheetUpdatesSelectedCountAndThemeChips() {
        val input = LyricsShareSheetInput(
            title = "晴天",
            artist = "周杰伦",
            coverSeed = "seed",
            coverUrl = null,
            lines = listOf(
                LyricsShareLine(0, "故事的小黄花", "Little yellow flower"),
                LyricsShareLine(1, "从出生那年就飘着", "Floating since birth"),
                LyricsShareLine(2, "童年的荡秋千", null),
            ),
            initialSelectedIndex = 0,
            initialShowTranslation = true,
            coverTopColor = Color(0xFF3B4F66),
            coverBottomColor = Color(0xFF1A232E),
            accentColor = Color(0xFF83A8CC),
        )
        compose.setContent {
            MusxiTheme {
                LyricsShareSheetBody(data = input, onDismiss = {}, onNotice = { _, _ -> })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(LyricsSharePreviewTag).assertIsDisplayed()
        compose.onNodeWithText("已选 1 / 4 句").assertIsDisplayed()

        compose.onNodeWithText("从出生那年就飘着").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 2 / 4 句").assertIsDisplayed()

        compose.onNodeWithText("封面氛围").performClick()
        compose.onNodeWithText("含译文").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(LyricsSharePreviewTag).assertIsDisplayed()
    }

    @Test
    fun songInfoSheetRendersSignalPathWithActiveOutputRoute() {
        compose.setContent {
            MusxiTheme {
                SongInfoSheet(
                    visible = true,
                    title = "晴天",
                    rows = listOf("歌手" to "周杰伦"),
                    onDismiss = {},
                    format = AudioFormatRows(
                        listOf(
                            "来源格式" to "FLAC · 96 kHz · 24 bit · 立体声",
                            "解码器" to "c2.android.flac.decoder",
                            "应用输出" to "PCM · 96 kHz · 24 bit",
                        ),
                    ),
                    activeOutputDevice = "蓝牙耳机",
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("音频信号链路").assertIsDisplayed()
        compose.onNodeWithText("输出路由").assertIsDisplayed()
        compose.onNodeWithText("蓝牙耳机").assertIsDisplayed()
        compose.onNodeWithText(AudioFormatNote).assertIsDisplayed()
    }

    @Test
    fun tappingPlayerStatusLineOpensSongInfoSheet() {
        var opened = false
        compose.setContent {
            MusxiTheme {
                FullPlayer(
                    ui = PlayerUi(
                        title = "晴天",
                        artist = "周杰伦",
                        album = "叶惠美",
                        queuePlatform = Platform.NETEASE,
                        sourcePlatform = Platform.NETEASE,
                        qualityName = "极高",
                        playing = true,
                    ),
                    dark = false,
                    onOpenSongInfo = { opened = true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("网易云音乐 · 极高").performClick()
        compose.waitForIdle()
        assertTrue(opened)
    }

    @Test
    fun playerMenusStateDismissesLyricsShareSheetCleanly() {
        val state = PlayerMenusState()
        state.openLyricsShare(3)
        assertTrue(state.showLyricsShare)
        assertEquals(3, state.shareInitialLineIndex)
        assertTrue(state.dismissTopSheet())
        assertFalse(state.showLyricsShare)
        state.openLyricsShare(1)
        state.onLocalPlaybackStarted()
        assertFalse(state.showLyricsShare)
    }
}
