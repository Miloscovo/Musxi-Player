package tech.musxi.player.ui.localaudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.localaudio.LocalAudioAvailability
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioImportResult
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.core.localaudio.LocalAudioRecoveryAction
import tech.musxi.core.localaudio.LocalAudioSort
import tech.musxi.core.localaudio.LocalAudioSortResult
import tech.musxi.core.localaudio.LocalAudioSourceCheckResult
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.playback.PlaybackState
import tech.musxi.player.ui.player.PlayerStatus
import tech.musxi.player.ui.player.localAudioErrorText
import tech.musxi.player.ui.player.playerUiOf
import tech.musxi.player.ui.player.subtitleOf
import tech.musxi.player.ui.player.thirdLineOf

class LocalAudioSearchUiTest {
    @Test fun sanitizeSearchTextStripsControlCharsAndCapsLength() {
        val raw = "a\u0000b\nc" + "x".repeat(300)
        val clean = sanitizeLocalSearchText(raw)
        assertEquals(256, clean.length)
        assertFalse(clean.any { it.isISOControl() && !it.isWhitespace() })
        assertTrue(clean.startsWith("ab\nc"))
    }

    @Test fun buildLocalSearchQueryClampsBoundsAndScope() {
        val qFolder = buildLocalSearchQuery(
            filter = LocalSearchFilter(query = "  雨声  ", progress = LocalAudioProgressFilter.IN_PROGRESS, bookmarkedOnly = true),
            folderId = localId(100),
            unfiledOnly = true,
            offset = -10,
            limit = 999,
        )
        assertEquals("雨声", qFolder.text)
        assertEquals(localId(100), qFolder.folderId)
        assertFalse(qFolder.unfiledOnly)
        assertEquals(0, qFolder.offset)
        assertEquals(200, qFolder.limit)
        assertEquals(LocalAudioProgressFilter.IN_PROGRESS, qFolder.progress)
        assertTrue(qFolder.bookmarkedOnly)

        val qUnfiled = buildLocalSearchQuery(
            filter = LocalSearchFilter(query = "散落"),
            folderId = null,
            unfiledOnly = true,
            offset = LocalAudioLimits.MAX_ITEMS + 50,
            limit = 0,
        )
        assertNull(qUnfiled.folderId)
        assertTrue(qUnfiled.unfiledOnly)
        assertEquals(LocalAudioLimits.MAX_ITEMS, qUnfiled.offset)
        assertEquals(1, qUnfiled.limit)
    }

    @Test fun searchNotesCoverFoundEmptyStaleAndError() {
        val filter = LocalSearchFilter(query = "雨声")
        assertNull(localSearchNote(LocalFolderSearchUi(open = false, filter = filter)))
        assertNull(localSearchNote(LocalFolderSearchUi(open = true, filter = filter, answered = false)))
        assertEquals(
            "找到 3 条",
            localSearchNote(LocalFolderSearchUi(open = true, filter = filter, answered = true, total = 3, rows = listOf(dummyRow()))),
        )
        assertNull(
            localSearchNote(LocalFolderSearchUi(open = true, filter = filter, answered = true, rows = emptyList())),
        )
        assertEquals(
            "列表已变化，结果可能不是最新",
            localSearchNote(LocalFolderSearchUi(open = true, filter = filter, answered = true, stale = true, rows = listOf(dummyRow()))),
        )
        assertEquals(
            "读取失败",
            localSearchNote(LocalFolderSearchUi(open = true, filter = filter, errorText = "读取失败")),
        )
    }

    @Test fun ruleSortOptionsExcludeManualAndMarkLastProgressDependency() {
        assertTrue(LocalRuleSortOption.entries.none { it.sort == LocalAudioSort.MANUAL })
        assertTrue(LocalRuleSortOption.LAST_PROGRESS_DESC.dependsOnProgress)
        assertTrue(LocalRuleSortOption.LAST_PROGRESS_DESC.descending)
        assertFalse(LocalRuleSortOption.TITLE_ASC.dependsOnProgress)
        assertEquals("顺序没有变化", sortFolderNotice(LocalRuleSortOption.TITLE_ASC, LocalAudioSortResult("id", 3, changed = false)))
        assertEquals("已按标题排序", sortFolderNotice(LocalRuleSortOption.TITLE_ASC, LocalAudioSortResult("id", 3, changed = true)))
    }

    @Test fun copyRequiredRecoveryActionSurfacesAcrossImportSourceCheckAndPlayback() {
        val importResults = listOf(
            LocalAudioImportResult(
                fileName = "track.dsf",
                error = LocalAudioError.READ_FAILED,
                recoveryAction = LocalAudioRecoveryAction.COPY_REQUIRED,
            ),
        )
        assertEquals(COPY_REQUIRED_IMPORT_TEXT, importNotice(importResults, LocalImportMode.REFERENCE))
        assertEquals(
            COPY_REQUIRED_IMPORT_TEXT,
            localImportErrorText(LocalAudioError.READ_FAILED, LocalImportMode.REFERENCE, LocalAudioRecoveryAction.COPY_REQUIRED),
        )

        val singleCheck = LocalAudioSourceCheckResult(
            audioId = localId(1),
            availability = LocalAudioAvailability.UNREADABLE,
            error = LocalAudioError.READ_FAILED,
            applied = true,
            recoveryAction = LocalAudioRecoveryAction.COPY_REQUIRED,
        )
        assertEquals(COPY_REQUIRED_IMPORT_TEXT, sourceCheckSummary(listOf(singleCheck)))
        assertEquals(COPY_REQUIRED_IMPORT_TEXT, singleCheckNotice(singleCheck))

        val okCheck = LocalAudioSourceCheckResult(
            audioId = localId(2),
            availability = LocalAudioAvailability.AVAILABLE,
            error = null,
            applied = true,
        )
        assertTrue(sourceCheckSummary(listOf(okCheck, singleCheck)).contains("1 条需要复制到 Musxi 里才能播放"))

        assertEquals(
            "这个文件需要复制到 Musxi 里才能播放",
            localAudioErrorText(LocalAudioError.READ_FAILED, LocalAudioRecoveryAction.COPY_REQUIRED),
        )

        val playbackState = PlaybackState(
            localAudio = LocalAudioItem(
                id = localId(9),
                metadata = LocalAudioMetadata(fileName = "dsd.dsf"),
                mode = LocalImportMode.REFERENCE,
                addedAtMs = 1L,
            ),
            error = "READ_FAILED",
            localError = LocalAudioError.READ_FAILED,
            localRecovery = LocalAudioRecoveryAction.COPY_REQUIRED,
        )
        val playerUi = playerUiOf(playbackState)
        assertEquals(PlayerStatus.FAILED, playerUi.status)
        assertEquals("这个文件需要复制到 Musxi 里才能播放", thirdLineOf(playerUi))
        assertEquals("这个文件需要复制到 Musxi 里才能播放", subtitleOf(playbackState))
    }

    private fun dummyRow() = LocalAudioRowUi(
        id = localId(1),
        title = "第一夜",
        subtitle = "10:00",
        listen = ListenState.Unplayed,
        unavailable = false,
        durationMs = 600_000,
        bookmarks = 0,
        canRelink = false,
    )
}
