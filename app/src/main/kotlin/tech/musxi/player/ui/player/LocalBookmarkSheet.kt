package tech.musxi.player.ui.player

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import tech.musxi.core.localaudio.LocalAudioBookmark
import tech.musxi.player.ui.components.MusxiSheet
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.TactileIconButton
import tech.musxi.player.ui.components.expandedTouchSlot
import tech.musxi.player.ui.components.listLines
import tech.musxi.player.ui.model.formatDuration
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.nowPlayingAccent
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.tabular

internal const val BookmarkAddButtonTag = "bookmark-add-current"
internal const val BookmarkUndoTag = "bookmark-undo"
internal const val BOOKMARK_UNDO_MILLIS = 4000L

private val BookmarkUndoBarShape = ContinuousRoundedShape(14.dp)
private val BookmarkUndoActionShape = ContinuousRoundedShape(10.dp)

private data class PendingBookmarkDelete(
    val bookmark: LocalAudioBookmark,
    val deadlineMs: Long,
)

private data class HiddenBookmarkDelete(
    val audioId: String,
    val bookmarkId: String,
)

/** Pending edits survive Activity recreation. Process loss leaves uncommitted bookmarks intact. */
private class BookmarkDeletionState : ViewModel() {
    var pending by mutableStateOf<List<PendingBookmarkDelete>>(emptyList())
    var committing by mutableStateOf<Set<HiddenBookmarkDelete>>(emptySet())
}

/**
 * The bookmarks of the recording that is playing, in the app's sheet.
 *
 * - Header has a direct "+ 记下当前位置" capsule button.
 * - Tapping a row jumps to the position and closes the sheet.
 * - Inline rename / delete buttons replace left-swipe so system predictive-back gestures never clash.
 * - Deletion buffers for 4 seconds with a bottom "已删除 · 撤销" bar before committing.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalBookmarkSheet(
    /** The local recording these bookmarks belong to; a pending delete is scoped to this id. */
    audioId: String?,
    visible: Boolean,
    bookmarks: List<LocalAudioBookmark>,
    onDismiss: () -> Unit,
    onJump: (LocalAudioBookmark) -> Unit,
    /** Removes a bookmark and reports whether the library removal succeeded. */
    onDelete: (LocalAudioBookmark, (Boolean) -> Unit) -> Unit,
    /** Saves a new name; the callback reports whether it was saved, so the dialog can stay open. */
    onRename: (LocalAudioBookmark, String, (Boolean) -> Unit) -> Unit = { _, _, done -> done(false) },
    /** Adds a bookmark at the current playback position. */
    onAdd: (() -> Unit)? = null,
    nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    val haptic = rememberHaptics()
    var renaming by remember(audioId) { mutableStateOf<LocalAudioBookmark?>(null) }
    var saving by remember(audioId) { mutableStateOf(false) }
    val deletion: BookmarkDeletionState = viewModel { BookmarkDeletionState() }
    val latestOnDelete = rememberUpdatedState(onDelete)
    val latestOnDismiss = rememberUpdatedState(onDismiss)
    val latestOnJump = rememberUpdatedState(onJump)

    fun commitPending(select: (PendingBookmarkDelete) -> Boolean = { true }) {
        val committing = deletion.pending.filter(select)
        if (committing.isEmpty()) return
        deletion.pending = deletion.pending - committing.toSet()
        deletion.committing = deletion.committing +
            committing.mapTo(mutableSetOf()) { HiddenBookmarkDelete(it.bookmark.audioId, it.bookmark.id) }
        committing.forEach { pending ->
            latestOnDelete.value(pending.bookmark) { success ->
                if (!success) {
                    deletion.committing = deletion.committing - HiddenBookmarkDelete(pending.bookmark.audioId, pending.bookmark.id)
                }
            }
        }
    }

    fun requestDelete(bookmark: LocalAudioBookmark) {
        if (deletion.pending.any { it.bookmark.id == bookmark.id } ||
            HiddenBookmarkDelete(bookmark.audioId, bookmark.id) in deletion.committing) return
        deletion.pending = deletion.pending + PendingBookmarkDelete(
            bookmark = bookmark,
            deadlineMs = nowMs() + BOOKMARK_UNDO_MILLIS,
        )
        haptic(Haptic.CONFIRM)
    }

    LaunchedEffect(visible) {
        if (!visible) {
            commitPending()
            renaming = null
            saving = false
        }
    }
    LaunchedEffect(deletion.pending) {
        val next = deletion.pending.minByOrNull { it.deadlineMs } ?: return@LaunchedEffect
        val remainingMs = next.deadlineMs - nowMs()
        if (remainingMs > 0L) delay(remainingMs)
        val expiredAt = maxOf(next.deadlineMs, nowMs())
        commitPending { it.deadlineMs <= expiredAt }
    }
    LaunchedEffect(audioId) {
        audioId?.let { readyAudioId ->
            commitPending { it.bookmark.audioId != readyAudioId }
        }
    }
    val bookmarkIds = remember(bookmarks) { bookmarks.mapTo(HashSet()) { it.id } }
    LaunchedEffect(audioId, bookmarkIds) {
        val kept = deletion.committing.filterNot { hidden ->
            hidden.audioId == audioId && hidden.bookmarkId !in bookmarkIds
        }.toSet()
        if (kept != deletion.committing) deletion.committing = kept
    }

    // Kept so the sheet slides out showing what it showed.
    val shown = tech.musxi.player.ui.components.rememberLastNonNull(if (visible) bookmarks else null).orEmpty()
    val pendingHere = deletion.pending.filter { it.bookmark.audioId == audioId }
    val hiddenHere = remember(deletion.committing, pendingHere, audioId) {
        deletion.committing.asSequence()
            .filter { it.audioId == audioId }
            .mapTo(mutableSetOf()) { it.bookmarkId }.apply {
                pendingHere.mapTo(this) { it.bookmark.id }
            }
    }
    val visibleBookmarks = remember(shown, hiddenHere) {
        shown.filterNot { it.id in hiddenHere }
    }
    MusxiSheet(
        visible = visible,
        onDismiss = {
            commitPending()
            latestOnDismiss.value()
        },
        bottomOverlay = pendingHere.lastOrNull()?.let { waiting ->
            {
                BookmarkUndoBar(
                    message = if (pendingHere.size == 1) "已删除「${waiting.bookmark.name}」"
                    else "已删除 ${pendingHere.size} 个书签",
                    onUndo = {
                        deletion.pending = deletion.pending - pendingHere.toSet()
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        },
    ) {
        val cs = MaterialTheme.colorScheme
        val dark = cs.background.isDarkSurface()
        val accent = nowPlayingAccent()
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = Space.page).padding(top = 4.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.padding(end = 12.dp)) {
                Text("书签", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                Text(
                    if (visibleBookmarks.isEmpty()) "记下重要时刻，随时回听"
                    else "${visibleBookmarks.size} 个 · 点按跳转",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (onAdd != null) {
                Row(
                    Modifier
                        .heightIn(min = RowSpec.minTouchTarget)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = if (dark) 0.22f else 0.12f))
                        .border(1.dp, accent.copy(alpha = if (dark) 0.42f else 0.28f), CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "记下当前位置", onClick = onAdd)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag(BookmarkAddButtonTag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Outlined.Add, null, tint = accent, modifier = Modifier.size(18.dp))
                    Text(
                        "记下当前位置",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                        color = accent,
                    )
                }
            }
        }
        if (visibleBookmarks.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = Space.page,
                        end = Space.page,
                        top = 24.dp,
                        bottom = if (pendingHere.isNotEmpty()) 96.dp else 24.dp,
                    ),
            ) {
                Text(
                    "还没有书签，点上方「记下当前位置」或长按书签按钮即可添加",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(visibleBookmarks, key = { it.id }) { bookmark ->
                        BookmarkRow(
                            bookmark = bookmark,
                            onJump = {
                                commitPending()
                                latestOnJump.value(bookmark)
                            },
                            onDelete = { requestDelete(bookmark) },
                            onRename = { renaming = bookmark },
                        )
                    }
                    if (pendingHere.isNotEmpty()) {
                        item(key = "undo-spacer") { Spacer(Modifier.height(92.dp)) }
                    }
                }
            }
        }
        Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(8.dp))
    }
    val shownTarget = tech.musxi.player.ui.components.rememberLastNonNull(renaming)
    if (shownTarget != null) {
        tech.musxi.player.ui.localaudio.LocalNameDialog(
            title = "书签名称",
            initial = shownTarget.name,
            confirmLabel = "保存",
            saving = saving,
            forceSolid = true,
            visible = renaming != null,
            onDismiss = { renaming = null },
            onConfirm = { name ->
                if (saving) return@LocalNameDialog
                val target = renaming ?: return@LocalNameDialog
                if (name == target.name) { renaming = null; return@LocalNameDialog }
                saving = true
                onRename(target, name) { ok -> saving = false; if (ok) renaming = null }
            },
        )
    }
}

@Composable
private fun BookmarkRow(
    bookmark: LocalAudioBookmark,
    onJump: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptic = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                onClick = onJump,
                onClickLabel = "跳转到 ${formatDuration(bookmark.positionMs)}",
                onLongClickLabel = "改名",
                hapticFeedbackEnabled = false,
                onLongClick = { haptic(Haptic.LONG_PRESS); onRename() },
            )
            .padding(start = Space.page, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Bookmark, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                bookmark.name,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurface,
                maxLines = listLines(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                formatDuration(bookmark.positionMs),
                style = MaterialTheme.typography.labelMedium.tabular,
                color = cs.onSurfaceVariant,
            )
        }
        TactileIconButton(
            onClick = onRename,
            contentDescription = "改名：${bookmark.name}",
            modifier = Modifier.expandedTouchSlot(RowSpec.action),
        ) {
            Icon(
                Icons.Outlined.DriveFileRenameOutline,
                null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        TactileIconButton(
            onClick = onDelete,
            contentDescription = "删除书签：${bookmark.name}",
            modifier = Modifier.expandedTouchSlot(RowSpec.action),
        ) {
            Icon(
                Icons.Outlined.DeleteOutline,
                null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun BookmarkUndoBar(
    message: String,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier
            .padding(horizontal = Space.page, vertical = 12.dp)
            .fillMaxWidth()
            .clip(BookmarkUndoBarShape)
            .background(cs.inverseSurface)
            .testTag(BookmarkUndoTag)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.inverseOnSurface,
            maxLines = listLines(),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .heightIn(min = RowSpec.minTouchTarget)
                .clip(BookmarkUndoActionShape)
                .clickable(role = Role.Button, onClick = onUndo)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { contentDescription = "撤销删除书签" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "撤销",
                style = MaterialTheme.typography.labelLarge,
                color = cs.inversePrimary,
            )
        }
    }
}
