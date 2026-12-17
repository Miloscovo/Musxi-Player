package tech.musxi.player.ui.player

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
                        playing = true,
                        local = true,
                        localSourceLine = "本地文件夹 · FLAC",
                    ),
                    dark = false,
                    onOpenSongInfo = { opened = true },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("本地文件夹 · FLAC", substring = true).performClick()
        compose.waitForIdle()
        assertTrue(opened)
    }

    @Test
    fun onlineNormalPlaybackMovesQualityIntoProgressPill() {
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
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("网易云音乐 · 极高").assertDoesNotExist()
        compose.onNodeWithText("极高").assertIsDisplayed()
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

    @Test
    fun qualityMenuShowsStreamSubtitleWithoutSongInfoRow() {
        compose.setContent {
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.Center).size(48.dp)) {
                        QualityMenu(
                            menu = QualityMenuUi(
                                choices = listOf(
                                    MenuChoice("high", "极高", selected = true),
                                    MenuChoice("lossless", "无损", selected = false),
                                ),
                                message = null,
                                subtitle = "FLAC · 48 kHz · 24 bit",
                            ),
                            onDismiss = {},
                            onSelect = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("音质").assertIsDisplayed()
        compose.onNodeWithText("FLAC · 48 kHz · 24 bit").assertIsDisplayed()
        compose.onNodeWithText("极高").assertIsDisplayed()
        compose.onNodeWithText("歌曲与音频链路").assertDoesNotExist()
    }

    @Test
    fun moreMenuGroupsOnlineLyricsIntoSubpageWithOffsetControls() {
        val deltas = mutableListOf<Long>()
        compose.setContent {
            var page by remember { mutableStateOf(MorePage.MAIN) }
            var offsetMs by remember { mutableStateOf(500L) }
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 8.dp).size(48.dp)) {
                        MoreMenu(
                            menu = MoreMenuUi(artist = "周杰伦", album = "叶惠美", sleepStatus = null),
                            page = page,
                            onPage = { page = it },
                            onDismiss = {},
                            onAction = {},
                            onManagePlaylists = {},
                            onMatchLyrics = {},
                            onShareLyrics = {},
                            onFindSources = {},
                            lyricsOffsetDeltaMs = offsetMs,
                            onAdjustLyricsOffset = { d ->
                                offsetMs += d
                                deltas += d
                            },
                            onResetLyricsOffset = { offsetMs = 0L },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("歌词").assertIsDisplayed()
        compose.onNodeWithText("偏移 +0.5s").assertIsDisplayed()
        compose.onNodeWithText("匹配歌词").assertDoesNotExist()

        compose.onNodeWithText("歌词").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("时间轴微调").assertIsDisplayed()
        compose.onNodeWithContentDescription("歌词延后 0.5 秒").performClick()
        compose.waitForIdle()
        assertEquals(listOf(500L), deltas)
        compose.onNodeWithText("+1.0s").assertIsDisplayed()
        compose.onNodeWithText("匹配歌词").assertIsDisplayed()
        compose.onNodeWithText("分享歌词").assertIsDisplayed()
    }

    @Test
    fun translationChipButtonTogglesCleanlyWithSemantics() {
        compose.setContent {
            var checked by remember { mutableStateOf(false) }
            MusxiTheme {
                TranslationChipButton(
                    translation = TranslationUi(
                        chip = if (checked) TranslationChip.ON else TranslationChip.OFF,
                        hasText = true,
                        canRefresh = false,
                    ),
                    onToggle = { checked = !checked },
                    onRefresh = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("翻译").assertIsOff().performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("翻译").assertIsOn()
    }

    @Test
    fun portraitLyricsCanOpenTheActiveTimerMenuAfterCoverHasLeft() {
        val actions = mutableListOf<MoreAction>()
        compose.setContent {
            var more by remember { mutableStateOf(false) }
            MusxiTheme {
                FullPlayer(
                    ui = PlayerUi(title = "晴天", playing = true),
                    dark = false,
                    lyrics = LyricsUi(phase = LyricsPhase.TIMED, lines = listOf(LyricLine(0, "第一句歌词"))),
                    moreMenu = MoreMenuUi("周杰伦", "叶惠美", "剩余 15 分钟").takeIf { more },
                    sleepTimerActive = true,
                    onShowMore = { more = true },
                    onDismissMore = { more = false },
                    onMoreAction = { actions += it; more = false },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("更多，定时停止已开启").assertDoesNotExist()
        compose.onNodeWithContentDescription("定时停止已开启").performClick()
        compose.onNodeWithText("关闭定时").assertIsDisplayed().performClick()
        assertEquals(listOf(MoreAction.SLEEP_OFF), actions)
    }

    @Test
    fun onlineTrackCanShareTheSongEvenWithTheLyricsSubmenu() {
        val actions = mutableListOf<MoreAction>()
        compose.setContent {
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 8.dp).size(48.dp)) {
                        MoreMenu(
                            menu = MoreMenuUi("周杰伦", "叶惠美", null),
                            page = MorePage.MAIN,
                            onPage = {},
                            onDismiss = {},
                            onAction = { actions += it },
                            onMatchLyrics = {},
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("歌词").assertIsDisplayed()
        compose.onNodeWithText("分享歌曲").assertIsDisplayed().performClick()
        assertEquals(listOf(MoreAction.SHARE), actions)
    }
}
