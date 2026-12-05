package tech.musxi.player.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricWord
import tech.musxi.core.settings.LyricsAlignment
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.design.lyricsBilingual
import tech.musxi.player.ui.design.playerNormal
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LyricsPolishTest {
    @get:Rule val compose = createComposeRule()

    @Test fun startAlignmentPlacesRowsAtHorizontalPaddingWithoutLeftClipOnActiveScale() {
        val padding = 24.dp
        val ui = longLyrics(activeIndex = 12)
        compose.setContent {
            MusxiTheme {
                Box(Modifier.width(320.dp).height(400.dp)) {
                    LyricsBlock(
                        ui = ui,
                        alignment = LyricsAlignment.START,
                        horizontalPadding = padding,
                    )
                }
            }
        }
        val vp = viewport()
        val paddingPx = with(compose.density) { padding.toPx() }
        val activeRow = unmergedTextBounds(ui.lines[12].text)
        val inactiveRow = unmergedTextBounds(ui.lines[13].text)
        val translationRow = unmergedTextBounds(ui.lines[13].translation!!)

        assertEquals(vp.left + paddingPx, inactiveRow.left, 1.5f)
        assertEquals(vp.left + paddingPx, translationRow.left, 1.5f)
        assertEquals(vp.left + paddingPx, activeRow.left, 1.5f)
        assertTrue(activeRow.left >= vp.left + paddingPx - 1.5f)
    }

    @Test fun anchoredScrollPositionsActiveLineAtThirtyEightPercentAndAdvancesSmoothly() {
        var ui by mutableStateOf(longLyrics(activeIndex = 12))
        compose.setContent {
            MusxiTheme {
                Box(Modifier.width(320.dp).height(400.dp)) {
                    LyricsBlock(
                        ui = ui,
                        anchorFraction = 0.38f,
                        horizontalPadding = 24.dp,
                    )
                }
            }
        }
        val vp = viewport()
        val expectedAnchorY = vp.top + vp.height * 0.38f
        assertEquals(expectedAnchorY, mergedGroupBounds(ui.lines[12].text).center.y, 2f)

        compose.runOnIdle { ui = ui.copy(activeIndex = 13) }
        assertEquals(expectedAnchorY, mergedGroupBounds(ui.lines[13].text).center.y, 2f)
    }

    @Test fun customFontWeightsAndAnimatedTextMotionApplyToMainAndTranslation() {
        val ui = longLyrics(activeIndex = 0)
        compose.setContent {
            MusxiTheme {
                Box(Modifier.width(320.dp).height(400.dp)) {
                    LyricsBlock(
                        ui = ui,
                        mainFontWeight = 700,
                        translationFontWeight = 300,
                    )
                }
            }
        }
        val activeLayout = textLayoutOf(ui.lines[0].text)
        val inactiveLayout = textLayoutOf(ui.lines[1].text)
        val translationLayout = textLayoutOf(ui.lines[1].translation!!)

        assertEquals(FontWeight(800), activeLayout.layoutInput.style.fontWeight)
        assertEquals(FontWeight(700), inactiveLayout.layoutInput.style.fontWeight)
        assertEquals(FontWeight(300), translationLayout.layoutInput.style.fontWeight)
        assertEquals(TextMotion.Animated, activeLayout.layoutInput.style.textMotion)
        assertEquals(TextMotion.Animated, translationLayout.layoutInput.style.textMotion)
    }

    @Test fun inactiveBlurAndSustainedWordSweepRenderAndClearBlurOnBrowsing() {
        val sustainedLine = LyricLine(
            timeMs = 50_000L,
            text = "风吹过窗台",
            translation = "Wind blows past the sill",
            words = listOf(
                LyricWord(0, 2, 50_000L, 50_400L),
                LyricWord(2, 5, 50_400L, 51_400L),
            ),
        )
        val lines = longLyrics(activeIndex = 5).lines.toMutableList().apply {
            set(5, sustainedLine)
        }
        var ui by mutableStateOf(
            LyricsUi(
                phase = LyricsPhase.TIMED,
                lines = lines,
                activeIndex = 5,
                browsing = false,
                translation = TranslationUi(TranslationChip.ON, hasText = true),
            ),
        )
        val playhead = LyricsPlayhead(now = { 0L }).apply {
            update(positionMs = 50_900L, sampledAtMs = 1L, speed = 1f, canAdvance = false)
        }
        compose.setContent {
            MusxiTheme {
                Box(Modifier.width(320.dp).height(400.dp)) {
                    LyricsBlock(
                        ui = ui,
                        playhead = playhead,
                        inactiveBlur = true,
                        anchorFraction = 0.38f,
                    )
                }
            }
        }
        compose.onNodeWithText(sustainedLine.text).assertIsDisplayed()
        compose.onNodeWithText(lines[6].text).assertIsDisplayed()

        compose.runOnIdle { ui = ui.copy(browsing = true) }
        compose.onNodeWithText("回到当前").assertIsDisplayed()
        compose.onNodeWithText(lines[6].text).assertIsDisplayed()
    }

    @Test fun fullPlayerCompactLyricsTitleBarPlaces48dpActionsSideBySide() {
        compose.setContent {
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    FullPlayer(
                        ui = playerNormal(),
                        dark = false,
                        lyrics = lyricsBilingual(),
                        favorite = FavoriteUi(liked = true),
                        lyricsAlignment = LyricsAlignment.START,
                        lyricsMainFontWeight = 600,
                        lyricsTranslationFontWeight = 300,
                        lyricsInactiveBlur = true,
                    )
                }
            }
        }
        val translation = compose.onNodeWithContentDescription("翻译")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode().boundsInRoot
        val favorite = compose.onNodeWithContentDescription("取消收藏")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode().boundsInRoot

        assertEquals(translation.center.y, favorite.center.y, 1f)
        assertTrue("Expected horizontal arrangement without overlap", translation.right <= favorite.left + 0.5f)
        compose.onNodeWithText("晴天").assertIsDisplayed()
        compose.onNodeWithText("网易云音乐").assertIsDisplayed()
    }

    private fun mergedGroupBounds(text: String): Rect =
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot

    private fun unmergedTextBounds(text: String): Rect =
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun viewport(): Rect =
        compose.onNodeWithTag("lyrics-viewport").fetchSemanticsNode().boundsInRoot

    private fun textLayoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            ?: error("GetTextLayoutResult not found for '$text'")
        assertTrue(action(results))
        return results.first()
    }

    private fun longLyrics(activeIndex: Int) = LyricsUi(
        phase = LyricsPhase.TIMED,
        lines = (0..25).map { LyricLine(it * 10_000L, "Window number $it", "第${it}扇窗还亮着") },
        activeIndex = activeIndex,
        translation = TranslationUi(TranslationChip.ON, hasText = true),
    )
}
