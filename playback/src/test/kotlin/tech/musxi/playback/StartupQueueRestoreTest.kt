package tech.musxi.playback

import org.junit.Assert.*
import org.junit.Test
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalImportMode

class StartupQueueRestoreTest {
    private val audio = LocalAudioItem("11111111-1111-1111-1111-111111111111",
        LocalAudioMetadata("sample.flac"), LocalImportMode.COPY, addedAtMs = 0)
    private val queue = LocalAudioPlaybackQueue(null, listOf(LocalAudioQueueEntry(audio, "0".repeat(64), 40)), 0, 40)

    @Test fun supersededStartupNeverInstallsItsQueue() {
        val restore = StartupQueueRestore()
        restore.begin(true)
        assertEquals(StartupQueueRestore.Outcome.SUPERSEDED,
            restore.complete(Result.success(queue), timelineUnchanged = false) { error("New queue already exists") })
        assertFalse(restore.pending)
    }

    @Test fun acceptedStartupClearsPendingBeforeInstallingAndConsumesTheCallbackOnce() {
        val restore = StartupQueueRestore()
        restore.begin(true)
        assertNull(restore.complete(Result.success(queue), timelineUnchanged = true) {
            assertFalse(restore.pending)
            assertSame(queue, it)
            true
        })
        assertEquals(StartupQueueRestore.Outcome.SUPERSEDED,
            restore.complete(Result.success(queue), timelineUnchanged = true) { error("Duplicate callback") })
    }
}
