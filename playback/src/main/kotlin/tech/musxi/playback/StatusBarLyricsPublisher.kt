package tech.musxi.playback

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import tech.musxi.core.lyrics.LrcParser
import tech.musxi.core.lyrics.LyricLine
import tech.musxi.core.lyrics.LyricsWordTimeline
import tech.musxi.core.lyrics.MediaCardLyricsTimeline
import kotlin.math.ceil

enum class StatusBarLyricsProtocol { LYRICON }

/** CONNECTED confirms the protocol handshake, not that a device is drawing the lyrics. */
enum class StatusBarLyricsConnection { IDLE, UNSUPPORTED, CONNECTING, CONNECTED, NOT_CONNECTED, UNAVAILABLE }

data class StatusBarLyricsStatus(
    val supportedProtocols: Set<StatusBarLyricsProtocol> = setOf(StatusBarLyricsProtocol.LYRICON),
    val connection: StatusBarLyricsConnection = StatusBarLyricsConnection.IDLE,
)

data class StatusBarLyricsInput(
    val document: MediaCardLyricsState = MediaCardLyricsState(),
    val includeTranslation: Boolean = false,
)

/** Application-owned status; only the live playback service may open a publisher. */
class StatusBarLyricsBridge internal constructor(
    private val supported: Boolean,
    private val createChannel: (() -> Unit) -> StatusBarLyricsChannel,
) {
    constructor(context: Context) : this(android.os.Build.VERSION.SDK_INT >= 28, { wake ->
        LyriconLyricsChannel(context.applicationContext, wake)
    })

    private val mutable = MutableStateFlow(StatusBarLyricsStatus())
    val status = mutable.asStateFlow()
    private var owner = 0L

    @Synchronized
    internal fun open(): StatusBarLyricsDelivery {
        val generation = ++owner
        mutable.value = StatusBarLyricsStatus()
        return StatusBarLyricsDelivery(supported, createChannel, status = { connection ->
            synchronized(this) {
                if (generation == owner) mutable.value = StatusBarLyricsStatus(connection = connection)
            }
        })
    }
}

internal data class StatusBarLyricFrame(
    val slot: Long,
    val line: LyricLine,
    val nextTimeMs: Long?,
    val offsetMs: Long,
    val positionMs: Long,
    val elapsedRealtimeMs: Long,
    val speed: Float,
)

internal interface StatusBarLyricsChannel : AutoCloseable {
    val connection: StatusBarLyricsConnection
    val connectionGeneration: Long get() = 0
    fun send(frame: StatusBarLyricFrame): Boolean
    fun clear()
}

/** At most one IPC in flight and one pending state; no Binder or JSON work on the player thread. */
internal class StatusBarLyricsDelivery(
    private val supported: Boolean,
    private val createChannel: (() -> Unit) -> StatusBarLyricsChannel,
    private val status: (StatusBarLyricsConnection) -> Unit,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
) : AutoCloseable {
    private data class Desired(val enabled: Boolean = false, val frame: StatusBarLyricFrame? = null, val closed: Boolean = false)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var desired = Desired()

    init {
        scope.launch {
            var channel: StatusBarLyricsChannel? = null
            var attempted = false
            var sent: StatusBarLyricFrame? = null
            var sentConnection = 0L
            fun clearFrame() {
                if (sent != null) runCatching { channel?.clear() }
                sent = null
            }
            fun disconnect() {
                clearFrame()
                runCatching { channel?.close() }
                channel = null
                attempted = false
            }
            try {
                for (ignored in wake) {
                    val next = desired
                    if (next.closed) break
                    if (!next.enabled || !supported) {
                        disconnect()
                        status(if (next.enabled) StatusBarLyricsConnection.UNSUPPORTED else StatusBarLyricsConnection.IDLE)
                        continue
                    }
                    val frame = next.frame
                    if (frame != null && !attempted) {
                        attempted = true
                        channel = runCatching { createChannel { wake.trySend(Unit) } }.getOrNull()
                    }
                    val active = channel
                    val connection = runCatching { active?.connection }.getOrNull() ?: when {
                        attempted -> StatusBarLyricsConnection.UNAVAILABLE
                        else -> StatusBarLyricsConnection.IDLE
                    }
                    status(connection)
                    val connectionGeneration = active?.connectionGeneration ?: 0L
                    // The disconnected callback can conflate with a new handshake. Never assume
                    // that a new receiver already has the payload sent to the previous receiver.
                    if (sentConnection != connectionGeneration) sent = null
                    if (frame == null || sent?.slot != frame.slot || connection != StatusBarLyricsConnection.CONNECTED) clearFrame()
                    if (frame != null && connection == StatusBarLyricsConnection.CONNECTED && frame != sent && desired === next) {
                        // Mark ownership before IPC: even a partially successful send needs cleanup.
                        sent = frame
                        sentConnection = connectionGeneration
                        if (runCatching { active?.send(frame) == true }.getOrDefault(false).not()) {
                            disconnect()
                            attempted = true
                            status(StatusBarLyricsConnection.UNAVAILABLE)
                        }
                    }
                }
            } finally {
                disconnect()
                status(StatusBarLyricsConnection.IDLE)
            }
        }
    }

    fun update(enabled: Boolean, frame: StatusBarLyricFrame?) {
        if (desired.closed) return
        val next = Desired(enabled, frame)
        if (desired == next) return
        desired = next
        wake.trySend(Unit)
    }

    override fun close() {
        desired = Desired(closed = true)
        wake.trySend(Unit)
        wake.close()
    }
}

/** Main-thread sampling of the live Media3 clock. Does not read or write platform metadata. */
internal class StatusBarLyricsPublisher(
    private val player: Player,
    private val main: Handler,
    private val liveSource: () -> String?,
    private val ticket: () -> String?,
    private val delivery: StatusBarLyricsDelivery,
) : AutoCloseable {
    private var input = StatusBarLyricsInput()
    private var identity: Triple<String, String, String>? = null
    private var slot = 0L
    private var closed = false
    private val boundary = Runnable { refresh(clockChanged = true) }
    private var lastFrame: StatusBarLyricFrame? = null
    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refresh(events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED))
        }
    }

    init { player.addListener(listener) }

    fun update(next: StatusBarLyricsInput) {
        if (next == input) return
        input = next
        refresh()
    }

    fun refresh(clockChanged: Boolean = false) {
        if (closed) return
        main.removeCallbacks(boundary)
        val doc = input.document
        val source = if (doc.enabled && player.isPlaying && player.playerError == null) liveSource() else null
        val mediaId = doc.mediaId
        val active = if (source != null && source == doc.sourceId && mediaId != null && mediaId == player.currentMediaItem?.mediaId)
            ticket()?.let { Triple(it, mediaId, source) } else null
        if (identity != active) {
            identity = active
            ++slot
        }
        val position = player.currentPosition.coerceIn(0, LyricsWordTimeline.MAX_TIME_MS)
        val speed = player.playbackParameters.speed
        val offset = doc.offsetMs.coerceIn(-LyricsWordTimeline.MAX_TIME_MS, LyricsWordTimeline.MAX_TIME_MS)
        var frame: StatusBarLyricFrame? = null
        if (active != null && speed.isFinite() && speed > 0f) {
            val index = LrcParser.activeIndex(doc.lines, position - offset)
            val next = doc.lines.getOrNull(index + 1)?.timeMs
            val line = doc.lines.getOrNull(index)?.takeIf { MediaCardLyricsTimeline.displayText(it.text).isNotEmpty() }
            if (line != null) {
                val outgoing = if (input.includeTranslation) line else line.copy(translation = null)
                val previous = lastFrame
                frame = if (!clockChanged && previous != null && previous.slot == slot && previous.line == outgoing &&
                    previous.nextTimeMs == next && previous.offsetMs == offset && previous.speed == speed) previous else
                    StatusBarLyricFrame(slot, outgoing, next, offset, position, SystemClock.elapsedRealtime(), speed)
            }
            next?.let {
                val delay = ceil((it + offset - position).coerceAtLeast(1) / speed.toDouble()).toLong().coerceAtLeast(1)
                main.postDelayed(boundary, delay)
            }
        }
        lastFrame = frame
        delivery.update(doc.enabled, frame)
    }

    override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(boundary)
        player.removeListener(listener)
        delivery.close()
    }
}
