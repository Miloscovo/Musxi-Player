package tech.musxi.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.concurrent.Executor
import tech.musxi.core.library.PlaybackQueue
import tech.musxi.core.account.Platform
import tech.musxi.core.library.ArtworkPolicy
import tech.musxi.core.library.MediaKey
import tech.musxi.core.library.SongSummary
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.playback.PlaybackFailure
import tech.musxi.core.playback.QualityOption
import tech.musxi.core.playback.QualityOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

enum class PlaybackSuppression { NONE, AUDIO_FOCUS, OUTPUT, OTHER }
enum class PlaybackRepeatMode { OFF, ONE, ALL }

internal enum class PlaybackConnectionGate { ALLOW, FAIL, TIMEOUT }

internal enum class PlaybackConnectionValidationPhase {
    CONNECTING, CONNECTED, RETRY_WAIT, FAILED, CLOSED,
    CONNECT_BLOCKED_FAIL, CONNECT_BLOCKED_TIMEOUT, GATE_ALLOWED, GATE_EXPIRED,
    DISCONNECTED, ACK_DELAY_ARMED, ACK_DELAY_STARTED, ACK_DELIVERED, ACK_EXPIRED,
    QUEUE_COMMAND_SUBMITTED,
}

internal data class PlaybackConnectionValidationEvent(
    val phase: PlaybackConnectionValidationPhase,
    val attempt: Int,
    val elapsedMs: Long,
)

internal data class PlaybackConnectionValidationSnapshot(
    val connectionPhase: PlaybackConnectionPhase,
    val attempt: Int,
    val gate: PlaybackConnectionGate,
    val gateExpiresInMs: Long,
    val controllerCreatedCount: Int,
    val controllerReleasedCount: Int,
    val queueCommandSubmitCount: Int,
    val pendingCommandCount: Int,
    val ackDelayArmed: Boolean,
    val events: List<PlaybackConnectionValidationEvent>,
)

data class PlaybackState(
    val connected: Boolean = false,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val mediaId: String? = null,
    val error: String? = null,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val queueIndex: Int = 0,
    val queueSize: Int = 0,
    val playWhenReady: Boolean = false,
    val ended: Boolean = false,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
    val failure: PlaybackFailure? = null,
    val lastSkipped: PlaybackFailure? = null,
    val skippedCount: Int = 0,
    val sourceRefreshCount: Int = 0,
    val automaticTransitions: Int = 0,
    val title: String = "",
    val artist: String = "",
    val suppression: PlaybackSuppression = PlaybackSuppression.NONE,
    val album: String = "",
    val coverUrl: String? = null,
    val queuePlatform: Platform? = null,
    val sourcePlatform: Platform? = null,
    val repeatMode: PlaybackRepeatMode = PlaybackRepeatMode.OFF,
    val shuffleEnabled: Boolean = false,
    val canSetPlaybackModes: Boolean = false,
    val sourceKey: tech.musxi.core.library.MediaKey? = null,
    val sourceArtistIds: List<String> = emptyList(),
    val sourceAlbumId: String? = null,
    val connectionPhase: PlaybackConnectionPhase = PlaybackConnectionPhase.CONNECTING,
    val connectionAttempt: Int = 0,
    val canRetryConnection: Boolean = false,
    val qualityName: String? = null,
    val outputDevice: OutputDevice? = null,
    val outputInferred: Boolean = false,
    val failureReason: tech.musxi.core.playback.PlaybackFailureReason? = null,
    /** Queue recording and the recording supplying audio are independent public metadata. */
    val original: tech.musxi.core.library.SongSummary? = null,
    val actualSource: tech.musxi.core.library.SongSummary? = null,
    val localAudio: tech.musxi.core.localaudio.LocalAudioItem? = null,
    val localError: tech.musxi.core.localaudio.LocalAudioError? = null,
    val localRecovery: tech.musxi.core.localaudio.LocalAudioRecoveryAction? = null,
    /** Same elapsedRealtime clock as the position read; never a wall or Compose frame timestamp. */
    val positionSampledAtElapsedMs: Long = 0,
    val playbackSpeed: Float = 1f,
    /** IDLE differs from pause: STOP may retain the current item while releasing the decoder. */
    val stopped: Boolean = false,
    val restoringLocalQueue: Boolean = false,
) {
    /** Media3 isPlaying excludes buffering, pause and suppression; guard disconnected/error snapshots too. */
    val canExtrapolatePosition: Boolean
        get() = connected && playing && playWhenReady && !buffering && !ended &&
            suppression == PlaybackSuppression.NONE && error == null && localError == null &&
            playbackSpeed.isFinite() && playbackSpeed > 0f
}

/** Main-thread facade. Signed stream URLs stay in memory; diagnostics never include them. */
@androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
class PlaybackConnection(context: Context) {
    private val app = context.applicationContext
    private val mutable = MutableStateFlow(PlaybackState())
    val state = mutable.asStateFlow()
    val queueState = queueSnapshot.asStateFlow()
    val localQueueState = localQueueSnapshot.asStateFlow()
    val outputs = outputSnapshot.asStateFlow()
    /** Service observations; no signed URLs or file capabilities. Unknown boundaries stay null. */
    val audioInfo = audioInfoSnapshot.asStateFlow()
    /** Recent process-local service and connection events; safe for a future support view. */
    val diagnostics = PlaybackDiagnostics.state
    /** Service-owned monotonic timer, available even while the player page is closed. */
    val sleepTimer = sleepTimerSnapshot.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var queriedQualityTicket: String? = null
    private var queriedQualitySource: tech.musxi.core.library.MediaKey? = null
    private val pendingCommands = mutableMapOf<Long, (Result<Unit>) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val progressTick = Runnable { controller?.let(::update) }
    private val validationStartedAtMs = android.os.SystemClock.elapsedRealtime()
    private val validationEvents = ArrayDeque<PlaybackConnectionValidationEvent>(VALIDATION_EVENT_LIMIT)
    private var validationConnectToken: Long? = null
    private var validationGate = PlaybackConnectionGate.ALLOW
    private var validationGateDeadlineMs = 0L
    private var validationControllerCreatedCount = 0
    private var validationControllerReleasedCount = 0
    private var validationQueueCommandSubmitCount = 0
    private var validationAckDelayDeadlineMs = 0L
    private val validationGateExpiry = Runnable {
        if (validationGate != PlaybackConnectionGate.ALLOW) {
            validationGate = PlaybackConnectionGate.ALLOW
            validationGateDeadlineMs = 0L
            recordValidationEvent(PlaybackConnectionValidationPhase.GATE_EXPIRED)
        }
    }
    private val validationAckExpiry = Runnable {
        if (validationAckDelayDeadlineMs != 0L) {
            validationAckDelayDeadlineMs = 0L
            recordValidationEvent(PlaybackConnectionValidationPhase.ACK_EXPIRED)
        }
    }
    private val recovery = ControllerRecovery<MediaController>(
        connect = ::connectController,
        release = ::releaseValidationController,
        schedule = { delay, task ->
            val runnable = Runnable { task() }
            main.postDelayed(runnable, delay)
            val cancel: () -> Unit = { main.removeCallbacks(runnable) }
            cancel
        },
        now = android.os.SystemClock::elapsedRealtime,
        attached = { accepted ->
            controller = accepted
            accepted.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) { if (player === controller) update(player) }
            })
            update(accepted)
        },
        changed = { connection ->
            recordValidationEvent(connection.phase.validationPhase(), connection.attempt)
            when (connection.phase) {
                PlaybackConnectionPhase.CONNECTING -> PlaybackDiagnosticStage.CONTROLLER_CONNECTING
                PlaybackConnectionPhase.CONNECTED -> PlaybackDiagnosticStage.CONTROLLER_CONNECTED
                else -> null
            }?.let { PlaybackDiagnostics.record(it, connectionAttempt = connection.attempt) }
            if (connection.phase != PlaybackConnectionPhase.CONNECTED) {
                main.removeCallbacks(progressTick)
                controller = null
                queueCommands.invalidate()
                mutable.value = PlaybackState(
                    connectionPhase = connection.phase,
                    connectionAttempt = connection.attempt,
                    canRetryConnection = connection.phase == PlaybackConnectionPhase.FAILED,
                    error = when (connection.phase) {
                        PlaybackConnectionPhase.FAILED -> "播放服务暂不可用，请重试连接"
                        PlaybackConnectionPhase.RETRY_WAIT -> "播放服务已断开，正在重新连接"
                        else -> null
                    })
                val rejected = pendingCommands.values.toList()
                pendingCommands.clear()
                rejected.forEach { callback ->
                    runCatching { callback(Result.failure(IllegalStateException("Playback service disconnected"))) }
                }
            }
        }, failedAttempt = { reason, attempt ->
            val event = when (reason) {
                ControllerFailure.REJECTED -> PlaybackDiagnosticStage.CONTROLLER_REJECTED
                ControllerFailure.TIMEOUT -> PlaybackDiagnosticStage.CONTROLLER_TIMEOUT
                ControllerFailure.DISCONNECTED -> PlaybackDiagnosticStage.CONTROLLER_DISCONNECTED
            }
            PlaybackDiagnostics.record(event, connectionAttempt = attempt)
        })

    init {
        recovery.start()
        scope.launch { outputs.collect { snapshot ->
            mutable.value = mutable.value.copy(outputDevice = snapshot.devices.firstOrNull { it.selected }, outputInferred = snapshot.inferred)
        } }
    }

    fun availableOutputs(): List<OutputDevice> = outputs.value.devices

    fun startSleepTimer(minutes: Int, finishTrack: Boolean = false, callback: (Result<Unit>) -> Unit = {}) {
        if (minutes !in 1..1440) return callback(Result.failure(IllegalArgumentException("invalid_duration")))
        sleepCommand(if (finishTrack) tech.musxi.core.playback.SleepTimerMode.AFTER_DURATION_FINISH_TRACK
            else tech.musxi.core.playback.SleepTimerMode.AFTER_DURATION, minutes * 60_000L, callback)
    }

    fun stopAfterCurrentTrack(callback: (Result<Unit>) -> Unit = {}) =
        sleepCommand(tech.musxi.core.playback.SleepTimerMode.END_OF_TRACK, 0, callback)

    fun cancelSleepTimer(callback: (Result<Unit>) -> Unit = {}) =
        sleepCommand(tech.musxi.core.playback.SleepTimerMode.OFF, 0, callback)

    private fun sleepCommand(mode: tech.musxi.core.playback.SleepTimerMode, durationMs: Long, callback: (Result<Unit>) -> Unit) {
        val current = controller ?: return callback(Result.failure(IllegalStateException("player_unavailable")))
        val future = current.sendCustomCommand(SessionCommand(MusxiPlaybackService.COMMAND_SLEEP_TIMER, Bundle.EMPTY), Bundle().apply {
            putString(MusxiPlaybackService.EXTRA_SLEEP_MODE, mode.name)
            putLong(MusxiPlaybackService.EXTRA_SLEEP_DURATION, durationMs)
            putString(MusxiPlaybackService.EXTRA_CURRENT_TICKET, currentQueueTicket())
        })
        var delivered = false
        fun deliver(response: Result<Unit>) { if (!delivered) { delivered = true; callback(response) } }
        val timeout = Runnable { deliver(Result.failure(IllegalStateException("sleep_timer_timeout"))) }
        main.postDelayed(timeout, 10_000)
        future.addListener({
            main.removeCallbacks(timeout)
            deliver(runCatching {
                check(current === controller && future.get().resultCode == SessionResult.RESULT_SUCCESS) { "sleep_timer_rejected" }
            })
        }, Executor { main.post(it) })
    }
    /** Opaque slot identity for rejecting a late panel result, including duplicate songs. */
    fun currentQueueTicket(): String? = controller?.sessionExtras?.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET)

    /** Read live on the controller thread. Index distinguishes repeated songs during transitions. */
    fun currentGestureSlot(): Triple<String?, String, Int>? {
        val player = controller ?: return null
        val mediaId = player.currentMediaItem?.mediaId ?: return null
        return Triple(currentQueueTicket(), mediaId, player.currentMediaItemIndex)
    }

    /** Open a manual search for this exact queue slot; results live in sourceSelection. */
    fun findAlternativeSources(callback: (Result<Unit>) -> Unit = {}) {
        qualityCommand(MusxiPlaybackService.COMMAND_FIND_SOURCES, null) { callback(it.map { Unit }) }
    }

    fun qualities(mediaKey: tech.musxi.core.library.MediaKey? = state.value.sourceKey,
        callback: (Result<QualityOptions>) -> Unit) {
        if (mediaKey == null || mediaKey != state.value.sourceKey)
            return callback(Result.failure(PlaybackSourceException(PlaybackFailure.AUTH_REQUIRED)))
        qualityCommand(MusxiPlaybackService.COMMAND_QUALITIES, null) { result ->
            if (result.isSuccess) {
                queriedQualityTicket = controller?.sessionExtras?.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET)
                queriedQualitySource = state.value.sourceKey
            }
            callback(result.mapCatching { extras ->
                val ids = extras.getStringArrayList(MusxiPlaybackService.EXTRA_QUALITY_IDS).orEmpty()
                val names = extras.getStringArrayList(MusxiPlaybackService.EXTRA_QUALITY_NAMES).orEmpty()
                check(ids.size == names.size)
                QualityOptions(ids.zip(names) { id, name -> QualityOption(id, name) }, extras.getString(MusxiPlaybackService.EXTRA_QUALITY_ID))
            })
        }
    }

    fun setQuality(id: String, callback: (Result<Unit>) -> Unit = {}) {
        if (queriedQualityTicket != null && (queriedQualityTicket != controller?.sessionExtras?.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET) ||
                queriedQualitySource != state.value.sourceKey))
            return callback(Result.failure(PlaybackSourceException(PlaybackFailure.AUTH_REQUIRED)))
        qualityCommand(MusxiPlaybackService.COMMAND_SET_QUALITY, id) { callback(it.map { Unit }) }
    }

    private fun qualityCommand(command: String, id: String?, callback: (Result<Bundle>) -> Unit) {
        val player = controller ?: return callback(Result.failure(PlaybackSourceException(PlaybackFailure.UNAVAILABLE)))
        val ticket = player.sessionExtras.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET)
            ?: return callback(Result.failure(PlaybackSourceException(PlaybackFailure.UNAVAILABLE)))
        val future = player.sendCustomCommand(SessionCommand(command, Bundle.EMPTY), Bundle().apply {
            putString(MusxiPlaybackService.EXTRA_CURRENT_TICKET, ticket); putString(MusxiPlaybackService.EXTRA_QUALITY_ID, id)
        })
        future.addListener({
            val response = runCatching {
                val result = future.get()
                if (player !== controller || player.sessionExtras.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET) != ticket ||
                    result.resultCode != SessionResult.RESULT_SUCCESS) {
                    val failure = result.extras.getString(MusxiPlaybackService.EXTRA_FAILURE)?.let { category ->
                        PlaybackFailure.entries.firstOrNull { it.name == category }
                    } ?: PlaybackFailure.UNAVAILABLE
                    throw PlaybackSourceException(failure)
                }
                result.extras
            }
            callback(response)
        }, Executor { main.post(it) })
    }

    /** Wait for the service's current position/queue to reach the existing journal store. */
    fun checkpointBeforeInstall(callback: (Result<Unit>) -> Unit) {
        val player = controller
        if (player == null) {
            callback(if (state.value.queueSize == 0) Result.success(Unit)
                else Result.failure(IllegalStateException("player_unavailable")))
            return
        }
        val future = player.sendCustomCommand(SessionCommand(MusxiPlaybackService.COMMAND_CHECKPOINT, Bundle.EMPTY), Bundle.EMPTY)
        var delivered = false
        fun deliver(result: Result<Unit>) { if (!delivered) { delivered = true; callback(result) } }
        val timeout = Runnable { deliver(Result.failure(IllegalStateException("checkpoint_timeout"))) }
        main.postDelayed(timeout, 10_000)
        future.addListener({
            main.removeCallbacks(timeout)
            deliver(runCatching { check(future.get().resultCode == SessionResult.RESULT_SUCCESS) })
        }, Executor { main.post(it) })
    }

    fun selectOutput(id: String, callback: (Result<Unit>) -> Unit = {}) {
        val player = controller ?: return callback(Result.failure(OutputSelectionException(OutputFailure.DISCONNECTED)))
        val result = player.sendCustomCommand(SessionCommand(MusxiPlaybackService.COMMAND_SELECT_OUTPUT, Bundle.EMPTY),
            Bundle().apply { putString(MusxiPlaybackService.EXTRA_OUTPUT_ID, id) })
        result.addListener({
            callback(runCatching {
                val response = result.get()
                if (player !== controller) throw OutputSelectionException(OutputFailure.DISCONNECTED)
                if (response.resultCode != SessionResult.RESULT_SUCCESS) throw OutputSelectionException(
                    OutputFailure.entries.firstOrNull { it.name == response.extras.getString(MusxiPlaybackService.EXTRA_OUTPUT_FAILURE) }
                        ?: OutputFailure.REJECTED)
            })
        }, Executor { main.post(it) })
    }

    /** Called by a visible Activity. Some OEMs expose no media panel, so settings is the final fallback. */
    fun openOutputSwitcher(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT >= 34 && runCatching {
            android.media.MediaRouter2.getInstance(context).showSystemOutputSwitcher()
        }.getOrDefault(false)) return true
        return outputSwitcherIntents().any { intent -> runCatching { context.startActivity(intent); true }.getOrDefault(false) }
    }

    fun outputSwitcherIntents(): List<android.content.Intent> = buildList {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            add(android.content.Intent("android.settings.panel.action.MEDIA_OUTPUT").putExtra("package_name", app.packageName))
            add(android.content.Intent("com.android.settings.panel.action.MEDIA_OUTPUT").putExtra("package_name", app.packageName))
        }
        if (android.os.Build.VERSION.SDK_INT >= 29) add(android.content.Intent(android.provider.Settings.Panel.ACTION_VOLUME))
        add(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    /** Explicit retry after the automatic budget is exhausted. Never resubmits playback intent. */
    fun retryConnection() { recovery.retry() }

    private fun connectController(token: Long, result: (Result<MediaController>) -> Unit): () -> Unit {
        validationConnectToken = token
        when (currentValidationGate()) {
            PlaybackConnectionGate.FAIL -> {
                recordValidationEvent(PlaybackConnectionValidationPhase.CONNECT_BLOCKED_FAIL)
                result(Result.failure(IllegalStateException("Validation connection blocked")))
                return {}
            }
            PlaybackConnectionGate.TIMEOUT -> {
                recordValidationEvent(PlaybackConnectionValidationPhase.CONNECT_BLOCKED_TIMEOUT)
                return {}
            }
            PlaybackConnectionGate.ALLOW -> Unit
        }
        val future = MediaController.Builder(app, SessionToken(app,
            ComponentName(app, MusxiPlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) {
                    if (controller === this@PlaybackConnection.controller) update(controller)
                }
                override fun onDisconnected(controller: MediaController) { recovery.disconnected(token) }
            }).buildAsync()
        future.addListener({
            val response = runCatching { future.get() }
            if (response.isSuccess) ++validationControllerCreatedCount
            result(response)
        }, Executor { main.post(it) })
        return { MediaController.releaseFuture(future) }
    }

    internal fun validationDisconnect(): Boolean {
        val token = validationConnectToken ?: return false
        if (recovery.state.phase !in setOf(PlaybackConnectionPhase.CONNECTED, PlaybackConnectionPhase.CONNECTING)) {
            return false
        }
        recovery.disconnected(token)
        recordValidationEvent(PlaybackConnectionValidationPhase.DISCONNECTED)
        return true
    }

    internal fun validationBlock(timeout: Boolean) {
        validationGate = if (timeout) PlaybackConnectionGate.TIMEOUT else PlaybackConnectionGate.FAIL
        validationGateDeadlineMs = nowForValidation() + VALIDATION_EXPIRY_MS
        main.removeCallbacks(validationGateExpiry)
        main.postDelayed(validationGateExpiry, VALIDATION_EXPIRY_MS)
        validationDisconnect()
    }

    internal fun validationAllow() {
        main.removeCallbacks(validationGateExpiry)
        validationGate = PlaybackConnectionGate.ALLOW
        validationGateDeadlineMs = 0L
        recordValidationEvent(PlaybackConnectionValidationPhase.GATE_ALLOWED)
    }

    internal fun validationLateAckDisconnect(): Boolean {
        main.removeCallbacks(validationAckExpiry)
        validationAckDelayDeadlineMs = nowForValidation() + VALIDATION_EXPIRY_MS
        main.postDelayed(validationAckExpiry, VALIDATION_EXPIRY_MS)
        recordValidationEvent(PlaybackConnectionValidationPhase.ACK_DELAY_ARMED)
        return true
    }

    internal fun validationSnapshot(): PlaybackConnectionValidationSnapshot {
        val currentGate = currentValidationGate()
        val now = nowForValidation()
        return PlaybackConnectionValidationSnapshot(
            connectionPhase = recovery.state.phase,
            attempt = recovery.state.attempt,
            gate = currentGate,
            gateExpiresInMs = if (currentGate == PlaybackConnectionGate.ALLOW) 0L
            else (validationGateDeadlineMs - now).coerceAtLeast(0L),
            controllerCreatedCount = validationControllerCreatedCount,
            controllerReleasedCount = validationControllerReleasedCount,
            queueCommandSubmitCount = validationQueueCommandSubmitCount,
            pendingCommandCount = pendingCommands.size,
            ackDelayArmed = validationAckDelayDeadlineMs > now,
            events = validationEvents.toList(),
        )
    }

    fun playQueue(queue: PlaybackQueue, callback: (Result<Unit>) -> Unit = {}) {
        val player = controller ?: return callback(Result.failure(IllegalStateException("Player unavailable")))
        require(queue.songs.all { PlaybackSourcePolicy.acceptsMediaId(it.key.stableId) })
        dispatch(player, QueueCommandMailbox.Action.Replace(queue), callback)
    }

    /** Same playback service and notification; no file/content URI crosses this controller API. */
    fun playLocalQueue(queue: LocalAudioPlaybackQueue, playWhenReady: Boolean = true, callback: (Result<Unit>) -> Unit = {}) {
        val player = controller ?: return callback(Result.failure(IllegalStateException("Player unavailable")))
        dispatch(player, QueueCommandMailbox.Action.LocalReplace(queue, playWhenReady), callback)
    }

    fun jumpToLocalQueueIndex(index: Int, expectedRevision: Long, fromStart: Boolean = false, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.LocalJump(index, expectedRevision, fromStart), callback)
    fun removeLocalQueueItem(index: Int, expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.LocalEdit(expectedRevision, tech.musxi.core.playback.QueueEdit.Remove(index)), callback)
    fun moveLocalQueueItem(from: Int, to: Int, expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.LocalEdit(expectedRevision, tech.musxi.core.playback.QueueEdit.Move(from, to)), callback)
    fun clearLocalQueue(expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.LocalEdit(expectedRevision, tech.musxi.core.playback.QueueEdit.Clear), callback)

    /** Restores original queue metadata as paused/idle. No signed capability is restored or prepared. */
    fun restoreQueue(queue: PlaybackQueue, saved: tech.musxi.core.playback.SavedPlaybackQueue,
        callback: (Result<Unit>) -> Unit) {
        restoreQueue(queue, saved, false, { true }, callback)
    }

    fun restoreQueue(queue: PlaybackQueue, saved: tech.musxi.core.playback.SavedPlaybackQueue,
        playWhenReady: Boolean, isCurrent: () -> Boolean, callback: (Result<Unit>) -> Unit) {
        val player = controller ?: return callback(Result.failure(IllegalStateException("Player unavailable")))
        dispatch(player, QueueCommandMailbox.Action.Replace(queue, saved.positionMs, playWhenReady,
            saved.repeatMode, saved.shuffleEnabled, isCurrent), callback)
    }

    fun toggle() { controller?.let { if (it.playbackState == Player.STATE_ENDED || !it.playWhenReady) resume() else it.pause() } }
    fun pause() { controller?.pause() }
    /** Plays this original queue slot from zero, only if the rendered queue is still current. */
    fun jumpToQueueIndex(index: Int, expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.Jump(index, expectedRevision), callback)
    fun removeQueueItem(index: Int, expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.Edit(expectedRevision, tech.musxi.core.playback.QueueEdit.Remove(index)), callback)
    fun moveQueueItem(from: Int, to: Int, expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.Edit(expectedRevision, tech.musxi.core.playback.QueueEdit.Move(from, to)), callback)
    fun clearQueue(expectedRevision: Long, callback: (Result<Unit>) -> Unit = {}) =
        editQueue(QueueCommandMailbox.Action.Edit(expectedRevision, tech.musxi.core.playback.QueueEdit.Clear), callback)
    /** Only same-platform, account-bound active queues; this never starts an empty queue. */
    fun enqueue(song: tech.musxi.core.library.SongSummary, expectedRevision: Long, playNext: Boolean = false,
        callback: (Result<Unit>) -> Unit = {}) = editQueue(QueueCommandMailbox.Action.Insert(expectedRevision, song, playNext), callback)

    /** Queue completion is tied to a playlist epoch and can survive ordinary queue edits. */
    fun enqueueBatch(songs: List<tech.musxi.core.library.SongSummary>, at: QueueInsertAt,
        batchId: String, queueEpoch: String, callback: (Result<Unit>) -> Unit = {}) {
        if (queueEpoch.isBlank()) return callback(Result.failure(IllegalStateException("Queue unavailable")))
        if (controller == null) return callback(Result.failure(IllegalStateException("Player unavailable")))
        dispatch(controller!!, QueueCommandMailbox.Action.InsertBatch(queueEpoch, batchId, songs.toList(), at), callback)
    }

    private fun editQueue(action: QueueCommandMailbox.Action, callback: (Result<Unit>) -> Unit) {
        val player = controller ?: return callback(Result.failure(IllegalStateException("Player unavailable")))
        dispatch(player, action, callback)
    }
    fun setRepeatMode(mode: PlaybackRepeatMode) {
        controller?.takeIf { it.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE) }?.repeatMode = when (mode) {
            PlaybackRepeatMode.OFF -> Player.REPEAT_MODE_OFF
            PlaybackRepeatMode.ONE -> Player.REPEAT_MODE_ONE
            PlaybackRepeatMode.ALL -> Player.REPEAT_MODE_ALL
        }
    }
    fun setShuffleEnabled(enabled: Boolean) {
        controller?.takeIf { it.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE) }?.shuffleModeEnabled = enabled
    }
    /** One user selection, one durable write. Kept separate from the latest-only queue mailbox. */
    fun setPlaybackMode(repeat: PlaybackRepeatMode, shuffle: Boolean, callback: (Result<Unit>) -> Unit = {}) {
        val player = controller
        val command = SessionCommand(MusxiPlaybackService.COMMAND_PLAYBACK_MODE, Bundle.EMPTY)
        if (player == null || !player.isSessionCommandAvailable(command)) {
            callback(Result.failure(IllegalStateException("Player unavailable"))); return
        }
        val future = try {
            player.sendCustomCommand(command, Bundle().apply {
                putString(MusxiPlaybackService.EXTRA_REPEAT_MODE, repeat.name)
                putString(MusxiPlaybackService.EXTRA_SHUFFLE_ENABLED, shuffle.toString())
            })
        } catch (error: Exception) { callback(Result.failure(error)); return }
        future.addListener({
            val success = try { future.get().resultCode == SessionResult.RESULT_SUCCESS } catch (_: Exception) { false }
            callback(if (success && controller === player) Result.success(Unit)
                else Result.failure(IllegalStateException("Playback mode could not be saved")))
        }, Executor { main.post(it) })
    }
    fun resume() { controller?.let {
        if (it.playbackState == Player.STATE_ENDED) it.seekToDefaultPosition()
        it.play()
    } }
    fun seekTo(positionMs: Long) { controller?.seekTo(positionMs.coerceAtLeast(0)) }

    private var speedRequest = 0L
    /** Callback means the per-item preference was saved and the Controller command was sent. */
    fun setPlaybackSpeed(speed: Float, callback: (Result<Unit>) -> Unit = {}) {
        if (runCatching { tech.musxi.core.localaudio.LocalAudioLimits.requirePlaybackSpeed(speed) }.isFailure) {
            callback(Result.failure(IllegalArgumentException("Invalid local playback speed"))); return
        }
        val player = controller
        val audio = state.value.localAudio
        val localHost = (app as? PlaybackHost)?.localAudioPlayback
        if (player == null || audio == null || player.currentMediaItem?.mediaId != "local:${audio.id}" || localHost == null ||
            !player.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH)) {
            callback(Result.failure(IllegalStateException("Local playback unavailable"))); return
        }
        val request = ++speedRequest
        val mediaId = player.currentMediaItem!!.mediaId
        val ticket = player.sessionExtras.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET)
        localHost.setPlaybackSpeed(audio.id, speed) { saved ->
            main.post {
                callback(saved.mapCatching {
                    check(request == speedRequest && player === controller && player.currentMediaItem?.mediaId == mediaId &&
                        player.sessionExtras.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET) == ticket) { "Local playback changed" }
                    player.setPlaybackParameters(androidx.media3.common.PlaybackParameters(speed, 1f))
                })
            }
        }
    }
    fun select(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) it.seekTo(index, 0) } }
    fun next() { navigate(true) }
    fun previous() { navigate(false) }
    private fun navigate(next: Boolean) { controller?.let {
        if (if (next) !it.hasNextMediaItem() else !it.hasPreviousMediaItem()) return
        val retry = it.playerError != null
        if (next) it.seekToNextMediaItem() else it.seekToPreviousMediaItem()
        if (retry) it.play()
    } }
    // Replace and clear use the same path; ordinary batched player commands cannot reopen a
    // queue after clear. The service consumes only the latest intent, once.
    fun stop() {
        val player = controller
        if (player == null) queueCommands.invalidate() else dispatch(player, QueueCommandMailbox.Action.Clear)
    }

    private fun dispatch(player: MediaController, action: QueueCommandMailbox.Action, callback: (Result<Unit>) -> Unit = {}) {
        val token = queueCommands.submit(action)
        ++validationQueueCommandSubmitCount
        recordValidationEvent(PlaybackConnectionValidationPhase.QUEUE_COMMAND_SUBMITTED)
        pendingCommands[token] = callback
        val result = try {
            player.sendCustomCommand(SessionCommand(MusxiPlaybackService.COMMAND_APPLY_QUEUE, Bundle.EMPTY),
                Bundle().apply { putLong(MusxiPlaybackService.EXTRA_QUEUE_REVISION, token) })
        } catch (_: Exception) {
            pendingCommands.remove(token)?.invoke(Result.failure(IllegalStateException("Queue command rejected")))
            return
        }
        result.addListener({
            val accepted = try { result.get().resultCode == SessionResult.RESULT_SUCCESS } catch (_: Exception) { false }
            val deliver: () -> Unit = {
                pendingCommands.remove(token)?.let { pending ->
                    recordValidationEvent(PlaybackConnectionValidationPhase.ACK_DELIVERED)
                    pending(if (accepted && player === controller) Result.success(Unit)
                    else Result.failure(IllegalStateException("Queue command rejected")))
                }
            }
            if (consumeValidationAckDelay()) {
                recordValidationEvent(PlaybackConnectionValidationPhase.ACK_DELAY_STARTED)
                main.postDelayed(Runnable(deliver), VALIDATION_ACK_DELAY_MS)
            } else {
                deliver()
            }
        }, Executor { main.post(it) })
    }

    private fun currentValidationGate(): PlaybackConnectionGate {
        if (validationGate != PlaybackConnectionGate.ALLOW &&
            nowForValidation() >= validationGateDeadlineMs) {
            main.removeCallbacks(validationGateExpiry)
            validationGate = PlaybackConnectionGate.ALLOW
            validationGateDeadlineMs = 0L
            recordValidationEvent(PlaybackConnectionValidationPhase.GATE_EXPIRED)
        }
        return validationGate
    }

    private fun consumeValidationAckDelay(): Boolean {
        val deadline = validationAckDelayDeadlineMs
        if (deadline == 0L) return false
        validationAckDelayDeadlineMs = 0L
        main.removeCallbacks(validationAckExpiry)
        return nowForValidation() <= deadline
    }

    private fun releaseValidationController(controller: MediaController) {
        ++validationControllerReleasedCount
        controller.release()
    }

    private fun recordValidationEvent(
        phase: PlaybackConnectionValidationPhase,
        attempt: Int = recovery.state.attempt,
    ) {
        if (validationEvents.size >= VALIDATION_EVENT_LIMIT) validationEvents.removeFirst()
        validationEvents.addLast(PlaybackConnectionValidationEvent(
            phase = phase,
            attempt = attempt,
            elapsedMs = nowForValidation() - validationStartedAtMs,
        ))
    }

    private fun nowForValidation(): Long = android.os.SystemClock.elapsedRealtime()

    @Suppress("DEPRECATION")
    private fun update(player: Player) {
        if (player !== controller) return
        main.removeCallbacks(progressTick)
        val extras = player.sessionExtras
        fun category(key: String) = extras.getString(key)?.let { name -> PlaybackFailure.entries.firstOrNull { it.name == name } }
        val failure = category(MusxiPlaybackService.EXTRA_FAILURE)
        // Read one item's service-owned snapshot. In-band stream tags and session extras
        // may describe a different source/item while the controller changes its timeline.
        val mediaItem = player.currentMediaItem
        val mediaId = mediaItem?.mediaId
        val metadata = mediaItem?.mediaMetadata
        val local = localQueueSnapshot.value.items.getOrNull(player.currentMediaItemIndex)
            ?.takeIf { "local:${it.id}" == mediaId }
        val original = queueSnapshot.value.songs.getOrNull(player.currentMediaItemIndex)
            ?.takeIf { it.key.stableId == mediaId }
        val queuePlatform = PlaybackMetadataSnapshot.platform(metadata?.extras?.getString(PlaybackMetadataSnapshot.EXTRA_QUEUE_PLATFORM))
        val sourcePlatform = PlaybackMetadataSnapshot.platform(metadata?.extras?.getString(PlaybackMetadataSnapshot.EXTRA_SOURCE_PLATFORM))
        val sourceKey = sourcePlatform?.let { platform ->
            metadata?.extras?.getString(PlaybackMetadataSnapshot.EXTRA_SOURCE_ID)?.let { id ->
                runCatching { tech.musxi.core.library.MediaKey(platform, id) }.getOrNull()
            }
        }
        val durationMs = playbackDurationMs(player.duration, local, original, sourceKey)
        val position = samplePlaybackPosition(player)
        mutable.value = PlaybackState(true, player.isPlaying,
            player.playbackState == Player.STATE_BUFFERING, mediaId,
            if (failure != null || player.playerError != null) {
                if (local != null) "音频暂时无法播放，请检查文件或重新授权" else "播放未完成，请重试或选择其他歌曲"
            } else null,
            position.positionMs, durationMs,
            player.currentMediaItemIndex.coerceAtLeast(0), player.mediaItemCount,
            player.playWhenReady, player.playbackState == Player.STATE_ENDED,
            player.hasNextMediaItem(), player.hasPreviousMediaItem(), failure, category(MusxiPlaybackService.EXTRA_SKIPPED),
            extras.getInt(MusxiPlaybackService.EXTRA_SKIP_COUNT), extras.getInt(MusxiPlaybackService.EXTRA_REFRESH_COUNT),
            extras.getInt(MusxiPlaybackService.EXTRA_AUTO_COUNT), metadata?.title?.toString().orEmpty(), metadata?.artist?.toString().orEmpty(),
            when (player.playbackSuppressionReason) {
                Player.PLAYBACK_SUPPRESSION_REASON_NONE -> PlaybackSuppression.NONE
                Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> PlaybackSuppression.AUDIO_FOCUS
                Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE,
                Player.PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT -> PlaybackSuppression.OUTPUT
                else -> PlaybackSuppression.OTHER
            },
            album = metadata?.albumTitle?.toString().orEmpty(),
            coverUrl = if (local != null) metadata?.artworkUri?.takeIf { it.scheme == "file" }?.toString()
                else sourcePlatform?.let { ArtworkPolicy.sanitize(it, metadata?.artworkUri?.toString()) },
            queuePlatform = queuePlatform,
            sourcePlatform = sourcePlatform,
            sourceArtistIds = metadata?.extras?.getStringArrayList(PlaybackMetadataSnapshot.EXTRA_SOURCE_ARTIST_IDS)?.toList().orEmpty(),
            sourceAlbumId = metadata?.extras?.getString(PlaybackMetadataSnapshot.EXTRA_SOURCE_ALBUM_ID),
            repeatMode = when (player.repeatMode) {
                Player.REPEAT_MODE_ONE -> PlaybackRepeatMode.ONE
                Player.REPEAT_MODE_ALL -> PlaybackRepeatMode.ALL
                else -> PlaybackRepeatMode.OFF
            },
            shuffleEnabled = player.shuffleModeEnabled,
            sourceKey = sourceKey,
            qualityName = extras.getString(MusxiPlaybackService.EXTRA_QUALITY_NAME),
            stopped = player.playbackState == Player.STATE_IDLE,
            // Session extras and the timeline arrive separately. A published slot
            // with no controller item yet is still being restored, not an empty queue.
            restoringLocalQueue = extras.getBoolean(MusxiPlaybackService.EXTRA_RESTORING_LOCAL_QUEUE) ||
                (mediaId == null && extras.getString(MusxiPlaybackService.EXTRA_CURRENT_TICKET) != null),
            failureReason = failure?.let { coarse -> tech.musxi.core.playback.PlaybackFailureReason(
                tech.musxi.core.playback.FailureReason.entries.firstOrNull {
                    it.name == extras.getString(MusxiPlaybackService.EXTRA_FAILURE_REASON)
                } ?: tech.musxi.core.playback.FailureReason.fromFailure(coarse),
                PlaybackMetadataSnapshot.platform(extras.getString(MusxiPlaybackService.EXTRA_FAILURE_PLATFORM))) },
            original = original,
            actualSource = sourceKey?.let { key ->
                runCatching { tech.musxi.core.library.SongSummary(key,
                    metadata?.title?.toString().orEmpty(),
                    metadata?.extras?.getStringArrayList(PlaybackMetadataSnapshot.EXTRA_SOURCE_ARTISTS)?.toList()
                        ?: listOfNotNull(metadata?.artist?.toString()),
                    metadata?.albumTitle?.toString().orEmpty(), durationMs,
                    ArtworkPolicy.sanitize(key.platform, metadata?.artworkUri?.toString())) }.getOrNull()
            },
            outputDevice = outputs.value.devices.firstOrNull { it.selected },
            outputInferred = outputs.value.inferred,
            connectionPhase = PlaybackConnectionPhase.CONNECTED,
            connectionAttempt = recovery.state.attempt,
            canSetPlaybackModes = player.isCommandAvailable(Player.COMMAND_SET_REPEAT_MODE) &&
                player.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE),
            localAudio = local,
            localError = extras.getString(MusxiPlaybackService.EXTRA_LOCAL_FAILURE)?.let { name ->
                tech.musxi.core.localaudio.LocalAudioError.entries.firstOrNull { it.name == name }
            },
            localRecovery = extras.getString(MusxiPlaybackService.EXTRA_LOCAL_RECOVERY)?.let { name ->
                tech.musxi.core.localaudio.LocalAudioRecoveryAction.entries.firstOrNull { it.name == name }
            }?.takeIf {
                extras.getString(MusxiPlaybackService.EXTRA_LOCAL_FAILURE)?.let { name ->
                    tech.musxi.core.localaudio.LocalAudioError.entries.any { it.name == name }
                } == true
            },
            positionSampledAtElapsedMs = position.sampledAtElapsedMs,
            playbackSpeed = position.speed)
        if (player.isPlaying) main.postDelayed(progressTick, 500)
    }

    private fun PlaybackConnectionPhase.validationPhase(): PlaybackConnectionValidationPhase = when (this) {
        PlaybackConnectionPhase.CONNECTING -> PlaybackConnectionValidationPhase.CONNECTING
        PlaybackConnectionPhase.CONNECTED -> PlaybackConnectionValidationPhase.CONNECTED
        PlaybackConnectionPhase.RETRY_WAIT -> PlaybackConnectionValidationPhase.RETRY_WAIT
        PlaybackConnectionPhase.FAILED -> PlaybackConnectionValidationPhase.FAILED
        PlaybackConnectionPhase.CLOSED -> PlaybackConnectionValidationPhase.CLOSED
    }

    companion object {
        private const val VALIDATION_EVENT_LIMIT = 32
        private const val VALIDATION_EXPIRY_MS = 60_000L
        private const val VALIDATION_ACK_DELAY_MS = 2_000L
    }
}

/** Idle Media3 timelines have no duration yet. Both queue items have already been matched by media ID. */
internal fun playbackDurationMs(
    playerDurationMs: Long,
    local: LocalAudioItem?,
    original: SongSummary?,
    sourceKey: MediaKey?,
): Long = when {
    playerDurationMs > 0 -> playerDurationMs
    local != null -> local.segment?.let { it.durationMs.coerceAtLeast(0L) }
        ?: (local.metadata.durationMs ?: 0L).coerceAtLeast(0L)
    original != null && (sourceKey == null || sourceKey == original.key) -> original.durationMs.coerceAtLeast(0L)
    else -> 0L
}
