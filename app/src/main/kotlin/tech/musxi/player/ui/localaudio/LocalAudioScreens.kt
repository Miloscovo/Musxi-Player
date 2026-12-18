@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package tech.musxi.player.ui.localaudio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.PlaylistRemove
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.musxi.core.localaudio.LocalAudioProgressFilter
import tech.musxi.player.ui.components.AcrylicThumbCover
import tech.musxi.player.ui.components.acrylicThumbAccent
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.AutoLoadMore
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.GlassStyle
import tech.musxi.player.ui.components.LoadMorePill
import tech.musxi.player.ui.components.LocalCoverStyle
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuHeader
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.components.PlainRow
import tech.musxi.player.ui.components.PlayingBars
import tech.musxi.player.ui.components.ProgressArc
import tech.musxi.player.ui.components.ReadableWidthBox
import tech.musxi.player.ui.components.RowCheckbox
import tech.musxi.player.ui.components.RowDivider
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.RowText
import tech.musxi.player.ui.components.SectionCard
import tech.musxi.player.ui.components.SectionTitle
import tech.musxi.player.ui.components.SegmentedTabs
import tech.musxi.player.ui.components.TactileIconButton
import tech.musxi.player.ui.components.CardRow
import tech.musxi.player.ui.components.expandedTouchSlot
import tech.musxi.player.ui.components.glass
import tech.musxi.player.ui.components.listLines
import tech.musxi.player.ui.components.localAcrylicHue
import tech.musxi.player.ui.components.sheetGlass
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.nowPlayingAccent
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.tabular

/*
 * The 本地音频 pages. Stateless: they take what LocalAudioUi.kt derives and report taps. The library
 * tab hosts the home list under its segmented control; a folder is the tab's second level, like a
 * playlist, so the dock stays visible when a recording starts.
 */

/** What the 本地音频 home shows above and around its folders. */
data class LocalHomeUi(
    val loading: Boolean = false,
    /** The library could not be opened; its data is kept, nothing can be done until it can. */
    val failed: Boolean = false,
    val folders: List<LocalFolderUi> = emptyList(),
    /** Recordings in no folder; a row of its own when there are any. */
    val unfiled: Int = 0,
    /** "继续上次本地播放": the last local list can be put back, paused. */
    val resume: LocalResumeUi? = null,
    /** A running import or refresh, shown as a card that can be cancelled from here. */
    val importing: String? = null,
    /** A running export, backup or restore transfer, shown as a card that can be cancelled. */
    val transferring: String? = null,
)

data class LocalResumeUi(val title: String, val detail: String, val restoring: Boolean)

/**
 * The home list: a way back into the last local list, a running import, then the folders. The
 * folders are a long list, so they lie on the page as rows; the two modules above them sit in cards.
 */
@Composable
fun LocalAudioHome(
    ui: LocalHomeUi,
    onOpenFolder: (String) -> Unit,
    onOpenUnfiled: () -> Unit,
    onNewFolder: () -> Unit,
    onResume: () -> Unit,
    onCancelImport: () -> Unit,
    bottomInset: Dp = 0.dp,
    nowPlayingFolderId: String? = null,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    /** The library page's title and segments, first in this page's list so they scroll away with it. */
    header: @Composable () -> Unit = {},
    artworkFile: (String) -> java.io.File? = { null },
    onFolderLongClick: (String) -> Unit = {},
    folderMenu: @Composable (LocalFolderUi) -> Unit = {},
    menuFolderId: String? = null,
    onCancelTransfer: () -> Unit = {},
    onBackupOrganization: () -> Unit = {},
    onRestoreOrganization: () -> Unit = {},
    transferBusy: Boolean = false,
) {
    val pageInset = Modifier.padding(horizontal = Space.page)
    var backupMenu by remember { mutableStateOf(false) }
    val note = @Composable { content: @Composable () -> Unit ->
        Column(Modifier.fillMaxSize()) {
            header()
            Box(Modifier.fillMaxWidth().weight(1f)) { content() }
        }
    }
    ReadableWidthBox {
        when {
            ui.loading -> note { CenterNote("正在打开本地音频…", bottomInset) }
            ui.failed -> note { CenterNote("本地音频库暂时打不开，原有数据都还在", bottomInset) }
            ui.folders.isEmpty() && ui.unfiled == 0 && ui.importing == null && ui.transferring == null ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    header()
                    LocalEmpty(onNewFolder, onRestoreOrganization, transferBusy, bottomInset, Modifier)
                }
            else -> LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset)) {
                item(key = "header") { header() }
                item(key = "modules") {
                    Column(pageInset) {
                        ui.importing?.let { line ->
                            SectionTitle("正在导入")
                            SectionCard { ImportingRow(line, onCancelImport) }
                            Spacer(Modifier.height(Space.section))
                        }
                        ui.transferring?.let { line ->
                            SectionTitle("正在处理")
                            SectionCard { TransferringRow(line, onCancelTransfer) }
                            Spacer(Modifier.height(Space.section))
                        }
                        ui.resume?.let { resume ->
                            SectionTitle("继续播放")
                            SectionCard { LocalResumeRow(resume, onResume) }
                            Spacer(Modifier.height(Space.section))
                        }
                        SectionTitle("文件夹", trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = onNewFolder, contentPadding = PaddingValues(horizontal = 8.dp)) {
                                    Icon(Icons.Outlined.CreateNewFolder, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("新建", style = MaterialTheme.typography.labelLarge)
                                }
                                Box {
                                    IconButton(
                                        onClick = { backupMenu = true },
                                        modifier = Modifier.expandedTouchSlot(RowSpec.action, LocalAudioSpec.touchTarget),
                                    ) {
                                        Icon(
                                            Icons.Filled.MoreHoriz,
                                            contentDescription = "整理备份",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    AnchoredMenu(
                                        expanded = backupMenu,
                                        onDismiss = { backupMenu = false },
                                        align = MenuAlign.END,
                                        preferAbove = false,
                                    ) {
                                        MenuHeader("整理备份", "保存整理记录与播放进度，不含音频")
                                        MenuItem(
                                            "备份整理记录",
                                            icon = Icons.Outlined.Upload,
                                            enabled = !transferBusy,
                                            supporting = if (transferBusy) "已有任务在进行" else "保存为备份文件",
                                            onClick = {
                                                backupMenu = false
                                                onBackupOrganization()
                                            },
                                        )
                                        MenuItem(
                                            "从备份恢复",
                                            icon = Icons.Outlined.Restore,
                                            enabled = !transferBusy,
                                            supporting = if (transferBusy) "已有任务在进行" else "先预览匹配结果再合并",
                                            onClick = {
                                                backupMenu = false
                                                onRestoreOrganization()
                                            },
                                        )
                                    }
                                }
                            }
                        })
                    }
                }
                itemsIndexed(ui.folders, key = { _, f -> f.id }) { index, folder ->
                    Column(pageInset) {
                        Box {
                            FolderRow(folder, playing = folder.id == nowPlayingFolderId,
                                artwork = folder.artworkKey?.let(artworkFile),
                                menuOpen = folder.id == menuFolderId,
                                onLongClick = { onFolderLongClick(folder.id) },
                                onClick = { onOpenFolder(folder.id) })
                            folderMenu(folder)
                        }
                        if (index < ui.folders.lastIndex || ui.unfiled > 0) RowDivider(start = RowSpec.textStart(RowSpec.cover))
                    }
                }
                if (ui.unfiled > 0) {
                    item(key = "unfiled") {
                        Column(pageInset) { UnfiledRow(ui.unfiled, onOpenUnfiled) }
                    }
                }
            }
        }
    }
}

/** Layout and touch-target metrics for the 本地音频 pages (spec §15). */
private object LocalAudioSpec {
    val touchTarget = 48.dp
    val topBarHeight = 56.dp
    val searchBarHeight = 40.dp
    val searchBarInset = 12.dp
    val searchIcon = 18.dp
    val filterGap = 8.dp
    val filterBottomGap = 4.dp
    val chipVerticalPadding = 6.dp
    val chipHorizontalPadding = 12.dp
    val chipIconGap = 4.dp
    val chipIconSize = 14.dp
    val noteActionHorizontalPadding = 10.dp
    val noteActionVerticalPadding = 8.dp
    val emptyTopPadding = 40.dp
}

/** Same frame and gestures as a playlist row: tap opens, long press or "⋯" manages it. */
@Composable
private fun FolderRow(
    folder: LocalFolderUi, playing: Boolean, artwork: java.io.File?, menuOpen: Boolean,
    onLongClick: () -> Unit, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val folderHue = remember(folder.name) { localAcrylicHue(folder.name, folder.name) }
    val folderBg = remember(folderHue, dark) {
        if (dark) {
            Brush.linearGradient(
                listOf(
                    Color.hsl(folderHue, 0.34f, 0.24f),
                    Color.hsl((folderHue + 22f) % 360f, 0.30f, 0.16f),
                ),
            )
        } else {
            Brush.linearGradient(
                listOf(
                    Color.hsl(folderHue, 0.48f, 0.93f),
                    Color.hsl((folderHue + 24f) % 360f, 0.42f, 0.87f),
                ),
            )
        }
    }
    val folderTint = remember(folderHue, dark) {
        if (dark) Color.hsl(folderHue, 0.65f, 0.74f) else Color.hsl(folderHue, 0.52f, 0.38f)
    }
    PlainRow(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "文件夹操作", menuOpen = menuOpen) {
        Box(
            Modifier.size(RowSpec.cover).clip(MaterialTheme.shapes.small).background(folderBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.FolderOpen, null, tint = folderTint, modifier = Modifier.size(22.dp))
            if (artwork != null) coil3.compose.AsyncImage(
                model = artwork, contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        Spacer(Modifier.width(RowSpec.leadGap))
        RowText(
            folder.name,
            subtitle = folder.subtitle,
            titleColor = if (playing) nowPlayingAccent() else cs.onSurface,
            subtitleStyle = MaterialTheme.typography.bodySmall.tabular,
        )
        if (folder.unavailable > 0) {
            Spacer(Modifier.width(RowSpec.trailGap))
            Text("${folder.unavailable} 条不可用", style = MaterialTheme.typography.labelSmall, color = cs.error)
        }
        Spacer(Modifier.width(RowSpec.trailGap))
        IconButton(onClick = onLongClick, modifier = Modifier.expandedTouchSlot(RowSpec.action, LocalAudioSpec.touchTarget)) {
            Icon(Icons.Filled.MoreVert, "文件夹操作：${folder.name}", tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun UnfiledRow(count: Int, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    PlainRow(onClick = onClick) {
        Box(
            Modifier.size(RowSpec.cover).clip(MaterialTheme.shapes.small).background(cs.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.FolderOpen, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(RowSpec.leadGap))
        RowText("未归入文件夹", subtitle = "共 $count 条", subtitleStyle = MaterialTheme.typography.bodySmall.tabular)
    }
}

@Composable
private fun LocalResumeRow(ui: LocalResumeUi, onResume: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    CardRow(onClick = onResume, enabled = !ui.restoring) {
        RowText(ui.title, subtitle = ui.detail, titleStyle = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(RowSpec.trailGap))
        Box(
            Modifier.size(RowSpec.action).clip(CircleShape).background(cs.onSurface.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            if (ui.restoring) {
                ProgressArc(color = cs.onSurface, size = RowSpec.actionGlyph, strokeWidth = RowSpec.actionStroke)
            } else {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(RowSpec.actionGlyph), tint = cs.onSurface)
            }
        }
    }
}

@Composable
private fun ActiveTaskRow(line: String, onCancel: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    CardRow(onClick = null) {
        ProgressArc(color = cs.onSurfaceVariant, size = 16.dp, strokeWidth = 2.dp)
        Spacer(Modifier.width(RowSpec.leadGap))
        RowText(line, titleStyle = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onCancel) { Text("取消", style = MaterialTheme.typography.labelLarge) }
    }
}

@Composable
private fun ImportingRow(line: String, onCancel: () -> Unit) = ActiveTaskRow(line, onCancel)

@Composable
internal fun TransferringRow(line: String, onCancel: () -> Unit) = ActiveTaskRow(line, onCancel)

/** First visit: what this is for, and the one step that starts it. */
@Composable
private fun LocalEmpty(
    onNewFolder: () -> Unit,
    onRestoreOrganization: () -> Unit,
    transferBusy: Boolean,
    bottomInset: Dp,
    modifier: Modifier = Modifier.fillMaxSize(),
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.page).padding(top = 56.dp, bottom = bottomInset),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("暂无本地音频", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Spacer(Modifier.height(8.dp))
        Text(
            // Three short lines that each fit a phone's width: a long line wrapped its last
            // character ("式。") onto a row of its own, which read as a mistake.
            "建一个文件夹，把手机里的音频或视频放进来\n视频只播放声音，封面会自动截取\n导入后会记住每条听到哪里",
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        InkButton("新建文件夹", Icons.Outlined.CreateNewFolder, onClick = onNewFolder)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRestoreOrganization, enabled = !transferBusy) {
            Text("从备份恢复", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun CenterNote(text: String, bottomInset: Dp) {
    Box(Modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Turns a row's artwork key into the image file Coil loads. The route provides the library's real
 * resolver; design sheets and tests leave it unset, so rows draw their placeholder.
 */
val LocalArtworkFile = androidx.compose.runtime.staticCompositionLocalOf<(String) -> java.io.File?> { { null } }

/** The folder page's own state, beyond its rows. */
data class LocalFolderPageUi(
    val folder: LocalFolderUi,
    val rows: List<LocalAudioRowUi>,
    /** "第 3 条 · 23:18" under 继续播放. */
    val resumeLine: String,
    /** Ids the user has picked; empty when not selecting. */
    val selected: Set<String> = emptySet(),
    val selecting: Boolean = false,
    /** The recording playing now, if it is in this list. */
    val playingId: String? = null,
    /** A running import or refresh, so the page the user imported from shows it is under way. */
    val importing: String? = null,
    /** A running export, backup or restore transfer, shown above the list. */
    val transferring: String? = null,
)

/**
 * One folder: its name and what 继续播放 will do, then its recordings. A long press starts picking
 * several; the bar that replaces the dock's job then offers what can be done to the picked ones.
 */
@Composable
fun LocalFolderPage(
    ui: LocalFolderPageUi,
    onBack: () -> Unit,
    onContinue: () -> Unit,
    onFromStart: () -> Unit,
    onAdd: () -> Unit,
    onPlay: (String) -> Unit,
    onMore: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onStartSelect: (String) -> Unit,
    onEndSelect: () -> Unit,
    onSelectAll: () -> Unit,
    bottomInset: Dp = 0.dp,
    /**
     * The 未归入文件夹 list: no folder to continue, add to or edit, so its play buttons, "+" and
     * folder menu are left out and a tap plays one recording.
     */
    unfiled: Boolean = false,
    /** Opens the folder menu (the second top-right button). Null leaves the button out. */
    onFolderMore: (() -> Unit)? = null,
    /**
     * Floating menus, each composed in the same Box as the button that opens it so the menu
     * anchors to that button: the import menu under "+", the folder menu under "⋯", and each row's
     * own menu under its "⋯" (called with the row id).
     */
    addMenu: @Composable () -> Unit = {},
    folderMenu: @Composable () -> Unit = {},
    rowMenu: @Composable (String) -> Unit = {},
    onCancelImport: () -> Unit = {},
    onCancelTransfer: () -> Unit = {},
    search: LocalFolderSearchUi? = null,
    onOpenSearch: (() -> Unit)? = null,
    onSearchQueryChange: (String) -> Unit = {},
    onCloseSearch: () -> Unit = {},
    onSelectProgressFilter: (LocalAudioProgressFilter) -> Unit = {},
    onToggleBookmarkedOnly: () -> Unit = {},
    onLoadMoreSearch: () -> Unit = {},
    onRetrySearch: () -> Unit = {},
) {
    val searchingActive = search != null && search.open && search.filter.hasCriteria && !ui.selecting
    val shownRows = if (searchingActive) search.rows else ui.rows
    val listState = rememberLazyListState()
    if (searchingActive) {
        AutoLoadMore(
            listState = listState,
            canLoadMore = search.hasMore && !search.loadingMore && !search.stale,
            failed = search.loadMoreError != null,
            onLoadMore = onLoadMoreSearch,
        )
    }
    ReadableWidthBox {
        Column(Modifier.fillMaxSize().padding(horizontal = Space.page)) {
            if (ui.selecting) {
            SelectionTopBar(ui.selected.size, ui.rows.size, onEndSelect, onSelectAll)
        } else if (search?.open == true) {
            LocalSearchBar(
                query = search.filter.query,
                onChange = onSearchQueryChange,
                onClose = onCloseSearch,
            )
            LocalSearchFilters(
                search = search,
                onSelectProgress = onSelectProgressFilter,
                onToggleBookmarked = onToggleBookmarkedOnly,
                onRetry = onRetrySearch,
            )
        } else {
            Row(Modifier.fillMaxWidth().height(LocalAudioSpec.topBarHeight), verticalAlignment = Alignment.CenterVertically) {
                TactileIconButton(onBack, "返回", Modifier.size(RowSpec.minTouchTarget)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.weight(1f))
                if (onOpenSearch != null) {
                    TactileIconButton(onOpenSearch, "在文件夹中搜索", Modifier.size(RowSpec.minTouchTarget)) {
                        Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurface)
                    }
                }
                if (!unfiled) {
                    Box {
                        TactileIconButton(onAdd, "添加音频", Modifier.size(RowSpec.minTouchTarget)) {
                            Icon(Icons.Outlined.Add, null, tint = MaterialTheme.colorScheme.onSurface)
                        }
                        addMenu()
                    }
                }
                if (onFolderMore != null) {
                    Box {
                        TactileIconButton(onFolderMore, "文件夹操作", Modifier.size(RowSpec.minTouchTarget)) {
                            Icon(Icons.Filled.MoreHoriz, null, tint = MaterialTheme.colorScheme.onSurface)
                        }
                        folderMenu()
                    }
                }
            }
        }
        ui.transferring?.let { line ->
            SectionCard(Modifier.padding(bottom = Space.sibling)) { TransferringRow(line, onCancelTransfer) }
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = bottomInset)) {
            if (!searchingActive) {
                item(key = "header") { FolderHeader(ui, onContinue, onFromStart, onAdd, unfiled, onCancelImport) }
            }
            if (searchingActive && shownRows.isEmpty()) {
                item(key = "search-empty") {
                    when {
                        search.loading -> Row(
                            Modifier.fillMaxWidth().padding(top = LocalAudioSpec.emptyTopPadding),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ProgressArc(color = MaterialTheme.colorScheme.onSurfaceVariant, size = 16.dp, strokeWidth = 2.dp)
                            Spacer(Modifier.width(LocalAudioSpec.filterGap))
                            Text("正在搜索…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        search.answered && search.errorText == null -> Box(
                            Modifier.fillMaxWidth().padding(top = LocalAudioSpec.emptyTopPadding),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (unfiled) "未归入文件夹里没有找到" else "这个文件夹里没有找到",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            itemsIndexed(shownRows, key = { _, row -> row.id }) { index, row ->
                AudioRow(
                    row = row,
                    index = index,
                    folderName = if (unfiled) null else ui.folder.name,
                    playing = row.id == ui.playingId,
                    selecting = ui.selecting,
                    selected = row.id in ui.selected,
                    onClick = { if (ui.selecting) onToggleSelect(row.id) else onPlay(row.id) },
                    onLongClick = { if (!ui.selecting) onStartSelect(row.id) else onToggleSelect(row.id) },
                    onMore = { onMore(row.id) },
                    menu = { rowMenu(row.id) },
                )
                if (index < shownRows.lastIndex) RowDivider(start = RowSpec.textStart(RowSpec.coverCompact))
            }
            if (searchingActive) {
                if (search.hasMore || search.loadingMore || search.loadMoreError != null) {
                    item(key = "search-more") {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            search.loadMoreError?.let { err ->
                                Text(
                                    err,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = LocalAudioSpec.filterGap),
                                )
                            }
                            LoadMorePill(loading = search.loadingMore, onClick = onLoadMoreSearch)
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalSearchBar(
    query: String,
    onChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onClose)
    Row(
        Modifier.fillMaxWidth().height(LocalAudioSpec.topBarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onChange,
            modifier = Modifier
                .weight(1f)
                .height(LocalAudioSpec.searchBarHeight)
                .clip(CircleShape)
                .background(cs.surfaceContainerHigh)
                .focusRequester(focus),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
            cursorBrush = SolidColor(cs.primary),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxSize().padding(start = LocalAudioSpec.searchBarInset, end = LocalAudioSpec.filterGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Search, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(LocalAudioSpec.searchIcon))
                    Spacer(Modifier.width(LocalAudioSpec.filterGap))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                "搜索标题、文件名或作者",
                                style = MaterialTheme.typography.bodyLarge,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onChange("") },
                            modifier = Modifier.expandedTouchSlot(RowSpec.action, LocalAudioSpec.touchTarget),
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "清除搜索",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(LocalAudioSpec.searchIcon),
                            )
                        }
                    }
                }
            },
        )
        TextButton(onClick = onClose, modifier = Modifier.minimumInteractiveComponentSize()) {
            Text("取消", style = MaterialTheme.typography.bodyLarge, color = cs.primary)
        }
    }
}

private val ProgressFilterOptions = listOf(
    LocalAudioProgressFilter.ANY to "全部",
    LocalAudioProgressFilter.UNPLAYED to "未听",
    LocalAudioProgressFilter.IN_PROGRESS to "在听",
    LocalAudioProgressFilter.COMPLETED to "听完",
)

@Composable
private fun LocalSearchFilters(
    search: LocalFolderSearchUi,
    onSelectProgress: (LocalAudioProgressFilter) -> Unit,
    onToggleBookmarked: () -> Unit,
    onRetry: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val selectedIndex = ProgressFilterOptions.indexOfFirst { it.first == search.filter.progress }.coerceAtLeast(0)
    val note = localSearchNote(search)
    Column(Modifier.fillMaxWidth().padding(bottom = LocalAudioSpec.filterBottomGap)) {
        SegmentedTabs(
            labels = ProgressFilterOptions.map { it.second },
            selectedIndex = selectedIndex,
            onSelect = { idx -> onSelectProgress(ProgressFilterOptions[idx].first) },
        )
        Spacer(Modifier.height(LocalAudioSpec.filterGap))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(LocalAudioSpec.filterBottomGap),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!note.isNullOrBlank()) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall.tabular,
                        color = if (search.errorText != null) cs.error else cs.onSurfaceVariant,
                        maxLines = listLines(),
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (search.stale || search.errorText != null) {
                    Text(
                        "重新搜索",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button, onClick = onRetry)
                            .padding(
                                horizontal = LocalAudioSpec.noteActionHorizontalPadding,
                                vertical = LocalAudioSpec.noteActionVerticalPadding,
                            ),
                    )
                }
            }
            val bookmarked = search.filter.bookmarkedOnly
            Row(
                Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .background(if (bookmarked) cs.primaryContainer else cs.surfaceContainerHigh)
                    .clickable(role = Role.Checkbox, onClick = onToggleBookmarked)
                    .semantics { selected = bookmarked }
                    .padding(
                        horizontal = LocalAudioSpec.chipHorizontalPadding,
                        vertical = LocalAudioSpec.chipVerticalPadding,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (bookmarked) {
                    Icon(
                        Icons.Filled.Check,
                        contentDescription = null,
                        tint = cs.onPrimaryContainer,
                        modifier = Modifier.size(LocalAudioSpec.chipIconSize),
                    )
                    Spacer(Modifier.width(LocalAudioSpec.chipIconGap))
                }
                Text(
                    "只看有书签",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (bookmarked) cs.onPrimaryContainer else cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FolderHeader(
    ui: LocalFolderPageUi,
    onContinue: () -> Unit,
    onFromStart: () -> Unit,
    onAdd: () -> Unit,
    unfiled: Boolean = false,
    onCancelImport: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp)) {
        Text(
            ui.folder.name, style = MaterialTheme.typography.headlineSmall, color = cs.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            listOfNotNull(
                "${ui.folder.count} 条",
                if (ui.folder.linkedDirectories > 0) "关联了 ${ui.folder.linkedDirectories} 个手机文件夹" else null,
                if (ui.folder.continuePlayback) null else "每次从头播放",
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium.tabular,
            color = cs.onSurfaceVariant,
        )
        Spacer(Modifier.height(Space.section))
        if (unfiled) {
            // Loose recordings have no order to continue in; each row plays on its own.
            Text(
                if (ui.rows.isEmpty()) "每条音频都已归入文件夹" else "点一条单独播放；长按可以把它们放进文件夹",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else if (ui.rows.isEmpty()) {
            InkButton("添加音频", Icons.Outlined.Add, onClick = onAdd)
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.sibling),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                InkButton("继续播放", Icons.Filled.PlayArrow, onClick = onContinue, enabled = !ui.selecting)
                QuietButton("从头播放", Icons.Outlined.Replay, onClick = onFromStart, enabled = !ui.selecting)
            }
            Spacer(Modifier.height(8.dp))
            Text(ui.resumeLine, style = MaterialTheme.typography.bodySmall.tabular, color = cs.onSurfaceVariant)
        }
        ui.importing?.let { line ->
            Spacer(Modifier.height(Space.sibling))
            SectionCard { ImportingRow(line, onCancelImport) }
        }
    }
}

/**
 * One recording: its place in the folder, title, who and how far, and the length. A recording in
 * progress gets a hairline bar under its text: the one thing a listener of long audio scans for.
 */
@Composable
private fun AudioRow(
    row: LocalAudioRowUi,
    index: Int,
    folderName: String?,
    playing: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
    menu: @Composable () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val accent = nowPlayingAccent()
    val lines = listLines()
    val haptic = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(LocalRowShape)
            .combinedClickable(
                onClick = onClick, role = if (selecting) Role.Checkbox else Role.Button,
                // One vocabulary (spec section 5): the long press plays Haptic.LONG_PRESS.
                hapticFeedbackEnabled = false,
                onLongClick = { haptic(Haptic.LONG_PRESS); onLongClick() },
            )
            .semantics {
                if (selecting) {
                    this.selected = selected
                    this.toggleableState = ToggleableState(selected)
                }
            }
            .heightIn(min = RowSpec.minHeight)
            .padding(vertical = RowSpec.vertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterStart) {
                RowCheckbox(selected)
            }
        }
        val artwork = row.artworkKey?.let { LocalArtworkFile.current(it) }
        val thumbStyle = row.localCover ?: LocalCoverStyle(
            groupSeed = folderName?.takeIf { it.isNotBlank() } ?: row.title,
            trackSeed = row.title,
            trackNumber = index + 1,
            video = row.video,
        )
        Box(
            Modifier.size(RowSpec.coverCompact).clip(MaterialTheme.shapes.small),
            contentAlignment = Alignment.Center,
        ) {
            if (artwork != null) {
                coil3.compose.AsyncImage(
                    model = artwork,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
                if (playing) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(if (dark) Color.Black.copy(alpha = 0.44f) else Color.White.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlayingBars(accent, tallest = 14.dp, onPage = false)
                    }
                }
            } else {
                AcrylicThumbCover(
                    style = thumbStyle,
                    dark = dark,
                    modifier = Modifier.matchParentSize(),
                    shape = MaterialTheme.shapes.small,
                    hideGlyph = playing,
                )
                if (playing) {
                    PlayingBars(acrylicThumbAccent(thumbStyle, dark), tallest = 14.dp, onPage = false)
                }
            }
        }
        Spacer(Modifier.width(RowSpec.leadGap))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.video) {
                    // A quiet tag, not a colour: the row is still just something to listen to.
                    Text(
                        "视频",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(LocalVideoTagShape)
                            .background(cs.surfaceContainerHighest)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Text(
                    row.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = when {
                        row.unavailable -> cs.onSurfaceVariant
                        playing -> accent
                        else -> cs.onSurface
                    },
                    maxLines = lines, overflow = TextOverflow.Ellipsis,
                )
            }
            if (row.subtitle.isNotEmpty()) {
                Text(
                    row.subtitle,
                    style = MaterialTheme.typography.bodySmall.tabular,
                    color = if (row.unavailable) cs.error else cs.onSurfaceVariant,
                    maxLines = lines, overflow = TextOverflow.Ellipsis,
                )
            }
            val fraction = (row.listen as? ListenState.InProgress)?.fraction
            if (fraction != null && !row.unavailable) {
                Spacer(Modifier.height(5.dp))
                Box(Modifier.fillMaxWidth(0.62f).height(2.dp).clip(CircleShape).background(cs.onSurface.copy(alpha = 0.10f))) {
                    Box(Modifier.fillMaxWidth(fraction).height(2.dp).clip(CircleShape).background(cs.onSurface.copy(alpha = 0.55f)))
                }
            }
        }
        if (!selecting) {
            Box {
                IconButton(onClick = onMore, modifier = Modifier.expandedTouchSlot(RowSpec.action, LocalAudioSpec.touchTarget)) {
                    Icon(
                        Icons.Filled.MoreVert, contentDescription = "更多操作",
                        tint = cs.onSurfaceVariant, modifier = Modifier.size(RowSpec.actionGlyph),
                    )
                }
                menu()
            }
        }
    }
}

@Composable
private fun SelectionTopBar(count: Int, total: Int, onDone: () -> Unit, onSelectAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onDone) { Text("完成", style = MaterialTheme.typography.labelLarge) }
        Text(
            if (count == 0) "选择音频" else "已选 $count 条",
            style = MaterialTheme.typography.titleSmall.tabular,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        TextButton(onClick = onSelectAll) {
            Text(if (count == total && total > 0) "全不选" else "全选", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** What can be done to the picked recordings. [inFolder] is false on the 未归入文件夹 list. */
enum class LocalBatchAction(val label: String, val icon: ImageVector) {
    ADD("加入", Icons.AutoMirrored.Outlined.PlaylistAdd),
    MOVE("移到", Icons.AutoMirrored.Outlined.DriveFileMove),
    REMOVE("移出", Icons.Outlined.PlaylistRemove),
    ARTWORK("封面", Icons.Outlined.Image),
    CHECK("检查", Icons.AutoMirrored.Outlined.FactCheck),
    DELETE("删除", Icons.Outlined.DeleteOutline),
}

/**
 * The bar shown while picking: plain actions with the destructive one last and red. It sits where
 * the dock sits, so the caller hides the dock while it shows and uses the same regular glass chrome.
 */
@Composable
fun LocalSelectionBar(
    count: Int,
    inFolder: Boolean,
    onAction: (LocalBatchAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalBatchAction.entries.filter { inFolder || (it != LocalBatchAction.MOVE && it != LocalBatchAction.REMOVE) }
    val shape = MaterialTheme.shapes.extraLarge
    Box(modifier.fillMaxWidth().glass(sheetGlass(), shape, GlassStyle.REGULAR)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            actions.forEach { action ->
                val danger = action == LocalBatchAction.DELETE
                val enabled = count > 0
                Column(
                    Modifier
                        .weight(1f)
                        .clip(LocalBatchItemShape)
                        .combinedClickable(enabled = enabled, role = Role.Button, onClick = { onAction(action) })
                        .heightIn(min = LocalAudioSpec.touchTarget)
                        .padding(horizontal = 2.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val tint = when {
                        !enabled -> cs.onSurfaceVariant.copy(alpha = 0.38f)
                        danger -> cs.error
                        else -> cs.onSurface
                    }
                    Icon(action.icon, null, tint = tint, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(
                        action.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val LocalRowShape = ContinuousRoundedShape(12.dp)
private val LocalVideoTagShape = ContinuousRoundedShape(6.dp)
private val LocalBatchItemShape = ContinuousRoundedShape(14.dp)
private val LocalCapsuleButtonShape = ContinuousRoundedShape(20.dp)

/** Ink capsule, the page's one strong action. Same shape as the library's 播放全部. */
@Composable
internal fun InkButton(label: String, icon: ImageVector?, onClick: () -> Unit, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(40.dp),
        shape = LocalCapsuleButtonShape,
        colors = ButtonDefaults.buttonColors(containerColor = cs.onSurface, contentColor = cs.surface),
        contentPadding = PaddingValues(horizontal = 18.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

/** The quieter neighbour of [InkButton]. */
@Composable
internal fun QuietButton(label: String, icon: ImageVector?, onClick: () -> Unit, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.height(40.dp),
        shape = LocalCapsuleButtonShape,
        colors = ButtonDefaults.buttonColors(containerColor = cs.surfaceContainerHigh, contentColor = cs.onSurface),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
