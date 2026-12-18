package tech.musxi.player.localaudio

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.musxi.core.localaudio.*
import tech.musxi.core.settings.AppSettings
import tech.musxi.playback.LocalAudioPlaybackQueue

/** Durable, account-independent local library. All disk/document access is serialized on IO. */
class AppLocalAudioRepository internal constructor(
    private val store: LocalAudioStore,
    private val files: LocalAudioFiles,
    private val documents: LocalAudioDocuments,
    private val scope: CoroutineScope,
    transferDocuments: LocalAudioTransferDocuments? = null,
    private val artwork: LocalAudioArtwork? = null,
    private val settings: StateFlow<AppSettings> = MutableStateFlow(AppSettings()),
) {
    constructor(context: Context, settings: StateFlow<AppSettings> = MutableStateFlow(AppSettings())) : this(
        SqliteLocalAudioStore(context.applicationContext),
        LocalAudioFiles(File(context.applicationContext.filesDir, "local-audio-v1")),
        AndroidLocalAudioDocuments(context.applicationContext),
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        AndroidLocalAudioTransfers(context.applicationContext),
        AndroidLocalAudioArtwork(context.applicationContext),
        settings,
    )

    private val commands = Mutex()
    /** Only one importer runs, while short library transactions remain available during copying. */
    private val importGate = Mutex()
    private val importingCopies = mutableSetOf<String>()
    private val importingGrants = mutableSetOf<String>()
    private val mutable = MutableStateFlow(LocalAudioLibraryState())
    val state = mutable.asStateFlow()
    /** Read-only CUE inspection has its own lifecycle and never mutates the library. */
    val cuePreview by lazy { CuePreviewRepository(documents, scope) }
    /** DSF recognition is read-only; decoder acceptance is a separate, pending stage. */
    val dsfPreview by lazy { DsfPreviewRepository(documents, scope) }
    /** Visibility changes never start extraction or release stored artwork references. */
    val artworkMode = settings.map { it.localArtworkMode }.distinctUntilChanged()
    private fun autoArtworkEnabled() = settings.value.localArtworkMode != "OFF"
    private val importing = MutableStateFlow(LocalAudioImportState())
    val imports = importing.asStateFlow()
    private var importJob: Job? = null
    private var importRunId = 0L
    private var searchJob: Job? = null
    private var searchEpoch = 0L
    private val searching = MutableStateFlow(LocalAudioSearchState())
    val searchState = searching.asStateFlow()
    private val sourceProbe = LocalAudioSourceProbe(files, documents)
    private var sourceCheckJob: Job? = null
    private var sourceCheckRunId = 0L
    private val checkingSources = MutableStateFlow(LocalAudioSourceCheckState())
    val sourceChecks = checkingSources.asStateFlow()
    private var artworkJob: Job? = null
    private var customArtworkEpoch = 0L
    private val customArtworkEpochs = mutableMapOf<String, Long>() // guarded by commands
    private val fillingArtwork = MutableStateFlow(LocalAudioArtworkState())
    val artworkFill = fillingArtwork.asStateFlow()
    // Source observations are ordered independently of progress/name/membership revisions.
    private var sourceEpoch = 0L
    private val sourceEpochs = mutableMapOf<String, Long>() // guarded by commands
    private val sourceObservations = mutableMapOf<String, Long>() // guarded by commands
    private val authorizationEpochs = mutableMapOf<String, Long>() // directory grant reauthorization, guarded by commands
    private data class SourceInspection(val stored: StoredLocalAudio, val epoch: Long, val observation: Long, val authorization: Long)
    private val directoryEpochs = mutableMapOf<String, Long>() // guarded by commands
    private data class DirectoryRefresh(val stored: StoredLocalAudioDirectory, val epoch: Long)
    private val initialization = scope.launch {
        withContext(Dispatchers.IO) {
            commands.withLock {
                try {
                    publish()
                    files.cleanupAbandoned()
                    files.prune(store.retainedCopyNames())
                    pruneArtwork()
                    documents.releaseUnused(store.retainedGrantUris())
                } catch (error: Exception) {
                    mutable.value = mutable.value.copy(error = localAudioFailure(error).error)
                }
            }
        }
    }

    private val localTransfers = LocalAudioTransfers(store, files, documents, transferDocuments, scope, commands,
        initialization, ::requireReady, ::publish, importRunning = { importJob?.isCompleted == false },
        importRetainsCopy = { it in importingCopies }, releaseUnusedGrants = ::releaseUnusedGrants)
    val transfers = localTransfers.state
    private val queuePreparation = LocalAudioQueuePreparation(store)

    fun createFolder(name: String, result: (Result<LocalAudioFolder>) -> Unit = {}): Job = submit(result) {
        store.createFolder(name.trim())
    }
    fun renameFolder(id: String, name: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.renameFolder(id, name.trim())
    }
    fun moveFolder(id: String, toStart: Boolean, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.moveFolder(id, toStart)
    }
    fun setContinuePlayback(id: String, enabled: Boolean, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.setContinuePlayback(id, enabled)
    }
    fun deleteFolder(id: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.deleteFolder(id)
        releaseUnusedGrants()
    }
    fun renameAudio(id: String, name: String?, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.renameAudio(id, name?.trim())
    }
    fun addToFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.addToFolder(folderId, audioId)
    }
    fun removeFromFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.removeFromFolder(folderId, audioId)
    }

    fun addToFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeBatch(audioIds, LocalAudioBatchAction.ADD, folderId, null, expectedRevision, result)

    fun removeFromFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeBatch(audioIds, LocalAudioBatchAction.REMOVE, folderId, null, expectedRevision, result)

    fun moveToFolderBatch(sourceFolderId: String, destinationFolderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeBatch(audioIds, LocalAudioBatchAction.MOVE, sourceFolderId, destinationFolderId, expectedRevision, result)

    private fun organizeBatch(audioIds: List<String>, action: LocalAudioBatchAction, folderId: String,
        destinationFolderId: String?, expectedRevision: Long, result: (Result<LocalAudioBatchResult>) -> Unit): Job {
        val frozen = audioIds.toList()
        return submit(result) {
            val context = currentCoroutineContext()
            store.organize(frozen, action, folderId, destinationFolderId, expectedRevision) { context.ensureActive() }
        }
    }

    fun sortFolder(folderId: String, sort: LocalAudioSort, descending: Boolean = false, expectedRevision: Long,
        result: (Result<LocalAudioSortResult>) -> Unit = {}): Job = submit(result) {
        val context = currentCoroutineContext()
        store.sortFolder(folderId, sort, descending, expectedRevision) { context.ensureActive() }
    }

    fun addToFolderBatch(folderId: String, audioIds: List<String>, expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeVersioned(audioIds, LocalAudioBatchAction.ADD, folderId, null, expectedVersion, result)
    fun removeFromFolderBatch(folderId: String, audioIds: List<String>, expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeVersioned(audioIds, LocalAudioBatchAction.REMOVE, folderId, null, expectedVersion, result)
    fun moveToFolderBatch(sourceFolderId: String, destinationFolderId: String, audioIds: List<String>,
        expectedVersion: LocalAudioVersionToken, result: (Result<LocalAudioBatchResult>) -> Unit = {}): Job =
        organizeVersioned(audioIds, LocalAudioBatchAction.MOVE, sourceFolderId, destinationFolderId, expectedVersion, result)
    private fun organizeVersioned(audioIds: List<String>, action: LocalAudioBatchAction, folderId: String,
        destination: String?, version: LocalAudioVersionToken, result: (Result<LocalAudioBatchResult>) -> Unit): Job {
        val frozen = audioIds.toList()
        return submit(result) {
            val context = currentCoroutineContext()
            store.organize(frozen, action, folderId, destination, version) { context.ensureActive() }
        }
    }
    fun sortFolder(folderId: String, sort: LocalAudioSort, descending: Boolean = false,
        expectedVersion: LocalAudioVersionToken, result: (Result<LocalAudioSortResult>) -> Unit = {}): Job = submit(result) {
        val context = currentCoroutineContext()
        store.sortFolder(folderId, sort, descending, expectedVersion) { context.ensureActive() }
    }
    fun reorder(folderId: String, audioIds: List<String>, expectedVersion: LocalAudioVersionToken,
        result: (Result<Unit>) -> Unit = {}): Job {
        val frozen = audioIds.toList()
        return submit(result) { store.reorder(folderId, frozen, expectedVersion) }
    }

    /** A metadata-only query. A newer query cancels the previous request and owns the result. */
    fun search(request: LocalAudioQuery, result: (Result<LocalAudioSearchPage>) -> Unit = {}): Job {
        val epoch = ++searchEpoch
        searchJob?.cancel()
        return scope.launch {
            initialization.join()
            searching.value = LocalAudioSearchState(loading = true)
            try {
                val page = withContext(Dispatchers.IO) {
                    val snapshot = commands.withLock { requireReady(); store.read() }
                    val context = currentCoroutineContext()
                    val found = LocalAudioSearch.query(snapshot, request) { context.ensureActive() }
                    commands.withLock {
                        context.ensureActive()
                        if (epoch != searchEpoch || !request.isCurrent(state.value, found)) {
                            throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                        }
                    }
                    found
                }
                currentCoroutineContext().ensureActive()
                val published = commands.withLock {
                    currentCoroutineContext().ensureActive()
                    if (epoch != searchEpoch) false else {
                        if (!request.isCurrent(state.value, page)) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                        searching.value = LocalAudioSearchState(page = page)
                        true
                    }
                }
                if (published) result(Result.success(page))
            } catch (error: CancellationException) {
                if (epoch == searchEpoch) searching.value = LocalAudioSearchState()
                throw error
            } catch (error: Exception) {
                val reason = localAudioFailure(error)
                if (epoch == searchEpoch) {
                    searching.value = LocalAudioSearchState(error = reason.error)
                    result(Result.failure(reason))
                }
            }
        }.also { searchJob = it }
    }

    fun clearSearch() {
        searchEpoch++
        searchJob?.cancel()
        searching.value = LocalAudioSearchState()
    }

    /** Explicit selected-source check; already committed observations survive cancellation. */
    fun checkSources(audioIds: List<String>, expectedRevision: Long,
        result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit = {}): Job =
        checkSourcesInternal(audioIds, expectedRevision, null, result)
    fun checkSources(audioIds: List<String>, expectedVersion: LocalAudioVersionToken,
        result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit = {}): Job =
        checkSourcesInternal(audioIds, null, expectedVersion, result)
    private fun checkSourcesInternal(audioIds: List<String>, expectedRevision: Long?, expectedVersion: LocalAudioVersionToken?,
        result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit): Job {
        val frozen = audioIds.toList()
        if (sourceCheckJob?.isCompleted == false) return scope.launch {
            result(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
        }
        val runId = ++sourceCheckRunId
        checkingSources.value = LocalAudioSourceCheckState(running = true, runId = runId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                initialization.join()
                val results = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    val selected = commands.withLock {
                        context.ensureActive()
                        requireReady()
                        if (frozen.size !in 1..LocalAudioLimits.MAX_BATCH) throw LocalAudioFailure(LocalAudioError.LIMIT_REACHED)
                        if (frozen.distinct().size != frozen.size || frozen.any { id ->
                                runCatching { LocalAudioLimits.requireId(id) }.isFailure }) {
                            throw LocalAudioFailure(LocalAudioError.INVALID_ORDER)
                        }
                        if (expectedVersion?.matches(state.value) == false ||
                            (expectedVersion == null && state.value.revision != expectedRevision))
                            throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                        val sources = frozen.map { store.source(it) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND) }
                        sources.map(::captureInspection)
                    }
                    updateSourceCheck(runId) { it.copy(total = selected.size) }
                    val observations = mutableListOf<LocalAudioSourceCheckResult>()
                    for (inspection in selected) {
                        context.ensureActive()
                        updateSourceCheck(runId) { it.copy(currentAudioId = inspection.stored.item.id) }
                        // Avoid opening sources already superseded since the selection was frozen.
                        val outdated = commands.withLock { obsoleteInspection(inspection) }
                        val observation = if (outdated != null) outdated else {
                            var recoveryAction: LocalAudioRecoveryAction? = null
                            val error = try {
                                sourceProbe.read(inspection.stored) { context.ensureActive() }
                                null
                            } catch (error: CancellationException) { throw error }
                            catch (error: LocalAudioFailure) { recoveryAction = error.recoveryAction; error.error }
                            commands.withLock {
                                context.ensureActive()
                                recordInspection(inspection, error).let {
                                    it.copy(recoveryAction = if (it.applied && it.error == error) recoveryAction else null)
                                }
                            }
                        }
                        observations += observation
                        updateSourceCheck(runId) { it.copy(processed = observations.size, results = observations.toList()) }
                    }
                    observations.toList()
                }
                updateSourceCheck(runId) { it.copy(running = false, currentAudioId = null, completed = true) }
                if (checkingSources.value.runId == runId) {
                    sourceCheckJob = null // Work is finished; callbacks may start the next run.
                    result(Result.success(results))
                }
            } catch (error: CancellationException) {
                updateSourceCheck(runId) { it.copy(running = false, currentAudioId = null, cancelled = true) }
                throw error
            } catch (error: Exception) {
                val reason = localAudioFailure(error)
                updateSourceCheck(runId) { it.copy(running = false, currentAudioId = null, error = reason.error) }
                if (checkingSources.value.runId == runId) {
                    sourceCheckJob = null
                    result(Result.failure(reason))
                }
            }
        }
        sourceCheckJob = job
        job.invokeOnCompletion { if (job.isCancelled) updateSourceCheck(runId) {
            it.copy(running = false, currentAudioId = null, cancelled = true)
        } }
        job.start()
        return job
    }

    fun cancelSourceCheck() { sourceCheckJob?.cancel() }
    /** Dismiss results and invalidate late publications; cleanup still owns the busy slot. */
    fun clearSourceCheck() {
        sourceCheckJob?.cancel()
        checkingSources.value = LocalAudioSourceCheckState(runId = ++sourceCheckRunId)
    }
    private inline fun updateSourceCheck(runId: Long, change: (LocalAudioSourceCheckState) -> LocalAudioSourceCheckState) {
        checkingSources.update { if (it.runId == runId) change(it) else it }
    }

    /** Immutable derived image only. Coil can use this File; no source capability is exposed. */
    fun artworkFile(key: String): File? = artwork?.resolve(key)

    /** Coil model respecting OFF; user-selected images always win. Collect artworkMode too. */
    fun displayArtworkFile(item: LocalAudioItem): File? = displayArtworkKey(item)?.let(::artworkFile)
    fun displayArtworkKey(item: LocalAudioItem): String? =
        if (item.artworkCustom || autoArtworkEnabled()) item.artworkKey else null

    fun setPlaybackSpeed(audioId: String, speed: Float, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        if (runCatching { LocalAudioLimits.requirePlaybackSpeed(speed) }.isFailure) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
        store.setPlaybackSpeed(audioId, speed)
    }

    /** The image grant is used only during this call; it is never persisted. */
    fun setCustomArtwork(audioId: String, image: Uri, grantedFlags: Int,
        result: (Result<Unit>) -> Unit = {}): Job = setCustomArtwork(audioId, image, grantedFlags, null, result)

    /** Crop coordinates refer to the EXIF-upright image. Keep the old positional callback overload. */
    fun setCustomArtwork(audioId: String, image: Uri, grantedFlags: Int, crop: LocalArtworkCrop?,
        result: (Result<Unit>) -> Unit = {}): Job = scope.launch {
        initialization.join()
        var lease: LocalArtworkLease? = null
        val response = try {
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                crop?.validate()
                val intent = commands.withLock {
                    requireReady(); store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                    (++customArtworkEpoch).also { customArtworkEpochs[audioId] = it }
                }
                if (!LocalAudioLimits.isContentUri(image.toString())) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                // Photo pickers may grant temporary read access without FLAG_GRANT_READ.
                // The resolver open is authoritative; never invent or retain a grant.
                @Suppress("UNUSED_VARIABLE") val returnedFlags = grantedFlags
                val prepared = artwork?.prepareImage(image, crop) { context.ensureActive() }
                    ?: throw LocalAudioFailure(LocalAudioError.READ_FAILED)
                lease = prepared
                commands.withLock {
                    context.ensureActive()
                    if (customArtworkEpochs[audioId] != intent) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                    store.setCustomArtwork(audioId, prepared.key)
                    publish()
                }
            }
            Result.success(Unit)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { Result.failure(localAudioFailure(error)) }
        finally { releaseArtwork(lease) }
        if (response.isSuccess) pruneArtwork()
        result(response)
    }

    fun clearCustomArtwork(audioId: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.setCustomArtwork(audioId, null)
        customArtworkEpochs[audioId] = ++customArtworkEpoch
        pruneArtwork()
    }

    /** Applies one cropped/decoded cover across multiple recordings (e.g. a whole folder or 24-track CUE). */
    fun setCustomArtworkBatch(
        audioIds: List<String>,
        image: Uri,
        grantedFlags: Int,
        crop: LocalArtworkCrop?,
        wholeFolderId: String? = null,
        result: (Result<Unit>) -> Unit = {},
    ): Job = scope.launch {
        initialization.join()
        val distinctIds = audioIds.distinct()
        var lease: LocalArtworkLease? = null
        val response = try {
            if (distinctIds.isEmpty()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
            if (!LocalAudioLimits.isContentUri(image.toString())) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
            withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                crop?.validate()
                val intents = commands.withLock {
                    requireReady()
                    if (wholeFolderId != null) {
                        val currentIds = state.value.members.asSequence().filter { it.folderId == wholeFolderId }
                            .map { it.audioId }.toSet()
                        if (currentIds != distinctIds.toSet()) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                    }
                    distinctIds.forEach { id ->
                        store.source(id) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                    }
                    context.ensureActive()
                    distinctIds.associateWith { id ->
                        (++customArtworkEpoch).also { customArtworkEpochs[id] = it }
                    }
                }
                @Suppress("UNUSED_VARIABLE") val returnedFlags = grantedFlags
                val prepared = artwork?.prepareImage(image, crop) { context.ensureActive() }
                    ?: throw LocalAudioFailure(LocalAudioError.READ_FAILED)
                lease = prepared
                commands.withLock {
                    context.ensureActive()
                    if (intents.any { (id, intent) -> customArtworkEpochs[id] != intent }) {
                        throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                    }
                    store.setCustomArtworkBatch(distinctIds, prepared.key, wholeFolderId)
                    publish()
                }
            }
            Result.success(Unit)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { Result.failure(localAudioFailure(error)) }
        finally { releaseArtwork(lease) }
        if (response.isSuccess) pruneArtwork()
        result(response)
    }

    fun clearCustomArtworkBatch(audioIds: List<String>, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        val distinctIds = audioIds.distinct()
        if (distinctIds.isEmpty()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
        store.setCustomArtworkBatch(distinctIds, null)
        for (id in distinctIds) {
            customArtworkEpochs[id] = ++customArtworkEpoch
        }
        pruneArtwork()
    }

    /** Copies the user-picked artwork from [sourceAudioId] onto every id in [targetAudioIds]. */
    fun copyCustomArtworkToBatch(
        sourceAudioId: String,
        targetAudioIds: List<String>,
        result: (Result<Unit>) -> Unit = {},
    ): Job = submit(result) {
        val distinctTargets = targetAudioIds.distinct()
        if (distinctTargets.isEmpty()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
        val sourceItem = store.read().items.firstOrNull { it.id == sourceAudioId }
            ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        val key = sourceItem.customArtworkKey?.takeIf { it.isNotBlank() }
            ?: throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
        store.setCustomArtworkBatch(distinctTargets, key)
        for (id in distinctTargets) {
            customArtworkEpochs[id] = ++customArtworkEpoch
        }
        pruneArtwork()
    }

    /** Explicit, bounded repair for old/missing covers; source checks stay lightweight. */
    fun fillArtwork(audioIds: List<String>, expectedRevision: Long,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit = {}): Job =
        fillArtworkInternal(audioIds, expectedRevision, null, result)
    fun fillArtwork(audioIds: List<String>, expectedVersion: LocalAudioVersionToken,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit = {}): Job =
        fillArtworkInternal(audioIds, null, expectedVersion, result)
    private fun fillArtworkInternal(audioIds: List<String>, expectedRevision: Long?, expectedVersion: LocalAudioVersionToken?,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit): Job {
        val frozen = audioIds.toList()
        if (artworkJob?.isCompleted == false) return scope.launch {
            result(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            fillingArtwork.value = LocalAudioArtworkState(running = true)
            val response = try {
                initialization.join()
                val results = withContext(Dispatchers.IO) {
                    val context = currentCoroutineContext()
                    val selected = commands.withLock {
                        context.ensureActive(); requireReady()
                        if (!autoArtworkEnabled()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                        if (frozen.size !in 1..LocalAudioLimits.MAX_BATCH) throw LocalAudioFailure(LocalAudioError.LIMIT_REACHED)
                        if (frozen.distinct().size != frozen.size || frozen.any { runCatching { LocalAudioLimits.requireId(it) }.isFailure }) {
                            throw LocalAudioFailure(LocalAudioError.INVALID_ORDER)
                        }
                        if (expectedVersion?.matches(state.value) == false ||
                            (expectedVersion == null && state.value.revision != expectedRevision))
                            throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                        frozen.map { store.source(it) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND) }.map(::captureInspection)
                    }
                    fillingArtwork.value = fillingArtwork.value.copy(total = selected.size)
                    val observations = mutableListOf<LocalAudioArtworkResult>()
                    for (inspection in selected) {
                        context.ensureActive()
                        val item = inspection.stored.item
                        fillingArtwork.value = fillingArtwork.value.copy(currentAudioId = item.id)
                        var lease: LocalArtworkLease? = null
                        val observation = try {
                            commands.withLock { obsoleteInspection(inspection) }?.error?.let { throw LocalAudioFailure(it) }
                            if (!autoArtworkEnabled()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                            // A selected image is already the user's answer; repair must not replace it.
                            if (item.artworkCustom) {
                                observations += LocalAudioArtworkResult(item.id, item.artworkKey)
                                fillingArtwork.value = fillingArtwork.value.copy(processed = observations.size, results = observations.toList())
                                continue
                            }
                            val existing = item.metadata.artworkKey?.takeIf { artwork?.resolve(it) != null }
                            val key = existing ?: run {
                                val uri = sourceProbe.read(inspection.stored) { context.ensureActive() }
                                lease = artwork?.prepare(uri, item.metadata) { context.ensureActive() }
                                lease?.key
                            }
                            commands.withLock {
                                context.ensureActive()
                                obsoleteInspection(inspection)?.error?.let { throw LocalAudioFailure(it) }
                                if (!autoArtworkEnabled()) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                                if (key != item.metadata.artworkKey) {
                                    store.setArtwork(item.id, key)
                                    publish()
                                }
                                LocalAudioArtworkResult(item.id, key)
                            }
                        } catch (error: CancellationException) { throw error }
                        catch (error: Exception) { LocalAudioArtworkResult(item.id, error = localAudioFailure(error).error) }
                        finally { releaseArtwork(lease) }
                        observations += observation
                        fillingArtwork.value = fillingArtwork.value.copy(processed = observations.size, results = observations.toList())
                    }
                    observations.toList()
                }
                fillingArtwork.value = fillingArtwork.value.copy(running = false, currentAudioId = null, completed = true)
                Result.success(results)
            } catch (error: CancellationException) {
                fillingArtwork.value = fillingArtwork.value.copy(running = false, currentAudioId = null, cancelled = true)
                throw error
            } catch (error: Exception) {
                val reason = localAudioFailure(error)
                fillingArtwork.value = fillingArtwork.value.copy(running = false, currentAudioId = null, error = reason.error)
                Result.failure(reason)
            }
            artworkJob = null // Cleanup completed; callbacks may submit the next batch.
            result(response)
        }
        artworkJob = job
        job.start()
        return job
    }

    fun cancelArtworkFill() { artworkJob?.cancel() }
    fun reorder(folderId: String, audioIds: List<String>, expectedRevision: Long, result: (Result<Unit>) -> Unit = {}): Job {
        val frozen = audioIds.toList()
        return submit(result) {
            if (state.value.revision != expectedRevision) throw LocalAudioFailure(LocalAudioError.STALE_STATE)
            store.reorder(folderId, frozen)
        }
    }

    /** Whole-library deletion also collects its Musxi-owned copy; never deletes a source document. */
    fun deleteAudio(audioId: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        val source = store.removeAudio(audioId)
        sourceEpochs.remove(audioId)
        sourceObservations.remove(audioId)
        customArtworkEpochs.remove(audioId)
        // Commit index removal before collecting a capability or an owned file.
        publish()
        if (source.mode == LocalImportMode.COPY && source.location !in store.retainedCopyNames() && source.location !in importingCopies && !localTransfers.retainsCopy(source.location)) files.discard(source.location)
        pruneArtwork()
        releaseUnusedGrants()
    }

    fun saveProgress(folderId: String?, progress: LocalAudioProgress, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        val currentFolder = folderId?.takeIf { id -> store.read().folders.any { it.id == id } }
        store.saveProgress(currentFolder, progress)
    }
    fun addBookmark(audioId: String, positionMs: Long, name: String, result: (Result<LocalAudioBookmark>) -> Unit = {}): Job = submit(result) {
        store.addBookmark(audioId, positionMs, name.trim())
    }
    fun removeBookmark(id: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) { store.removeBookmark(id) }
    fun renameBookmark(id: String, name: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.renameBookmark(id, name.trim())
    }

    /** Commit exactly an accepted preview. Re-reads all inputs, and stores every slice atomically. */
    fun importCue(folderId: String, cue: Uri, audioUris: List<Uri>,
        expectedPreviewRevision: Long, expectedRevision: Long,
        bindings: Map<Int, Int> = emptyMap(), mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int = 0, result: (Result<List<LocalAudioItem>>) -> Unit = {}): Job =
        importCueInternal(folderId, cue, audioUris, expectedPreviewRevision, expectedRevision, null,
            bindings, mode, grantedFlags, result)
    fun importCue(folderId: String, cue: Uri, audioUris: List<Uri>,
        expectedPreviewRevision: Long, expectedVersion: LocalAudioVersionToken,
        bindings: Map<Int, Int> = emptyMap(), mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int = 0, result: (Result<List<LocalAudioItem>>) -> Unit = {}): Job =
        importCueInternal(folderId, cue, audioUris, expectedPreviewRevision, null, expectedVersion,
            bindings, mode, grantedFlags, result)
    private fun importCueInternal(folderId: String, cue: Uri, audioUris: List<Uri>,
        expectedPreviewRevision: Long, expectedRevision: Long?, expectedVersion: LocalAudioVersionToken?,
        bindings: Map<Int, Int>, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioItem>>) -> Unit): Job {
        val uris = audioUris.toList()
        val mapping = bindings.toMap()
        if (importJob?.isCompleted == false || localTransfers.running) return scope.launch {
            result(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
        }
        // Capture at confirmation. Closing or replacing the preview does not revoke this import.
        val accepted = cuePreview.stampFor(expectedPreviewRevision)
        val runId = ++importRunId
        importing.value = LocalAudioImportState(running = true, runId = runId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            initialization.join()
            val response = try {
                val items = withContext(Dispatchers.IO) {
                    importGate.withLock {
                        val context = currentCoroutineContext()
                        var copied: CopiedLocalAudio? = null
                        var lease: LocalArtworkLease? = null
                        try {
                            commands.withLock {
                                requireReady()
                                if (!(expectedVersion?.matches(state.value) ?: (state.value.revision == expectedRevision)) || accepted == null)
                                    throw LocalAudioFailure(LocalAudioError.STALE_STATE)
                                if (state.value.folders.none { it.id == folderId }) throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                            }
                            val selection = cuePreview.inspectSelection(cue, uris, mapping)
                            if (selection.stamp != accepted) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                            val preview = selection.preview
                            if (!preview.canProceed || preview.files.size != 1) throw LocalAudioFailure(LocalAudioError.UNSUPPORTED_AUDIO)
                            val selected = preview.files.single().candidateIndex ?: throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
                            val uri = uris[selected]
                            val candidate = preview.candidates.first { it.index == selected }
                            val before = documents.describe(uri)
                            before.readError?.let { throw LocalAudioFailure(it) }
                            updateImport(runId) { it.copy(total = preview.tracks.size, currentName = candidate.name,
                                expectedBytes = before.size) }
                            if (mode == LocalImportMode.REFERENCE) commands.withLock {
                                acquireSourceRead(uri, grantedFlags)
                                importingGrants.add(uri.toString())
                            } else {
                                copied = files.copy({ documents.open(uri) }, before.size, { context.ensureActive() }) { count ->
                                    updateImport(runId) { it.copy(copiedBytes = count) }
                                }
                                withContext(NonCancellable) { commands.withLock { importingCopies.add(copied.name) } }
                            }
                            context.ensureActive()
                            val after = documents.describe(uri)
                            after.readError?.let { throw LocalAudioFailure(it) }
                            if ((before.size != null && after.size != before.size) ||
                                (before.modifiedAtMs != null && after.modifiedAtMs != before.modifiedAtMs))
                                throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                            // Also catch changed CUE/headers while a large COPY was in flight.
                            if (cuePreview.inspectSelection(cue, uris, mapping).stamp != accepted)
                                throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                            val size = copied?.bytes ?: before.size
                            val wholeMetadata = LocalAudioMetadata(candidate.name, preview.title, preview.performer,
                                candidate.durationUs!! / 1_000, size, before.modifiedAtMs)
                            val readUri = copied?.let { Uri.fromFile(files.resolve(it.name)) } ?: uri
                            lease = if (autoArtworkEnabled()) artwork?.prepare(readUri, wholeMetadata) { context.ensureActive() } else null
                            val base = copied?.name ?: AndroidLocalAudioDocuments.identity(uri)
                            val sourceFacts = listOf(mode.name, base, selection.cueDigest, candidate.sampleRate,
                                candidate.totalSamples, candidate.channels, candidate.bitsPerSample, size,
                                if (mode == LocalImportMode.REFERENCE) before.modifiedAtMs else null).joinToString("\n")
                            val tracks = preview.tracks.map { track ->
                                val start = track.startFrame!! * 1_000_000 / 75
                                val end = track.endFrameExclusive?.let { it * 1_000_000 / 75 } ?: candidate.durationUs!!
                                val segment = LocalAudioSegment(start, end, track.number)
                                val identityBytes = "$sourceFacts\n${track.number}\n$start\n$end".toByteArray(Charsets.UTF_8)
                                val identity = "cue-v1:" + MessageDigest.getInstance("SHA-256").digest(identityBytes)
                                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                                val source = LocalAudioSource(mode, copied?.name ?: uri.toString(), identity,
                                    if (mode == LocalImportMode.REFERENCE) uri.toString() else null)
                                LocalCueImportTrack(wholeMetadata.copy(title = track.title, creator = track.performer,
                                    durationMs = segment.durationMs, artworkKey = lease?.key), source, segment)
                            }
                            commands.withLock {
                                context.ensureActive()
                                val stored = if (expectedVersion != null) {
                                    store.importCue(folderId, tracks, expectedVersion) { context.ensureActive() }
                                } else store.importCue(folderId, tracks, requireNotNull(expectedRevision)) { context.ensureActive() }
                                stored.forEach { nextSourceObservation(it.id) }
                                updateImport(runId) { it.copy(processed = stored.size,
                                    results = stored.map { LocalAudioImportResult(it.title, it.id) }) }
                                publish()
                                stored
                            }
                        } finally {
                            withContext(NonCancellable) { commands.withLock {
                                lease?.close()
                                copied?.let { copy ->
                                    importingCopies.remove(copy.name)
                                    if (copy.created && runCatching { copy.name !in store.retainedCopyNames() }.getOrDefault(false)) files.discard(copy.name)
                                }
                                importingGrants.clear()
                                pruneArtwork()
                                releaseUnusedGrants()
                                updateImport(runId) { it.copy(running = false, currentName = null) }
                            } }
                        }
                    }
                }
                Result.success(items)
            } catch (error: CancellationException) {
                updateImport(runId) { it.copy(running = false, currentName = null, cancelled = true) }
                throw error
            } catch (error: Exception) {
                val mapped = if (error is PreviewFailure) LocalAudioFailure(when (error.reason) {
                    CuePreviewError.PERMISSION_REQUIRED -> LocalAudioError.PERMISSION_REQUIRED
                    CuePreviewError.NOT_FOUND -> LocalAudioError.NOT_FOUND
                    CuePreviewError.TOO_LARGE -> LocalAudioError.TOO_LARGE
                    else -> LocalAudioError.READ_FAILED
                }) else localAudioFailure(error)
                Result.failure(mapped)
            }
            updateImport(runId) { it.copy(running = false, currentName = null,
                completed = response.isSuccess, error = (response.exceptionOrNull() as? LocalAudioFailure)?.error) }
            if (importing.value.runId == runId) {
                importJob = null // File/grant cleanup above is complete before releasing the slot.
                result(response)
            }
        }
        importJob = job
        job.invokeOnCompletion { if (job.isCancelled) updateImport(runId) {
            it.copy(running = false, currentName = null, cancelled = true)
        } }
        job.start()
        return job
    }
    /** Pass the flags returned by ACTION_OPEN_DOCUMENT, not invented permission flags. */
    fun importFiles(
        folderId: String,
        uris: List<Uri>,
        mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int = 0,
        result: (Result<List<LocalAudioImportResult>>) -> Unit = {},
    ): Job {
        val frozen = uris.toList()
        return startImport(folderId, mode, grantedFlags, result) {
            if (frozen.size !in 1..LocalAudioLimits.MAX_BATCH) throw LocalAudioFailure(LocalAudioError.LIMIT_REACHED)
            frozen.map { uri ->
                try { documents.describe(uri) }
                catch (error: LocalAudioFailure) {
                    // Retain a per-file failure without publishing its URI.
                    LocalAudioDocument(uri, "未命名音频", null, null, error.error)
                }
            }.sortedWith { a, b -> LocalAudioNames.compare(a.name, b.name) }.map { it to it.uri }
        }
    }

    /** One-shot directory import. Repeating it discovers additions without resetting user edits. */
    fun importDirectory(
        folderId: String,
        tree: Uri,
        mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int = 0,
        includeSubdirectories: Boolean = false,
        result: (Result<List<LocalAudioImportResult>>) -> Unit = {},
    ): Job = startImport(folderId, mode, grantedFlags, result) {
        val context = currentCoroutineContext()
        if (mode == LocalImportMode.REFERENCE) commands.withLock {
            acquireSourceRead(tree, grantedFlags)
            importingGrants.add(tree.toString())
        }
        documents.children(tree, includeSubdirectories) { context.ensureActive() }.map { it to tree }
    }

    /** Cancelling keeps already committed imports and removes the current partial copy. */
    fun cancelImport() { importJob?.cancel() }
    fun clearImport() {
        importJob?.cancel()
        importing.value = LocalAudioImportState(runId = ++importRunId)
    }
    private inline fun updateImport(runId: Long, change: (LocalAudioImportState) -> LocalAudioImportState) {
        importing.update { if (it.runId == runId) change(it) else it }
    }

    fun cancelTransfer() = localTransfers.cancelTransfer()

    /** Acknowledge only the matching terminal result. */
    fun clearTransfer(runId: Long) = localTransfers.clearTransfer(runId)

    fun exportAudio(audioId: String, target: Uri, grantedFlags: Int,
        result: (Result<LocalAudioExportResult>) -> Unit = {}): Job =
        localTransfers.exportAudio(audioId, target, grantedFlags, result)

    fun backupOrganization(target: Uri, grantedFlags: Int,
        result: (Result<LocalAudioBackupResult>) -> Unit = {}): Job =
        localTransfers.backupOrganization(target, grantedFlags, result)

    fun previewOrganization(source: Uri, result: (Result<LocalAudioRestorePreview>) -> Unit = {}): Job =
        localTransfers.previewOrganization(source, result)

    fun restoreOrganization(backupId: String, expectedRevision: Long,
        result: (Result<LocalAudioRestoreResult>) -> Unit = {}): Job =
        localTransfers.restoreOrganization(backupId, expectedRevision, result)

    fun restoreOrganization(backupId: String, expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioRestoreResult>) -> Unit = {}): Job =
        localTransfers.restoreOrganization(backupId, expectedVersion, result)

    /** Save an explicit SAF tree association. Even COPY needs a persistent grant for later refresh. */
    fun linkDirectory(folderId: String, tree: Uri, name: String? = null, mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int, includeSubdirectories: Boolean = false,
        result: (Result<LocalAudioDirectoryLink>) -> Unit = {}): Job = submit(result) {
        if (!android.provider.DocumentsContract.isTreeUri(tree)) throw LocalAudioFailure(LocalAudioError.READ_FAILED)
        try {
            acquireSourceRead(tree, grantedFlags, explicit = true)
            store.linkDirectory(folderId, tree.toString(), name?.trim() ?: documents.directoryName(tree), mode, includeSubdirectories)
        } finally { releaseUnusedGrants() }
    }

    /** Re-authorize the same tree only; selecting a different directory is a new association. */
    fun reauthorizeDirectory(id: String, tree: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        val link = store.directory(id) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        if (link.treeUri != tree.toString()) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
        directoryEpochs[id] = (directoryEpochs[id] ?: 0) + 1
        try {
            acquireSourceRead(tree, grantedFlags, explicit = true)
            store.setDirectoryError(id, null)
        } finally { releaseUnusedGrants() }
    }

    fun unlinkDirectory(id: String, result: (Result<Unit>) -> Unit = {}): Job = submit(result) {
        store.unlinkDirectory(id)
        directoryEpochs.remove(id)
        releaseUnusedGrants()
    }

    fun refreshDirectory(id: String, result: (Result<LocalAudioDirectoryRefreshResult>) -> Unit = {}): Job =
        startImport(null, LocalImportMode.COPY, 0, { response ->
            result(response.map { LocalAudioDirectoryRefreshResult(id, it,
                state.value.directories.firstOrNull { link -> link.id == id }?.missingCount ?: 0) })
        }, directoryId = id) { emptyList() }

    fun relink(
        audioId: String,
        uri: Uri,
        grantedFlags: Int,
        result: (Result<Unit>) -> Unit = {},
    ): Job = submit(result) {
        val previous = store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
        if (previous.item.segment != null) throw LocalAudioFailure(LocalAudioError.INVALID_TARGET)
        if (previous.source.mode != LocalImportMode.REFERENCE) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
        try {
            acquireSourceRead(uri, grantedFlags, explicit = true)
            val context = currentCoroutineContext()
            val document = documents.describe(uri)
            val metadata = documents.metadataForImport(document, LocalImportMode.REFERENCE) { context.ensureActive() }
            documents.open(uri).use { if (it.read() < 0) throw LocalAudioFailure(LocalAudioError.READ_FAILED) }
            val lease = if (autoArtworkEnabled() && !DsfPlaybackSupport.isCandidate(document.name, document.mime))
                artwork?.prepare(uri, metadata) { context.ensureActive() } else null
            try {
                context.ensureActive()
                store.relink(audioId, metadata.copy(artworkKey = lease?.key), LocalAudioSource(LocalImportMode.REFERENCE, uri.toString(),
                    AndroidLocalAudioDocuments.identity(uri), uri.toString()))
                nextSourceEpoch(audioId)
            } finally {
                lease?.close()
                pruneArtwork()
            }
        } finally { releaseUnusedGrants() }
    }

    /** Explicit bounded read; does not acquire grants, update the library or retain URIs in state. */
    fun inspectFormat(audioId: String, result: (Result<LocalAudioFormatInfo>) -> Unit = {}): Job = scope.launch {
        initialization.join()
        val response = try {
            val value = withContext(Dispatchers.IO) {
                val context = currentCoroutineContext()
                val stored = commands.withLock {
                    requireReady()
                    store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                }
                val uri = sourceProbe.read(stored) { context.ensureActive() }
                context.ensureActive()
                val facts = LocalAudioFormatInspector.inspect {
                    if (stored.source.mode == LocalImportMode.COPY) files.resolve(stored.source.location).inputStream()
                    else documents.open(uri)
                }
                commands.withLock {
                    context.ensureActive()
                    val latest = store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                    if (sourceVersion(latest) != sourceVersion(stored)) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                }
                LocalAudioFormatInfo(audioId, facts?.codec, facts?.sampleRateHz, facts?.bitsPerSample, facts?.channelCount)
            }
            Result.success(value)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            Result.failure(when (error) {
                is LocalAudioFailure -> error
                is SecurityException -> LocalAudioFailure(LocalAudioError.PERMISSION_REQUIRED)
                is java.io.FileNotFoundException -> LocalAudioFailure(LocalAudioError.NOT_FOUND)
                else -> LocalAudioFailure(LocalAudioError.READ_FAILED)
            })
        }
        currentCoroutineContext().ensureActive()
        result(response)
    }
    /** Metadata-only queue; UI/controller never receives document references or managed paths. */
    internal suspend fun preparePlayback(folderId: String?, audioId: String? = null, fromStart: Boolean = false): LocalAudioPlaybackQueue =
        withQueuePreparation { prepare(folderId, audioId, fromStart) }

    /** Restore an edited queue by stable IDs without reopening documents or resetting user data. */
    internal suspend fun prepareSavedPlayback(saved: SavedLocalAudioQueue): LocalAudioPlaybackQueue =
        withQueuePreparation { restore(saved) }

    private suspend fun withQueuePreparation(action: LocalAudioQueuePreparation.() -> LocalAudioPlaybackQueue): LocalAudioPlaybackQueue =
        withContext(Dispatchers.IO) {
            initialization.join()
            commands.withLock {
                requireReady()
                queuePreparation.action()
            }
        }

    /** Resolve on a loader/IO thread. The returned capability is never controller/UI state. */
    internal suspend fun resolveForPlayback(audioId: String, expectedVersion: String? = null): LocalAudioPlaybackSource = withContext(Dispatchers.IO) {
        initialization.join()
        val context = currentCoroutineContext()
        val inspection = commands.withLock {
            context.ensureActive()
            requireReady()
            val stored = store.source(audioId) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
            if (expectedVersion != null && sourceVersion(stored) != expectedVersion) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
            captureInspection(stored)
        }
        var uri: Uri? = null
        var recoveryAction: LocalAudioRecoveryAction? = null
        val error = try {
            uri = sourceProbe.read(inspection.stored) { context.ensureActive() }
            null
        } catch (error: CancellationException) { throw error }
        catch (error: LocalAudioFailure) { recoveryAction = error.recoveryAction; error.error }
        commands.withLock {
            context.ensureActive()
            val observation = recordInspection(inspection, error, playback = true)
            observation.error?.let { throw LocalAudioFailure(it, if (it == error) recoveryAction else null) }
            LocalAudioPlaybackSource(store.source(audioId)!!.item, uri!!)
        }
    }

    private fun nextSourceEpoch(audioId: String): Long = (++sourceEpoch).also { sourceEpochs[audioId] = it }

    private fun nextSourceObservation(audioId: String): Long = (++sourceEpoch).also { sourceObservations[audioId] = it }

    /** Called under commands. Explicit selections can restore a grant used by an old read. */
    private fun acquireSourceRead(grant: Uri, flags: Int, explicit: Boolean = false) {
        documents.acquireRead(grant, flags)
        if (explicit || flags != 0) authorizationEpochs[grant.toString()] = ++sourceEpoch
    }

    private fun captureInspection(stored: StoredLocalAudio): SourceInspection {
        val id = stored.item.id
        val observation = nextSourceObservation(id)
        return SourceInspection(stored, sourceEpochs[id] ?: 0L, observation, authorizationEpochs[stored.source.grantUri] ?: 0L)
    }

    private fun obsoleteInspection(inspection: SourceInspection, requireLatest: Boolean = true): LocalAudioSourceCheckResult? {
        val id = inspection.stored.item.id
        val current = store.source(id) ?: return LocalAudioSourceCheckResult(id, error = LocalAudioError.NOT_FOUND)
        if (sourceVersion(current) != sourceVersion(inspection.stored)) {
            return LocalAudioSourceCheckResult(id, error = LocalAudioError.SOURCE_CHANGED)
        }
        if ((sourceEpochs[id] ?: 0L) != inspection.epoch) return LocalAudioSourceCheckResult(id, error = LocalAudioError.SOURCE_CHANGED)
        if (requireLatest && inspection.authorization != (authorizationEpochs[inspection.stored.source.grantUri] ?: 0L)) {
            return LocalAudioSourceCheckResult(id, error = LocalAudioError.STALE_STATE)
        }
        if (requireLatest && sourceObservations[id] != inspection.observation) {
            return LocalAudioSourceCheckResult(id, error = LocalAudioError.STALE_STATE)
        }
        return null
    }

    /** Called under commands only, after the provider stream has closed. */
    private fun recordInspection(inspection: SourceInspection, error: LocalAudioError?, playback: Boolean = false): LocalAudioSourceCheckResult {
        obsoleteInspection(inspection, requireLatest = !playback)?.let { return it }
        val id = inspection.stored.item.id
        val availability = when (error) {
            null -> LocalAudioAvailability.AVAILABLE
            LocalAudioError.PERMISSION_REQUIRED -> LocalAudioAvailability.PERMISSION_REQUIRED
            LocalAudioError.NOT_FOUND -> LocalAudioAvailability.MISSING
            else -> LocalAudioAvailability.UNREADABLE
        }
        // A newer check can own availability while an older valid playback read still completes.
        if (playback && (sourceObservations[id] != inspection.observation ||
                inspection.authorization != (authorizationEpochs[inspection.stored.source.grantUri] ?: 0L))) {
            return LocalAudioSourceCheckResult(id, availability, error)
        }
        if (store.source(id)!!.item.availability != availability) {
            store.setAvailability(id, availability)
            publish()
        }
        return LocalAudioSourceCheckResult(id, availability, error, applied = true)
    }

    private fun startImport(
        folderId: String?,
        mode: LocalImportMode,
        flags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit,
        directoryId: String? = null,
        inputs: suspend () -> List<Pair<LocalAudioDocument, Uri>>,
    ): Job {
        // This facade is a main-thread command API, like the existing wallpaper/playback facades.
        if (importJob?.isCompleted == false || localTransfers.running) return scope.launch {
            result(Result.failure(LocalAudioFailure(LocalAudioError.LIMIT_REACHED)))
        }
        val runId = ++importRunId
        importing.value = LocalAudioImportState(running = true, runId = runId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            initialization.join()
            var refreshing: DirectoryRefresh? = null
            val response = try {
                withContext(Dispatchers.IO) {
                    importGate.withLock {
                        val targetFolder = commands.withLock {
                            requireReady()
                            refreshing = directoryId?.let { id ->
                                DirectoryRefresh(store.directory(id) ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND), directoryEpochs[id] ?: 0)
                            }
                            val target = refreshing?.stored?.link?.folderId ?: folderId ?: throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                            if (state.value.folders.none { it.id == target }) throw LocalAudioFailure(LocalAudioError.NOT_FOUND)
                            refreshing?.let { importingGrants.add(it.stored.treeUri) }
                            target
                        }
                        try {
                            val chosen = refreshing?.let { refresh ->
                                val tree = Uri.parse(refresh.stored.treeUri)
                                // Flags zero means an existing persisted grant is required; never invent authorization.
                                documents.acquireRead(tree, 0)
                                val context = currentCoroutineContext()
                                documents.children(tree, refresh.stored.link.includeSubdirectories) { context.ensureActive() }
                                    .distinctBy { AndroidLocalAudioDocuments.identity(it.uri) }.map { it to tree }
                            } ?: inputs()
                            if (chosen.size > LocalAudioLimits.MAX_BATCH) throw LocalAudioFailure(LocalAudioError.LIMIT_REACHED)
                            updateImport(runId) { it.copy(total = chosen.size) }
                            val results = mutableListOf<LocalAudioImportResult>()
                            for ((document, grant) in chosen) {
                                currentCoroutineContext().ensureActive()
                                updateImport(runId) { it.copy(currentName = document.name, copiedBytes = 0, expectedBytes = document.size) }
                                val item = try {
                                    LocalAudioImportResult(document.name, importOne(targetFolder, document, grant,
                                        refreshing?.stored?.link?.mode ?: mode, flags, refreshing, runId).id)
                                } catch (error: CancellationException) { throw error }
                                catch (error: Exception) {
                                    val failed = localAudioFailure(error)
                                    LocalAudioImportResult(document.name, error = failed.error, recoveryAction = failed.recoveryAction)
                                }
                                results += item
                                updateImport(runId) { it.copy(processed = results.size, results = results.toList()) }
                                commands.withLock { publish() }
                            }
                            refreshing?.let { refresh -> commands.withLock {
                                currentCoroutineContext().ensureActive()
                                ensureDirectoryCurrent(refresh)
                                store.finishDirectoryRefresh(refresh.stored.link.id,
                                    chosen.map { AndroidLocalAudioDocuments.identity(it.first.uri) }.toSet(),
                                    System.currentTimeMillis().coerceAtLeast(0), failedItems = results.count { it.error != null })
                                publish()
                            } }
                            results.toList()
                        } catch (error: CancellationException) { throw error }
                        catch (error: Exception) {
                            refreshing?.let { refresh -> commands.withLock {
                                if (directoryCurrent(refresh)) store.setDirectoryError(refresh.stored.link.id, localAudioFailure(error).error)
                            } }
                            throw error
                        } finally {
                            withContext(NonCancellable) {
                                updateImport(runId) { it.copy(running = false, currentName = null) }
                                commands.withLock {
                                    importingGrants.clear(); importingCopies.clear()
                                    publish()
                                    releaseUnusedGrants()
                                }
                            }
                        }
                    }
                }.let { Result.success(it) }
            } catch (error: CancellationException) {
                updateImport(runId) { it.copy(running = false, currentName = null, cancelled = true) }
                throw error
            } catch (error: Exception) {
                val reason = localAudioFailure(error)
                Result.failure(reason)
            }
            updateImport(runId) { it.copy(running = false, currentName = null,
                completed = response.isSuccess, error = (response.exceptionOrNull() as? LocalAudioFailure)?.error) }
            if (importing.value.runId == runId) {
                importJob = null // File/grant cleanup above is complete before releasing the slot.
                result(response)
            }
        }
        importJob = job
        job.invokeOnCompletion { if (job.isCancelled) updateImport(runId) {
            it.copy(running = false, currentName = null, cancelled = true)
        } }
        job.start()
        return job
    }

    private suspend fun importOne(folderId: String, document: LocalAudioDocument, grant: Uri, mode: LocalImportMode, flags: Int,
        refreshing: DirectoryRefresh? = null, runId: Long): LocalAudioItem {
        val context = currentCoroutineContext()
        document.readError?.let { throw LocalAudioFailure(it) }
        val identity = AndroidLocalAudioDocuments.identity(document.uri)
        val origin = refreshing?.let { LocalAudioDirectoryImport(it.stored.link.id, identity,
            document.size?.takeIf { size -> size in 1..LocalAudioLimits.MAX_FILE_BYTES }, document.modifiedAtMs) }
        if (refreshing != null) {
            val reused = commands.withLock {
                context.ensureActive()
                ensureDirectoryCurrent(refreshing)
                val previous = store.directoryEntry(refreshing.stored.link.id, identity)
                val stored = previous?.let { store.source(it.audioId) }
                if (mode == LocalImportMode.COPY && previous != null && stored?.source?.mode == LocalImportMode.COPY &&
                    document.size != null && document.modifiedAtMs != null && previous.origin.sizeBytes == document.size &&
                    previous.origin.modifiedAtMs == document.modifiedAtMs &&
                    runCatching { files.resolve(stored.source.location).length() == document.size }.getOrDefault(false)) {
                    store.importAudio(folderId, stored.item.metadata.copy(fileName = document.name,
                        sizeBytes = document.size, modifiedAtMs = document.modifiedAtMs), stored.source, origin)
                        .also { nextSourceObservation(it.id) }
                } else null
            }
            if (reused != null) return reused
        }
        if (mode == LocalImportMode.REFERENCE) commands.withLock {
            acquireSourceRead(grant, flags)
            importingGrants.add(grant.toString())
        }
        val metadata = documents.metadataForImport(document, mode) { context.ensureActive() }
        val dsfInfo = if (DsfPlaybackSupport.isCandidate(document.name, document.mime)) {
            val header = documents.readRange(document.uri, 0, DsfFileParser.HEADER_SIZE) { context.ensureActive() }
                ?: throw LocalAudioFailure(LocalAudioError.READ_FAILED)
            try { DsfFileParser.parse(header, document.size).also {
                if (!DsfPlaybackSupport.supports(it) || it.durationMs != metadata.durationMs)
                    throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
            } }
            catch (_: DsfParseFailure) { throw LocalAudioFailure(LocalAudioError.UNSUPPORTED_AUDIO) }
        } else null
        context.ensureActive()
        if (mode == LocalImportMode.REFERENCE) {
            documents.open(document.uri).use { if (it.read() < 0) throw LocalAudioFailure(LocalAudioError.READ_FAILED) }
            val lease = if (autoArtworkEnabled() && dsfInfo == null) artwork?.prepare(document.uri, metadata) { context.ensureActive() } else null
            try {
                return commands.withLock {
                    context.ensureActive()
                    refreshing?.let(::ensureDirectoryCurrent)
                    store.importAudio(folderId, metadata.copy(artworkKey = lease?.key), LocalAudioSource(mode, document.uri.toString(), identity, grant.toString()), origin)
                        .also { nextSourceObservation(it.id) }
                }
            } finally { releaseArtwork(lease) }
        }
        var lastPublished = 0L
        val copied = files.copy({ documents.open(document.uri) }, document.size, { context.ensureActive() }) { bytes ->
            val now = System.nanoTime()
            if (now - lastPublished >= 200_000_000L) {
                updateImport(runId) { it.copy(copiedBytes = bytes) }
                lastPublished = now
            }
        }
        return withContext(NonCancellable) {
            commands.withLock { importingCopies.add(copied.name) }
            var lease: LocalArtworkLease? = null
            try {
                context.ensureActive()
                var copyMetadata = metadata
                if (dsfInfo != null) {
                    val tags = validateDsfCopy(files.resolve(copied.name), dsfInfo) { context.ensureActive() }
                    copyMetadata = metadata.copy(title = LocalAudioNames.clean(tags?.title),
                        creator = LocalAudioNames.clean(tags?.artist))
                    val after = documents.describe(document.uri)
                    after.readError?.let { throw LocalAudioFailure(it) }
                    if (after.size != document.size || after.modifiedAtMs != document.modifiedAtMs)
                        throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                }
                lease = if (autoArtworkEnabled() && dsfInfo == null) artwork?.prepare(Uri.fromFile(files.resolve(copied.name)), metadata) { context.ensureActive() } else null
                commands.withLock {
                    context.ensureActive()
                    refreshing?.let(::ensureDirectoryCurrent)
                    if (files.resolve(copied.name).length() != copied.bytes) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
                    val item = store.importAudio(folderId, copyMetadata.copy(sizeBytes = copied.bytes, artworkKey = lease?.key), LocalAudioSource(mode, copied.name, copied.name), origin)
                    nextSourceObservation(item.id)
                    updateImport(runId) { it.copy(copiedBytes = copied.bytes) }
                    item
                }
            } finally {
                lease?.close()
                commands.withLock {
                    importingCopies.remove(copied.name)
                    // Keep any uncertain DB commit rather than risk deleting another entry's audio.
                    if (copied.created && runCatching { copied.name !in store.retainedCopyNames() }.getOrDefault(false)) files.discard(copied.name)
                    pruneArtwork()
                }
            }
        }
    }

    private fun directoryCurrent(value: DirectoryRefresh): Boolean {
        val current = store.directory(value.stored.link.id) ?: return false
        return current.treeUri == value.stored.treeUri && current.link.folderId == value.stored.link.folderId &&
            current.link.mode == value.stored.link.mode && current.link.includeSubdirectories == value.stored.link.includeSubdirectories &&
            (directoryEpochs[current.link.id] ?: 0) == value.epoch
    }
    private fun ensureDirectoryCurrent(value: DirectoryRefresh) {
        if (!directoryCurrent(value)) throw LocalAudioFailure(LocalAudioError.SOURCE_CHANGED)
    }

    private fun <T> submit(result: (Result<T>) -> Unit, action: suspend () -> T): Job = scope.launch {
        initialization.join()
        val response = withContext(Dispatchers.IO) {
            commands.withLock {
                try {
                    requireReady()
                    val value = action()
                    publish()
                    Result.success(value)
                } catch (error: CancellationException) { throw error }
                catch (error: Exception) {
                    val reason = localAudioFailure(error)
                    mutable.value = mutable.value.copy(error = reason.error)
                    Result.failure(reason)
                }
            }
        }
        result(response)
    }

    private fun publish() {
        mutable.value = store.read().copy(ready = true)
        searching.update { search ->
            val page = search.page
            if (page != null && !page.isCurrent(mutable.value)) search.copy(error = LocalAudioError.STALE_STATE)
            else search
        }
    }
    private fun requireReady() { if (!state.value.ready) throw LocalAudioFailure(LocalAudioError.STORAGE_FAILED) }
    private fun releaseUnusedGrants() { documents.releaseUnused(store.retainedGrantUris() + importingGrants + localTransfers.retainedGrants()) }
    /** Called under commands; a failed DB read must never collect possibly referenced images. */
    private fun pruneArtwork() { runCatching { artwork?.prune(store.retainedArtworkKeys()) } }
    private suspend fun releaseArtwork(lease: LocalArtworkLease?) = withContext(NonCancellable) {
        lease?.close()
        commands.withLock { pruneArtwork() }
    }
    companion object {
        internal fun sourceVersion(value: StoredLocalAudio): String {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { output ->
                listOf(value.source.mode.name, value.source.location, value.source.identity, value.source.grantUri.orEmpty()).forEach { field ->
                    val utf8 = field.toByteArray(Charsets.UTF_8)
                    output.writeInt(utf8.size); output.write(utf8)
                }
                output.writeLong(value.item.metadata.sizeBytes ?: -1)
                // Preserve legacy hashes until a provider supplies a reliable modification value.
                if (value.source.mode == LocalImportMode.REFERENCE) value.item.metadata.modifiedAtMs?.let { output.writeLong(it) }
                value.item.segment?.let {
                    output.writeUTF("cue-segment-v1"); output.writeLong(it.startUs); output.writeLong(it.endUs); output.writeInt(it.trackNumber)
                }
            }
            return MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}

internal fun localAudioFailure(error: Exception): LocalAudioFailure = when (error) {
    is CancellationException -> throw error
    is LocalAudioFailure -> error
    is SecurityException -> LocalAudioFailure(LocalAudioError.PERMISSION_REQUIRED)
    is IllegalArgumentException -> LocalAudioFailure(LocalAudioError.INVALID_NAME)
    else -> LocalAudioFailure(LocalAudioError.STORAGE_FAILED)
}

internal class LocalAudioPlaybackSource(val item: LocalAudioItem, private val uri: Uri) {
    fun readUri(): Uri = uri
    override fun toString(): String = "LocalAudioPlaybackSource(redacted)"
}
