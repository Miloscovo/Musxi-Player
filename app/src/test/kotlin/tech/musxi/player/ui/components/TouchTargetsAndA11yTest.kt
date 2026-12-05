package tech.musxi.player.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.account.Platform
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.player.LyricsBlock
import tech.musxi.player.ui.player.LyricsPhase
import tech.musxi.player.ui.player.LyricsUi
import tech.musxi.player.ui.player.MiniPlayer
import tech.musxi.player.ui.player.MiniPlayerUi
import tech.musxi.player.ui.player.QueueRowUi
import tech.musxi.player.ui.player.QueueSheetBody
import tech.musxi.player.ui.player.QueueUi
import tech.musxi.player.ui.search.SearchPhase
import tech.musxi.player.ui.search.SearchScreen
import tech.musxi.player.ui.search.SearchUiState
import tech.musxi.player.ui.theme.MusxiTheme

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class TouchTargetsAndA11yTest {
    @get:Rule val compose = createComposeRule()

    @Test fun loadMorePillHas48dpTouchHeight() {
        compose.setContent {
            MusxiTheme { LoadMorePill(loading = false, onClick = {}) }
        }
        compose.onNodeWithText("加载更多")
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    @Test fun songRowMoreButtonHas48dpTouchTarget() {
        val song = SongSummary(MediaKey(Platform.NETEASE, "1"), "晴天", listOf("周杰伦"), "", 240_000L)
        compose.setContent {
            MusxiTheme { SongRow(song = song, onMore = {}, onClick = {}) }
        }
        compose.onNodeWithContentDescription("更多操作")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test fun miniPlayerControlsHave48dpTargetsAndA11yLabels() {
        compose.setContent {
            MusxiTheme {
                MiniPlayer(
                    ui = MiniPlayerUi(
                        visible = true,
                        title = "晴天",
                        subtitle = "周杰伦",
                        playing = true,
                        hasPrevious = true,
                        hasNext = true,
                    ),
                    onExpand = {},
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                )
            }
        }
        compose.onNodeWithContentDescription("上一首").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("下一首").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val playNode = compose.onNodeWithContentDescription("暂停")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals("正在播放", playNode.config.getOrNull(SemanticsProperties.StateDescription))

        val expandNode = compose.onNodeWithText("晴天", useUnmergedTree = false).fetchSemanticsNode()
        val clickLabel = generateSequence(expandNode) { it.parent }
            .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.label }
            .firstOrNull()
        assertEquals("展开播放页", clickLabel)
    }

    @Test fun miniPlayerRingGrowsAtLargeFontScale() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2.0f)) {
                MusxiTheme {
                    MiniPlayer(
                        ui = MiniPlayerUi(visible = true, title = "夜曲", subtitle = "周杰伦", playing = false),
                        onExpand = {},
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                    )
                }
            }
        }
        val titleNode = compose.onNodeWithText("夜曲").fetchSemanticsNode()
        val cardBounds = generateSequence(titleNode) { it.parent }
            .first { it.config.getOrNull(SemanticsActions.OnClick)?.label == "展开播放页" }
            .boundsInRoot
        val ringMinPx = with(compose.density) { 64.dp.toPx() }
        assertTrue("expected ring mini card height > 64dp ($ringMinPx px) at 2.0x font scale, got ${cardBounds.height}", cardBounds.height > ringMinPx)
    }

    @Test fun queueHandleHas48dpTargetAndCustomMoveActions() {
        val moves = mutableListOf<Triple<Int, Int, Long>>()
        val ui = QueueUi(
            items = listOf(
                QueueRowUi("k0", "当前曲目", "歌手", 180_000L),
                QueueRowUi("k1", "接下来第一首", "歌手", 180_000L),
                QueueRowUi("k2", "接下来第二首", "歌手", 180_000L),
            ),
            currentIndex = 0,
            revision = 7L,
            editing = true,
        )
        compose.setContent {
            MusxiTheme {
                Column(Modifier.fillMaxSize()) {
                    QueueSheetBody(
                        ui = ui,
                        onMove = { from, to, rev -> moves += Triple(from, to, rev) },
                    )
                }
            }
        }
        compose.onAllNodesWithContentDescription("拖动排序")[0]
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val firstUpcomingNode = compose.onNodeWithText("接下来第一首").fetchSemanticsNode()
        val actions = firstUpcomingNode.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("下移"), actions.map { it.label })
        actions.first().action()
        assertEquals(listOf(Triple(1, 2, 7L)), moves)
    }

    @Test fun searchClearAndChipsHave48dpTouchTargets() {
        compose.setContent {
            MusxiTheme {
                SearchScreen(
                    state = SearchUiState(
                        keywords = "晴天",
                        phase = SearchPhase.IDLE,
                        recent = listOf("周杰伦"),
                    ),
                    onKeywordsChange = {},
                    onPlatformSelect = {},
                    onSearch = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }
        compose.onNodeWithContentDescription("清除").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("周杰伦").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("编辑").assertHeightIsAtLeast(48.dp)
    }

    @Test fun searchEmptyPlatformChipsHave48dpTouchHeight() {
        compose.setContent {
            MusxiTheme {
                SearchScreen(
                    state = SearchUiState(
                        keywords = "冷门关键词",
                        platform = Platform.NETEASE,
                        phase = SearchPhase.EMPTY,
                    ),
                    onKeywordsChange = {},
                    onPlatformSelect = {},
                    onSearch = {},
                    onLoadMore = {},
                    onRetry = {},
                )
            }
        }
        compose.onNodeWithText("在QQ音乐中搜索").assertHeightIsAtLeast(48.dp)
    }

    @Test fun lyricLineExposesSeekClickLabelWhenBrowsing() {
        compose.setContent {
            MusxiTheme {
                LyricsBlock(
                    ui = LyricsUi(
                        phase = LyricsPhase.TIMED,
                        lines = listOf(LyricLine(0L, "风吹过麦田"), LyricLine(4_000L, "星光落下来")),
                        activeIndex = 0,
                        browsing = true,
                    ),
                )
            }
        }
        val lineNode = compose.onNodeWithText("星光落下来").fetchSemanticsNode()
        val label = generateSequence(lineNode) { it.parent }
            .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.label }
            .firstOrNull()
        assertEquals("跳到这一句", label)
    }
}
