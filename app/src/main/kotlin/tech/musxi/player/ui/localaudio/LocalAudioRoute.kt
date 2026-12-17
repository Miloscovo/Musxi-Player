package tech.musxi.player.ui.localaudio

import tech.musxi.player.localaudio.LocalArtworkCrop
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.DriveFolderUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import tech.musxi.core.localaudio.LocalAudioBatchAction
import tech.musxi.core.localaudio.LocalAudioBatchResult
import tech.musxi.core.localaudio.LocalAudioError
import tech.musxi.core.localaudio.LocalAudioFolder
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.core.localaudio.LocalAudioQueryToken
import tech.musxi.core.localaudio.LocalAudioRecoveryAction
import tech.musxi.core.localaudio.LocalAudioRestorePreview
import tech.musxi.core.localaudio.LocalAudioSearchPage
import tech.musxi.core.localaudio.LocalAudioVersionToken
import tech.musxi.core.localaudio.LocalImportMode
import tech.musxi.player.localaudio.LocalAudioPickers
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuChevron
import tech.musxi.player.ui.components.MenuDivider
import tech.musxi.player.ui.components.MenuHeader
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.theme.Space

/*
 * The 本地音频 pages wired to the library. The host (MainShell) calls only [LocalAudioHomeRoute] under
 * the library tab's fourth segment and [LocalAudioFolderRoute] as the tab's second level; everything
 * else, menus, dialogs and the system pickers, lives here and talks to a [LocalAudioController].
 *
 * Notices never carry a URI, a path or an exception message: every failure goes through
 * [localErrorText] or one of the scene-specific sentences below.
 */

private const val NOT_CONNECTED = "播放服务正在准备，请稍后重试"
private const val NO_PICKER = "这台手机上没有可用的文件选择器"

/** The library's status line for the 本地音频 segment, for `LibraryContent(localStatus = …)`. */
@Composable
fun rememberLocalLibraryStatus(controller: LocalAudioController): String {
    val state by controller.library.collectAsStateWithLifecycle()
    return remember(state.ready, state.error, state.folders.size, state.items.size) { localLibraryStatus(state) }
}

/** The 本地音频 home: continue the last local list, a running import, and the folders. */
@Composable
fun LocalAudioHomeRoute(
    controller: LocalAudioController,
    bottomInset: Dp,
    nowPlayingFolderId: String?,
    onOpenFolder: (String) -> Unit,
    onOpenUnfiled: () -> Unit,
    onNotice: (String) -> Unit,
    /** A local list is playing now: "继续播放" would only reload it, so its card is hidden. */
    localPlaying: Boolean = false,
    /** Hoisted by the shell so reselecting the library tab can scroll this page to the top. */
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    /** The library page's header, handed on to [LocalAudioHome]. */
    header: @Composable () -> Unit = {},
) {
    val state by controller.library.collectAsStateWithLifecycle()
    val imports by controller.imports.collectAsStateWithLifecycle()
    val transfers by controller.transfers.collectAsStateWithLifecycle()
    val restore by controller.restoreState.collectAsStateWithLifecycle()
    val autoArtwork by controller.autoArtwork.collectAsStateWithLifecycle()
    val index = remember(state, autoArtwork) { LocalLibraryIndex(state, autoArtwork) }
    // Only a restore this page started shows its spinner; one the service runs at cold start hides
    // the card, because "继续" would race it.
    var restoringHere by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var menuId by remember { mutableStateOf<String?>(null) }
    val coverCrop = LocalCoverCropHost.current
    var managedFolder by remember { mutableStateOf<LocalAudioFolder?>(null) }
    var renameVisible by remember { mutableStateOf(false) }
    var deleteVisible by remember { mutableStateOf(false) }
    var restorePreview by remember { mutableStateOf<LocalAudioRestorePreview?>(null) }
    var activeTransferRunId by remember { mutableStateOf(0L) }
    val transferOwner = rememberLocalTaskOwner(controller)
    val pageIsCurrent = rememberUpdatedState(tech.musxi.player.ui.nav.LocalNavPageOnTop.current)

    LaunchedEffect(transfers, activeTransferRunId) {
        // The shell acknowledges cancellation, including when this route is absent.
        if (activeTransferRunId > 0L && transfers.runId == activeTransferRunId && !transfers.running &&
            (transfers.cancelled || transfers.kind == null)) {
            activeTransferRunId = 0L
            saving = false
            restorePreview = null
        }
    }

    val pick = rememberLocalPicker(
        onNoPicker = { onNotice(NO_PICKER) },
        onPicked = { target, uris, flags ->
            if (uris.size != 1) {
                onNotice("只能选择一个文件")
                return@rememberLocalPicker
            }
            val uri = uris.single()
            when (target.kind) {
                PickKind.BACKUP_ORGANIZATION -> {
                    runTrackedTransfer(
                        controller = controller,
                        start = { done -> controller.backupOrganization(uri, flags, done) },
                        onFinish = { result, cancelled, cleanupFailed ->
                            if (transferOwner.active) onNotice(backupResultNotice(result, cancelled, cleanupFailed))
                        },
                    )
                }
                PickKind.RESTORE_ORGANIZATION -> {
                    val busy = controller.imports.value.running ||
                        controller.sourceChecks.value.running ||
                        controller.transfers.value.running
                    runTrackedTransfer(
                        controller = controller,
                        start = { done -> controller.previewOrganization(uri, done) },
                        onFinish = { result, cancelled, _ ->
                            if (!transferOwner.active || !pageIsCurrent.value) return@runTrackedTransfer
                            result.onSuccess { preview ->
                                restorePreview = preview
                            }.onFailure {
                                onNotice(previewFailureNotice(result, cancelled, busy))
                            }
                        },
                    )
                }
                else -> Unit
            }
        },
    )

    val ui = LocalHomeUi(
        loading = !state.ready && state.error == null,
        failed = !state.ready && state.error != null,
        folders = remember(index) { index.folders.map(index::folderUi) },
        unfiled = index.unfiled.size,
        resume = when {
            restoringHere -> LocalResumeUi(RESUME_TITLE, RESUME_DETAIL, restoring = true)
            !localPlaying && restore.ready && restore.available && !restore.restoring ->
                LocalResumeUi(RESUME_TITLE, RESUME_DETAIL, restoring = false)
            else -> null
        },
        importing = if (imports.running) importProgressText(imports) else null,
        transferring = if (transfers.running) transferProgressText(transfers) else null,
    )
    LocalAudioHome(
        ui = ui,
        listState = listState,
        header = header,
        onOpenFolder = onOpenFolder,
        onOpenUnfiled = onOpenUnfiled,
        onNewFolder = { creating = true },
        onResume = {
            when {
                restoringHere -> Unit
                !controller.connected.value -> onNotice(NOT_CONNECTED)
                else -> {
                    restoringHere = true
                    controller.restoreLastQueue { result ->
                        restoringHere = false
                        when (result.localError()) {
                            null -> if (result.isFailure) onNotice(localErrorText(null))
                            LocalAudioError.NOT_FOUND -> onNotice("上次列表里的音频都已删除")
                            LocalAudioError.SOURCE_CHANGED -> onNotice("上次的列表已经变了，请从文件夹重新播放")
                            else -> onNotice(localErrorText(result.localError()))
                        }
                    }
                }
            }
        },
        onCancelImport = controller::cancelImport,
        onCancelTransfer = controller::cancelTransfer,
        onBackupOrganization = { pick(PickTarget(PickKind.BACKUP_ORGANIZATION)) },
        onRestoreOrganization = { pick(PickTarget(PickKind.RESTORE_ORGANIZATION)) },
        transferBusy = imports.running || transfers.running,
        bottomInset = bottomInset,
        nowPlayingFolderId = nowPlayingFolderId,
        artworkFile = controller::artworkFile,
        menuFolderId = menuId,
        onFolderLongClick = { if (!saving) menuId = it },
        folderMenu = { row ->
            // Rows and order as in the playlist menu (PlaylistManagementMenu); the platform's
            // "排序仅保存在 Musxi" is left out, since everything about a local folder is kept here.
            AnchoredMenu(expanded = menuId == row.id, onDismiss = { menuId = null }, align = MenuAlign.END, preferAbove = false) {
                MenuHeader(row.name)
                val memberIds = index.memberIds(row.id)
                val hasCustom = memberIds.any { aid -> index.item(aid)?.artworkCustom == true }
                val move: (Boolean) -> Unit = { toStart ->
                    menuId = null
                    saving = true
                    controller.moveFolder(row.id, toStart) { result ->
                        saving = false
                        // A folder sent to the end of a long list leaves the screen; say where it went.
                        if (result.isSuccess) onNotice(if (toStart) "已移到最前" else "已移到最后")
                        else onNotice(localErrorText(result.localError()))
                    }
                }
                MenuItem("移到最前", onClick = { move(true) },
                    enabled = !saving && index.folders.firstOrNull()?.id != row.id)
                MenuItem("移到最后", onClick = { move(false) },
                    enabled = !saving && index.folders.lastOrNull()?.id != row.id)
                if (coverCrop != null && memberIds.isNotEmpty()) {
                    MenuDivider()
                    MenuItem("设置文件夹封面", icon = Icons.Outlined.Image, enabled = !saving, onClick = {
                        menuId = null
                        coverCrop.pick(
                            audioId = memberIds.first(),
                            folderName = row.name,
                            folderAudioIds = memberIds,
                            defaultApplyToFolder = true,
                            wholeFolderId = row.id,
                        )
                    })
                    if (hasCustom) {
                        MenuItem("恢复文件夹默认封面", icon = Icons.Outlined.HideImage, enabled = !saving, onClick = {
                            menuId = null
                            coverCrop.restoreFolder(memberIds, row.name)
                        })
                    }
                }
                MenuDivider()
                MenuItem("重命名文件夹", icon = Icons.Outlined.DriveFileRenameOutline, enabled = !saving, onClick = {
                    menuId = null
                    index.folder(row.id)?.let { managedFolder = it; renameVisible = true }
                })
                MenuItem("删除文件夹", icon = Icons.Outlined.DeleteOutline, iconTint = MaterialTheme.colorScheme.error, enabled = !saving, onClick = {
                    menuId = null
                    index.folder(row.id)?.let { managedFolder = it; deleteVisible = true }
                })
            }
        },
    )
    managedFolder?.let { folder ->
        LocalNameDialog(
            title = "重命名文件夹", initial = folder.name, confirmLabel = "保存", saving = saving,
            visible = renameVisible, onDismiss = { renameVisible = false },
            onConfirm = { name ->
                if (renameVisible && !saving) {
                    if (name.trim() == folder.name) renameVisible = false
                    else {
                        saving = true
                        controller.renameFolder(folder.id, name) { result ->
                            saving = false; renameVisible = false
                            if (result.isFailure) onNotice(localErrorText(result.localError()))
                        }
                    }
                }
            },
        )
        LocalConfirmDialog(
            title = "删除文件夹「${folder.name}」？",
            text = "音频保留在本地库，此文件夹的手机文件夹关联一并移除。",
            confirmLabel = "删除", danger = true, saving = saving,
            visible = deleteVisible, onDismiss = { deleteVisible = false },
            onConfirm = {
                if (deleteVisible && !saving) {
                    saving = true
                    controller.deleteFolder(folder.id) { result ->
                        saving = false; deleteVisible = false
                        if (result.isSuccess) onNotice("已删除文件夹，音频仍在本地库")
                        else onNotice(localErrorText(result.localError()))
                    }
                }
            },
        )
    }
    LocalNameDialog(
        title = "新建文件夹",
        initial = "",
        confirmLabel = "创建",
        saving = saving,
        visible = creating,
        onDismiss = { creating = false },
        onConfirm = { name ->
            if (!creating || saving) return@LocalNameDialog
            saving = true
            createFolderAndOpen(controller, name, onOpenFolder, onNotice) {
                saving = false
                creating = false
            }
        },
    )
    val shownPreview = tech.musxi.player.ui.components.rememberLastNonNull(restorePreview)
    val previewVisible = restorePreview != null
    shownPreview?.let { preview ->
        RestorePreviewDialog(
            preview = preview,
            saving = saving,
            visible = previewVisible,
            onDismiss = { if (!saving) restorePreview = null },
            onConfirm = {
                if (!previewVisible || saving) return@RestorePreviewDialog
                saving = true
                val expectedVersion = preview.expectedVersion ?: LocalAudioVersionToken(preview.expectedRevision)
                val runId = runTrackedTransfer(
                    controller = controller,
                    start = { done -> controller.restoreOrganization(preview.backupId, expectedVersion, done) },
                    onFinish = { result, cancelled, _ ->
                        if (!transferOwner.active) return@runTrackedTransfer
                        activeTransferRunId = 0L
                        saving = false
                        restorePreview = null
                        onNotice(restoreResultNotice(result, cancelled))
                    },
                )
                if (runId > 0L) activeTransferRunId = runId
            },
        )
    }
}

/**
 * Creates a folder from the home's "新建" and opens it: the next step after a new folder is always to
 * fill it. [done] runs first either way, so the dialog closes before the page changes.
 */
internal fun createFolderAndOpen(
    controller: LocalAudioController,
    name: String,
    onOpenFolder: (String) -> Unit,
    onNotice: (String) -> Unit,
    done: () -> Unit,
) {
    controller.createFolder(name) { result ->
        done()
        result.onSuccess { onOpenFolder(it.id) }.onFailure { onNotice(localErrorText(result.localError())) }
    }
}

private const val RESUME_TITLE = "上次的本地播放列表"
private const val RESUME_DETAIL = "恢复后先暂停，从上次停下的地方接着听"

/** What a system picker was opened for; kept across activity recreation, so ids only, never URIs. */
internal enum class PickKind {
    IMPORT_FILES,
    RELINK,
    LINK_DIRECTORY,
    IMPORT_DIRECTORY,
    REAUTHORIZE,
    ARTWORK,
    EXPORT_AUDIO,
    BACKUP_ORGANIZATION,
    RESTORE_ORGANIZATION,
    IMPORT_CUE_SHEET,
    IMPORT_CUE_AUDIO,
}

/** [id] is the folder for imports and links, the recording for a relink/cover/export, the link for reauthorizing. */
internal data class PickTarget(
    val kind: PickKind,
    val id: String = "",
    val mode: LocalImportMode = LocalImportMode.COPY,
    val fileName: String? = null,
    val mimeType: String? = null,
)

private val PickTargetSaver = Saver<PickTarget?, ArrayList<String>>(
    save = { target ->
        target?.let {
            arrayListOf(
                it.kind.name,
                it.id,
                it.mode.name,
                it.fileName.orEmpty(),
                it.mimeType.orEmpty(),
            )
        }
    },
    restore = { list ->
        PickTarget(
            kind = PickKind.valueOf(list[0]),
            id = list[1],
            mode = LocalImportMode.valueOf(list[2]),
            fileName = list.getOrNull(3)?.takeIf { it.isNotEmpty() },
            mimeType = list.getOrNull(4)?.takeIf { it.isNotEmpty() },
        )
    },
)

/**
 * One launcher for every picker. It must be StartActivityForResult: the typed contracts hand back
 * only URIs, and the backend needs the result Intent's real flags to take persistable read access.
 * The URIs go straight to the backend and are never stored in state.
 */
@Composable
private fun rememberLocalPicker(
    onPicked: (PickTarget, List<Uri>, Int) -> Unit,
    onNoPicker: () -> Unit,
): (PickTarget) -> Unit {
    var pending by rememberSaveable(stateSaver = PickTargetSaver) { mutableStateOf<PickTarget?>(null) }
    val latest by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val target = pending
        pending = null
        // Cancelling the picker is not an error and starts nothing.
        if (target == null || result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        val uris = buildList {
            data.data?.let(::add)
            data.clipData?.let { clip -> repeat(clip.itemCount) { i -> clip.getItemAt(i).uri?.let(::add) } }
        }.distinct()
        if (uris.isNotEmpty()) latest(target, uris, data.flags)
    }
    return { target ->
        val intent = pickerIntentFor(target)
        pending = target
        try {
            launcher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            pending = null
            onNoPicker()
        }
    }
}

internal fun pickerIntentFor(target: PickTarget): Intent = when (target.kind) {
    PickKind.IMPORT_FILES -> LocalAudioPickers.files()
    PickKind.RELINK -> LocalAudioPickers.files(allowMultiple = false)
    PickKind.ARTWORK -> LocalAudioPickers.image()
    PickKind.EXPORT_AUDIO -> LocalAudioPickers.exportAudio(
        fileName = target.fileName ?: "audio.bin",
        mimeType = target.mimeType ?: "application/octet-stream",
    )
    PickKind.BACKUP_ORGANIZATION -> LocalAudioPickers.exportOrganization()
    PickKind.RESTORE_ORGANIZATION -> LocalAudioPickers.restoreOrganization()
    PickKind.IMPORT_CUE_SHEET -> LocalAudioPickers.cue()
    // ColorOS / OEM DocumentsUI hides .flac behind audio/* when MediaStore has not indexed the file.
    PickKind.IMPORT_CUE_AUDIO -> LocalAudioPickers.files(showAllFileTypes = true, allowMultiple = true)
    else -> LocalAudioPickers.directory()
}

/** A dialog the folder page can show; one at a time. */
private sealed interface FolderDialog {
    data object RenameFolder : FolderDialog
    data object DeleteFolder : FolderDialog
    data class Unlink(val linkId: String, val name: String) : FolderDialog
    data class RenameAudio(val id: String) : FolderDialog
    data class DeleteAudios(val ids: List<String>) : FolderDialog
    data class RemoveAudios(val ids: List<String>) : FolderDialog
    data class ConfirmSort(val option: LocalRuleSortOption) : FolderDialog
    /** "新建文件夹" from an add-to list: create it, then put the recordings in. */
    class NewFolderThen(val then: (LocalAudioFolder) -> Unit) : FolderDialog
}

/** Which page of a row's or the folder's menu is showing. */
internal sealed interface MenuPage {
    data object Root : MenuPage
    data object Folders : MenuPage
    data object Sort : MenuPage
    data class Link(val id: String) : MenuPage
}

private val SelectionSaver = listSaver<MutableState<Set<String>>, String>(
    save = { it.value.toList() },
    restore = { mutableStateOf(it.toSet()) },
)

/**
 * Hosts [LocalSelectionBar] inside [GlassHost]'s overlay so it renders as regular glass over the
 * recorded folder page instead of sitting inside recorded content.
 */
@Stable
class LocalSelectionBarHost {
    internal var content by mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)
}

val LocalSelectionBarOverlay = staticCompositionLocalOf<LocalSelectionBarHost?> { null }

/**
 * One folder, or with a null [folderId] the 未归入文件夹 list. Long press picks several; while
 * picking, [onSelectionChange] tells the host to hide its dock, back leaves picking first, and the
 * action bar sits at the bottom of the page above the navigation bar.
 */
@Composable
fun LocalAudioFolderRoute(
    controller: LocalAudioController,
    folderId: String?,
    bottomInset: Dp,
    nowPlayingAudioId: String?,
    onBack: () -> Unit,
    onNotice: (String) -> Unit,
    onSelectionChange: (Boolean) -> Unit,
    onCueCompletion: (String) -> Unit = onNotice,
) {
    val state by controller.library.collectAsStateWithLifecycle()
    val imports by controller.imports.collectAsStateWithLifecycle()
    val transfers by controller.transfers.collectAsStateWithLifecycle()
    val cuePreviewState by controller.cuePreview.collectAsStateWithLifecycle()
    val autoArtwork by controller.autoArtwork.collectAsStateWithLifecycle()
    val index = remember(state, autoArtwork) { LocalLibraryIndex(state, autoArtwork) }
    val folder = folderId?.let(index::folder)
    val unfiled = folderId == null
    fun busyNow() = controller.imports.value.running ||
        controller.sourceChecks.value.running ||
        controller.transfers.value.running

    // A folder deleted here or elsewhere leaves the page once; popping twice would leave the tab.
    var left by remember { mutableStateOf(false) }
    fun leave() { if (!left) { left = true; onBack() } }
    LaunchedEffect(state.ready, folder, folderId) {
        if (state.ready && folderId != null && folder == null) leave()
    }

    var importMode by rememberSaveable { mutableStateOf(LocalImportMode.COPY) }
    var selected by rememberSaveable(saver = SelectionSaver) { mutableStateOf<Set<String>>(emptySet()) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf(false) }
    var folderPage by remember { mutableStateOf<MenuPage>(MenuPage.Root) }
    var rowMenu by remember { mutableStateOf<String?>(null) }
    var rowPage by remember { mutableStateOf<MenuPage>(MenuPage.Root) }
    var batchMenu by remember { mutableStateOf<LocalBatchAction?>(null) }
    var dialog by remember { mutableStateOf<FolderDialog?>(null) }
    var saving by remember { mutableStateOf(false) }
    val taskOwner = rememberLocalTaskOwner(controller)
    val cueSession = remember(controller, folderId) { CueSession() }
    DisposableEffect(controller, cueSession) {
        onDispose {
            val ownedPreview = cueSession.previewRevision
            cueSession.clear()
            if (ownedPreview != null && controller.cuePreview.value.revision == ownedPreview) controller.clearCuePreview()
        }
    }

    LaunchedEffect(imports, cueSession.importRunId) {
        if (cueSession.importRunId == imports.runId && imports.cancelled && !imports.running) {
            cueSession.importRunId = null
            saving = false
            onNotice("已取消导入")
        }
    }

    fun previewCue(cue: Uri) {
        controller.previewCue(cue, cueSession.audioUris, cueSession.bindings)
        cueSession.previewRevision = controller.cuePreview.value.revision
    }

    fun closeCue() {
        val ownedPreview = cueSession.previewRevision
        cueSession.clear()
        if (ownedPreview != null && controller.cuePreview.value.revision == ownedPreview) controller.clearCuePreview()
    }

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchProgress by rememberSaveable { mutableStateOf(LocalAudioProgressFilter.ANY) }
    var searchBookmarkedOnly by rememberSaveable { mutableStateOf(false) }
    var searchReloadNonce by remember { mutableIntStateOf(0) }
    var searchItemIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchTotal by remember { mutableIntStateOf(0) }
    var searchNextOffset by remember { mutableStateOf<Int?>(null) }
    var searchToken by remember { mutableStateOf<LocalAudioQueryToken?>(null) }
    var searchLastPage by remember { mutableStateOf<LocalAudioSearchPage?>(null) }
    var searchLoading by remember { mutableStateOf(false) }
    var searchLoadingMore by remember { mutableStateOf(false) }
    var searchAnswered by remember { mutableStateOf(false) }
    var searchStale by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var searchLoadMoreError by remember { mutableStateOf<String?>(null) }
    val searchGeneration = remember { intArrayOf(0) }
    val lastDebouncedQuery = remember { arrayOf("") }
    val searchFilter = LocalSearchFilter(
        query = searchQuery,
        progress = searchProgress,
        bookmarkedOnly = searchBookmarkedOnly,
    )

    // A chosen cover is framed by the shell's sheet (see CoverCropHost for why not here).
    val coverCrop = LocalCoverCropHost.current

    val rowIds = remember(index, folderId) { if (folderId != null) index.memberIds(folderId) else index.unfiled }
    val rows = remember(index, rowIds, folderId) { rowIds.mapNotNull { index.rowInFolder(it, folderId) } }
    val folderHasCustom = remember(rows, folderId) { folderId != null && rows.any { it.artworkCustom } }
    // Rows that disappear (deleted, moved away) drop out of the picked set.
    val picked = remember(rows, selected) { rows.map { it.id }.filter { it in selected } }

    fun resetSearchState() {
        searchGeneration[0]++
        searchItemIds = emptyList()
        searchTotal = 0
        searchNextOffset = null
        searchToken = null
        searchLastPage = null
        searchLoading = false
        searchLoadingMore = false
        searchAnswered = false
        searchStale = false
        searchError = null
        searchLoadMoreError = null
        controller.clearSearch()
    }

    LaunchedEffect(searchOpen, searchFilter, searchReloadNonce, folderId, unfiled) {
        if (!searchOpen || !searchFilter.hasCriteria) {
            lastDebouncedQuery[0] = ""
            resetSearchState()
            return@LaunchedEffect
        }
        val gen = ++searchGeneration[0]
        val textChanged = searchFilter.query != lastDebouncedQuery[0]
        if (textChanged && searchFilter.query.isNotBlank()) {
            delay(LOCAL_SEARCH_DEBOUNCE_MS)
        }
        lastDebouncedQuery[0] = searchFilter.query
        if (gen != searchGeneration[0]) return@LaunchedEffect
        searchLoading = true
        searchLoadingMore = false
        searchError = null
        searchLoadMoreError = null
        searchStale = false
        val request = buildLocalSearchQuery(searchFilter, folderId = folderId, unfiledOnly = unfiled)
        controller.search(request) { result ->
            if (gen != searchGeneration[0]) return@search
            searchLoading = false
            result.onSuccess { page ->
                searchItemIds = page.items.map { it.id }
                searchTotal = page.total
                searchNextOffset = page.nextOffset
                searchToken = page.token
                searchLastPage = page
                searchAnswered = true
                searchStale = false
                searchError = null
            }.onFailure {
                val err = result.localError()
                if (err == LocalAudioError.STALE_STATE) {
                    // Keep whatever results are already on screen; never auto-retry in a loop.
                    searchStale = true
                } else {
                    searchError = localErrorText(err)
                    searchAnswered = true
                }
            }
        }
    }

    fun loadMoreSearch() {
        val token = searchToken ?: return
        val next = searchNextOffset ?: return
        val staleNow = searchStale || (searchLastPage?.let { !it.isCurrent(state) } == true)
        if (searchLoading || searchLoadingMore || staleNow) return
        val gen = searchGeneration[0]
        searchLoadingMore = true
        searchLoadMoreError = null
        val request = buildLocalSearchQuery(
            filter = searchFilter,
            folderId = folderId,
            unfiledOnly = unfiled,
            offset = next,
            expectedToken = token,
        )
        controller.search(request) { result ->
            if (gen != searchGeneration[0]) return@search
            searchLoadingMore = false
            result.onSuccess { page ->
                searchItemIds = (searchItemIds + page.items.map { it.id }).distinct()
                searchTotal = page.total
                searchNextOffset = page.nextOffset
                searchToken = page.token ?: searchToken
                searchLastPage = page
                searchStale = false
            }.onFailure {
                val err = result.localError()
                if (err == LocalAudioError.STALE_STATE) {
                    searchStale = true
                } else {
                    searchLoadMoreError = localErrorText(err)
                }
            }
        }
    }

    fun endSelection() { selecting = false; selected = emptySet() }
    LaunchedEffect(selecting) { onSelectionChange(selecting) }
    DisposableEffect(Unit) {
        onDispose {
            controller.clearSearch()
            onSelectionChange(false)
        }
    }
    BackHandler(enabled = selecting) { endSelection() }

    fun fail(result: Result<*>, busy: Boolean = false) = onNotice(localErrorText(result.localError(), busy))

    fun play(audioId: String?, fromStart: Boolean) {
        if (!controller.connected.value) { onNotice(NOT_CONNECTED); return }
        controller.play(folderId, audioId, fromStart) { result ->
            // SOURCE_CHANGED from play only means a newer play request took over.
            val error = result.localError()
            if (result.isFailure && error != LocalAudioError.SOURCE_CHANGED) onNotice(localErrorText(error))
        }
    }

    val pick = rememberLocalPicker(
        onNoPicker = { onNotice(NO_PICKER) },
        onPicked = { target, uris, flags ->
            val busy = busyNow()
            when (target.kind) {
                PickKind.IMPORT_FILES -> controller.importFiles(target.id, uris, target.mode, flags) { result ->
                    result.onSuccess { onNotice(importNotice(it, target.mode)) }.onFailure {
                        val error = result.localError()
                        onNotice(
                            if (error == LocalAudioError.LIMIT_REACHED || error == null) localErrorText(error, busy)
                            else localImportErrorText(error, target.mode, result.localRecovery()),
                        )
                    }
                }
                PickKind.IMPORT_DIRECTORY -> controller.importDirectory(target.id, uris.first(), target.mode, flags) { result ->
                    result.onSuccess { onNotice(importNotice(it, target.mode)) }.onFailure {
                        val error = result.localError()
                        onNotice(
                            when {
                                error == LocalAudioError.LIMIT_REACHED && !busy -> "文件夹里的音频超过 500 个，请选择其中的子文件夹"
                                error == LocalAudioError.LIMIT_REACHED || error == null -> localErrorText(error, busy)
                                else -> localImportErrorText(error, target.mode, result.localRecovery())
                            },
                        )
                    }
                }
                PickKind.LINK_DIRECTORY -> {
                    // The backend cannot name a picked tree yet (3.3), so the link takes the app
                    // folder's name; reading the provider's name here would mean parsing the URI in UI.
                    val name = controller.library.value.folders.firstOrNull { it.id == target.id }?.name ?: "手机文件夹"
                    controller.linkDirectory(target.id, uris.first(), name, target.mode, flags) { result ->
                        result.onSuccess { link ->
                            // Linking only remembers the folder; the user picked it to get its audio now.
                            controller.refreshDirectory(link.id) { refresh ->
                                refresh.onSuccess { onNotice("已关联。" + refreshNotice(it.results, it.missingCount, link.mode)) }
                                    .onFailure { onNotice("已关联，但刷新未能完成：" + localErrorText(refresh.localError(), busyNow())) }
                            }
                        }.onFailure {
                            onNotice(
                                if (result.localError() == LocalAudioError.SOURCE_CHANGED) "这个手机文件夹已用另一种保存方式关联到此文件夹"
                                else if (result.localError() == LocalAudioError.LIMIT_REACHED) "关联的手机文件夹已达上限"
                                else localImportErrorText(
                                    result.localError() ?: LocalAudioError.STORAGE_FAILED,
                                    target.mode,
                                    result.localRecovery(),
                                ),
                            )
                        }
                    }
                }
                PickKind.REAUTHORIZE -> controller.reauthorizeDirectory(target.id, uris.first(), flags) { result ->
                    result.onSuccess { onNotice("已重新授权，可以刷新这个手机文件夹了") }.onFailure {
                        onNotice(
                            if (result.localError() == LocalAudioError.SOURCE_CHANGED) "选的不是原来的手机文件夹；要用新文件夹，请重新关联"
                            else localErrorText(result.localError()),
                        )
                    }
                }
                // The picture is not the cover yet: the user frames the part of it to keep.
                // Covers go through the shell's host (its own picker); nothing arrives here.
                PickKind.ARTWORK -> Unit
                PickKind.RELINK -> {
                    if (uris.size != 1) {
                        onNotice("只能选择一个文件")
                    } else controller.relink(target.id, uris.single(), flags) { result ->
                        result.onSuccess { onNotice("已重新关联") }.onFailure {
                            onNotice(
                                if (result.localError() == LocalAudioError.SOURCE_CHANGED) "该文件已关联到另一条音频"
                                else localErrorText(result.localError()),
                            )
                        }
                    }
                }
                PickKind.EXPORT_AUDIO -> {
                    if (uris.size != 1) {
                        onNotice("只能选择一个文件")
                    } else {
                        runTrackedTransfer(
                            controller = controller,
                            start = { done -> controller.exportAudio(target.id, uris.single(), flags, done) },
                            onFinish = { result, cancelled, cleanupFailed ->
                                if (taskOwner.active) onNotice(exportResultNotice(result, cancelled, cleanupFailed))
                            },
                        )
                    }
                }
                PickKind.BACKUP_ORGANIZATION, PickKind.RESTORE_ORGANIZATION -> Unit
                PickKind.IMPORT_CUE_SHEET -> {
                    if (folderId == null || target.id != folderId) return@rememberLocalPicker
                    if (uris.size != 1) {
                        onNotice("只能选择一个 CUE 文件")
                        return@rememberLocalPicker
                    }
                    val cueUri = uris.single()
                    val audio = cueSession.audioUris.filter { it != cueUri }
                    cueSession.cueUri = cueUri
                    cueSession.audioUris = audio
                    cueSession.audioCount = audio.size
                    cueSession.bindings = emptyMap()
                    cueSession.active = true
                    previewCue(cueUri)
                }
                PickKind.IMPORT_CUE_AUDIO -> {
                    if (target.id != folderId) return@rememberLocalPicker
                    val cueUri = cueSession.cueUri ?: return@rememberLocalPicker
                    val filtered = uris.filter { it != cueUri }.distinct()
                    if (filtered.size > MAX_CUE_AUDIO_CANDIDATES) {
                        onNotice("一次最多选择 $MAX_CUE_AUDIO_CANDIDATES 个候选音频")
                        return@rememberLocalPicker
                    }
                    cueSession.audioUris = filtered
                    cueSession.audioFlags = flags
                    cueSession.audioCount = filtered.size
                    cueSession.bindings = emptyMap()
                    previewCue(cueUri)
                }
            }
        },
    )

    /** Organize [ids] into [destination] (ADD or MOVE) with the fresh-revision retry. */
    fun organize(action: LocalBatchAction, ids: List<String>, destination: LocalAudioFolder) {
        if (ids.size > MAX_LOCAL_BATCH) { onNotice("一次最多整理 $MAX_LOCAL_BATCH 条"); return }
        val source = folderId
        val move = action == LocalBatchAction.MOVE && source != null
        controller.withFreshRevision<LocalAudioBatchResult>(
            stillValid = { selectionStillValid(it, ids, memberOf = if (move) source else null, folders = listOf(destination.id)) },
            command = { revision, done ->
                if (move) controller.moveToFolderBatch(source, destination.id, ids, revision, done)
                else controller.addToFolderBatch(destination.id, ids, revision, done)
            },
        ) { result ->
            result.onSuccess { batch ->
                endSelection()
                onNotice(batchNotice(batch, destination.name))
            }.onFailure { onNotice(organizeFailureText(result, busy = false, limitText = "本地库数量已达上限")) }
        }
    }

    fun removeFromHere(ids: List<String>) {
        val source = folderId ?: return
        if (ids.size > MAX_LOCAL_BATCH) { onNotice("一次最多整理 $MAX_LOCAL_BATCH 条"); return }
        saving = true
        controller.withFreshRevision<LocalAudioBatchResult>(
            stillValid = { selectionStillValid(it, ids, memberOf = source) },
            command = { revision, done -> controller.removeFromFolderBatch(source, ids, revision, done) },
        ) { result ->
            saving = false
            dialog = null
            result.onSuccess {
                endSelection()
                onNotice("已移出 ${it.removedMemberships} 条，音频仍在本地库")
            }.onFailure { onNotice(organizeFailureText(result, busy = false)) }
        }
    }

    fun checkSources(ids: List<String>) {
        if (ids.size > MAX_LOCAL_BATCH) { onNotice("一次最多检查 $MAX_LOCAL_BATCH 条"); return }
        controller.withFreshRevision<List<tech.musxi.core.localaudio.LocalAudioSourceCheckResult>>(
            stillValid = { selectionStillValid(it, ids) },
            command = { revision, done -> controller.checkSources(ids, revision, done) },
            retry = postToMain,
        ) { result ->
            result.onSuccess {
                endSelection()
                onNotice(sourceCheckSummary(it))
            }.onFailure { onNotice(organizeFailureText(result, busyNow())) }
        }
    }

    /** No batch delete exists; the recordings go one by one and the notice counts the outcome. */
    fun deleteAudios(ids: List<String>) {
        saving = true
        var deleted = 0
        var firstError: LocalAudioError? = null
        fun next(i: Int) {
            if (i == ids.size) {
                saving = false
                dialog = null
                endSelection()
                onNotice(
                    when {
                        firstError == null -> "已从本地库删除 $deleted 条"
                        deleted == 0 -> localErrorText(firstError)
                        else -> "已删除 $deleted 条，${ids.size - deleted} 条没有删除"
                    },
                )
                return
            }
            controller.deleteAudio(ids[i]) { result ->
                if (result.isSuccess) deleted++ else if (firstError == null) firstError = result.localError() ?: LocalAudioError.STORAGE_FAILED
                next(i + 1)
            }
        }
        next(0)
    }

    val searchRows = remember(index, searchItemIds, folderId) {
        searchItemIds.mapNotNull { index.rowInFolder(it, folderId) }
    }
    val searchPageStale = searchStale || (searchLastPage?.let { !it.isCurrent(state) } == true)
    val searchUi = LocalFolderSearchUi(
        open = searchOpen,
        filter = searchFilter,
        loading = searchLoading,
        loadingMore = searchLoadingMore,
        rows = searchRows,
        total = searchTotal,
        hasMore = searchNextOffset != null && searchToken != null,
        stale = searchPageStale,
        errorText = searchError,
        loadMoreError = searchLoadMoreError,
        answered = searchAnswered,
    )

    fun sortFolderBy(targetFolder: LocalAudioFolder, option: LocalRuleSortOption) {
        saving = true
        controller.withFreshVersionToken(
            dependsOnProgress = option.dependsOnProgress,
            stillValid = { it.ready && it.folders.any { f -> f.id == targetFolder.id } },
            command = { token, done ->
                controller.sortFolder(targetFolder.id, option.sort, option.descending, token, done)
            },
        ) { result ->
            saving = false
            dialog = null
            result.onSuccess { sortResult ->
                onNotice(sortFolderNotice(option, sortResult))
            }.onFailure {
                onNotice(organizeFailureText(result, busy = false))
            }
        }
    }

    val folderUi = folder?.let(index::folderUi) ?: LocalFolderUi(
        id = UNFILED_ID, name = "未归入文件夹", count = rows.size, subtitle = "", continuePlayback = true,
        linkedDirectories = 0, unavailable = rows.count { it.unavailable },
    )
    val pageUi = LocalFolderPageUi(
        folder = folderUi,
        rows = rows,
        resumeLine = if (folderId != null) resumeLine(index.resumePoint(folderId), rows.size) else "",
        selected = picked.toSet(),
        selecting = selecting,
        playingId = nowPlayingAudioId,
        importing = if (imports.running) importProgressText(imports) else null,
        transferring = if (transfers.running) transferProgressText(transfers) else null,
    )
    val otherFolders = remember(index, folderId) { index.folders.filter { it.id != folderId } }

    Box(Modifier.fillMaxSize()) {
        // Rows resolve their artwork through the library; design sheets and tests leave it unset.
        androidx.compose.runtime.CompositionLocalProvider(LocalArtworkFile provides controller::artworkFile) {
            LocalFolderPage(
                ui = pageUi,
                onBack = onBack,
                onContinue = { play(null, fromStart = false) },
                onFromStart = { play(null, fromStart = true) },
                onAdd = { addMenu = true },
                onPlay = { id -> play(id, fromStart = false) },
                onMore = { id -> rowPage = MenuPage.Root; rowMenu = id },
                onToggleSelect = { id -> selected = if (id in selected) selected - id else selected + id },
                onStartSelect = { id -> selecting = true; selected = setOf(id) },
                onEndSelect = ::endSelection,
                onSelectAll = { selected = if (picked.size == rows.size) emptySet() else rows.map { it.id }.toSet() },
                // While picking, the bar replaces the dock; the list must clear the bar instead.
                bottomInset = if (selecting) maxOf(bottomInset, SelectionBarRoom) else bottomInset,
                unfiled = unfiled,
                onFolderMore = if (folder != null) ({ folderPage = MenuPage.Root; folderMenu = true }) else null,
                onCancelImport = controller::cancelImport,
                onCancelTransfer = controller::cancelTransfer,
                search = searchUi,
                onOpenSearch = { searchOpen = true },
                onSearchQueryChange = { raw -> searchQuery = sanitizeLocalSearchText(raw) },
                onCloseSearch = {
                    searchOpen = false
                    searchQuery = ""
                    searchProgress = LocalAudioProgressFilter.ANY
                    searchBookmarkedOnly = false
                },
                onSelectProgressFilter = { searchProgress = it },
                onToggleBookmarkedOnly = { searchBookmarkedOnly = !searchBookmarkedOnly },
                onLoadMoreSearch = ::loadMoreSearch,
                onRetrySearch = { searchReloadNonce++ },
                addMenu = {
                    if (folder != null) {
                        ImportMenu(
                            expanded = addMenu,
                            busy = imports.running,
                            mode = importMode,
                            onToggleMode = {
                                importMode = if (importMode == LocalImportMode.COPY) LocalImportMode.REFERENCE else LocalImportMode.COPY
                            },
                            onDismiss = { addMenu = false },
                            onPick = { kind -> addMenu = false; pick(PickTarget(kind, folder.id, importMode)) },
                        )
                    }
                },
                folderMenu = {
                    if (folder != null) {
                        FolderMenu(
                            expanded = folderMenu,
                            folder = folder,
                            links = index.directories.filter { it.folderId == folder.id },
                            page = folderPage,
                            busy = imports.running,
                            onPage = { folderPage = it },
                            onDismiss = { folderMenu = false },
                            onRename = { folderMenu = false; dialog = FolderDialog.RenameFolder },
                            onSort = { option -> folderMenu = false; dialog = FolderDialog.ConfirmSort(option) },
                            onToggleFromStart = {
                                controller.setContinuePlayback(folder.id, !folder.continuePlayback) { r -> if (r.isFailure) fail(r) }
                            },
                            onPickFolderArtwork = if (coverCrop != null && rowIds.isNotEmpty()) {
                                {
                                    folderMenu = false
                                    coverCrop.pick(
                                        audioId = rowIds.first(),
                                        folderName = folder.name,
                                        folderAudioIds = rowIds,
                                        defaultApplyToFolder = true,
                                        wholeFolderId = folder.id,
                                    )
                                }
                            } else null,
                            onClearFolderArtwork = if (coverCrop != null && rowIds.isNotEmpty() && folderHasCustom) {
                                {
                                    folderMenu = false
                                    coverCrop.restoreFolder(rowIds, folder.name)
                                }
                            } else null,
                            onRefresh = { link ->
                                folderMenu = false
                                val busy = busyNow()
                                controller.refreshDirectory(link.id) { result ->
                                    result.onSuccess { onNotice(refreshNotice(it.results, it.missingCount, link.mode)) }
                                        .onFailure { fail(result, busy) }
                                }
                            },
                            onReauthorize = { link ->
                                folderMenu = false
                                pick(PickTarget(PickKind.REAUTHORIZE, link.id, link.mode))
                            },
                            onUnlink = { link -> folderMenu = false; dialog = FolderDialog.Unlink(link.id, link.name) },
                            onDelete = { folderMenu = false; dialog = FolderDialog.DeleteFolder },
                        )
                    }
                },
                rowMenu = { id ->
                    val row = index.rowInFolder(id, folderId)
                    val item = index.item(id)
                    if (row != null && item != null) {
                        RowMenu(
                            expanded = rowMenu == id,
                            row = row,
                            inFolder = folderId != null,
                            page = rowPage,
                            folders = otherFolders,
                            isMember = { f -> id in index.memberIds(f) },
                            onPage = { rowPage = it },
                            onDismiss = { rowMenu = null },
                            onFromStart = { rowMenu = null; play(id, fromStart = true) },
                            onRename = { rowMenu = null; dialog = FolderDialog.RenameAudio(id) },
                            onAddTo = { target ->
                                rowMenu = null
                                controller.addToFolder(target.id, id) { r ->
                                    r.onSuccess { onNotice("已加入「${target.name}」") }.onFailure { fail(r) }
                                }
                            },
                            onNewFolder = {
                                rowMenu = null
                                dialog = FolderDialog.NewFolderThen { created ->
                                    controller.addToFolder(created.id, id) { r ->
                                        r.onSuccess { onNotice("已加入「${created.name}」") }.onFailure { fail(r) }
                                    }
                                }
                            },
                            // Asks first, like the batch action, then goes through the same revision-checked path.
                            onRemove = { rowMenu = null; dialog = FolderDialog.RemoveAudios(listOf(id)) },
                            onRelink = {
                                rowMenu = null
                                pick(PickTarget(PickKind.RELINK, id, LocalImportMode.REFERENCE))
                            },
                            onCheck = {
                                rowMenu = null
                                controller.withFreshRevision<List<tech.musxi.core.localaudio.LocalAudioSourceCheckResult>>(
                                    stillValid = { selectionStillValid(it, listOf(id)) },
                                    command = { revision, done -> controller.checkSources(listOf(id), revision, done) },
                                    retry = postToMain,
                                ) { result ->
                                    result.onSuccess { onNotice(singleCheckNotice(it.firstOrNull())) }
                                        .onFailure { onNotice(organizeFailureText(result, busyNow())) }
                                }
                            },
                            onPickArtwork = if (coverCrop == null) null else {
                                {
                                    rowMenu = null
                                    coverCrop.pick(
                                        audioId = id,
                                        folderName = folder?.name,
                                        folderAudioIds = if (folder != null) rowIds else emptyList(),
                                        defaultApplyToFolder = false,
                                        wholeFolderId = folder?.id,
                                    )
                                }
                            },
                            onClearArtwork = {
                                rowMenu = null
                                coverCrop?.restore(id)
                            },
                            onApplyArtworkToFolder = if (coverCrop != null && folder != null && rowIds.size > 1 && row.artworkCustom) {
                                {
                                    rowMenu = null
                                    coverCrop.applyExistingToFolder(id, rowIds, folder.name)
                                }
                            } else null,
                            onClearFolderArtwork = if (coverCrop != null && folderHasCustom && rowIds.size > 1) {
                                {
                                    rowMenu = null
                                    coverCrop.restoreFolder(rowIds, folder?.name)
                                }
                            } else null,
                            onExport = if (row.canExport) ({
                                rowMenu = null
                                if (busyNow()) onNotice(localErrorText(LocalAudioError.LIMIT_REACHED, busy = true))
                                else {
                                    val (fileName, mimeType) = suggestedExportTarget(item)
                                    pick(PickTarget(PickKind.EXPORT_AUDIO, id = id, fileName = fileName, mimeType = mimeType))
                                }
                            }) else null,
                            onDelete = { rowMenu = null; dialog = FolderDialog.DeleteAudios(listOf(id)) },
                        )
                    }
                },
            )
        }

        val selectionOverlay = LocalSelectionBarOverlay.current
        val selectionBarContent: @Composable BoxScope.() -> Unit = {
            LocalSelectionBar(
                count = picked.size,
                inFolder = folderId != null,
                onAction = { action ->
                    when {
                        action == LocalBatchAction.ARTWORK -> batchMenu = LocalBatchAction.ARTWORK
                        picked.size > MAX_LOCAL_BATCH -> onNotice("一次最多整理 $MAX_LOCAL_BATCH 条")
                        action == LocalBatchAction.ADD || action == LocalBatchAction.MOVE -> batchMenu = action
                        action == LocalBatchAction.REMOVE -> dialog = FolderDialog.RemoveAudios(picked)
                        action == LocalBatchAction.CHECK -> checkSources(picked)
                        action == LocalBatchAction.DELETE -> dialog = FolderDialog.DeleteAudios(picked)
                    }
                },
            )
            // Anchored to the bar: it opens above it, where the thumb already is.
            val target = batchMenu
            AnchoredMenu(
                expanded = target != null,
                onDismiss = { batchMenu = null },
                align = MenuAlign.START,
                preferAbove = true,
                maxHeight = 360.dp,
            ) {
                if (target == LocalBatchAction.ARTWORK) {
                    val pickedRows = rows.filter { it.id in selected }
                    val customPicked = pickedRows.filter { it.artworkCustom }
                    val scopeFolder = folder?.takeIf { picked.size == rows.size && rows.isNotEmpty() }
                    val scopeFolderName = scopeFolder?.name
                    MenuHeader("封面", "已选 ${picked.size} 条")
                    if (coverCrop != null && picked.isNotEmpty()) {
                        MenuItem("更换选中封面", icon = Icons.Outlined.Image, onClick = {
                            val ids = picked
                            batchMenu = null
                            endSelection()
                            coverCrop.pick(
                                audioId = ids.first(),
                                folderName = scopeFolderName,
                                folderAudioIds = ids,
                                defaultApplyToFolder = ids.size > 1,
                                wholeFolderId = scopeFolder?.id,
                            )
                        })
                        if (customPicked.size == 1 && picked.size > 1) {
                            val sourceRow = customPicked.single()
                            MenuItem("用「${sourceRow.title}」的封面统一全部", icon = Icons.Outlined.Folder, onClick = {
                                val ids = picked
                                batchMenu = null
                                endSelection()
                                coverCrop.applyExistingToFolder(sourceRow.id, ids, scopeFolderName)
                            })
                        }
                        if (customPicked.isNotEmpty()) {
                            MenuItem(
                                label = "恢复默认封面",
                                icon = Icons.Outlined.HideImage,
                                supporting = "清除已选 ${customPicked.size} 条的自定义封面",
                                onClick = {
                                    val ids = customPicked.map { it.id }
                                    batchMenu = null
                                    endSelection()
                                    coverCrop.restoreFolder(ids, scopeFolderName)
                                },
                            )
                        }
                    }
                } else {
                    MenuHeader(if (target == LocalBatchAction.MOVE) "移到文件夹" else "加入文件夹", "已选 ${picked.size} 条")
                    otherFolders.forEach { f ->
                        MenuItem(f.name, icon = Icons.Outlined.Folder, onClick = {
                            batchMenu = null
                            organize(target ?: LocalBatchAction.ADD, picked, f)
                        })
                    }
                    if (otherFolders.isNotEmpty()) MenuDivider()
                    MenuItem("新建文件夹", icon = Icons.Outlined.CreateNewFolder, onClick = {
                        val action = target ?: LocalBatchAction.ADD
                        val ids = picked
                        batchMenu = null
                        dialog = FolderDialog.NewFolderThen { created -> organize(action, ids, created) }
                    })
                }
            }
        }
        if (selectionOverlay != null) {
            SideEffect { selectionOverlay.content = if (selecting) selectionBarContent else null }
            DisposableEffect(selectionOverlay) {
                onDispose { selectionOverlay.content = null }
            }
        } else if (selecting) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = Space.page)
                    .padding(bottom = 12.dp),
                content = selectionBarContent,
            )
        }
    }

    // Keep the last shown dialog across the 160ms exit animation so the card fades out cleanly.
    val shownDialog = tech.musxi.player.ui.components.rememberLastNonNull(dialog)
    val dialogVisible = dialog != null
    when (val d = shownDialog) {
        null -> Unit
        FolderDialog.RenameFolder -> folder?.let { f ->
            LocalNameDialog(
                title = "重命名文件夹", initial = f.name, confirmLabel = "保存", saving = saving,
                visible = dialogVisible,
                onDismiss = { dialog = null },
                onConfirm = { name ->
                    if (!dialogVisible || saving) return@LocalNameDialog
                    if (name.trim() == f.name) dialog = null
                    else { saving = true
                    controller.renameFolder(f.id, name) { r -> saving = false; dialog = null; if (r.isFailure) fail(r) } }
                },
            )
        }
        FolderDialog.DeleteFolder -> folder?.let { f ->
            LocalConfirmDialog(
                title = "删除文件夹「${f.name}」？",
                text = "音频保留在本地库，此文件夹的手机文件夹关联一并移除。",
                confirmLabel = "删除", danger = true, saving = saving,
                visible = dialogVisible,
                onDismiss = { dialog = null },
                onConfirm = {
                    if (!dialogVisible || saving) return@LocalConfirmDialog
                    saving = true
                    controller.deleteFolder(f.id) { r ->
                        saving = false
                        dialog = null
                        if (r.isSuccess) { onNotice("已删除文件夹，音频仍在本地库"); leave() } else fail(r)
                    }
                },
            )
        }
        is FolderDialog.Unlink -> LocalConfirmDialog(
            title = "取消关联「${d.name}」？",
            text = "已导入的音频会保留在这个文件夹里，只是以后不能再从这个手机文件夹刷新。",
            confirmLabel = "取消关联", danger = true, saving = saving,
            visible = dialogVisible,
            onDismiss = { dialog = null },
            onConfirm = {
                if (!dialogVisible || saving) return@LocalConfirmDialog
                saving = true
                controller.unlinkDirectory(d.linkId) { r ->
                    saving = false
                    dialog = null
                    if (r.isSuccess) onNotice("已取消关联，导入的音频都还在") else fail(r)
                }
            },
        )
        is FolderDialog.RenameAudio -> index.item(d.id)?.let { item ->
            LocalNameDialog(
                title = "重命名", initial = item.title, confirmLabel = "保存", saving = saving,
                visible = dialogVisible,
                onDismiss = { dialog = null },
                onConfirm = { name ->
                    if (!dialogVisible || saving) return@LocalNameDialog
                    // Saving the shown title unchanged would pin it as a custom name.
                    if (name.trim() == item.title) dialog = null
                    else { saving = true
                    controller.renameAudio(d.id, name) { r -> saving = false; dialog = null; if (r.isFailure) fail(r) } }
                },
                // Only a renamed recording has an original name to go back to.
                onRestore = if (item.displayName != null) ({
                    if (!dialogVisible || saving) return@LocalNameDialog
                    saving = true
                    controller.renameAudio(d.id, null) { r -> saving = false; dialog = null; if (r.isFailure) fail(r) }
                }) else null,
            )
        }
        is FolderDialog.DeleteAudios -> LocalConfirmDialog(
            title = if (d.ids.size == 1) "从本地库删除这一条？" else "从本地库删除 ${d.ids.size} 条？",
            text = (if (d.ids.size == 1) "会删除这条的" else "会删除这些音频的") +
                "进度、书签和自定义名称。",
            note = "不会删除手机里的原文件；Musxi 中的副本会被清理。",
            confirmLabel = "删除", danger = true, saving = saving,
            visible = dialogVisible,
            onDismiss = { dialog = null },
            onConfirm = {
                if (!dialogVisible || saving) return@LocalConfirmDialog
                deleteAudios(d.ids)
            },
        )
        is FolderDialog.RemoveAudios -> LocalConfirmDialog(
            title = "从此文件夹移出 ${d.ids.size} 条？",
            text = "只是移出这个文件夹，音频、进度和书签都还在本地库里。",
            confirmLabel = "移出", danger = false, saving = saving,
            visible = dialogVisible,
            onDismiss = { dialog = null },
            onConfirm = {
                if (!dialogVisible || saving) return@LocalConfirmDialog
                removeFromHere(d.ids)
            },
        )
        is FolderDialog.NewFolderThen -> LocalNameDialog(
            title = "新建文件夹", initial = "", confirmLabel = "创建", saving = saving,
            visible = dialogVisible,
            onDismiss = { dialog = null },
            onConfirm = { name ->
                if (!dialogVisible || saving) return@LocalNameDialog
                saving = true
                controller.createFolder(name) { r ->
                    saving = false
                    dialog = null
                    r.onSuccess(d.then).onFailure { fail(r) }
                }
            },
        )
        is FolderDialog.ConfirmSort -> folder?.let { f ->
            LocalConfirmDialog(
                title = "按规则排序？",
                text = "将「${f.name}」里的全部音频${d.option.label}，会覆盖原有的手动顺序，无法撤销。",
                confirmLabel = "排序",
                danger = false,
                saving = saving,
                visible = dialogVisible,
                onDismiss = { dialog = null },
                onConfirm = {
                    if (!dialogVisible || saving) return@LocalConfirmDialog
                    sortFolderBy(f, d.option)
                },
            )
        }
    }

    if (folderId != null) {
        LocalCueImportDialog(
            visible = cueSession.active,
            previewState = cuePreviewState.takeIf { it.revision == cueSession.previewRevision }
                ?: tech.musxi.core.localaudio.CuePreviewState(),
            hasAudioSelection = cueSession.audioCount > 0,
            audioCount = cueSession.audioCount,
            mode = importMode,
            importing = saving && cueSession.active,
            onPickCue = { pick(PickTarget(PickKind.IMPORT_CUE_SHEET, folderId, importMode)) },
            onPickAudio = { pick(PickTarget(PickKind.IMPORT_CUE_AUDIO, folderId, importMode)) },
            onBindFile = { fileIndex, candidateIndex ->
                val cueUri = cueSession.cueUri ?: return@LocalCueImportDialog
                val nextBindings = cueSession.bindings + (fileIndex to candidateIndex)
                cueSession.bindings = nextBindings
                previewCue(cueUri)
            },
            onToggleMode = {
                importMode = if (importMode == LocalImportMode.COPY) LocalImportMode.REFERENCE else LocalImportMode.COPY
            },
            onRefreshPreview = {
                val cueUri = cueSession.cueUri ?: return@LocalCueImportDialog
                previewCue(cueUri)
            },
            onDismiss = {
                if (!saving) closeCue()
            },
            onCancelImport = {
                if (cueSession.importRunId == controller.imports.value.runId) controller.cancelImport()
            },
            onConfirm = {
                val cueUri = cueSession.cueUri ?: return@LocalCueImportDialog
                val revision = cueSession.previewRevision ?: return@LocalCueImportDialog
                if (revision != controller.cuePreview.value.revision || !canCommitCuePreview(controller.cuePreview.value) ||
                    saving || busyNow()) return@LocalCueImportDialog
                saving = true
                val chosenMode = importMode
                val beforeRun = controller.imports.value.runId
                controller.importCue(
                    folderId = folderId,
                    cue = cueUri,
                    audioUris = cueSession.audioUris,
                    expectedPreviewRevision = revision,
                    expectedVersion = controller.library.value.organizationToken,
                    bindings = cueSession.bindings,
                    mode = chosenMode,
                    grantedFlags = cueSession.audioFlags,
                ) { result ->
                    onCueCompletion(cueImportResultNotice(result, chosenMode, busyNow()))
                    if (!taskOwner.active || !cueSession.active || cueSession.previewRevision != revision) return@importCue
                    cueSession.importRunId = null
                    saving = false
                    if (result.isSuccess) {
                        closeCue()
                    } else if (result.localError() == LocalAudioError.STALE_STATE &&
                        controller.cuePreview.value.revision == revision) {
                        previewCue(cueUri)
                    }
                }
                if (saving) cueSession.importRunId = controller.imports.value.runId.takeIf { it != beforeRun }
            },
        )
    }
}

/** In-memory CUE selection state: URIs never leave RAM or enter saved instance state. */
private class CueSession {
    var active by mutableStateOf(false)
    var cueUri: Uri? = null
    var audioUris: List<Uri> = emptyList()
    var audioFlags: Int = 0
    var audioCount by mutableIntStateOf(0)
    var bindings: Map<Int, Int> = emptyMap()
    var previewRevision by mutableStateOf<Long?>(null)
    var importRunId by mutableStateOf<Long?>(null)

    fun clear() {
        active = false
        cueUri = null
        audioUris = emptyList()
        audioFlags = 0
        audioCount = 0
        bindings = emptyMap()
        previewRevision = null
        importRunId = null
    }
}

private class LocalTaskOwner(var active: Boolean = true)

@Composable
private fun rememberLocalTaskOwner(controller: LocalAudioController): LocalTaskOwner {
    val owner = remember(controller) { LocalTaskOwner() }
    DisposableEffect(owner) { onDispose { owner.active = false } }
    return owner
}

/** Placeholder id for the 未归入文件夹 list's header; it is never sent to the backend. */
private const val UNFILED_ID = "unfiled"

/** Room the list leaves at its bottom while the selection bar shows: bar, its margin, nav bar. */
private val SelectionBarRoom = 120.dp

internal fun batchNotice(batch: LocalAudioBatchResult, folderName: String): String = when (batch.action) {
    LocalAudioBatchAction.MOVE -> "已移到「$folderName」"
    LocalAudioBatchAction.REMOVE -> "已移出 ${batch.removedMemberships} 条"
    LocalAudioBatchAction.ADD -> when {
        batch.addedMemberships == 0 -> "都已在「$folderName」里"
        batch.addedMemberships < batch.selected -> "已加入「$folderName」${batch.addedMemberships} 条，其余已在其中"
        else -> "已加入「$folderName」"
    }
}

internal fun singleCheckNotice(result: tech.musxi.core.localaudio.LocalAudioSourceCheckResult?): String = when {
    result == null -> localErrorText(null)
    !result.applied -> "检查期间来源有变化，请重新检查"
    result.recoveryAction == LocalAudioRecoveryAction.COPY_REQUIRED -> COPY_REQUIRED_IMPORT_TEXT
    result.error == null && result.availability == tech.musxi.core.localaudio.LocalAudioAvailability.AVAILABLE -> "来源可用"
    else -> result.availability?.let { availabilityText(it) } ?: localErrorText(result.error)
}

/** The "+" menu: three ways in, then how to keep what comes in. */
@Composable
private fun ImportMenu(
    expanded: Boolean,
    busy: Boolean,
    mode: LocalImportMode,
    onToggleMode: () -> Unit,
    onDismiss: () -> Unit,
    onPick: (PickKind) -> Unit,
) {
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = MenuAlign.END, preferAbove = false) {
        val wait = if (busy) "已有导入在进行" else null
        MenuItem("选择文件", icon = Icons.Outlined.AudioFile, supporting = wait ?: "可以一次选多个",
            enabled = !busy, onClick = { onPick(PickKind.IMPORT_FILES) })
        MenuItem("关联手机文件夹", icon = Icons.Outlined.Link, supporting = wait ?: "以后可手动刷新",
            enabled = !busy, onClick = { onPick(PickKind.LINK_DIRECTORY) })
        MenuItem("一次性导入整个文件夹", icon = Icons.Outlined.DriveFolderUpload, supporting = wait,
            enabled = !busy, onClick = { onPick(PickKind.IMPORT_DIRECTORY) })
        MenuItem("导入 CUE 分轨", icon = Icons.Outlined.Album, supporting = wait ?: "单 FLAC 整轨分曲",
            enabled = !busy, onClick = { onPick(PickKind.IMPORT_CUE_SHEET) })
        MenuDivider()
        // Tapping switches the mode and leaves the menu open, so the choice is seen before picking.
        ImportModeRow(mode, onToggleMode)
    }
}

private val ImportModeRowShape = ContinuousRoundedShape(10.dp)

@Composable
private fun ImportModeRow(mode: LocalImportMode, onToggle: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // Same 6dp inset and rounded press tile as MenuItem, so the row reads as part of the menu.
    Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(ImportModeRowShape)
                .clickable(role = Role.Button, onClickLabel = "切换保存方式", onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "保存方式", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    importModeLabel(mode), style = MaterialTheme.typography.bodyMedium, color = cs.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Outlined.SwapHoriz, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
            Text(
                importModeHint(mode), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** The folder's "⋯": rename, sort, the from-start switch, linked phone folders, delete. */
@Composable
internal fun FolderMenu(
    expanded: Boolean,
    folder: LocalAudioFolder,
    links: List<tech.musxi.core.localaudio.LocalAudioDirectoryLink>,
    page: MenuPage,
    busy: Boolean,
    onPage: (MenuPage) -> Unit,
    onDismiss: () -> Unit,
    onRename: () -> Unit,
    onSort: (LocalRuleSortOption) -> Unit = {},
    onToggleFromStart: () -> Unit,
    onPickFolderArtwork: (() -> Unit)? = null,
    onClearFolderArtwork: (() -> Unit)? = null,
    onRefresh: (tech.musxi.core.localaudio.LocalAudioDirectoryLink) -> Unit,
    onReauthorize: (tech.musxi.core.localaudio.LocalAudioDirectoryLink) -> Unit,
    onUnlink: (tech.musxi.core.localaudio.LocalAudioDirectoryLink) -> Unit,
    onDelete: () -> Unit,
) {
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = MenuAlign.END, preferAbove = false, maxHeight = 480.dp) {
        val link = (page as? MenuPage.Link)?.let { p -> links.firstOrNull { it.id == p.id } }
        if (link != null) {
            MenuHeader(link.name, directoryStatus(link))
            MenuItem("刷新", icon = Icons.Outlined.Sync, enabled = !busy,
                supporting = if (busy) "已有导入在进行" else "导入新增的音频", onClick = { onRefresh(link) })
            if (link.error == LocalAudioError.PERMISSION_REQUIRED) {
                MenuItem("重新授权", icon = Icons.Outlined.LockOpen, supporting = "重新选择同一个手机文件夹",
                    onClick = { onReauthorize(link) })
            }
            MenuItem("取消关联", icon = Icons.Outlined.LinkOff, onClick = { onUnlink(link) })
            MenuDivider()
            MenuItem("返回", icon = Icons.AutoMirrored.Outlined.ArrowBack, onClick = { onPage(MenuPage.Root) })
        } else if (page == MenuPage.Sort) {
            MenuHeader("按规则排序", "会覆盖当前手动顺序")
            LocalRuleSortOption.entries.forEach { option ->
                MenuItem(option.label, onClick = { onSort(option) })
            }
            MenuDivider()
            MenuItem("返回", icon = Icons.AutoMirrored.Outlined.ArrowBack, onClick = { onPage(MenuPage.Root) })
        } else {
            MenuItem("重命名文件夹", icon = Icons.Outlined.DriveFileRenameOutline, onClick = onRename)
            MenuItem(
                "按规则排序",
                icon = Icons.AutoMirrored.Outlined.Sort,
                trailing = { MenuChevron() },
                onClick = { onPage(MenuPage.Sort) },
            )
            MenuItem(
                "每次从头播放",
                icon = Icons.Outlined.Replay,
                supporting = "点一条时不接着上次的位置",
                onClick = onToggleFromStart,
                trailing = { Switch(checked = !folder.continuePlayback, onCheckedChange = null, modifier = Modifier.scale(0.7f)) },
            )
            if (onPickFolderArtwork != null) {
                MenuItem("设置文件夹封面", icon = Icons.Outlined.Image, onClick = onPickFolderArtwork)
            }
            if (onClearFolderArtwork != null) {
                MenuItem("恢复文件夹默认封面", icon = Icons.Outlined.HideImage, onClick = onClearFolderArtwork)
            }
            if (links.isNotEmpty()) {
                MenuDivider()
                MenuHeader("已关联的手机文件夹")
                links.forEach { l ->
                    MenuItem(l.name, icon = Icons.Outlined.Link, supporting = directoryStatus(l),
                        trailing = { MenuChevron() }, onClick = { onPage(MenuPage.Link(l.id)) })
                }
            }
            MenuDivider()
            MenuItem("删除文件夹", icon = Icons.Outlined.DeleteOutline, iconTint = MaterialTheme.colorScheme.error, onClick = onDelete)
        }
    }
}

/** A row's "⋯": play it from the start, rename, file it, fix its source, or delete it. */
@Composable
private fun RowMenu(
    expanded: Boolean,
    row: LocalAudioRowUi,
    inFolder: Boolean,
    page: MenuPage,
    folders: List<LocalAudioFolder>,
    isMember: (String) -> Boolean,
    onPage: (MenuPage) -> Unit,
    onDismiss: () -> Unit,
    onFromStart: () -> Unit,
    onRename: () -> Unit,
    onAddTo: (LocalAudioFolder) -> Unit,
    onNewFolder: () -> Unit,
    onRemove: () -> Unit,
    onRelink: () -> Unit,
    onCheck: () -> Unit,
    onDelete: () -> Unit,
    onPickArtwork: (() -> Unit)? = null,
    onClearArtwork: () -> Unit = {},
    onApplyArtworkToFolder: (() -> Unit)? = null,
    onClearFolderArtwork: (() -> Unit)? = null,
    onExport: (() -> Unit)? = null,
) {
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = MenuAlign.END, preferAbove = false, maxHeight = 420.dp) {
        if (page == MenuPage.Folders) {
            MenuHeader("加入文件夹", row.title)
            folders.forEach { f ->
                val already = isMember(f.id)
                MenuItem(f.name, icon = Icons.Outlined.Folder, selected = already, enabled = !already,
                    onClick = { onAddTo(f) })
            }
            if (folders.isNotEmpty()) MenuDivider()
            MenuItem("新建文件夹", icon = Icons.Outlined.CreateNewFolder, onClick = onNewFolder)
            MenuItem("返回", icon = Icons.AutoMirrored.Outlined.ArrowBack, onClick = { onPage(MenuPage.Root) })
        } else {
        MenuItem("从头播放这一条", icon = Icons.Outlined.Replay, onClick = onFromStart)
        MenuItem("重命名", icon = Icons.Outlined.DriveFileRenameOutline, onClick = onRename)
        MenuItem(if (inFolder) "加入其他文件夹" else "加入文件夹", icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
            trailing = { MenuChevron() }, onClick = { onPage(MenuPage.Folders) })
        if (inFolder) MenuItem("移出此文件夹", icon = Icons.Outlined.PlaylistRemove, onClick = onRemove)
        // A picked cover can be changed again or dropped; otherwise only changed.
        if (onPickArtwork != null) MenuItem("更换封面", icon = Icons.Outlined.Image, onClick = onPickArtwork)
        if (onApplyArtworkToFolder != null) {
            MenuItem("将此封面应用到整个文件夹", icon = Icons.Outlined.Folder, onClick = onApplyArtworkToFolder)
        }
        if (onPickArtwork != null && row.artworkCustom) MenuItem("恢复默认封面", icon = Icons.Outlined.HideImage, onClick = onClearArtwork)
        if (onClearFolderArtwork != null) {
            MenuItem("恢复整个文件夹默认封面", icon = Icons.Outlined.HideImage, onClick = onClearFolderArtwork)
        }
        if (row.canExport && onExport != null) MenuItem("导出音频", icon = Icons.Outlined.Upload, onClick = onExport)
        MenuDivider()
        // Only a 使用原文件 recording has a source to point elsewhere; a copy is its own source.
        if (row.canRelink) {
            MenuItem("重新关联", icon = Icons.Outlined.FindReplace,
                supporting = if (row.unavailable) "原文件找不到时，选它现在的位置" else "改用另一个文件", onClick = onRelink)
        }
        MenuItem("检查来源", icon = Icons.AutoMirrored.Outlined.FactCheck, onClick = onCheck)
        MenuItem("从本地库删除", icon = Icons.Outlined.DeleteOutline, iconTint = MaterialTheme.colorScheme.error, onClick = onDelete)
        }
    }
}
