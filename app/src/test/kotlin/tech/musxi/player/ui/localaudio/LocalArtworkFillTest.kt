package tech.musxi.player.ui.localaudio

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.localaudio.LocalAudioArtworkResult
import tech.musxi.player.localaudio.LocalAudioArtworkState

class LocalArtworkFillTest {

    private fun itemWithArtwork(
        n: Int,
        artworkKey: String? = null,
        custom: Boolean = false,
    ) = LocalAudioItem(
        id = localId(n),
        metadata = LocalAudioMetadata(
            fileName = "track-$n.mp3",
            title = "track-$n",
            artworkKey = artworkKey,
        ),
        mode = LocalImportMode.COPY,
        addedAtMs = n.toLong(),
        customArtworkKey = if (custom) (artworkKey ?: "d".repeat(64)) else null,
    )

    @Test
    fun allItemsHaveExistingOrCustomCoversReportsAlreadyCovered() {
        val existingKey = "a".repeat(64)
        val existingFile = File.createTempFile("art", ".jpg").apply { deleteOnExit() }
        val controller = FakeLocalAudioController(
            LocalAudioLibraryState(
                ready = true,
                revision = 3,
                items = listOf(
                    itemWithArtwork(1, artworkKey = existingKey, custom = false),
                    itemWithArtwork(2, artworkKey = null, custom = true),
                ),
            ),
        )
        controller.artworkFiles[existingKey] = existingFile
        val runner = LocalArtworkFillRunner(controller)
        val notices = mutableListOf<String>()

        runner.fillMissing(notices::add)

        assertFalse(runner.active)
        assertTrue(controller.fillArtworkCalls.isEmpty())
        assertEquals(listOf("已导入的本地音频均已有封面"), notices)
    }

    @Test
    fun chunksByMaxBatchSkipsDeletedAndReportsFoundCount() {
        val total = LocalAudioLimits.MAX_BATCH + 2
        val items = (1..total).map { itemWithArtwork(it) }
        val controller = FakeLocalAudioController(
            LocalAudioLibraryState(ready = true, revision = 10, items = items),
        )
        val runner = LocalArtworkFillRunner(controller)
        val notices = mutableListOf<String>()
        val pending = mutableListOf<Pair<List<String>, (Result<List<LocalAudioArtworkResult>>) -> Unit>>()
        controller.fillArtworkHandler = { ids, _, cb -> pending += ids to cb }

        runner.fillMissing(notices::add)
        assertTrue(runner.active)
        // Guard against re-entrant clicks while running.
        runner.fillMissing(notices::add)
        assertEquals(1, pending.size)
        assertEquals(LocalAudioLimits.MAX_BATCH, pending[0].first.size)

        // Delete the very last item before batch 2 runs; batch 2 should shrink from 2 to 1.
        controller.library.value = controller.library.value.copy(
            revision = 12, organizationRevision = 11,
            items = items.dropLast(1),
        )
        pending.removeAt(0).second(
            Result.success(listOf(LocalAudioArtworkResult(items[0].id, artworkKey = "b".repeat(64)))),
        )
        assertEquals(1, pending.size)
        assertEquals(listOf(items[LocalAudioLimits.MAX_BATCH].id), pending[0].first)
        assertEquals(11L, controller.fillArtworkCalls.last().expectedRevision)

        pending.removeAt(0).second(
            Result.success(listOf(LocalAudioArtworkResult(items[LocalAudioLimits.MAX_BATCH].id, artworkKey = "c".repeat(64)))),
        )
        assertFalse(runner.active)
        assertEquals(listOf("已补取 2 张封面"), notices)
    }

    @Test
    fun retriesStaleStateOnceAndStopsOnSecondFailureOrInvalidTarget() {
        val items = listOf(itemWithArtwork(1), itemWithArtwork(2))
        val controller = FakeLocalAudioController(
            LocalAudioLibraryState(ready = true, revision = 5, items = items),
        )
        val runner = LocalArtworkFillRunner(controller)
        val notices = mutableListOf<String>()
        var attempts = 0
        controller.fillArtworkHandler = { _, rev, cb ->
            attempts++
            if (attempts == 1) {
                controller.library.value = controller.library.value.copy(revision = rev + 1, organizationRevision = rev + 1)
                cb(Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE)))
            } else {
                cb(Result.success(emptyList()))
            }
        }

        runner.fillMissing(notices::add)
        assertEquals(listOf(5L, 6L), controller.fillArtworkCalls.map { it.expectedRevision })
        assertEquals(listOf("未找到新的封面"), notices)

        // Second consecutive STALE_STATE aborts with retry message.
        notices.clear()
        controller.fillArtworkHandler = { _, _, cb ->
            cb(Result.failure(LocalAudioFailure(LocalAudioError.STALE_STATE)))
        }
        runner.fillMissing(notices::add)
        assertFalse(runner.active)
        assertEquals(listOf("封面补取未能完成，请稍后重试"), notices)

        // INVALID_TARGET means auto artwork was turned off.
        notices.clear()
        controller.fillArtworkHandler = { _, _, cb ->
            cb(Result.failure(LocalAudioFailure(LocalAudioError.INVALID_TARGET)))
        }
        runner.fillMissing(notices::add)
        assertFalse(runner.active)
        assertEquals(listOf("读取本地封面已关闭，补取已停止"), notices)
    }

    @Test
    fun localArtworkFillTextFormatsRunningBetweenBatchesAndIdle() {
        assertNull(localArtworkFillText(LocalAudioArtworkState(running = false), active = false))
        assertEquals("补取中…", localArtworkFillText(LocalAudioArtworkState(running = false), active = true))
        assertEquals("补取中…", localArtworkFillText(LocalAudioArtworkState(running = true, total = 0), active = true))
        assertEquals(
            "补取中 3/12",
            localArtworkFillText(LocalAudioArtworkState(running = true, processed = 3, total = 12), active = true),
        )
    }
}
