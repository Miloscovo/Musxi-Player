package tech.musxi.player.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import tech.musxi.core.account.AccountPhase
import tech.musxi.player.MusxiApplication
import tech.musxi.playback.PlaybackConnectionPhase
import tech.musxi.playback.PlaybackState
import kotlin.coroutines.resume

internal class DesktopPlaybackRequests {
    private var revision = 0L

    fun begin(): Long = ++revision
    fun invalidate() { ++revision }
    fun isCurrent(token: Long): Boolean = token == revision
    fun finish(token: Long) { if (isCurrent(token)) invalidate() }
}

internal class DesktopQueueRestore(private val app: MusxiApplication) {
    private val requests = DesktopPlaybackRequests()
    fun invalidate() = requests.invalidate()

    /** A live queue wins if it was already visible at the time of the click. */
    suspend fun open(playWhenReady: Boolean, expectedMediaId: String? = null): DesktopPlaybackResult {
        val playback = app.playback
        val liveSlot = playback.currentGestureSlot()
        if (liveSlot != null && expectedMediaId != null && liveSlot.second != expectedMediaId) {
            PlaybackWidgetSync.refreshNow(app)
            return DesktopPlaybackResult.SUPERSEDED
        }
        val token = requests.begin()
        fun current() = requests.isCurrent(token)
        try {
            if (liveSlot != null) {
                val state = playback.state.value
                if (playWhenReady && (!state.playWhenReady || state.ended)) playback.resume()
                return DesktopPlaybackResult.READY
            }
            app.playbackJournal.accountChanged()
            app.localAudioPlayback.ensureJournalLoaded()
            val connected = withTimeoutOrNull(5_000L) {
                playback.state.first { (it.connected && !it.restoringLocalQueue) ||
                    it.connectionPhase == PlaybackConnectionPhase.FAILED || it.connectionPhase == PlaybackConnectionPhase.CLOSED }
            }
            if (!current()) return DesktopPlaybackResult.SUPERSEDED
            if (connected?.connected != true) return DesktopPlaybackResult.UNAVAILABLE

            val initialEpoch = playback.queueState.value.queueEpoch
            val initialSlot = playback.currentGestureSlot()
            fun queueUnchanged() = playback.queueState.value.queueEpoch == initialEpoch && playback.currentGestureSlot() == initialSlot
            withTimeoutOrNull(2_500L) {
                while (current() && (!app.localAudioPlayback.restoreState.value.ready || !app.localAudio.state.value.ready ||
                        app.accounts.states.value.values.any { it.phase == AccountPhase.VERIFYING || it.phase == AccountPhase.REVALIDATING } ||
                        app.playbackJournal.state.value.values.any { it.loading })) delay(50L)
            }
            if (!current() || !queueUnchanged()) return DesktopPlaybackResult.SUPERSEDED
            val candidate = currentWidgetResumeCandidate(app)
            if (candidate == null) {
                if (initialSlot == null) return DesktopPlaybackResult.UNAVAILABLE
                val state = playback.state.value
                return when (coldExistingSlotOutcome(playWhenReady, expectedMediaId, initialSlot.second, !state.playWhenReady || state.ended)) {
                    ColdSlotAction.SUPERSEDED -> DesktopPlaybackResult.SUPERSEDED
                    ColdSlotAction.RESUME -> {
                        playback.resume()
                        DesktopPlaybackResult.READY
                    }
                    ColdSlotAction.READY -> DesktopPlaybackResult.READY
                }
            }
            val local = app.localAudioPlayback.savedQueue.value
            val online = app.playbackJournal.state.value
            val result = awaitDesktopRestore(20_000L, ::current) { active, complete ->
                val canInstall = { active() && queueUnchanged() }
                when (val source = candidate.source) {
                    WidgetResumeSource.Local -> {
                        if (local == null) complete(Result.failure(IllegalStateException("Local queue unavailable")))
                        else app.restoreLocalFromDesktop(local, playWhenReady, canInstall, complete)
                    }
                    is WidgetResumeSource.Online -> {
                        val saved = online[source.platform]?.queue
                        val account = app.accounts.playbackIdentity(source.platform)
                        if (saved == null || account?.verified != true) {
                            complete(Result.failure(IllegalStateException("Online queue unavailable")))
                        } else {
                            app.playbackJournal.cancelRestore()
                            app.localAudioPlayback.cancelPendingPlay()
                            app.queuePlayback.restore(saved, { queue, snapshot, done ->
                                playback.restoreQueue(queue, snapshot, playWhenReady, {
                                    canInstall() && app.accounts.playbackIdentity(source.platform) == account
                                }, done)
                            }, complete)
                        }
                    }
                }
            }
            if (result == DesktopPlaybackResult.UNAVAILABLE && !queueUnchanged()) return DesktopPlaybackResult.SUPERSEDED
            return result
        } finally {
            requests.finish(token)
            PlaybackWidgetSync.refreshNow(app)
        }
    }
}

internal enum class DesktopPlaybackResult { READY, UNAVAILABLE, SUPERSEDED }

internal enum class ColdSlotAction { RESUME, READY, SUPERSEDED }

internal fun coldExistingSlotOutcome(
    playWhenReady: Boolean,
    expectedMediaId: String?,
    slotMediaId: String?,
    needsResume: Boolean,
): ColdSlotAction = when {
    expectedMediaId != null && slotMediaId != expectedMediaId -> ColdSlotAction.SUPERSEDED
    playWhenReady && needsResume -> ColdSlotAction.RESUME
    else -> ColdSlotAction.READY
}

internal suspend fun awaitDesktopRestore(
    timeoutMs: Long,
    isCurrent: () -> Boolean,
    submit: (() -> Boolean, (Result<Unit>) -> Unit) -> Unit,
): DesktopPlaybackResult {
    val accepted = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            submit({ continuation.isActive && isCurrent() }) { result ->
                if (continuation.isActive) continuation.resume(result.isSuccess)
            }
        }
    }
    return when {
        !isCurrent() -> DesktopPlaybackResult.SUPERSEDED
        accepted == true -> DesktopPlaybackResult.READY
        else -> DesktopPlaybackResult.UNAVAILABLE
    }
}

/** Resolve one desktop request against the first usable queue, never a later replacement. */
internal suspend fun awaitDesktopPlayback(
    states: StateFlow<PlaybackState>,
    expectedMediaId: String? = null,
    timeoutMs: Long = 4_000L,
): PlaybackState? {
    val state = withTimeoutOrNull(timeoutMs) {
        states.first {
            (it.connected && (it.mediaId != null || !it.restoringLocalQueue)) ||
                it.connectionPhase == PlaybackConnectionPhase.FAILED ||
                it.connectionPhase == PlaybackConnectionPhase.CLOSED
        }
    } ?: return null
    return state.takeIf { it.connected && it.mediaId != null && (expectedMediaId == null || it.mediaId == expectedMediaId) }
}

/** Observable confirmation signal emitted when a launcher confirms pinning a Musxi widget. */
internal object WidgetPinFeedback {
    private val mutablePinnedCount = MutableStateFlow(0)
    val pinnedCount: StateFlow<Int> = mutablePinnedCount.asStateFlow()

    internal fun notifyPinned() {
        mutablePinnedCount.value = mutablePinnedCount.value + 1
    }

    internal fun resetForTest() {
        mutablePinnedCount.value = 0
    }
}

/** The Launcher holds an immutable PendingIntent; ordinary apps cannot call this receiver. */
class DesktopPlaybackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? MusxiApplication ?: return
        val action = intent.action ?: return
        if (action == ACTION_WIDGET_PINNED) {
            WidgetPinFeedback.notifyPinned()
            PlaybackWidgetSync.ensureStarted(app)
            PlaybackWidgetSync.refreshNow(app)
            return
        }
        val mediaId = intent.data?.lastPathSegment ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                // RemoteViews can outlive the process. A cold PLAY must restore the
                // latest journal even when the old button still names a track.
                if (action == ACTION_PLAY) {
                    withTimeoutOrNull(9_000L) { app.desktopQueueRestore.open(true, mediaId) }
                    return@launch
                }
                val state = awaitDesktopPlayback(app.playback.state, mediaId) ?: return@launch
                // Recheck after a suspended collector resumes, and never skip a newer track/queue.
                if (app.playback.state.value.mediaId != state.mediaId || !app.playback.state.value.connected) return@launch
                when (action) {
                    ACTION_PAUSE -> app.playback.pause()
                    ACTION_PREVIOUS -> if (state.hasPrevious) app.playback.previous()
                    ACTION_NEXT -> if (state.hasNext) app.playback.next()
                }
            } finally {
                pending.finish()
            }
        }
    }

    internal companion object {
        const val ACTION_PLAY = "tech.musxi.player.widget.PLAY"
        const val ACTION_PAUSE = "tech.musxi.player.widget.PAUSE"
        const val ACTION_PREVIOUS = "tech.musxi.player.widget.PREVIOUS"
        const val ACTION_NEXT = "tech.musxi.player.widget.NEXT"
        const val ACTION_WIDGET_PINNED = "tech.musxi.player.widget.PINNED"
    }
}
