package tech.musxi.player.ui.localaudio

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import tech.musxi.core.localaudio.CueImportPreview
import tech.musxi.core.localaudio.CuePreviewError
import tech.musxi.core.localaudio.CuePreviewState
import tech.musxi.core.localaudio.LocalAudioBackupResult
import tech.musxi.core.localaudio.LocalAudioBatchAction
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
import tech.musxi.core.localaudio.LocalAudioMember
import tech.musxi.core.localaudio.LocalAudioMetadata
import tech.musxi.core.localaudio.LocalAudioProgress
import tech.musxi.core.localaudio.LocalAudioQuery
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioRestoreResult
import tech.musxi.core.localaudio.LocalAudioSearchPage
import tech.musxi.core.localaudio.LocalAudioSearchState
import tech.musxi.core.localaudio.LocalAudioSort
import tech.musxi.core.localaudio.LocalAudioSortResult
import tech.musxi.core.localaudio.LocalAudioSourceCheckResult
import tech.musxi.core.localaudio.LocalAudioSourceCheckState
import tech.musxi.core.localaudio.LocalAudioTransferKind
import tech.musxi.core.localaudio.LocalAudioTransferState
import tech.musxi.core.localaudio.LocalAudioVersionToken
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.localaudio.LocalAudioArtworkResult
import tech.musxi.player.localaudio.LocalAudioArtworkState
import tech.musxi.player.localaudio.LocalAudioRestoreState
import tech.musxi.player.localaudio.PreviewFailure

/** Ids the backend would accept: they must be UUID-shaped. */
internal fun localId(n: Int) = "00000000-0000-4000-8000-%012d".format(n)

internal fun localItem(n: Int, title: String, creator: String? = null, durationMs: Long? = 3_600_000,
    mode: LocalImportMode = LocalImportMode.COPY) = LocalAudioItem(
    id = localId(n),
    metadata = LocalAudioMetadata(fileName = "$title.mp3", title = title, creator = creator, durationMs = durationMs),
    mode = mode,
    addedAtMs = n.toLong(),
)

/**
 * A library with two folders: 睡前音声 (three recordings, one half-heard) and 有声书 (empty), plus
 * one recording in no folder.
 */
internal fun sampleLocalLibrary(revision: Long = 7) = LocalAudioLibraryState(
    ready = true,
    revision = revision,
    folders = listOf(LocalAudioFolder(localId(100), "睡前音声"), LocalAudioFolder(localId(101), "有声书")),
    items = listOf(
        localItem(1, "第一夜 · 海边的风", "某某社团"),
        localItem(2, "第二夜 · 壁炉", "某某社团", mode = LocalImportMode.REFERENCE),
        localItem(3, "第三夜 · 雨声与低语", "某某社团"),
        localItem(4, "散落的录音"),
    ),
    members = listOf(
        LocalAudioMember(localId(100), localId(1), 0),
        LocalAudioMember(localId(100), localId(2), 1),
        LocalAudioMember(localId(100), localId(3), 2),
    ),
    progress = listOf(LocalAudioProgress(localId(2), 1_398_000, completed = false, updatedAtMs = 1)),
    directories = listOf(LocalAudioDirectoryLink(localId(200), localId(100), "睡前音声", LocalImportMode.COPY, lastRefreshedAtMs = 1)),
)

/** Records every command; each answers from [answer] or with success. */
internal class FakeLocalAudioController(state: LocalAudioLibraryState = sampleLocalLibrary()) : LocalAudioController {
    override val library = MutableStateFlow(state)
    override val imports = MutableStateFlow(LocalAudioImportState())
    override val sourceChecks = MutableStateFlow(LocalAudioSourceCheckState())
    override val restoreState = MutableStateFlow(LocalAudioRestoreState())
    override val searchState = MutableStateFlow(LocalAudioSearchState())
    override val transfers = MutableStateFlow(LocalAudioTransferState())
    override val cuePreview = MutableStateFlow(CuePreviewState())
    override val artworkFill = MutableStateFlow(LocalAudioArtworkState())
    override val connected = MutableStateFlow(true)

    val calls = mutableListOf<String>()
    val searches = mutableListOf<LocalAudioQuery>()
    data class SortCall(val folderId: String, val sort: LocalAudioSort, val descending: Boolean, val token: LocalAudioVersionToken)
    val sorts = mutableListOf<SortCall>()
    var clearSearchCalls = 0
    var searchHandler: ((LocalAudioQuery) -> Result<LocalAudioSearchPage>)? = null
    var sortResult: Result<LocalAudioSortResult> = Result.success(LocalAudioSortResult(localId(100), 3, true))
    data class Play(val folderId: String?, val audioId: String?, val fromStart: Boolean)
    val plays = mutableListOf<Play>()
    data class Batch(val action: String, val folderId: String, val ids: List<String>, val revision: Long)
    val batches = mutableListOf<Batch>()
    /** Errors to answer the next batch commands with, in order; empty means success. */
    val batchErrors = ArrayDeque<LocalAudioError>()
    /** Called before a batch answers, e.g. to move the revision as a progress save would. */
    var beforeBatchAnswer: () -> Unit = {}

    data class ExportCall(val audioId: String, val target: Uri, val grantedFlags: Int)
    data class BackupCall(val target: Uri, val grantedFlags: Int)
    data class RestoreCall(val backupId: String, val expectedVersion: LocalAudioVersionToken)
    val exports = mutableListOf<ExportCall>()
    val backups = mutableListOf<BackupCall>()
    val previews = mutableListOf<Uri>()
    val restores = mutableListOf<RestoreCall>()
    val clearedTransferRunIds = mutableListOf<Long>()
    var cancelTransferCalls = 0
    var nextTransferRunId = 1L
    var exportHandler: ((String, Uri, Int, (Result<LocalAudioExportResult>) -> Unit) -> Unit)? = null
    var backupHandler: ((Uri, Int, (Result<LocalAudioBackupResult>) -> Unit) -> Unit)? = null
    var previewHandler: ((Uri, (Result<LocalAudioRestorePreview>) -> Unit) -> Unit)? = null
    var restoreHandler: ((String, LocalAudioVersionToken, (Result<LocalAudioRestoreResult>) -> Unit) -> Unit)? = null

    data class CuePreviewCall(val cue: Uri, val audioUris: List<Uri>, val bindings: Map<Int, Int>)
    data class CueImportCall(
        val folderId: String,
        val cue: Uri,
        val audioUris: List<Uri>,
        val expectedPreviewRevision: Long,
        val expectedVersion: LocalAudioVersionToken,
        val bindings: Map<Int, Int>,
        val mode: LocalImportMode,
        val grantedFlags: Int,
    )
    val cuePreviewCalls = mutableListOf<CuePreviewCall>()
    val cueImportCalls = mutableListOf<CueImportCall>()
    var clearCuePreviewCalls = 0
    var cancelCuePreviewCalls = 0
    var cuePreviewHandler: ((Uri, List<Uri>, Map<Int, Int>, (Result<CueImportPreview>) -> Unit) -> Unit)? = null
    var cueImportHandler: ((CueImportCall, (Result<List<LocalAudioItem>>) -> Unit) -> Unit)? = null
    data class FillArtworkCall(val audioIds: List<String>, val expectedRevision: Long)
    val artworkFiles = mutableMapOf<String, java.io.File>()
    val fillArtworkCalls = mutableListOf<FillArtworkCall>()
    var fillArtworkHandler: ((List<String>, Long, (Result<List<LocalAudioArtworkResult>>) -> Unit) -> Unit)? = null

    private fun fail(error: LocalAudioError) = Result.failure<Nothing>(LocalAudioFailure(error))

    override fun createFolder(name: String, result: (Result<LocalAudioFolder>) -> Unit) {
        calls += "createFolder:$name"
        val folder = LocalAudioFolder(localId(150 + library.value.folders.size), name)
        library.value = library.value.copy(folders = library.value.folders + folder,
            revision = library.value.revision + 1, organizationRevision = library.value.organizationRevision + 1)
        result(Result.success(folder))
    }
    override fun renameFolder(id: String, name: String, result: (Result<Unit>) -> Unit) { calls += "renameFolder:$name"; result(Result.success(Unit)) }
    override fun moveFolder(id: String, toStart: Boolean, result: (Result<Unit>) -> Unit) {
        calls += "moveFolder:$id:$toStart"
        val state = library.value
        val folder = state.folders.first { it.id == id }
        val rest = state.folders.filterNot { it.id == id }
        library.value = state.copy(folders = if (toStart) listOf(folder) + rest else rest + folder)
        result(Result.success(Unit))
    }
    override fun setContinuePlayback(id: String, enabled: Boolean, result: (Result<Unit>) -> Unit) {
        calls += "setContinuePlayback:$enabled"; result(Result.success(Unit))
    }
    override fun deleteFolder(id: String, result: (Result<Unit>) -> Unit) { calls += "deleteFolder"; result(Result.success(Unit)) }
    override fun renameAudio(id: String, name: String?, result: (Result<Unit>) -> Unit) { calls += "renameAudio:$name"; result(Result.success(Unit)) }
    override fun addToFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit) { calls += "addToFolder"; result(Result.success(Unit)) }
    override fun removeFromFolder(folderId: String, audioId: String, result: (Result<Unit>) -> Unit) {
        calls += "removeFromFolder"; result(Result.success(Unit))
    }
    override fun deleteAudio(audioId: String, result: (Result<Unit>) -> Unit) { calls += "deleteAudio:$audioId"; result(Result.success(Unit)) }

    private fun batch(action: String, folderId: String, ids: List<String>, revision: Long, kind: LocalAudioBatchAction,
        result: (Result<LocalAudioBatchResult>) -> Unit) {
        batches += Batch(action, folderId, ids, revision)
        beforeBatchAnswer()
        val error = batchErrors.removeFirstOrNull()
        if (error != null) result(fail(error))
        else result(Result.success(LocalAudioBatchResult(kind, ids.size, ids.size, if (kind == LocalAudioBatchAction.ADD) 0 else ids.size)))
    }
    override fun addToFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit) = batch("add", folderId, audioIds, expectedRevision, LocalAudioBatchAction.ADD, result)
    override fun removeFromFolderBatch(folderId: String, audioIds: List<String>, expectedRevision: Long,
        result: (Result<LocalAudioBatchResult>) -> Unit) = batch("remove", folderId, audioIds, expectedRevision, LocalAudioBatchAction.REMOVE, result)
    override fun moveToFolderBatch(sourceFolderId: String, destinationFolderId: String, audioIds: List<String>,
        expectedRevision: Long, result: (Result<LocalAudioBatchResult>) -> Unit) =
        batch("move", destinationFolderId, audioIds, expectedRevision, LocalAudioBatchAction.MOVE, result)
    override fun checkSources(audioIds: List<String>, expectedRevision: Long,
        result: (Result<List<LocalAudioSourceCheckResult>>) -> Unit) {
        calls += "checkSources:${audioIds.size}@$expectedRevision"
        result(Result.success(audioIds.map { LocalAudioSourceCheckResult(it, tech.musxi.core.localaudio.LocalAudioAvailability.AVAILABLE, null, true) }))
    }
    override fun importFiles(folderId: String, uris: List<Uri>, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit) { calls += "importFiles:$mode" }
    override fun importDirectory(folderId: String, tree: Uri, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<List<LocalAudioImportResult>>) -> Unit) { calls += "importDirectory:$mode" }
    override fun cancelImport() { calls += "cancelImport" }
    override fun linkDirectory(folderId: String, tree: Uri, name: String, mode: LocalImportMode, grantedFlags: Int,
        result: (Result<LocalAudioDirectoryLink>) -> Unit) { calls += "linkDirectory:$mode" }
    override fun refreshDirectory(id: String, result: (Result<LocalAudioDirectoryRefreshResult>) -> Unit) { calls += "refreshDirectory" }
    override fun reauthorizeDirectory(id: String, tree: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit) { calls += "reauthorize" }
    override fun unlinkDirectory(id: String, result: (Result<Unit>) -> Unit) { calls += "unlink"; result(Result.success(Unit)) }
    override fun relink(audioId: String, uri: Uri, grantedFlags: Int, result: (Result<Unit>) -> Unit) { calls += "relink" }
    override fun play(folderId: String?, audioId: String?, fromStart: Boolean, result: (Result<Unit>) -> Unit) {
        plays += Play(folderId, audioId, fromStart)
        result(Result.success(Unit))
    }
    override fun restoreLastQueue(result: (Result<Unit>) -> Unit) { calls += "restoreLastQueue"; result(Result.success(Unit)) }

    override fun search(request: LocalAudioQuery, result: (Result<LocalAudioSearchPage>) -> Unit) {
        searches += request
        val custom = searchHandler
        if (custom != null) {
            result(custom(request))
            return
        }
        val state = library.value
        val matching = state.items.filter { item ->
            val inScope = when {
                request.folderId != null -> state.members.any { it.folderId == request.folderId && it.audioId == item.id }
                request.unfiledOnly -> state.members.none { it.audioId == item.id }
                else -> true
            }
            val matchesText = request.text.isBlank() ||
                item.title.contains(request.text, ignoreCase = true) ||
                item.metadata.fileName.contains(request.text, ignoreCase = true) ||
                (item.metadata.creator?.contains(request.text, ignoreCase = true) == true)
            val progress = state.progress.firstOrNull { it.audioId == item.id }
            val matchesProgress = when (request.progress) {
                tech.musxi.core.localaudio.LocalAudioProgressFilter.ANY -> true
                tech.musxi.core.localaudio.LocalAudioProgressFilter.UNPLAYED -> progress == null || (!progress.completed && progress.positionMs == 0L)
                tech.musxi.core.localaudio.LocalAudioProgressFilter.IN_PROGRESS -> progress != null && !progress.completed && progress.positionMs > 0L
                tech.musxi.core.localaudio.LocalAudioProgressFilter.COMPLETED -> progress?.completed == true
            }
            val matchesBookmark = !request.bookmarkedOnly || state.bookmarks.any { it.audioId == item.id }
            inScope && matchesText && matchesProgress && matchesBookmark
        }
        val slice = matching.drop(request.offset).take(request.limit)
        val next = (request.offset + slice.size).takeIf { it < matching.size }
        val token = tech.musxi.core.localaudio.LocalAudioQueryToken(
            query = request.copy(offset = 0, limit = 1, expectedRevision = null, expectedToken = null),
            organizationRevision = state.organizationRevision,
            progressRevision = if (request.progress != tech.musxi.core.localaudio.LocalAudioProgressFilter.ANY ||
                request.sort == LocalAudioSort.LAST_PROGRESS) state.progressRevision else null,
        )
        result(Result.success(LocalAudioSearchPage(state.revision, matching.size, request.offset, slice, next, token)))
    }

    override fun clearSearch() {
        clearSearchCalls++
        searchState.value = LocalAudioSearchState()
    }

    override fun sortFolder(
        folderId: String,
        sort: LocalAudioSort,
        descending: Boolean,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioSortResult>) -> Unit,
    ) {
        sorts += SortCall(folderId, sort, descending, expectedVersion)
        result(sortResult)
    }

    override fun exportAudio(
        audioId: String,
        target: Uri,
        grantedFlags: Int,
        result: (Result<LocalAudioExportResult>) -> Unit,
    ) {
        exports += ExportCall(audioId, target, grantedFlags)
        val handler = exportHandler
        if (handler != null) {
            handler(audioId, target, grantedFlags, result)
            return
        }
        val runId = nextTransferRunId++
        transfers.value = LocalAudioTransferState(
            running = false,
            kind = LocalAudioTransferKind.AUDIO_EXPORT,
            completedBytes = 1024L,
            expectedBytes = 1024L,
            completed = true,
            runId = runId,
        )
        result(Result.success(LocalAudioExportResult(audioId, 1024L)))
    }

    override fun backupOrganization(
        target: Uri,
        grantedFlags: Int,
        result: (Result<LocalAudioBackupResult>) -> Unit,
    ) {
        backups += BackupCall(target, grantedFlags)
        val handler = backupHandler
        if (handler != null) {
            handler(target, grantedFlags, result)
            return
        }
        val runId = nextTransferRunId++
        transfers.value = LocalAudioTransferState(
            running = false,
            kind = LocalAudioTransferKind.ORGANIZATION_BACKUP,
            completed = true,
            runId = runId,
        )
        result(Result.success(LocalAudioBackupResult(localId(300), library.value.items.size, library.value.folders.size)))
    }

    override fun previewOrganization(
        source: Uri,
        result: (Result<LocalAudioRestorePreview>) -> Unit,
    ) {
        previews += source
        val handler = previewHandler
        if (handler != null) {
            handler(source, result)
            return
        }
        val runId = nextTransferRunId++
        transfers.value = LocalAudioTransferState(
            running = false,
            kind = LocalAudioTransferKind.ORGANIZATION_PREVIEW,
            completed = true,
            runId = runId,
        )
        val state = library.value
        result(
            Result.success(
                LocalAudioRestorePreview(
                    backupId = localId(301),
                    expectedRevision = state.organizationRevision,
                    matchedItems = state.items.size,
                    unmatchedItems = 0,
                    folders = state.folders.size,
                    bookmarks = state.bookmarks.size,
                    expectedVersion = state.organizationToken,
                ),
            ),
        )
    }

    override fun restoreOrganization(
        backupId: String,
        expectedVersion: LocalAudioVersionToken,
        result: (Result<LocalAudioRestoreResult>) -> Unit,
    ) {
        restores += RestoreCall(backupId, expectedVersion)
        val handler = restoreHandler
        if (handler != null) {
            handler(backupId, expectedVersion, result)
            return
        }
        val runId = nextTransferRunId++
        transfers.value = LocalAudioTransferState(
            running = false,
            kind = LocalAudioTransferKind.ORGANIZATION_RESTORE,
            completed = true,
            runId = runId,
        )
        result(
            Result.success(
                LocalAudioRestoreResult(
                    backupId = backupId,
                    matchedItems = library.value.items.size,
                    unmatchedItems = 0,
                    addedFolders = 1,
                    addedMemberships = 2,
                    addedBookmarks = 1,
                ),
            ),
        )
    }

    override fun cancelTransfer() {
        cancelTransferCalls++
        calls += "cancelTransfer"
    }

    override fun clearTransfer(runId: Long) {
        clearedTransferRunIds += runId
        val state = transfers.value
        if (state.runId == runId && !state.running &&
            (state.completed || state.cancelled || state.error != null || state.cleanupFailed)
        ) {
            transfers.value = LocalAudioTransferState(runId = runId)
        }
    }

    override fun artworkFile(key: String): java.io.File? = artworkFiles[key]

    override fun fillArtwork(
        audioIds: List<String>,
        expectedRevision: Long,
        result: (Result<List<LocalAudioArtworkResult>>) -> Unit,
    ) {
        fillArtworkCalls += FillArtworkCall(audioIds, expectedRevision)
        val handler = fillArtworkHandler
        if (handler != null) {
            handler(audioIds, expectedRevision, result)
            return
        }
        result(Result.success(emptyList()))
    }

    override fun previewCue(
        cue: Uri,
        audioUris: List<Uri>,
        bindings: Map<Int, Int>,
        result: (Result<CueImportPreview>) -> Unit,
    ) {
        cuePreviewCalls += CuePreviewCall(cue, audioUris, bindings)
        val handler = cuePreviewHandler
        if (handler != null) {
            handler(cue, audioUris, bindings, result)
            return
        }
        val rev = cuePreview.value.revision + 1
        val err = PreviewFailure(CuePreviewError.READ_FAILED)
        cuePreview.value = CuePreviewState(revision = rev, completed = true, error = CuePreviewError.READ_FAILED)
        result(Result.failure(err))
    }

    override fun cancelCuePreview() {
        cancelCuePreviewCalls++
        cuePreview.value = CuePreviewState(revision = cuePreview.value.revision + 1, cancelled = true)
    }

    override fun clearCuePreview() {
        clearCuePreviewCalls++
        cuePreview.value = CuePreviewState(revision = cuePreview.value.revision + 1)
    }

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
        val call = CueImportCall(
            folderId, cue, audioUris, expectedPreviewRevision, expectedVersion, bindings, mode, grantedFlags,
        )
        cueImportCalls += call
        val handler = cueImportHandler
        if (handler != null) {
            handler(call, result)
            return
        }
        result(Result.success(emptyList()))
    }
}
