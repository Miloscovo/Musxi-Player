package tech.musxi.player.ui.localaudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.localaudio.LocalAudioAvailability
import tech.musxi.core.localaudio.LocalAudioBackupResult
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioExportResult
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioRestoreResult
import tech.musxi.core.localaudio.LocalAudioSegment
import tech.musxi.core.localaudio.LocalAudioTransferKind
import tech.musxi.core.localaudio.LocalAudioTransferState
import tech.musxi.core.localaudio.LocalImportMode

class LocalAudioTransferUiTest {

    private fun item(
        n: Int,
        fileName: String = "track$n.mp3",
        availability: LocalAudioAvailability = LocalAudioAvailability.AVAILABLE,
        segment: LocalAudioSegment? = null,
    ) = LocalAudioItem(
        id = localId(n),
        metadata = LocalAudioMetadata(fileName = fileName, title = "Track $n", durationMs = 60_000L),
        mode = LocalImportMode.COPY,
        availability = availability,
        addedAtMs = n.toLong(),
        segment = segment,
    )

    @Test fun cueSegmentAndUnavailableItemsHideExport() {
        val normal = item(1)
        val unavailable = item(2, availability = LocalAudioAvailability.MISSING)
        val cueTrack = item(3, fileName = "album.flac", segment = LocalAudioSegment(0L, 60_000_000L, 1))

        assertTrue(canExportLocalItem(normal, unavailable = false))
        assertFalse(canExportLocalItem(normal, unavailable = true))
        assertFalse(canExportLocalItem(cueTrack, unavailable = false))

        val index = LocalLibraryIndex(
            LocalAudioLibraryState(
                ready = true,
                revision = 1,
                items = listOf(normal, unavailable, cueTrack),
            ),
        )
        assertTrue(index.row(normal.id)!!.canExport)
        assertFalse(index.row(unavailable.id)!!.canExport)
        assertFalse(index.row(cueTrack.id)!!.canExport)
    }

    @Test fun suggestedExportTargetSanitizesNameAndForwardsMime() {
        val flac = item(1, fileName = "dir/sub\\第一夜.flac")
        val (flacName, flacMime) = suggestedExportTarget(flac)
        assertEquals("dirsub第一夜.flac", flacName)
        assertEquals("audio/flac", flacMime)
        assertTrue(flacName.none { it == '/' || it == '\\' })
        LocalAudioLimits.requireName(flacName)

        val slashesOnly = item(2, fileName = "//\\\\")
        val (fallbackName, fallbackMime) = suggestedExportTarget(slashesOnly)
        assertEquals("audio.bin", fallbackName)
        assertEquals("application/octet-stream", fallbackMime)

        val m4a = item(3, fileName = "episode.m4a")
        assertEquals("episode.m4a" to "audio/mp4", suggestedExportTarget(m4a))
    }

    @Test fun transferProgressTextCoversAllKindsAndByteCounts() {
        assertEquals("", transferProgressText(LocalAudioTransferState(running = false, kind = LocalAudioTransferKind.AUDIO_EXPORT)))
        assertEquals(
            "正在导出音频… 512 B / 2.0 KB",
            transferProgressText(
                LocalAudioTransferState(
                    running = true,
                    kind = LocalAudioTransferKind.AUDIO_EXPORT,
                    completedBytes = 512L,
                    expectedBytes = 2048L,
                ),
            ),
        )
        assertEquals(
            "正在导出音频… 0 B / 1.0 KB",
            transferProgressText(
                LocalAudioTransferState(
                    running = true,
                    kind = LocalAudioTransferKind.AUDIO_EXPORT,
                    completedBytes = 0L,
                    expectedBytes = 1024L,
                ),
            ),
        )
        assertEquals(
            "正在备份整理记录…",
            transferProgressText(LocalAudioTransferState(running = true, kind = LocalAudioTransferKind.ORGANIZATION_BACKUP)),
        )
        assertEquals(
            "正在读取备份…",
            transferProgressText(LocalAudioTransferState(running = true, kind = LocalAudioTransferKind.ORGANIZATION_PREVIEW)),
        )
        assertEquals(
            "正在恢复整理记录…",
            transferProgressText(LocalAudioTransferState(running = true, kind = LocalAudioTransferKind.ORGANIZATION_RESTORE)),
        )
    }

    @Test fun exportAndBackupNoticesHandleSuccessBusyCancelAndCleanupFailed() {
        val okExport = exportResultNotice(Result.success(LocalAudioExportResult(localId(1), 2048L)), cancelled = false, cleanupFailed = false)
        assertTrue(okExport.contains("已导出音频"))
        assertFalse(okExport.contains("未完成文件"))

        assertEquals(
            "已有任务在进行，请稍后重试",
            exportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)), cancelled = false, cleanupFailed = false),
        )
        assertEquals(
            "已取消导出；目标位置可能留有未完成文件，请前往检查",
            exportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)), cancelled = true, cleanupFailed = true),
        )
        assertEquals(
            "所选位置不可用，请新建一个空文件；目标位置可能留有未完成文件，请前往检查",
            exportResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.INVALID_TARGET)), cancelled = false, cleanupFailed = true),
        )

        val okBackup = backupResultNotice(Result.success(LocalAudioBackupResult(localId(10), items = 12, folders = 3)), cancelled = false, cleanupFailed = false)
        assertTrue(okBackup.contains("备份仅含整理记录，音频文件需另行保存"))
        assertEquals(
            "已取消备份；目标位置可能留有未完成文件，请前往检查",
            backupResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)), cancelled = true, cleanupFailed = true),
        )
    }

    @Test fun restorePreviewBodyAndRestoreNoticesIncludeUnmatchedAndStaleWording() {
        val preview = LocalAudioRestorePreview(
            backupId = localId(20),
            expectedRevision = 7L,
            matchedItems = 8,
            unmatchedItems = 3,
            folders = 2,
            bookmarks = 5,
        )
        val body = restorePreviewBody(preview)
        assertTrue(body.contains("8"))
        assertTrue(body.contains("3"))
        assertTrue(body.contains("2"))
        assertTrue(body.contains("5"))
        assertTrue(body.contains("播放进度与续播位置"))
        assertTrue(body.contains("音频需另行保存"))

        val withUnmatched = restoreResultNotice(
            Result.success(LocalAudioRestoreResult(localId(20), matchedItems = 8, unmatchedItems = 3, addedFolders = 1, addedMemberships = 4, addedBookmarks = 2)),
            cancelled = false,
        )
        assertTrue(withUnmatched.contains("3 条音频未在本机找到"))

        val allMatched = restoreResultNotice(
            Result.success(LocalAudioRestoreResult(localId(20), matchedItems = 8, unmatchedItems = 0, addedFolders = 1, addedMemberships = 4, addedBookmarks = 2)),
            cancelled = false,
        )
        assertFalse(allMatched.contains("未在本机找到"))

        assertEquals(
            "曲库刚刚更新，请重新选择备份文件预览后再恢复",
            restoreResultNotice(Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE)), cancelled = false),
        )
    }

    @Test fun runIdLifecycleIgnoresStaleAndConcurrentRunsAndClearsMatchingRun() {
        // Stale runId or still-running state must never leak terminal flags.
        assertEquals(
            false to false,
            transferFlagsForRun(
                LocalAudioTransferState(running = false, cancelled = true, cleanupFailed = true, runId = 1L),
                runId = 2L,
            ),
        )
        assertEquals(
            false to false,
            transferFlagsForRun(
                LocalAudioTransferState(running = true, cancelled = true, cleanupFailed = true, runId = 2L),
                runId = 2L,
            ),
        )
        assertEquals(
            true to true,
            transferFlagsForRun(
                LocalAudioTransferState(running = false, cancelled = true, cleanupFailed = true, runId = 2L),
                runId = 2L,
            ),
        )

        val controller = FakeLocalAudioController()
        // Pre-existing stale terminal state from run 99 must not be read when a new call is rejected as busy.
        controller.transfers.value = LocalAudioTransferState(
            running = false,
            cancelled = true,
            cleanupFailed = true,
            runId = 99L,
        )
        var rejectedFlags: Pair<Boolean, Boolean>? = null
        val rejectedRunId = runTrackedTransfer<LocalAudioExportResult>(
            controller = controller,
            start = { done ->
                // Simulates LIMIT_REACHED: transfers.value is unchanged (runId stays 99).
                done(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
            },
            onFinish = { _, cancelled, cleanupFailed ->
                rejectedFlags = cancelled to cleanupFailed
            },
        )
        assertEquals(0L, rejectedRunId)
        assertEquals(false to false, rejectedFlags)
        assertTrue(controller.clearedTransferRunIds.isEmpty())

        // Accepted async run: captures runId 100, reads its own cleanupFailed, and clears 100.
        var pendingDone: ((Result<LocalAudioExportResult>) -> Unit)? = null
        var acceptedFlags: Pair<Boolean, Boolean>? = null
        val activeRunId = runTrackedTransfer<LocalAudioExportResult>(
            controller = controller,
            start = { done ->
                controller.transfers.value = LocalAudioTransferState(
                    running = true,
                    kind = LocalAudioTransferKind.AUDIO_EXPORT,
                    runId = 100L,
                )
                pendingDone = done
            },
            onFinish = { _, cancelled, cleanupFailed ->
                acceptedFlags = cancelled to cleanupFailed
            },
        )
        assertEquals(100L, activeRunId)
        controller.transfers.value = LocalAudioTransferState(
            running = false,
            kind = LocalAudioTransferKind.AUDIO_EXPORT,
            error = LocalAudioError.STORAGE_FAILED,
            cleanupFailed = true,
            runId = 100L,
        )
        pendingDone!!.invoke(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
        assertEquals(false to true, acceptedFlags)
        assertEquals(listOf(100L), controller.clearedTransferRunIds)
    }
}
