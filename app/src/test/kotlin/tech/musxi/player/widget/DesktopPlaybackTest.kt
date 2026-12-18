package tech.musxi.player.widget

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.musxi.playback.PlaybackState

class DesktopPlaybackTest {
    @Test fun coldCommandWaitsForRestoreAndUsesOnlyTheNamedTrack() = runBlocking {
        val state = MutableStateFlow(PlaybackState())
        val pending = async(start = CoroutineStart.UNDISPATCHED) { awaitDesktopPlayback(state, "local:a") }
        state.value = PlaybackState(connected = true, restoringLocalQueue = true)
        kotlinx.coroutines.yield()
        assertFalse(pending.isCompleted)
        state.value = PlaybackState(connected = true, mediaId = "local:a")
        assertEquals("local:a", pending.await()?.mediaId)
    }

    @Test fun differentTrackAndSettledEmptyQueueRejectOldCommands() = runBlocking {
        val different = MutableStateFlow(PlaybackState(connected = true, mediaId = "local:b"))
        assertNull(awaitDesktopPlayback(different, "local:a"))
        assertNull(awaitDesktopPlayback(MutableStateFlow(PlaybackState(connected = true)), "local:a"))
    }

    @Test fun explicitRestoreWaitsForItsOwnAcknowledgement() = runBlocking {
        lateinit var acknowledge: (Result<Unit>) -> Unit
        lateinit var mayInstall: () -> Boolean
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            awaitDesktopRestore(1_000, { true }) { current, result -> mayInstall = current; acknowledge = result }
        }
        assertFalse(pending.isCompleted)
        assertTrue(mayInstall())
        acknowledge(Result.success(Unit))
        assertEquals(DesktopPlaybackResult.READY, pending.await())
        assertFalse(mayInstall())
    }

    @Test fun newPlaybackIntentInvalidatesThePendingDesktopInstallAndLateSuccess() = runBlocking {
        val requests = DesktopPlaybackRequests()
        val token = requests.begin()
        lateinit var acknowledge: (Result<Unit>) -> Unit
        lateinit var mayInstall: () -> Boolean
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            awaitDesktopRestore(1_000, { requests.isCurrent(token) }) { current, result ->
                mayInstall = current
                acknowledge = result
            }
        }
        requests.invalidate()
        assertFalse(mayInstall())
        acknowledge(Result.success(Unit))
        assertEquals(DesktopPlaybackResult.SUPERSEDED, pending.await())
        val next = requests.begin()
        requests.finish(token)
        assertTrue(requests.isCurrent(next))
    }

    @Test fun coldExistingSlotRejectsMismatchedExpectedMediaIdAndOnlyResumesWhenStopped() {
        assertEquals(ColdSlotAction.SUPERSEDED, coldExistingSlotOutcome(true, "local:a", "local:b", true))
        assertEquals(ColdSlotAction.READY, coldExistingSlotOutcome(true, "local:a", "local:a", false))
        assertEquals(ColdSlotAction.RESUME, coldExistingSlotOutcome(true, "local:a", "local:a", true))
        assertEquals(ColdSlotAction.READY, coldExistingSlotOutcome(false, null, "local:b", true))
    }
}
