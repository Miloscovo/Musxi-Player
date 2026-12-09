package tech.musxi.playback

import android.os.Handler
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.PlatformSessionAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tech.musxi.core.playback.SourceSelectionPhase

/** Binds both lyrics outputs to the service lifetime and the same authorized source lookup. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
internal class PlaybackLyricsPublishers(
    player: Player,
    session: MediaSession,
    main: Handler,
    host: PlaybackHost,
    scope: CoroutineScope,
    liveSource: () -> String?,
    ticket: () -> String?,
    canPublishStatusBar: () -> Boolean,
) : AutoCloseable {
    private val mediaCard = MediaCardLyricsPublisher(player, PlatformSessionAccess.getPlatformSession(session), main, liveSource)
    private val statusBar = host.statusBarLyricsBridge?.let { bridge ->
        StatusBarLyricsPublisher(player, main, liveSource = {
            val phase = host.sourceSelection.state.value.phase
            if (!canPublishStatusBar() || phase == SourceSelectionPhase.SEARCHING ||
                phase == SourceSelectionPhase.CHOOSING || phase == SourceSelectionPhase.FAILED) null
            else liveSource()
        }, ticket = ticket, delivery = bridge.open())
    }

    private val collections: List<Job> = listOfNotNull(
        scope.launch { host.mediaCardLyrics.collect(mediaCard::update) },
        statusBar?.let { publisher -> scope.launch { host.statusBarLyricsInput.collect(publisher::update) } },
    )

    fun refresh() { statusBar?.refresh() }

    override fun close() {
        collections.forEach { it.cancel() }
        mediaCard.close()
        statusBar?.close()
    }
}
