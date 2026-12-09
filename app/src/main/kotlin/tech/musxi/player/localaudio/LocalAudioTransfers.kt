package tech.musxi.player.localaudio

import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.musxi.core.localaudio.*
import tech.musxi.player.localaudio.AppLocalAudioRepository.Companion.sourceVersion

/** Owns SAF transfers, their staged backup preview, and resources retained until cleanup. */
internal class LocalAudioTransfers(
    private val store: LocalAudioStore,
    private val files: LocalAudioFiles,
    private val documents: LocalAudioDocuments,
    private val transferDocuments: LocalAudioTransferDocuments?,
    private val scope: CoroutineScope,
    private val commands: Mutex,
    private val initialization: Job,
    private val requireReady: () -> Unit,
    private val publish: () -> Unit,
    private val importRunning: () -> Boolean,
    private val importRetainsCopy: (String) -> Boolean,
    private val releaseUnusedGrants: () -> Unit,
) {
    private var transferJob: Job? = null
    private val transferGate = Any()
    private var transferRunId = 0L
    private val transferring = MutableStateFlow(LocalAudioTransferState())
    val state = transferring.asStateFlow()
    val running get() = transferJob?.isCompleted == false

    // Accessed under commands, including reads from the library's delete and import paths.
    private val transferringCopies = mutableSetOf<String>()
    private val transferringGrants = mutableSetOf<String>()
    fun retainsCopy(name: String): Boolean = name in transferringCopies
    fun retainedGrants(): Set<String> = transferringGrants.toSet()

    private data class PendingOrganization(val backup: LocalAudioBackup, val revision: Long, val version: LocalAudioVersionToken?)
    private var pendingOrganization: PendingOrganization? = null

    fun cancelTransfer() { transferJob?.cancel() }

    /** Acknowledge only the matching terminal result; never cancel a running transfer. */
    fun clearTransfer(runId: Long) {
        transferring.update { state ->
            if (state.runId == runId && !state.running &&
                (state.completed || state.cancelled || state.error != null || state.cleanupFailed))
                LocalAudioTransferState(runId = runId)
            else state
        }
    }

    private inline fun updateTransfer(runId: Long, change: (LocalAudioTransferState) -> LocalAudioTransferState) {
        transferring.update { if (it.runId == runId) change(it) else it }
    }

    /** Writes original bytes, including COPY content verification, to a new empty SAF document. */
    fun exportAudio(audioId: String, target: Uri, grantedFlags: Int,
        result: (Result<LocalAudioExportResult>) -> Unit = {}): Job =
        startTransfer(LocalAudioTransferKind.AUDIO_EXPORT, result) { run ->
            val context = currentCoroutineContext()
            val stored = commands.withLock {
                val value = store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                // Exporting a shared source as if it were one slice would produce the wrong song.
                if (value.item.segment != null) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                if (value.source.mode == LocalImportMode.COPY) transferringCopies.add(value.source.location)
                else value.source.grantUri?.let(transferringGrants::add)
                value
            }
            updateTransfer(run.id) { it.copy(expectedBytes = stored.item.metadata.sizeBytes) }
            val source = if (stored.source.mode == LocalImportMode.COPY) {
                try { files.resolve(stored.source.location).inputStream() }
                catch (error: LocalAudioFailure) { throw error }
                catch (_: java.io.IOException) { throw LocalAudioFailure(LocalAudioError.READ_FAILED) }
            } else {
                val uri = Uri.parse(stored.source.location)
                val actual = documents.describe(uri)
                if ((actual.size != null && stored.item.metadata.sizeBytes != null && actual.size != stored.item.metadata.sizeBytes) ||
                    (actual.modifiedAtMs != null && stored.item.metadata.modifiedAtMs != null && actual.modifiedAtMs != stored.item.metadata.modifiedAtMs)) {
                    throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                }
                documents.open(uri)
            }
            val bytes = source.use { input ->
                val protected = if (stored.source.mode == LocalImportMode.REFERENCE)
                    setOfNotNull(stored.source.location, stored.source.grantUri) else emptySet()
                writeTransferDocument(run, target, grantedFlags, protected) { output ->
                    var lastPublished = 0L
                    LocalAudioExport.copy(input, output, stored.item.metadata.sizeBytes,
                        stored.source.location.takeIf { stored.source.mode == LocalImportMode.COPY }, { context.ensureActive() }) { count ->
                        val now = System.nanoTime()
                        if (now - lastPublished >= 200_000_000L) {
                            updateTransfer(run.id) { it.copy(completedBytes = count) }
                            lastPublished = now
                        }
                    }
                }
            }
            commands.withLock {
                context.ensureActive()
                if (store.source(audioId)?.let(::sourceVersion) != sourceVersion(stored)) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
            }
            updateTransfer(run.id) { it.copy(completedBytes = bytes) }
            LocalAudioExportResult(audioId, bytes)
        }

    /** Organization backup contains no audio bytes, system URIs, grants or playback queue. */
    fun backupOrganization(target: Uri, grantedFlags: Int,
        result: (Result<LocalAudioBackupResult>) -> Unit = {}): Job =
        startTransfer(LocalAudioTransferKind.ORGANIZATION_BACKUP, result) { run ->
            val context = currentCoroutineContext()
            val backup = commands.withLock {
                val state = store.read()
                LocalAudioBackup(LocalAudioLimits.newId(), System.currentTimeMillis().coerceAtLeast(0),
                    state.items.map { item ->
                        context.ensureActive()
                        val source = store.source(item.id) ?: throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                        // Organization backups carry no derived image resources or media-kind fields.
                        // Restore merges organization into existing imports and retains their current metadata.
                        LocalAudioBackupItem(item.copy(metadata = item.metadata.copy(kind = LocalMediaKind.AUDIO, artworkKey = null),
                            customArtworkKey = null, playbackSpeed = 1f),
                            LocalAudioBackupKeys.source(source))
                    }, state.folders, state.members, state.progress, state.cursors, state.bookmarks)
            }
            writeTransferDocument(run, target, grantedFlags) { output ->
                LocalAudioBackupCodec.write(backup, output) { context.ensureActive() }
            }
            LocalAudioBackupResult(backup.id, backup.items.size, backup.folders.size)
        }

    /** Reads once, validates and stages a private immutable backup; confirmation never reopens it. */
    fun previewOrganization(source: Uri, result: (Result<LocalAudioRestorePreview>) -> Unit = {}): Job =
        startTransfer(LocalAudioTransferKind.ORGANIZATION_PREVIEW, result) {
            pendingOrganization = null
            val context = currentCoroutineContext()
            val backup = requireTransferDocuments().openInput(source).use { input ->
                LocalAudioBackupCodec.read(input) { context.ensureActive() }
            }
            commands.withLock {
                context.ensureActive()
                store.previewOrganization(backup).also { pendingOrganization = PendingOrganization(backup, it.expectedRevision, it.expectedVersion) }
            }
        }

    fun restoreOrganization(backupId: String, expectedRevision: Long,
        result: (Result<LocalAudioRestoreResult>) -> Unit = {}): Job =
        startTransfer(LocalAudioTransferKind.ORGANIZATION_RESTORE, result) {
            val context = currentCoroutineContext()
            val pending = pendingOrganization?.takeIf { it.backup.id == backupId }
                ?: throw LocalAudioFailure(LocalAudioError.INVALID_BACKUP)
            if (pending.revision != expectedRevision) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
            commands.withLock {
                currentCoroutineContext().ensureActive()
                store.restoreOrganization(pending.backup, expectedRevision) { context.ensureActive() }
                    .also { publish(); pendingOrganization = null }
            }
        }

    fun restoreOrganization(backupId: String, expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioRestoreResult>) -> Unit = {}): Job =
        startTransfer(LocalAudioTransferKind.ORGANIZATION_RESTORE, result) {
            val context = currentCoroutineContext()
            val pending = pendingOrganization?.takeIf { it.backup.id == backupId }
                ?: throw LocalAudioFailure(LocalAudioError.INVALID_BACKUP)
            if (pending.version != expectedVersion) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
            commands.withLock {
                context.ensureActive()
                store.restoreOrganization(pending.backup, expectedVersion) { context.ensureActive() }
                    .also { publish(); pendingOrganization = null }
            }
        }

    private class TransferRun(val id: Long, var incompleteTarget: Uri? = null)

    private suspend fun <T> writeTransferDocument(run: TransferRun, target: Uri, flags: Int, additionalProtected: Set<String> = emptySet(),
        write: (java.io.OutputStream) -> T): T {
        val transfers = requireTransferDocuments()
        commands.withLock {
            val protected = store.read().items.mapNotNull { store.source(it.id)?.source }
                .filter { it.mode == LocalImportMode.REFERENCE }.flatMap { listOfNotNull(it.location, it.grantUri) }.toSet()
            transfers.validateDestination(target, flags, protected + additionalProtected)
        }
        currentCoroutineContext().ensureActive()
        run.incompleteTarget = target
        return transfers.openOutput(target).use(write)
    }

    private fun requireTransferDocuments() = transferDocuments ?: throw LocalAudioFailure(LocalAudioError.STORAGE_FAILED)

    private fun <T> startTransfer(kind: LocalAudioTransferKind, result: (Result<T>) -> Unit,
        action: suspend (TransferRun) -> T): Job {
        val job = synchronized(transferGate) {
            if (transferJob?.isCompleted == false || importRunning()) return scope.launch {
                result(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
            }
            val run = TransferRun(++transferRunId)
            // Replace any previous result before returning, even if initialization is still pending.
            transferring.value = LocalAudioTransferState(running = true, kind = kind, runId = run.id)
            scope.launch(start = CoroutineStart.LAZY) {
                executeTransfer(run, result, action)
            }.also { accepted ->
                transferJob = accepted
                accepted.invokeOnCompletion { cause ->
                    if (cause is CancellationException) updateTransfer(run.id) {
                        if (it.running) it.copy(running = false, cancelled = true) else it
                    }
                }
            }
        }
        job.start()
        return job
    }

    private suspend fun <T> executeTransfer(run: TransferRun, result: (Result<T>) -> Unit,
        action: suspend (TransferRun) -> T) {
        val response = try {
            initialization.join()
            val value = withContext(Dispatchers.IO) {
                commands.withLock { requireReady() }
                action(run).also { currentCoroutineContext().ensureActive() }
            }
            updateTransfer(run.id) { it.copy(completed = true) }
            Result.success(value)
        } catch (error: CancellationException) {
            updateTransfer(run.id) { it.copy(cancelled = true) }
            throw error
        } catch (error: Exception) {
            val reason = localAudioFailure(error)
            updateTransfer(run.id) { it.copy(error = reason.error) }
            Result.failure(reason)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                if (!transferring.value.completed) run.incompleteTarget?.let {
                    val cleaned = runCatching { requireTransferDocuments().discardIncomplete(it) }.getOrDefault(false)
                    updateTransfer(run.id) { it.copy(cleanupFailed = !cleaned) }
                }
                commands.withLock {
                    try {
                        val retained = store.retainedCopyNames()
                        transferringCopies.filter { it !in retained && !importRetainsCopy(it) }.forEach { files.discard(it) }
                    } catch (_: Exception) {
                        updateTransfer(run.id) { it.copy(cleanupFailed = true) }
                    } finally {
                        transferringCopies.clear()
                        transferringGrants.clear()
                    }
                    try { releaseUnusedGrants() } catch (_: Exception) {
                        updateTransfer(run.id) { it.copy(cleanupFailed = true) }
                    }
                }
                updateTransfer(run.id) { it.copy(running = false) }
            }
        }
        result(response)
    }
}
