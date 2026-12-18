package tech.musxi.player.ui.localaudio

import android.net.Uri
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import tech.musxi.core.localaudio.CueImportPreview
import tech.musxi.core.localaudio.CuePreviewError
import tech.musxi.core.localaudio.CuePreviewState
import tech.musxi.core.localaudio.LocalAudioBackupResult
import tech.musxi.core.localaudio.LocalAudioBatchResult
import tech.musxi.core.localaudio.LocalAudioDirectoryLink
import tech.musxi.core.localaudio.LocalAudioDirectoryRefreshResult
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioExportResult
import tech.musxi.core.localaudio.LocalAudioFailure
import tech.musxi.core.localaudio.LocalAudioFolder
import tech.musxi.core.localaudio.LocalAudioImportResult
import tech.musxi.core.localaudio.LocalAudioImportState
import tech.musxi.core.localaudio.LocalAudioItem
import tech.musxi.core.localaudio.LocalAudioLibraryState
import tech.musxi.core.localaudio.LocalAudioQuery
import tech.musxi.core.localaudio.LocalAudioRecoveryAction
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioRestoreResult
import tech.musxi.core.localaudio.LocalAudioSearchPage
import tech.musxi.core.localaudio.LocalAudioSearchState
import tech.musxi.core.localaudio.LocalAudioSort
import tech.musxi.core.localaudio.LocalAudioSortResult
import tech.musxi.core.localaudio.LocalAudioTransferState
import tech.musxi.core.localaudio.LocalAudioVersionToken
import tech.musxi.core.localaudio.LocalAudioLimits
import tech.musxi.core.localaudio.LocalAudioSourceCheckResult
import tech.musxi.core.localaudio.LocalAudioSourceCheckState
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.MusxiApplication
import tech.musxi.player.localaudio.LocalArtworkCrop
import tech.musxi.player.localaudio.LocalAudioArtworkResult
import tech.musxi.player.localaudio.LocalAudioArtworkState
import tech.musxi.player.localaudio.LocalAudioRestoreState
import tech.musxi.player.localaudio.PreviewFailure

/**
 * What the 本地音频 pages need from the app: the library and its two running jobs as state, and the
 * commands that change them. The pages depend on this and nothing else, so a test can hand them a
 * fake and check which command a tap sends.
 *
 * Every command is called on the main thread and calls back on the main thread, as the repository
 * and the playback adapter already do. Short commands are deliberately not cancelled when a page
 * leaves: their transaction may already be committed, and cancelling only swallows the callback.
 */
interface LocalAudioController {
    val library: StateFlow<LocalAudioLibraryState>
    val imports: StateFlow<LocalAudioImportState>
    val sourceChecks: StateFlow<LocalAudioSourceCheckState>
    val restoreState: StateFlow<LocalAudioRestoreState>
    val searchState: StateFlow<LocalAudioSearchState> get() = IdleSearchState
    val transfers: StateFlow<LocalAudioTransferState> get() = IdleTransferState
    val cuePreview: StateFlow<CuePreviewState> get() = IdleCuePreviewState
    val artworkFill: StateFlow<LocalAudioArtworkState> get() = IdleArtworkFillState
    /** The playback service is bound; local play and restore wait for it. */
    val connected: StateFlow<Boolean>

    fun search(request: LocalAudioQuery, result: (Result<LocalAudioSearchPage>) -> Unit) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun clearSearch() {}
    fun sortFolder(
        folderId: String,
        sort: LocalAudioSort,
        descending: Boolean,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioSortResult>) -> Unit,
    ) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }

    fun createFolder(name: String, result: (Result<LocalAudioFolder>) -> Unit)
    fun renameFolder(id: String, name: String, result: (Result<Unit>) -> Unit)
    fun moveFolder(id: String, toStart: Boolean, result: (Result<Unit>) -> Unit) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun setContinuePlayback(id: String, enabled: Boolean, result: (Result<Unit>) -> Unit)
    fun deleteFolder(id: String, result: (Result<Unit>) -> Unit)

    /** A null [name] puts the tag title or file name back. */
    fun renameAudio(id: String, name: String?, result: (Result<Unit>) -> Unit)
    fun addToFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit)
    fun removeFromFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit)
    fun deleteAudio(audioId: String, result: (Result<Unit>) -> Unit)

    /** expectedRevision is library.organizationRevision, never the legacy all-change counter. */
    fun addToFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long, result: (Result<LocalAudioBatchResult>) -> Unit)
    fun removeFromFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long, result: (Result<LocalAudioBatchResult>) -> Unit)
    fun moveToFolderBatch(sourceFolderId: String, destinationFolderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit)
    fun checkSources(audioIds: List<String>, expectedRevision: Long, result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit)

    fun importFiles(folderId: String, uris: List<Uri>, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit)
    fun importDirectory(folderId: String, tree: Uri, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit)
    fun cancelImport()
    fun linkDirectory(folderId: String, tree: Uri, name: String, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<LocalAudioDirectoryLink>) -> Unit)
    fun refreshDirectory(id: String, result: (Result<LocalAudioDirectoryRefreshResult>) -> Unit)
    fun reauthorizeDirectory(id: String, tree: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit)
    fun unlinkDirectory(id: String, result: (Result<Unit>) -> Unit)
    fun relink(audioId: String, uri: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit)

    /** `play(folder)` continues, `play(folder, id)` starts at one row, `play(null, id)` plays one recording. */
    fun play(folderId: String?, audioId: String?, fromStart: Boolean, result: (Result<Unit>) -> Unit)
    fun restoreLastQueue(result: (Result<Unit>) -> Unit)

    /** The image file behind a row's artwork key, or null when there is none (or it is gone). */
    fun artworkFile(key: String): java.io.File? = null

    /** Display artwork file respecting the local artwork preference; user-selected images always win. */
    fun displayArtworkFile(item: LocalAudioItem): java.io.File? =
        if (item.artworkCustom || autoArtwork.value) item.artworkKey?.let(::artworkFile) else null

    /** Fills in missing embedded/frame covers for a bounded batch at the organization revision. */
    fun fillArtwork(
        audioIds: List<String>,
        expectedRevision: Long,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit,
    ) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }

    /**
     * False when 我的 → 外观 → 本地封面 is 不读取: covers read from the files are hidden, a picture the
     * user chose still shows. Rows are rebuilt when it changes.
     */
    val autoArtwork: StateFlow<Boolean> get() = AlwaysAutoArtwork

    /**
     * Uses the picked image as this recording's cover; the image grant is only used during the call.
     * [crop] is the part of the EXIF-upright picture to keep, or null for the whole picture.
     */
    fun setCustomArtwork(audioId: String, image: Uri, grantedFlags: Int, crop: LocalArtworkCrop? = null,
        result: (Result<Unit>) -> Unit) {
        result(Result.failure(UnsupportedOperationException()))
    }
    /** Drops the user's picture; the cover read from the file (if any, and if shown) comes back. */
    fun clearCustomArtwork(audioId: String, result: (Result<Unit>) -> Unit) {
        result(Result.failure(UnsupportedOperationException()))
    }
    /** Applies one cropped image across multiple recordings (e.g. a folder or whole-track CUE). */
    fun setCustomArtworkBatch(
        audioIds: List<String>,
        image: Uri,
        grantedFlags: Int,
        crop: LocalArtworkCrop? = null,
        wholeFolderId: String? = null,
        result: (Result<Unit>) -> Unit,
    ) {
        if (audioIds.size == 1 && wholeFolderId == null) setCustomArtwork(audioIds.single(), image, grantedFlags, crop, result)
        else result(Result.failure(UnsupportedOperationException()))
    }
    /** Drops custom covers across multiple recordings so each falls back to embedded art or acrylic sleeve. */
    fun clearCustomArtworkBatch(audioIds: List<String>, result: (Result<Unit>) -> Unit) {
        if (audioIds.size == 1) clearCustomArtwork(audioIds.single(), result)
        else result(Result.failure(UnsupportedOperationException()))
    }
    /** Applies [sourceAudioId]'s custom cover onto every recording in [targetAudioIds]. */
    fun copyCustomArtworkToBatch(sourceAudioId: String, targetAudioIds: List<String>, result: (Result<Unit>) -> Unit) {
        result(Result.failure(UnsupportedOperationException()))
    }

    fun exportAudio(audioId: String, target: Uri, grantedFlags: Int, result: (Result<LocalAudioExportResult>) -> Unit) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun backupOrganization(target: Uri, grantedFlags: Int, result: (Result<LocalAudioBackupResult>) -> Unit) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun previewOrganization(source: Uri, result: (Result<LocalAudioRestorePreview>) -> Unit) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun restoreOrganization(
        backupId: String,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioRestoreResult>) -> Unit,
    ) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
    fun cancelTransfer() {}
    fun clearTransfer(runId: Long) {}

    fun previewCue(
        cue: Uri,
        audioUris: List<Uri>,
        bindings: Map<Int, Int> = emptyMap(),
        result: (Result<CueImportPreview>) -> Unit = {},
    ) {
        result(Result.failure(PreviewFailure(CuePreviewError.READ_FAILED)))
    }
    fun cancelCuePreview() {}
    fun clearCuePreview() {}
    fun importCue(
        folderId: String,
        cue: Uri,
        audioUris: List<Uri>,
        expectedPreviewRevision: Long,
        expectedVersion: LocalAudioVersionToken,
        bindings: Map<Int, Int> = emptyMap(),
        mode: LocalImportMode = LocalImportMode.COPY,
        grantedFlags: Int = 0,
        result: (Result<List<LocalAudioItem>>) -> Unit,
    ) {
        result(Result.failure(LocalAudioFailure(LocalAudioError.STORAGE_FAILED)))
    }
}

private val AlwaysAutoArtwork: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(true)
private val IdleSearchState: StateFlow<LocalAudioSearchState> = kotlinx.coroutines.flow.MutableStateFlow(LocalAudioSearchState())
private val IdleTransferState: StateFlow<LocalAudioTransferState> = kotlinx.coroutines.flow.MutableStateFlow(LocalAudioTransferState())
private val IdleCuePreviewState: StateFlow<CuePreviewState> = kotlinx.coroutines.flow.MutableStateFlow(CuePreviewState())
private val IdleArtworkFillState: StateFlow<LocalAudioArtworkState> = kotlinx.coroutines.flow.MutableStateFlow(LocalAudioArtworkState())

/** The real one: the app's local library, its playback adapter and the playback connection. */
class AppLocalAudioController(private val app: MusxiApplication) : LocalAudioController {
    private val repo get() = app.localAudio
    private val playback get() = app.localAudioPlayback

    override val library: StateFlow<LocalAudioLibraryState> get() = repo.state
    override val imports: StateFlow<LocalAudioImportState> get() = repo.imports
    override val sourceChecks: StateFlow<LocalAudioSourceCheckState> get() = repo.sourceChecks
    override val restoreState: StateFlow<LocalAudioRestoreState> get() = playback.restoreState
    override val searchState: StateFlow<LocalAudioSearchState> get() = repo.searchState
    override val transfers: StateFlow<LocalAudioTransferState> get() = repo.transfers
    override val cuePreview: StateFlow<CuePreviewState> get() = repo.cuePreview.state
    override val artworkFill: StateFlow<LocalAudioArtworkState> get() = repo.artworkFill
    override val connected: StateFlow<Boolean> = MappedStateFlow(app.playback.state) { it.connected }

    override fun search(request: LocalAudioQuery, result: (Result<LocalAudioSearchPage>) -> Unit) {
        repo.search(request, result)
    }
    override fun clearSearch() { repo.clearSearch() }
    override fun sortFolder(
        folderId: String,
        sort: LocalAudioSort,
        descending: Boolean,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioSortResult>) -> Unit,
    ) {
        repo.sortFolder(folderId, sort, descending, expectedVersion, result)
    }

    override fun createFolder(name: String, result: (Result<LocalAudioFolder>) -> Unit) { repo.createFolder(name, result) }
    override fun renameFolder(id: String, name: String, result: (Result<Unit>) -> Unit) { repo.renameFolder(id, name, result) }
    override fun moveFolder(id: String, toStart: Boolean, result: (Result<Unit>) -> Unit) { repo.moveFolder(id, toStart, result) }
    override fun setContinuePlayback(id: String, enabled: Boolean, result: (Result<Unit>) -> Unit) {
        repo.setContinuePlayback(id, enabled, result)
    }
    override fun deleteFolder(id: String, result: (Result<Unit>) -> Unit) { repo.deleteFolder(id, result) }
    override fun renameAudio(id: String, name: String?, result: (Result<Unit>) -> Unit) { repo.renameAudio(id, name, result) }
    override fun addToFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit) {
        repo.addToFolder(folderId, audioId, result)
    }
    override fun removeFromFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit) {
        repo.removeFromFolder(folderId, audioId, result)
    }
    override fun deleteAudio(audioId: String, result: (Result<Unit>) -> Unit) { repo.deleteAudio(audioId, result) }
    override fun addToFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit) { repo.addToFolderBatch(folderId, audioIds, LocalAudioVersionToken(expectedRevision), result) }
    override fun removeFromFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit) { repo.removeFromFolderBatch(folderId, audioIds, LocalAudioVersionToken(expectedRevision), result) }
    override fun moveToFolderBatch(sourceFolderId: String, destinationFolderId: String, audioIds: List<String>,
        expectedRevision: Long, result: (Result<LocalAudioBatchResult>) -> Unit) {
        repo.moveToFolderBatch(sourceFolderId, destinationFolderId, audioIds, LocalAudioVersionToken(expectedRevision), result)
    }
    override fun checkSources(audioIds: List<String>, expectedRevision: Long,
        result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit) { repo.checkSources(audioIds, LocalAudioVersionToken(expectedRevision), result) }
    override fun importFiles(folderId: String, uris: List<Uri>, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit) { repo.importFiles(folderId, uris, mode, grantedFlags, result) }
    override fun importDirectory(folderId: String, tree: Uri, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit) {
        repo.importDirectory(folderId, tree, mode, grantedFlags, includeSubdirectories = false, result = result)
    }
    override fun cancelImport() = repo.cancelImport()
    override fun linkDirectory(folderId: String, tree: Uri, name: String, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<LocalAudioDirectoryLink>) -> Unit) {
        repo.linkDirectory(folderId, tree, name, mode, grantedFlags, includeSubdirectories = false, result = result)
    }
    override fun refreshDirectory(id: String, result: (Result<LocalAudioDirectoryRefreshResult>) -> Unit) {
        repo.refreshDirectory(id, result)
    }
    override fun reauthorizeDirectory(id: String, tree: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit) {
        repo.reauthorizeDirectory(id, tree, grantedFlags, result)
    }
    override fun unlinkDirectory(id: String, result: (Result<Unit>) -> Unit) { repo.unlinkDirectory(id, result) }
    override fun relink(audioId: String, uri: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit) {
        repo.relink(audioId, uri, grantedFlags, result)
    }
    override fun play(folderId: String?, audioId: String?, fromStart: Boolean, result: (Result<Unit>) -> Unit) {
        playback.play(folderId, audioId, fromStart, playWhenReady = true, callback = result)
    }
    override fun restoreLastQueue(result: (Result<Unit>) -> Unit) { playback.restoreLastQueue(result) }
    override fun artworkFile(key: String): java.io.File? = repo.artworkFile(key)
    override fun displayArtworkFile(item: LocalAudioItem): java.io.File? = repo.displayArtworkFile(item)
    override fun fillArtwork(
        audioIds: List<String>,
        expectedRevision: Long,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit,
    ) {
        repo.fillArtwork(audioIds, LocalAudioVersionToken(expectedRevision), result)
    }
    override val autoArtwork: StateFlow<Boolean> = MappedStateFlow(app.settings) { it.localArtworkMode != LOCAL_ARTWORK_OFF }
    override fun setCustomArtwork(audioId: String, image: Uri, grantedFlags: Int, crop: LocalArtworkCrop?,
        result: (Result<Unit>) -> Unit) {
        repo.setCustomArtwork(audioId, image, grantedFlags, crop, result)
    }
    override fun clearCustomArtwork(audioId: String, result: (Result<Unit>) -> Unit) { repo.clearCustomArtwork(audioId, result) }
    override fun setCustomArtworkBatch(
        audioIds: List<String>,
        image: Uri,
        grantedFlags: Int,
        crop: LocalArtworkCrop?,
        wholeFolderId: String?,
        result: (Result<Unit>) -> Unit,
    ) {
        repo.setCustomArtworkBatch(audioIds, image, grantedFlags, crop, wholeFolderId, result)
    }
    override fun clearCustomArtworkBatch(audioIds: List<String>, result: (Result<Unit>) -> Unit) {
        repo.clearCustomArtworkBatch(audioIds, result)
    }
    override fun copyCustomArtworkToBatch(sourceAudioId: String, targetAudioIds: List<String>, result: (Result<Unit>) -> Unit) {
        repo.copyCustomArtworkToBatch(sourceAudioId, targetAudioIds, result)
    }
    override fun exportAudio(audioId: String, target: Uri, grantedFlags: Int, result: (Result<LocalAudioExportResult>) -> Unit) {
        repo.exportAudio(audioId, target, grantedFlags, result)
    }
    override fun backupOrganization(target: Uri, grantedFlags: Int, result: (Result<LocalAudioBackupResult>) -> Unit) {
        repo.backupOrganization(target, grantedFlags, result)
    }
    override fun previewOrganization(source: Uri, result: (Result<LocalAudioRestorePreview>) -> Unit) {
        repo.previewOrganization(source, result)
    }
    override fun restoreOrganization(
        backupId: String,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioRestoreResult>) -> Unit,
    ) {
        repo.restoreOrganization(backupId, expectedVersion, result)
    }
    override fun cancelTransfer() = repo.cancelTransfer()
    override fun clearTransfer(runId: Long) = repo.clearTransfer(runId)
    override fun previewCue(
        cue: Uri,
        audioUris: List<Uri>,
        bindings: Map<Int, Int>,
        result: (Result<CueImportPreview>) -> Unit,
    ) {
        repo.cuePreview.preview(cue, audioUris, bindings, result)
    }
    override fun cancelCuePreview() = repo.cuePreview.cancel()
    override fun clearCuePreview() = repo.cuePreview.clear()
    override fun importCue(
        folderId: String,
        cue: Uri,
        audioUris: List<Uri>,
        expectedPreviewRevision: Long,
        expectedVersion: LocalAudioVersionToken,
        bindings: Map<Int, Int>,
        mode: LocalImportMode,
        grantedFlags: Int,
        result: (Result<List<LocalAudioItem>>) -> Unit,
    ) {
        repo.importCue(folderId, cue, audioUris, expectedPreviewRevision, expectedVersion, bindings, mode, grantedFlags, result)
    }
}

/** The two stored values of `AppSettings.localArtworkMode`. */
const val LOCAL_ARTWORK_AUTO = "AUTO"
const val LOCAL_ARTWORK_OFF = "OFF"

/**
 * A read-only view of one field of another StateFlow, without a coroutine scope of its own: the
 * controller is remembered by a composable, and a `stateIn` scope there would outlive it.
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class MappedStateFlow<T, R>(private val source: StateFlow<T>, private val transform: (T) -> R) : StateFlow<R> {
    override val value: R get() = transform(source.value)
    override val replayCache: List<R> get() = listOf(value)
    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        source.map(transform).distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}

/** The backend's error for a failed result, or null for one that is not a library failure. */
internal fun Result<*>.localError(): LocalAudioError? = (exceptionOrNull() as? LocalAudioFailure)?.error

/** The backend's recovery action for a failed result, or null when none applies. */
internal fun Result<*>.localRecovery(): LocalAudioRecoveryAction? =
    (exceptionOrNull() as? LocalAudioFailure)?.recoveryAction

/**
 * Whether [ids] can still be acted on in [state]: every recording still exists, every one is still
 * in [memberOf] when that is given, and every folder named in [folders] still exists. Checked with
 * the latest state at the moment the user confirms, because the selection was made on an older one.
 */
internal fun selectionStillValid(
    state: LocalAudioLibraryState,
    ids: List<String>,
    memberOf: String? = null,
    folders: List<String> = emptyList(),
): Boolean {
    if (!state.ready || ids.isEmpty()) return false
    val items = state.items.mapTo(HashSet()) { it.id }
    if (ids.any { it !in items }) return false
    val folderIds = state.folders.mapTo(HashSet()) { it.id }
    if ((folders + listOfNotNull(memberOf)).any { it !in folderIds }) return false
    if (memberOf != null) {
        val members = state.members.filter { it.folderId == memberOf }.mapTo(HashSet()) { it.audioId }
        if (ids.any { it !in members }) return false
    }
    return true
}

/**
 * Runs an organization-version checked command. Playback checkpoints do not invalidate the
 * selection; real organization changes still do. Recheck stable IDs before at most one retry.
 * The controller adapter converts this organization counter to an explicit backend token.
 */
internal fun <T> LocalAudioController.withFreshRevision(
    stillValid: (LocalAudioLibraryState) -> Boolean,
    command: (revision: Long, result: (Result<T>) -> Unit) -> Unit,
    /**
     * Runs the retry. The source check answers STALE_STATE from inside its own still-running job, and
     * a second check started there is refused as busy; it passes a post to the main thread instead.
     * Placed before [result] so callers can keep passing the result as a trailing lambda.
     */
    retry: (() -> Unit) -> Unit = { it() },
    result: (Result<T>) -> Unit,
) {
    val first = library.value
    if (!stillValid(first)) {
        result(Result.failure(SelectionChanged()))
        return
    }
    command(first.organizationRevision) { response ->
        if (response.localError() != LocalAudioError.STALE_STATE) {
            result(response)
            return@command
        }
        retry {
            val latest = library.value
            if (!stillValid(latest)) result(Result.failure(SelectionChanged())) else command(latest.organizationRevision, result)
        }
    }
}

/**
 * Runs a command taking a [LocalAudioVersionToken]: [LocalAudioLibraryState.fullToken] when the
 * operation depends on playback progress (e.g. LAST_PROGRESS sort) or
 * [LocalAudioLibraryState.organizationToken] otherwise, retrying at most once on STALE_STATE.
 */
internal fun <T> LocalAudioController.withFreshVersionToken(
    dependsOnProgress: Boolean,
    stillValid: (LocalAudioLibraryState) -> Boolean,
    command: (token: LocalAudioVersionToken, result: (Result<T>) -> Unit) -> Unit,
    retry: (() -> Unit) -> Unit = { it() },
    result: (Result<T>) -> Unit,
) {
    fun tokenOf(state: LocalAudioLibraryState): LocalAudioVersionToken =
        if (dependsOnProgress) state.fullToken else state.organizationToken
    val first = library.value
    if (!stillValid(first)) {
        result(Result.failure(SelectionChanged()))
        return
    }
    command(tokenOf(first)) { response ->
        if (response.localError() != LocalAudioError.STALE_STATE) {
            result(response)
            return@command
        }
        retry {
            val latest = library.value
            if (!stillValid(latest)) result(Result.failure(SelectionChanged()))
            else command(tokenOf(latest), result)
        }
    }
}

/**
 * The picked recordings no longer fit when the user confirmed: some were deleted or moved out
 * meanwhile. Told apart from STALE_STATE, which only means "try again".
 */
internal class SelectionChanged : RuntimeException("selection changed")

/** Words for an organizing failure: a changed selection, a busy library, or the backend's reason. */
internal fun organizeFailureText(result: Result<*>, busy: Boolean, limitText: String? = null): String =
    if (result.exceptionOrNull() is SelectionChanged) "部分音频已不在此处，请重新选择"
    else localErrorText(result.localError(), busy, limitText)

/** Posts to the main thread: a retry that must wait for the call it answers to finish. */
internal val postToMain: (() -> Unit) -> Unit = { block -> android.os.Handler(android.os.Looper.getMainLooper()).post(block) }

/** The backend takes at most this many recordings in one organizing or checking batch. */
internal const val MAX_LOCAL_BATCH = LocalAudioLimits.MAX_BATCH
