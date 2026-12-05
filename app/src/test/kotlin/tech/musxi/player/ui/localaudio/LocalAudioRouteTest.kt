package tech.musxi.player.ui.localaudio

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.musxi.core.localaudio.LocalAudioAvailability
import tech.musxi.core.localaudio.LocalAudioBackupResult
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioExportResult
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioMember
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.core.localaudio.LocalAudioQueryToken
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioRestoreResult
import tech.musxi.core.localaudio.LocalAudioSearchPage
import tech.musxi.core.localaudio.LocalAudioSegment
import tech.musxi.core.localaudio.LocalAudioSort
import tech.musxi.core.localaudio.LocalAudioSortResult
import tech.musxi.core.localaudio.LocalAudioTransferKind
import tech.musxi.core.localaudio.LocalAudioTransferState
import tech.musxi.core.localaudio.LocalAudioVersionToken
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.design.DesignTestApplication
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

/** The 本地音频 routes against a fake controller: which command each tap sends, and the floating menus. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi", application = DesignTestApplication::class)
class LocalAudioRouteTest {
    @get:Rule val compose = createComposeRule()

    private val controller = FakeLocalAudioController()
    private val notices = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val selections = mutableListOf<Boolean>()
    private val sleep = localId(100)

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            MusxiTheme(mode = ThemeMode.LIGHT) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        compose.waitForIdle()
    }

    private fun home() = show {
        LocalAudioHomeRoute(controller, bottomInset = 0.dp, nowPlayingFolderId = null,
            onOpenFolder = { opened += it }, onOpenUnfiled = { opened += "unfiled" }, onNotice = { notices += it })
    }

    private fun folder(id: String? = sleep) = show {
        LocalAudioFolderRoute(controller, folderId = id, bottomInset = 0.dp, nowPlayingAudioId = null,
            onBack = { opened += "back" }, onNotice = { notices += it }, onSelectionChange = { selections += it })
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) =
        captureScreenRoboImage("build/design/$name.png", RoborazziOptions(taskType = RoborazziTaskType.Record))

    /*
     * The name dialog itself cannot be driven here: under Robolectric a text field inside a Dialog
     * window never lets Compose go idle. So the "新建" flow is checked in its two halves: the step
     * the dialog's 创建 runs, and the name field with its rule, composed in the activity window.
     */
    @Test fun newFolderIsCreatedAndOpened() {
        var closed = false
        createFolderAndOpen(controller, "通勤", onOpenFolder = { opened += it }, onNotice = { notices += it }) { closed = true }
        assertEquals(listOf("createFolder:通勤"), controller.calls)
        assertTrue(closed)
        assertEquals(controller.library.value.folders.last().id, opened.single())
        assertTrue(notices.isEmpty())
    }

    @Test fun homeLongPressOffersManagementWithoutOpeningOrWriting() {
        home()
        val name = controller.library.value.folders.first().name
        compose.onNodeWithText(name).performTouchInput { longClick() }
        compose.onNodeWithText("重命名文件夹").assertExists()
        compose.onNodeWithText("删除文件夹").assertExists()
        assertTrue(opened.isEmpty())
        assertTrue(controller.calls.isEmpty())
    }

    @Test fun homeFolderDeleteRequiresConfirmationAndUsesFolderCommand() {
        home()
        val folder = controller.library.value.folders.first()
        compose.onNodeWithText(folder.name).performTouchInput { longClick() }
        compose.onNodeWithText("删除文件夹").performClick()
        compose.onNodeWithText("音频保留在本地库，此文件夹的手机文件夹关联一并移除。").assertExists()
        assertTrue(controller.calls.isEmpty())
        compose.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(listOf("deleteFolder"), controller.calls)
        assertEquals(listOf("已删除文件夹，音频仍在本地库"), notices)
        assertTrue(opened.isEmpty())
    }

    @Test fun homeFolderDeleteCanBeCancelledWithoutWriting() {
        home()
        compose.onNodeWithText(controller.library.value.folders.first().name).performTouchInput { longClick() }
        compose.onNodeWithText("删除文件夹").performClick()
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertTrue(controller.calls.isEmpty())
        assertTrue(notices.isEmpty())
    }

    @Test fun homeTapStillOpensTheChosenFolder() {
        home()
        val folder = controller.library.value.folders.first()
        compose.onNodeWithText(folder.name).performClick()
        assertEquals(listOf(folder.id), opened)
        assertTrue(controller.calls.isEmpty())
    }

    @Test fun homeDotsOpenTheSameMenuAndMoveUsesTheChosenFolder() {
        home()
        val folder = controller.library.value.folders.first()
        compose.onNodeWithContentDescription("文件夹操作：${folder.name}").performClick()
        compose.onNodeWithText("移到最前").assertIsNotEnabled()
        compose.onNodeWithText("移到最后").performClick()
        compose.waitForIdle()
        assertEquals(listOf("moveFolder:${folder.id}:false"), controller.calls)
        assertEquals(folder.id, controller.library.value.folders.last().id)
        assertTrue(opened.isEmpty())
        compose.onNodeWithContentDescription("文件夹操作：${folder.name}").performClick()
        compose.onNodeWithText("移到最后").assertIsNotEnabled()
        compose.onNodeWithText("移到最前").performClick()
        compose.waitForIdle()
        assertEquals(folder.id, controller.library.value.folders.first().id)
    }

    @Test fun homeOffersNewFolder() {
        home()
        compose.onNodeWithText("新建").assertExists()
    }

    @Test fun nameFieldExplainsABadName() {
        show {
            var value by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(""))
            }
            LocalNameField(value, { value = it }, nameProblem(value.text), saving = false)
        }
        compose.onNodeWithText("名称不能为空").assertDoesNotExist()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("  ")
        compose.waitForIdle()
        compose.onNodeWithText("名称不能为空").assertExists()
        compose.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("通勤")
        compose.waitForIdle()
        compose.onNodeWithText("名称不能为空").assertDoesNotExist()
    }

    @Test fun importMenuOffersThreeWaysAndSwitchesTheSaveMode() {
        folder()
        compose.onNodeWithContentDescription("添加音频").performClick()
        compose.waitForIdle()
        compose.onAllNodes(isPopup()).assertCountEquals(1)
        listOf("选择文件", "关联手机文件夹", "一次性导入整个文件夹").forEach {
            compose.onNode(hasText(it) and hasAnyAncestor(isPopup())).assertExists()
        }
        compose.onNode(hasText("复制到 Musxi") and hasAnyAncestor(isPopup())).assertExists()
        capture("local_audio_menu_import")
        compose.onNode(hasText("保存方式") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        // The menu stays open and now offers the other mode with its own sentence.
        compose.onNode(hasText("使用原文件") and hasAnyAncestor(isPopup())).assertExists()
        compose.onNode(hasText(importModeHint(tech.musxi.core.localaudio.LocalImportMode.REFERENCE)) and hasAnyAncestor(isPopup())).assertExists()
    }

    @Test fun tappingARowPlaysItInItsFolder() {
        folder()
        compose.onNodeWithText("第二夜 · 壁炉").performClick()
        assertEquals(listOf(FakeLocalAudioController.Play(sleep, localId(2), false)), controller.plays)
        compose.onNodeWithText("从头播放").performClick()
        assertEquals(FakeLocalAudioController.Play(sleep, null, true), controller.plays.last())
        compose.onNodeWithText("继续播放").performClick()
        assertEquals(FakeLocalAudioController.Play(sleep, null, false), controller.plays.last())
    }

    @Test fun tappingAnUnfiledRowPlaysItAlone() {
        folder(null)
        compose.onNodeWithText("散落的录音").performClick()
        assertEquals(listOf(FakeLocalAudioController.Play(null, localId(4), false)), controller.plays)
        // No folder, so nothing to add into or edit.
        compose.onNodeWithContentDescription("添加音频").assertDoesNotExist()
        compose.onNodeWithContentDescription("文件夹操作").assertDoesNotExist()
    }

    @Test fun playWaitsForThePlaybackService() {
        controller.connected.value = false
        folder()
        compose.onNodeWithText("第一夜 · 海边的风").performClick()
        assertTrue(controller.plays.isEmpty())
        assertEquals(listOf("播放服务还没准备好，请稍后再试"), notices)
    }

    @Test fun rowMenuShowsItsActions() {
        folder()
        compose.onAllNodesWithContentDescription("更多操作")[1].performClick()
        compose.waitForIdle()
        listOf("从头播放这一条", "重命名", "加入其他文件夹", "移出此文件夹", "重新关联", "检查来源", "从本地库删除").forEach {
            compose.onNode(hasText(it) and hasAnyAncestor(isPopup())).assertExists()
        }
        capture("local_audio_menu_row")
    }

    @Test fun folderMenuShowsItsActions() {
        folder()
        compose.onNodeWithContentDescription("文件夹操作").performClick()
        compose.waitForIdle()
        listOf("重命名文件夹", "每次从头播放", "已关联的手机文件夹", "删除文件夹").forEach {
            compose.onNode(hasText(it) and hasAnyAncestor(isPopup())).assertExists()
        }
        capture("local_audio_menu_folder")
        compose.onNode(hasText("每次从头播放") and hasAnyAncestor(isPopup())).performClick()
        assertEquals(listOf("setContinuePlayback:false"), controller.calls)
    }

    private fun pickTwo() {
        compose.onNodeWithText("第一夜 · 海边的风").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("第三夜 · 雨声与低语").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("已选 2 条").assertExists()
    }

    @Test fun batchAddUsesTheCurrentRevision() {
        controller.library.value = controller.library.value.copy(revision = 60, organizationRevision = 42, progressRevision = 18)
        folder()
        pickTwo()
        assertEquals(true, selections.last())
        compose.onNodeWithText("加入").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("有声书") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertEquals(listOf(FakeLocalAudioController.Batch("add", localId(101), listOf(localId(1), localId(3)), 42)), controller.batches)
        // Done: picking ends and the dock may come back.
        assertEquals(false, selections.last())
    }

    @Test fun staleStateIsCheckedAndRetriedOnce() {
        folder()
        pickTwo()
        controller.batchErrors += LocalAudioError.STALE_STATE
        // A real organization edit moved the organization revision while the attempt was in flight.
        controller.beforeBatchAnswer = {
            controller.library.value = controller.library.value.copy(revision = 20, organizationRevision = 8)
            controller.beforeBatchAnswer = {}
        }
        compose.onNodeWithText("移到").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("有声书") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertEquals(listOf(7L, 8L), controller.batches.map { it.revision })
        assertTrue(controller.batches.all { it.action == "move" })
    }

    @Test fun aSecondStaleStateIsReportedNotRetried() {
        folder()
        pickTwo()
        controller.batchErrors += LocalAudioError.STALE_STATE
        controller.batchErrors += LocalAudioError.STALE_STATE
        compose.onNodeWithText("加入").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("有声书") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertEquals(2, controller.batches.size)
        assertEquals("列表刚刚更新，请再试一次", notices.last())
    }

    @Test fun deleteAsksFirst() {
        folder()
        pickTwo()
        compose.onNodeWithText("删除").performClick()
        compose.waitForIdle()
        assertTrue(controller.calls.none { it.startsWith("deleteAudio") })
        compose.onNode(isDialog()).assertExists()
        compose.onNode(hasText("会删除这些音频的进度、书签和自定义名称。") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNode(hasText("不会删除手机里的原文件；Musxi 中的副本会被清理。") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(listOf("deleteAudio:${localId(1)}", "deleteAudio:${localId(3)}"), controller.calls)
    }

    @Test fun removeAsksFirst() {
        folder()
        pickTwo()
        compose.onNodeWithText("移出").performClick()
        compose.waitForIdle()
        assertTrue(controller.batches.isEmpty())
        compose.onNode(hasText("移出") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals("remove", controller.batches.single().action)
    }

    @Test fun rowRemoveAsksFirstToo() {
        folder()
        compose.onAllNodesWithContentDescription("更多操作")[1].performClick()
        compose.waitForIdle()
        compose.onNode(hasText("移出此文件夹") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertTrue(controller.batches.isEmpty())
        assertTrue(controller.calls.none { it.startsWith("removeFromFolder") })
        compose.onNode(hasText("移出") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(1, controller.batches.single().ids.size)
    }

    @Test fun theResumeCardHidesWhileLocalAudioPlays() {
        controller.restoreState.value = tech.musxi.player.localaudio.LocalAudioRestoreState(ready = true, available = true)
        show {
            LocalAudioHomeRoute(controller, bottomInset = 0.dp, nowPlayingFolderId = sleep,
                onOpenFolder = {}, onOpenUnfiled = {}, onNotice = {}, localPlaying = true)
        }
        compose.onNodeWithText("上次的本地播放列表").assertDoesNotExist()
    }

    @Test fun folderSearchUsesScopeAndFiltersAndClearsOnClose() {
        folder()
        compose.onNodeWithContentDescription("在文件夹中搜索").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("雨声")
        compose.mainClock.advanceTimeBy(350L)
        compose.waitForIdle()
        assertEquals(sleep, controller.searches.last().folderId)
        assertEquals("雨声", controller.searches.last().text)
        assertEquals("找到 1 条", compose.onNodeWithText("找到 1 条").let { it.assertExists(); "找到 1 条" })

        compose.onNodeWithText("在听").performClick()
        compose.waitForIdle()
        assertEquals(LocalAudioProgressFilter.IN_PROGRESS, controller.searches.last().progress)

        compose.onNodeWithText("只看有书签").performClick()
        compose.waitForIdle()
        assertTrue(controller.searches.last().bookmarkedOnly)

        val clearsBefore = controller.clearSearchCalls
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        assertTrue(controller.clearSearchCalls > clearsBefore)
    }

    @Test fun unfiledSearchSetsUnfiledOnly() {
        folder(id = null)
        compose.onNodeWithContentDescription("在文件夹中搜索").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("散落")
        compose.mainClock.advanceTimeBy(350L)
        compose.waitForIdle()
        val req = controller.searches.last()
        assertNull(req.folderId)
        assertTrue(req.unfiledOnly)
        assertEquals("散落", req.text)
    }

    @Test fun searchPaginationCarriesPreviousTokenAndStaleStateStopsRetrying() {
        val items = controller.library.value.items
        val token0 = LocalAudioQueryToken(
            query = tech.musxi.core.localaudio.LocalAudioQuery(text = "夜", folderId = sleep, offset = 0, limit = 1),
            organizationRevision = controller.library.value.organizationRevision,
            progressRevision = null,
        )
        var failStale = false
        var failFirstPage2 = true
        controller.searchHandler = { req ->
            when {
                failStale -> Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE))
                req.offset == 0 -> Result.success(LocalAudioSearchPage(7L, 2, 0, listOf(items[0]), nextOffset = 1, token = token0))
                failFirstPage2 -> {
                    failFirstPage2 = false
                    Result.failure(LocalAudioFailure(LocalAudioError.READ_FAILED))
                }
                else -> Result.success(LocalAudioSearchPage(7L, 2, 1, listOf(items[1]), nextOffset = null, token = token0))
            }
        }
        folder()
        compose.onNodeWithContentDescription("在文件夹中搜索").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextReplacement("夜")
        compose.mainClock.advanceTimeBy(350L)
        compose.waitForIdle()
        // AutoLoadMore immediately attempts page 2 and hits the simulated failure, leaving the pill visible.
        assertEquals(2, controller.searches.size)
        assertEquals(token0, controller.searches[1].expectedToken)
        compose.onNodeWithText("加载更多").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(3, controller.searches.size)
        assertEquals(1, controller.searches[2].offset)
        assertEquals(token0, controller.searches[2].expectedToken)
        compose.onNodeWithText("第二夜 · 壁炉").assertExists()

        failStale = true
        compose.onNodeWithText("在听").performClick()
        compose.waitForIdle()
        assertEquals(4, controller.searches.size)
        compose.onNodeWithText("列表已变化，结果可能不是最新").assertExists()
        compose.onNodeWithText("第一夜 · 海边的风").assertExists()
    }

    @Test fun folderRuleSortConfirmsAndUsesMatchingVersionTokens() {
        folder()
        compose.onNodeWithContentDescription("文件夹操作").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("按规则排序") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("按标题（A → Z）") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertTrue(controller.sorts.isEmpty())
        compose.onNode(hasText("排序") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(1, controller.sorts.size)
        assertEquals(LocalAudioSort.TITLE, controller.sorts[0].sort)
        assertEquals(controller.library.value.organizationToken, controller.sorts[0].token)
        assertEquals("已按标题排序", notices.last())

        controller.library.value = controller.library.value.copy(revision = 9, organizationRevision = 8, progressRevision = 9)
        controller.sortResult = Result.success(LocalAudioSortResult(sleep, 3, changed = false))
        compose.onNodeWithContentDescription("文件夹操作").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("按规则排序") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("按最近播放（最新优先）") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("排序") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(2, controller.sorts.size)
        assertEquals(LocalAudioSort.LAST_PROGRESS, controller.sorts[1].sort)
        assertTrue(controller.sorts[1].descending)
        assertEquals(controller.library.value.fullToken, controller.sorts[1].token)
        assertEquals("顺序没有变化", notices.last())
    }

    private class FakePickerRegistry(
        private val onLaunchIntent: (Intent) -> Pair<Int, Intent?>,
    ) : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = this
        val launched = mutableListOf<Intent>()
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            val intent = input as Intent
            launched += intent
            val (code, data) = onLaunchIntent(intent)
            dispatchResult(requestCode, code, data)
        }
    }

    @Test fun cueAndUnavailableItemsHideExportInRowMenu() {
        val normal = LocalAudioItem(
            id = localId(1),
            metadata = LocalAudioMetadata(fileName = "normal.mp3", title = "普通曲目", durationMs = 60_000),
            mode = LocalImportMode.COPY,
            addedAtMs = 1,
        )
        val cue = LocalAudioItem(
            id = localId(2),
            metadata = LocalAudioMetadata(fileName = "album.flac", title = "CUE 分轨", durationMs = 60_000),
            mode = LocalImportMode.COPY,
            addedAtMs = 2,
            segment = LocalAudioSegment(0L, 60_000_000L, 1),
        )
        val missing = LocalAudioItem(
            id = localId(3),
            metadata = LocalAudioMetadata(fileName = "missing.mp3", title = "丢失曲目", durationMs = 60_000),
            mode = LocalImportMode.REFERENCE,
            availability = LocalAudioAvailability.MISSING,
            addedAtMs = 3,
        )
        controller.library.value = controller.library.value.copy(
            items = listOf(normal, cue, missing),
            members = listOf(
                LocalAudioMember(sleep, normal.id, 0),
                LocalAudioMember(sleep, cue.id, 1),
                LocalAudioMember(sleep, missing.id, 2),
            ),
        )
        folder()

        compose.onAllNodesWithContentDescription("更多操作")[0].performClick()
        compose.waitForIdle()
        compose.onNode(hasText("导出音频") and hasAnyAncestor(isPopup())).assertExists()
        compose.onNode(hasText("重命名") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("更多操作")[1].performClick()
        compose.waitForIdle()
        compose.onNode(hasText("检查来源") and hasAnyAncestor(isPopup())).assertExists()
        compose.onNode(hasText("导出音频") and hasAnyAncestor(isPopup())).assertDoesNotExist()
        compose.onNode(hasText("检查来源") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("更多操作")[2].performClick()
        compose.waitForIdle()
        compose.onNode(hasText("检查来源") and hasAnyAncestor(isPopup())).assertExists()
        compose.onNode(hasText("导出音频") and hasAnyAncestor(isPopup())).assertDoesNotExist()
    }

    @Test fun exportAudioForwardsFlagsAndMimeAndClearsRunId() {
        val targetUri = Uri.parse("content://doc/export/1")
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val registry = FakePickerRegistry {
            Activity.RESULT_OK to Intent().apply {
                data = targetUri
                addFlags(flags)
            }
        }
        val flac = LocalAudioItem(
            id = localId(1),
            metadata = LocalAudioMetadata(fileName = "dir/第一夜.flac", title = "第一夜", durationMs = 60_000),
            mode = LocalImportMode.COPY,
            addedAtMs = 1,
        )
        controller.library.value = controller.library.value.copy(
            items = listOf(flac),
            members = listOf(LocalAudioMember(sleep, flac.id, 0)),
        )
        // Stale terminal state from run 9 must never leak into run 10.
        controller.transfers.value = LocalAudioTransferState(
            running = false,
            cancelled = true,
            cleanupFailed = true,
            runId = 9L,
        )
        controller.nextTransferRunId = 10L
        controller.exportHandler = { audioId, uri, grantedFlags, result ->
            controller.transfers.value = LocalAudioTransferState(
                running = false,
                kind = LocalAudioTransferKind.AUDIO_EXPORT,
                completed = true,
                completedBytes = 2048L,
                expectedBytes = 2048L,
                runId = 10L,
            )
            result(Result.success(LocalAudioExportResult(audioId, 2048L)))
        }
        show {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                LocalAudioFolderRoute(
                    controller = controller,
                    folderId = sleep,
                    bottomInset = 0.dp,
                    nowPlayingAudioId = null,
                    onBack = {},
                    onNotice = { notices += it },
                    onSelectionChange = {},
                )
            }
        }

        compose.onAllNodesWithContentDescription("更多操作")[0].performClick()
        compose.waitForIdle()
        compose.onNode(hasText("导出音频") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()

        val launched = registry.launched.single()
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, launched.action)
        assertEquals("audio/flac", launched.type)
        assertEquals("dir第一夜.flac", launched.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals(listOf(FakeLocalAudioController.ExportCall(flac.id, targetUri, flags)), controller.exports)
        assertEquals(listOf(10L), controller.clearedTransferRunIds)
        assertFalse(notices.last().contains("未完成文件"))
        assertTrue(notices.last().contains("已导出音频"))
    }

    @Test fun cancelledTransferIsReportedAfterTheOriginPageLeaves() {
        val showOrigin = androidx.compose.runtime.mutableStateOf(true)
        controller.transfers.value = LocalAudioTransferState(
            runId = 10L, running = true, kind = LocalAudioTransferKind.AUDIO_EXPORT,
        )
        show {
            LocalTransferCancellationNotice(controller) { notices += it }
            if (showOrigin.value) LocalAudioFolderRoute(
                controller = controller, folderId = sleep, bottomInset = 0.dp, nowPlayingAudioId = null,
                onBack = {}, onNotice = { notices += it }, onSelectionChange = {},
            )
        }
        compose.runOnIdle {
            runTrackedTransfer<LocalAudioExportResult>(controller,
                start = { it(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED))) },
                onFinish = { result, _, _ -> assertEquals(LocalAudioError.LIMIT_REACHED, result.localError()) },
            )
            assertEquals(10L, controller.transfers.value.runId)
            showOrigin.value = false
        }
        compose.runOnIdle {
            controller.cancelTransfer()
            controller.transfers.value = controller.transfers.value.copy(running = false, cancelled = true, cleanupFailed = true)
        }
        compose.runOnIdle {
            assertEquals(listOf(10L), controller.clearedTransferRunIds)
            assertTrue(notices.single().contains("已取消导出"))
            assertTrue(notices.single().contains("未完成文件"))
        }
    }

    @Test fun homeBackupAndRestoreFlowHandlesPreviewConfirmStaleAndIgnoresStaleRun() {
        val backupUri = Uri.parse("content://doc/backup.musxiorg")
        val restoreUri = Uri.parse("content://doc/restore.musxiorg")
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val registry = FakePickerRegistry { intent ->
            val uri = if (intent.action == Intent.ACTION_CREATE_DOCUMENT) backupUri else restoreUri
            Activity.RESULT_OK to Intent().apply {
                data = uri
                addFlags(flags)
            }
        }
        // Pre-existing stale terminal run 50 must not leak or get cleared.
        controller.transfers.value = LocalAudioTransferState(
            running = false,
            cancelled = true,
            cleanupFailed = true,
            runId = 50L,
        )
        controller.nextTransferRunId = 51L
        controller.previewHandler = { _, result ->
            val runId = controller.nextTransferRunId++
            controller.transfers.value = LocalAudioTransferState(
                running = false,
                kind = LocalAudioTransferKind.ORGANIZATION_PREVIEW,
                completed = true,
                runId = runId,
            )
            result(
                Result.success(
                    LocalAudioRestorePreview(
                        backupId = localId(301),
                        expectedRevision = 7L,
                        matchedItems = 3,
                        unmatchedItems = 2,
                        folders = 2,
                        bookmarks = 4,
                        expectedVersion = LocalAudioVersionToken(7L),
                    ),
                ),
            )
        }
        show {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registry) {
                LocalAudioHomeRoute(
                    controller = controller,
                    bottomInset = 0.dp,
                    nowPlayingFolderId = null,
                    onOpenFolder = { opened += it },
                    onOpenUnfiled = { opened += "unfiled" },
                    onNotice = { notices += it },
                )
            }
        }

        // 1. Overflow button meets 48dp touch target and launches backup.
        compose.onNodeWithContentDescription("整理备份")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        compose.waitForIdle()
        compose.onNode(hasText("备份整理记录") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertEquals(listOf(FakeLocalAudioController.BackupCall(backupUri, flags)), controller.backups)
        assertTrue(notices.last().contains("备份仅含整理记录，音频文件需另行保存"))
        assertEquals(listOf(51L), controller.clearedTransferRunIds)

        // 2. Restore opens picker -> preview dialog -> confirm restore.
        compose.onNodeWithContentDescription("整理备份").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("从备份恢复") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        assertEquals(listOf(restoreUri), controller.previews)
        assertEquals(listOf(51L, 52L), controller.clearedTransferRunIds)
        compose.onNode(hasText("恢复整理记录？") and hasAnyAncestor(isDialog())).assertExists()
        compose.onNode(hasText("已有记录优先，音频需另行保存", substring = true) and hasAnyAncestor(isDialog())).assertExists()

        compose.onNode(hasText("恢复") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(FakeLocalAudioController.RestoreCall(localId(301), LocalAudioVersionToken(7L))),
            controller.restores,
        )
        assertEquals(listOf(51L, 52L, 53L), controller.clearedTransferRunIds)

        // 3. STALE_STATE during restore must not auto-retry and shows re-preview guidance.
        controller.restoreHandler = { _, _, result ->
            val runId = controller.nextTransferRunId++
            controller.transfers.value = LocalAudioTransferState(
                running = false,
                kind = LocalAudioTransferKind.ORGANIZATION_RESTORE,
                error = LocalAudioError.STALE_STATE,
                runId = runId,
            )
            result(Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE)))
        }
        compose.onNodeWithContentDescription("整理备份").performClick()
        compose.waitForIdle()
        compose.onNode(hasText("从备份恢复") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        compose.onNode(hasText("恢复") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(2, controller.restores.size)
        assertEquals("曲库刚刚更新，请重新选择备份文件预览后再恢复", notices.last())
        assertEquals(listOf(51L, 52L, 53L, 54L, 55L), controller.clearedTransferRunIds)
    }
}
