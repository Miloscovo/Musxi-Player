package tech.musxi.player.ui.player

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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
import tech.musxi.core.localaudio.LocalAudioBookmark
import tech.musxi.core.localaudio.LocalAudioFormatInfo
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioSegment
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalPlayerTopic2Test {
    @get:Rule val compose = createComposeRule()

    private val trackId = "00000000-0000-4000-8000-000000000001"
    private val trackIdB = "00000000-0000-4000-8000-000000000002"
    private val bookmarkId1 = "00000000-0000-4000-8000-000000000101"
    private val bookmarkId2 = "00000000-0000-4000-8000-000000000102"

    private fun textLayoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            ?: error("GetTextLayoutResult not found for '$text'")
        assertTrue(action(results))
        return results.first()
    }

    private fun localUi(durationMs: Long = 268_000L): PlayerUi = PlayerUi(
        title = "星灯",
        artist = "Hi-Res 典藏",
        local = true,
        localSourceLine = "测试-DSF",
        durationMs = durationMs,
        positionMs = 60_000L,
        playing = true,
        hasPrevious = true,
        hasNext = true,
    )

    @Test
    fun pureHelpersClassifyLongAudioAndFormatCapsuleCorrectly() {
        assertFalse(isLongLocalAudio(local = false, durationMs = 3_600_000L))
        assertFalse(isLongLocalAudio(local = true, durationMs = 599_999L))
        assertTrue(isLongLocalAudio(local = true, durationMs = 600_000L))

        val flac = LocalAudioItem(
            id = trackId,
            metadata = LocalAudioMetadata(fileName = "album.flac"),
            mode = LocalImportMode.COPY,
            addedAtMs = 1L,
        )
        val cueFlac = flac.copy(segment = LocalAudioSegment(startUs = 0L, endUs = 180_000_000L, trackNumber = 4))
        val dsf = flac.copy(metadata = LocalAudioMetadata(fileName = "starlight.dsf"))
        assertEquals("FLAC", localFormatBadgeOf(flac, null))
        assertEquals("CUE · FLAC", localFormatBadgeOf(cueFlac, LocalAudioFormatInfo(trackId, codec = "flac")))
        assertEquals("DSD64", localFormatBadgeOf(dsf, LocalAudioFormatInfo(trackId, codec = "dsd", sampleRateHz = 2_822_400)))

        assertEquals("DSD64", localCapsuleLabel("DSD64", 1f))
        assertEquals("FLAC · 1.25×", localCapsuleLabel("FLAC", 1.25f))
        assertEquals("1.5×", localCapsuleLabel(null, 1.5f))
    }

    @Test
    fun shortLocalAudioUsesUnified3ButtonTransportAndCleanTopBar() {
        compose.setContent {
            MusxiTheme {
                FullPlayer(
                    ui = localUi(durationMs = 268_000L),
                    dark = false,
                    localActions = LocalPlayerActions(
                        onSkip = {},
                        onSelectSpeed = {},
                        speed = 1f,
                        formatBadge = "DSD64",
                        formatSubtitle = "DSD · 2.8 MHz（DSD64）· 立体声",
                        onAddBookmark = {},
                        onShowBookmarks = {},
                        bookmarkCount = 2,
                    ),
                )
            }
        }
        compose.waitForIdle()

        // No top-bar skip arrows; no 15s/30s skip buttons on short audio (< 10 min)
        compose.onNodeWithContentDescription("后退 15 秒").assertDoesNotExist()
        compose.onNodeWithContentDescription("前进 30 秒").assertDoesNotExist()
        compose.onNodeWithContentDescription("上一首").assertIsDisplayed()
        compose.onNodeWithContentDescription("暂停").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一首").assertIsDisplayed()

        // Title-row more button & mirrored 4-icon tool row
        compose.onNodeWithContentDescription("更多").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放顺序：顺序播放").assertIsDisplayed()
        compose.onNodeWithContentDescription("输出设备").assertIsDisplayed()
        compose.onNodeWithContentDescription("书签，已有 2 个").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放队列").assertIsDisplayed()

        // Centered format pill opens SpeedMenu with quiet format subtitle
        compose.onNodeWithText("DSD64").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("播放速度").assertIsDisplayed()
        compose.onNodeWithText("DSD · 2.8 MHz（DSD64）· 立体声").assertIsDisplayed()
    }

    @Test
    fun longLocalAudioRevealsSymmetric5SlotSkipControlsAndSpeedBadge() {
        val skips = mutableListOf<Long>()
        compose.setContent {
            MusxiTheme(mode = ThemeMode.DARK) {
                FullPlayer(
                    ui = localUi(durationMs = 1_800_000L),
                    dark = true,
                    localActions = LocalPlayerActions(
                        onSkip = { skips += it },
                        onSelectSpeed = {},
                        speed = 1.25f,
                        formatBadge = "M4B",
                        onAddBookmark = {},
                        onShowBookmarks = {},
                    ),
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("M4B · 1.25×").assertIsDisplayed()
        compose.onNodeWithContentDescription("后退 15 秒").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("前进 30 秒").assertIsDisplayed().performClick()
        assertEquals(listOf(-LocalSkipBackMs, LocalSkipForwardMs), skips)
    }

    @Test
    fun bookmarkToolTapOpensSheetAndLongPressQuickAdds() {
        var opened = 0
        var added = 0
        compose.setContent {
            MusxiTheme {
                FullPlayer(
                    ui = localUi(),
                    dark = false,
                    localActions = LocalPlayerActions(
                        onAddBookmark = { added++ },
                        onShowBookmarks = { opened++ },
                        bookmarkCount = 1,
                    ),
                )
            }
        }
        compose.waitForIdle()

        val tool = compose.onNodeWithContentDescription("书签，已有 1 个")
        tool.performClick()
        compose.waitForIdle()
        assertEquals(1, opened)
        assertEquals(0, added)

        tool.performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals(1, added)
    }

    @Test
    fun consecutiveBookmarkDeletesStayIndependentUntilTheirOwnDeadlines() {
        val deleted = mutableListOf<String>()
        val bookmarks = listOf(
            LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "开篇引言"),
            LocalAudioBookmark(bookmarkId2, trackId, 120_000L, "重点段落"),
        )
        compose.setContent {
            MusxiTheme {
                LocalBookmarkSheet(
                    audioId = trackId,
                    visible = true,
                    bookmarks = bookmarks,
                    onDismiss = {},
                    onJump = {},
                    onDelete = { bookmark, done ->
                        deleted += bookmark.id
                        done(true)
                    },
                    nowMs = { compose.mainClock.currentTime },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("删除书签：开篇引言").performClick()
        compose.mainClock.advanceTimeBy(1_500L)
        compose.onNodeWithContentDescription("删除书签：重点段落").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("开篇引言").assertDoesNotExist()
        compose.onNodeWithText("重点段落").assertDoesNotExist()
        compose.onNodeWithText("已删除 2 个书签").assertIsDisplayed()
        assertTrue(deleted.isEmpty())

        compose.mainClock.advanceTimeBy(BOOKMARK_UNDO_MILLIS - 500L)
        compose.waitForIdle()
        assertEquals(listOf(bookmarkId1), deleted)
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        assertEquals(listOf(bookmarkId1, bookmarkId2), deleted)
    }

    @Test
    fun undoRestoresEveryPendingDeleteOnTheCurrentRecording() {
        val deleted = mutableListOf<String>()
        val bookmarks = listOf(
            LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "开篇引言"),
            LocalAudioBookmark(bookmarkId2, trackId, 120_000L, "重点段落"),
        )
        compose.setContent {
            MusxiTheme {
                LocalBookmarkSheet(
                    audioId = trackId,
                    visible = true,
                    bookmarks = bookmarks,
                    onDismiss = {},
                    onJump = {},
                    onDelete = { bookmark, done ->
                        deleted += bookmark.id
                        done(true)
                    },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("删除书签：开篇引言").performClick()
        compose.onNodeWithContentDescription("删除书签：重点段落").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("撤销").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("开篇引言").assertIsDisplayed()
        compose.onNodeWithText("重点段落").assertIsDisplayed()
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun changingAudioWhileDeleteIsPendingCommitsOnlyTheOldRecording() {
        var audioId by mutableStateOf(trackId)
        val deleted = mutableListOf<String>()
        val skips = mutableListOf<String>()
        val oldBookmark = LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "旧曲书签")
        val newBookmark = LocalAudioBookmark(bookmarkId2, trackIdB, 20_000L, "新曲书签")
        compose.setContent {
            MusxiTheme {
                LocalBookmarkSheet(
                    audioId = audioId,
                    visible = true,
                    bookmarks = if (audioId == trackId) listOf(oldBookmark) else listOf(newBookmark),
                    onDismiss = {},
                    onJump = { skips += it.audioId },
                    onDelete = { bookmark, done ->
                        deleted += bookmark.id
                        done(true)
                    },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("删除书签：旧曲书签").performClick()
        compose.waitForIdle()
        assertTrue(deleted.isEmpty())
        compose.runOnIdle { audioId = trackIdB }
        compose.waitForIdle()
        assertEquals(listOf(bookmarkId1), deleted)
        compose.onNodeWithText("旧曲书签").assertDoesNotExist()
        compose.onNodeWithText("新曲书签").assertIsDisplayed()
        compose.onNodeWithTag(BookmarkUndoTag).assertDoesNotExist()

        compose.onNodeWithText("新曲书签").performClick()
        compose.waitForIdle()
        assertEquals(listOf(trackIdB), skips)
    }

    @Test
    fun failedDeleteBecomesVisibleAgain() {
        var attempts = 0
        val bookmark = LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "失败后恢复")
        compose.setContent {
            MusxiTheme {
                LocalBookmarkSheet(
                    audioId = trackId,
                    visible = true,
                    bookmarks = listOf(bookmark),
                    onDismiss = {},
                    onJump = {},
                    onDelete = { _, done ->
                        attempts++
                        done(false)
                    },
                    nowMs = { compose.mainClock.currentTime },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithContentDescription("删除书签：失败后恢复").performClick()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(BOOKMARK_UNDO_MILLIS + 1_000L)
        compose.waitForIdle()
        assertEquals(1, attempts)
        compose.onNodeWithText("失败后恢复").assertIsDisplayed()
    }

    @Test
    fun restoredNullAudioIdWaitsForPlaybackBeforeSettlingOldDelete() {
        val restoration = StateRestorationTester(compose)
        var audioId by mutableStateOf<String?>(null)
        var visible by mutableStateOf(true)
        val deleted = mutableListOf<String>()
        val bookmark = LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "旋转前删除")
        restoration.setContent {
            MusxiTheme {
                LocalBookmarkSheet(
                    audioId = audioId,
                    visible = visible,
                    bookmarks = listOf(bookmark),
                    onDismiss = { visible = false },
                    onJump = {},
                    onDelete = { deletedBookmark, done ->
                        deleted += deletedBookmark.id
                        done(true)
                    },
                )
            }
        }
        compose.waitForIdle()

        compose.runOnIdle { audioId = trackId }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("删除书签：旋转前删除").performClick()
        compose.waitForIdle()
        compose.runOnIdle { audioId = null }
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        assertTrue(deleted.isEmpty())

        compose.runOnIdle { audioId = trackId }
        compose.waitForIdle()
        assertTrue(deleted.isEmpty())
        compose.onNodeWithText("撤销").assertIsDisplayed()
    }

    @Test
    fun localBookmarkSheetSupportsAddInlineRenameAndDelayedUndoDelete() {
        var visible by mutableStateOf(true)
        var addedCount = 0
        lateinit var back: OnBackPressedDispatcher
        val deleted = mutableListOf<String>()
        val renamed = mutableListOf<Pair<String, String>>()
        val bookmarks = listOf(
            LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "开篇引言"),
            LocalAudioBookmark(bookmarkId2, trackId, 120_000L, "重点段落"),
        )
        compose.setContent {
            back = requireNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            MusxiTheme {
                Box(Modifier.fillMaxSize()) {
                    LocalBookmarkSheet(
                        audioId = trackId,
                        visible = visible,
                        bookmarks = bookmarks,
                        onDismiss = { visible = false },
                        onJump = {},
                        onDelete = { bookmark, done ->
                            deleted += bookmark.id
                            done(true)
                        },
                        onRename = { b, name, done ->
                            renamed += b.id to name
                            done(true)
                        },
                        onAdd = { addedCount++ },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Header add button works
        compose.onNodeWithTag(BookmarkAddButtonTag).assertIsDisplayed().performClick()
        assertEquals(1, addedCount)
        // Delete opens undo bar without committing immediately
        compose.onNodeWithContentDescription("删除书签：开篇引言").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("开篇引言").assertDoesNotExist()
        compose.onNodeWithTag(BookmarkUndoTag).assertIsDisplayed()
        assertTrue(deleted.isEmpty())

        // Undo restores the row and cancels deletion
        compose.onNodeWithText("撤销").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("开篇引言").assertIsDisplayed()
        assertTrue(deleted.isEmpty())

        // Delete again and dismiss sheet -> commits immediately on close
        compose.onNodeWithContentDescription("删除书签：重点段落").performClick()
        compose.waitForIdle()
        compose.runOnIdle { back.onBackPressed() }
        compose.waitForIdle()
        assertFalse(visible)
        assertEquals(listOf(bookmarkId2), deleted)
        compose.mainClock.advanceTimeBy(BOOKMARK_UNDO_MILLIS + 1_000L)
        compose.waitForIdle()
        assertEquals(listOf(bookmarkId2), deleted)
    }

    @Test
    fun localBookmarkSheetAndPlayerHold200PercentFontScaleAt360dp() {
        val longName = "这是一条需要在大字号下完整展示两行的书签名称"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MusxiTheme {
                    Box(Modifier.fillMaxSize()) {
                        LocalBookmarkSheet(
                            audioId = trackId,
                            visible = true,
                            bookmarks = listOf(LocalAudioBookmark(bookmarkId1, trackId, 30_000L, longName)),
                            onDismiss = {},
                            onJump = {},
                            onDelete = { _, done -> done(true) },
                            onAdd = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(BookmarkAddButtonTag).assertIsDisplayed()
        compose.onNodeWithText(longName).assertIsDisplayed()
        assertTrue(textLayoutOf(longName).lineCount == 2)
        compose.onNodeWithContentDescription("改名：$longName")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("删除书签：$longName")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun emptyLocalBookmarkSheetKeepsCopyVisibleAt200PercentFontScale() {
        val emptyCopy = "还没有书签，点上方「记下当前位置」或长按书签按钮即可添加"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MusxiTheme {
                    Box(Modifier.fillMaxSize()) {
                        LocalBookmarkSheet(
                            audioId = trackId,
                            visible = true,
                            bookmarks = emptyList(),
                            onDismiss = {},
                            onJump = {},
                            onDelete = { _, done -> done(true) },
                            onAdd = {},
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val root = compose.onRoot().getUnclippedBoundsInRoot()
        val copy = compose.onNodeWithText(emptyCopy).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("empty bookmark copy is clipped at the bottom", copy.bottom <= root.bottom)
        compose.onNodeWithTag(BookmarkAddButtonTag).assertIsDisplayed()
    }

    @Test
    fun deletingLastBookmarkShowsEmptyCopyAboveUndoBarWithFullUndoTargetAndExternalCloseCommits() {
        var visible by mutableStateOf(true)
        val deleted = mutableListOf<String>()
        val emptyCopy = "还没有书签，点上方「记下当前位置」或长按书签按钮即可添加"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                MusxiTheme {
                    Box(Modifier.fillMaxSize()) {
                        LocalBookmarkSheet(
                            audioId = trackId,
                            visible = visible,
                            bookmarks = listOf(LocalAudioBookmark(bookmarkId1, trackId, 30_000L, "最后一条")),
                            onDismiss = { visible = false },
                            onJump = {},
                            onDelete = { bookmark, done ->
                                deleted += bookmark.id
                                done(true)
                            },
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("删除书签：最后一条").performClick()
        compose.waitForIdle()

        val emptyBounds = compose.onNodeWithText(emptyCopy).assertIsDisplayed().getUnclippedBoundsInRoot()
        val undoBounds = compose.onNodeWithTag(BookmarkUndoTag).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("empty copy should stay clear of undo bar", emptyBounds.bottom <= undoBounds.top)
        compose.onNodeWithContentDescription("撤销删除书签").assertHeightIsAtLeast(48.dp)

        // Closing externally via visible = false still commits pending deletion.
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        assertEquals(listOf(bookmarkId1), deleted)
    }
}
