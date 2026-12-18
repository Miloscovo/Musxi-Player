package tech.musxi.player.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DevicesOther
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale
import tech.musxi.player.ui.theme.nowPlayingAccent
import tech.musxi.player.ui.theme.tabular
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuChevron
import tech.musxi.player.ui.components.MenuDivider
import tech.musxi.player.ui.components.MenuHeader
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.components.MusxiSheet
import tech.musxi.player.ui.components.ProgressArc
import tech.musxi.player.ui.components.RowDivider
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.RowSwitch
import tech.musxi.player.ui.components.isLargeFont
import tech.musxi.playback.OutputType
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.rememberHaptics

/** One selectable row of the quality and output menus. */
data class MenuChoice(
    val id: String,
    val label: String,
    val selected: Boolean,
    val icon: ImageVector? = null,
)

/**
 * The quality menu's content. [message] is a status line shown as a disabled row (loading, failed,
 * nothing available); [loading] puts a small arc on it.
 */
data class QualityMenuUi(
    val choices: List<MenuChoice>,
    val message: String?,
    val loading: Boolean = false,
    val subtitle: String? = null,
)

data class OutputMenuUi(val choices: List<MenuChoice>, val message: String?)

/** What the overflow menu asks the shell to do. */
enum class MoreAction {
    SLEEP_OFF, SLEEP_15, SLEEP_30, SLEEP_45, SLEEP_60, SLEEP_90, SLEEP_END_OF_TRACK,
    SEARCH_ARTIST, SEARCH_ALBUM, COPY, SHARE, INFO,
}

/**
 * [sleepStatus] is the line under "定时停止" (time left, or what it waits for), null when no timer
 * runs. It is only needed while the menu is open; the dot on the button comes from the separate
 * `sleepTimerActive`. [sleepEndOfTrack] marks the "播完当前…后停止" row as the running choice, and
 * [sleepFinishTrack] is the user's choice for the minute timers: let the track end before pausing.
 */
data class MoreMenuUi(
    val artist: String,
    val album: String,
    val sleepStatus: String?,
    val sleepEndOfTrack: Boolean = false,
    val sleepFinishTrack: Boolean = false,
    /** "歌曲" online, "音频" for a local recording: what the end-of-track rows name. */
    val trackNoun: String = "歌曲",
    /**
     * A local recording is playing: its author and album mean nothing to a platform search, so the
     * two search rows are left out, and the rows that name the item say "名称" and "音频".
     */
    val local: Boolean = false,
)

/** Glyph for an output device, by what kind of route it is. */
internal fun OutputType.menuIcon(): ImageVector = when (this) {
    OutputType.SPEAKER -> Icons.Outlined.Speaker
    OutputType.WIRED, OutputType.USB -> Icons.Outlined.Headphones
    OutputType.BLUETOOTH -> Icons.Outlined.Bluetooth
    OutputType.REMOTE, OutputType.OTHER, OutputType.UNKNOWN -> Icons.Outlined.DevicesOther
}

/**
 * Keeps the last non-null value so a menu whose state has just become null can still draw its
 * content while the exit animation plays, instead of emptying out as it fades.
 */
private class Latest<T : Any> { var value: T? = null }

@Composable
private fun <T : Any> rememberLatest(value: T?): T? {
    val holder = remember { Latest<T>() }
    if (value != null) holder.value = value
    return holder.value
}

private val QuietArc: @Composable () -> Unit = { ProgressArc(size = 14.dp) }

@Composable
internal fun PlayModeMenu(
    expanded: Boolean,
    current: PlayMode,
    onDismiss: () -> Unit,
    onSelect: (PlayMode) -> Unit,
) {
    val haptic = rememberHaptics()
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = MenuAlign.START) {
        MenuHeader("播放顺序")
        PlayMode.entries.forEach { mode ->
            MenuItem(
                label = mode.label,
                onClick = {
                    // One tick for a real change of order; re-picking the current one is silent.
                    if (mode != current) haptic(Haptic.TICK)
                    onSelect(mode)
                },
                icon = mode.icon(),
                selected = mode == current,
            )
        }
    }
}

/**
 * The speeds of a local recording, in the quality menu's place. The row of the speed in use is
 * checked; picking it again only closes the menu. The pitch never changes, so 2× is still a voice.
 */
@Composable
internal fun SpeedMenu(
    expanded: Boolean,
    current: Float,
    onDismiss: () -> Unit,
    onSelect: (Float) -> Unit,
    subtitle: String? = null,
) {
    val haptic = rememberHaptics()
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = MenuAlign.END) {
        MenuHeader("播放速度", subtitle?.takeIf { it.isNotBlank() } ?: "只对这一条生效")
        LocalSpeeds.forEach { value ->
            MenuItem(
                label = if (value == 1f) "${speedLabel(value)}（正常）" else speedLabel(value),
                onClick = {
                    if (value != current) haptic(Haptic.TICK)
                    onSelect(value)
                },
                selected = value == current,
            )
        }
    }
}

@Composable
internal fun QualityMenu(
    menu: QualityMenuUi?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val shown = rememberLatest(menu)
    val haptic = rememberHaptics()
    AnchoredMenu(expanded = menu != null, onDismiss = onDismiss, align = MenuAlign.END) {
        MenuHeader("音质", shown?.subtitle)
        if (shown != null) {
            shown.choices.forEach { choice ->
                MenuItem(
                    label = choice.label,
                    onClick = {
                        if (!choice.selected) haptic(Haptic.TICK)
                        onSelect(choice.id)
                    },
                    icon = choice.icon,
                    selected = choice.selected,
                )
            }
            shown.message?.let { message ->
                MenuItem(
                    label = message,
                    onClick = {},
                    enabled = false,
                    trailing = if (shown.loading) QuietArc else null,
                )
            }
        }
    }
}

@Composable
internal fun OutputMenu(
    menu: OutputMenuUi?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onOpenSystemOutput: () -> Unit,
) {
    val shown = rememberLatest(menu)
    AnchoredMenu(expanded = menu != null, onDismiss = onDismiss, align = MenuAlign.START) {
        MenuHeader("音频输出")
        if (shown != null) {
            shown.choices.forEach { choice ->
                MenuItem(
                    label = choice.label,
                    onClick = { onSelect(choice.id) },
                    icon = choice.icon,
                    selected = choice.selected,
                )
            }
            shown.message?.let { message ->
                MenuItem(label = message, onClick = {}, enabled = false)
            }
        }
        MenuDivider()
        MenuItem(
            label = "系统媒体输出",
            onClick = onOpenSystemOutput,
            icon = Icons.AutoMirrored.Outlined.OpenInNew,
        )
    }
}

/** Which page of the overflow menu is showing. */
internal enum class MorePage { MAIN, SLEEP, LYRICS }

/**
 * The overflow menu under the top bar's / title row's "更多" button. [page] picks between its
 * inline pages; the caller owns it so that reopening the menu can always start on MAIN.
 */
@Composable
internal fun MoreMenu(
    menu: MoreMenuUi?,
    page: MorePage,
    onPage: (MorePage) -> Unit,
    onDismiss: () -> Unit,
    onAction: (MoreAction) -> Unit,
    onManagePlaylists: (() -> Unit)? = null,
    onMatchLyrics: (() -> Unit)? = null,
    /** Opens the lyric share card studio; null hides "分享歌词". */
    onShareLyrics: (() -> Unit)? = null,
    /** "换个音源": a manual search of the other platforms. Null hides the item. */
    onFindSources: (() -> Unit)? = null,
    /** Flips "到点后播完当前…" on the timer page. The menu stays open: it is a setting, not a choice. */
    onSleepFinishTrackChange: ((Boolean) -> Unit)? = null,
    lyricsOffsetDeltaMs: Long = 0L,
    onAdjustLyricsOffset: ((Long) -> Unit)? = null,
    onResetLyricsOffset: (() -> Unit)? = null,
) {
    val shown = rememberLatest(menu)
    val haptic = rememberHaptics()
    AnchoredMenu(
        expanded = menu != null,
        onDismiss = onDismiss,
        align = MenuAlign.END,
        preferAbove = false,
    ) {
        if (shown == null) return@AnchoredMenu
        when (page) {
            MorePage.SLEEP -> {
                MenuItem(
                    label = "返回",
                    onClick = { onPage(MorePage.MAIN) },
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                )
                MenuDivider()
                MenuItem(
                    label = "关闭定时",
                    onClick = { onAction(MoreAction.SLEEP_OFF) },
                    selected = shown.sleepStatus == null,
                )
                MenuItem(
                    label = "播完当前${shown.trackNoun}后停止",
                    onClick = { onAction(MoreAction.SLEEP_END_OF_TRACK) },
                    selected = shown.sleepEndOfTrack,
                )
                MenuDivider()
                // A setting for the minute rows below it, so it sits above them and keeps the menu open.
                if (onSleepFinishTrackChange != null) {
                    MenuItem(
                        label = "到点后播完当前${shown.trackNoun}",
                        onClick = { onSleepFinishTrackChange(!shown.sleepFinishTrack) },
                        trailing = { RowSwitch(shown.sleepFinishTrack) },
                    )
                }
                listOf(
                    15 to MoreAction.SLEEP_15,
                    30 to MoreAction.SLEEP_30,
                    45 to MoreAction.SLEEP_45,
                    60 to MoreAction.SLEEP_60,
                    90 to MoreAction.SLEEP_90,
                ).forEach { (minutes, action) ->
                    MenuItem(label = "$minutes 分钟", onClick = { onAction(action) })
                }
            }
            MorePage.LYRICS -> {
                MenuItem(
                    label = "返回",
                    onClick = { onPage(MorePage.MAIN) },
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                )
                if (onAdjustLyricsOffset != null) {
                    MenuDivider()
                    val secs = lyricsOffsetDeltaMs / 1000.0
                    val offsetText = if (lyricsOffsetDeltaMs == 0L) "0.0s" else String.format(Locale.US, "%+.1fs", secs)
                    MenuHeader("时间轴微调", if (lyricsOffsetDeltaMs == 0L) "与当前歌曲同步" else "点按中间数值可归零")
                    val cs = MaterialTheme.colorScheme
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OffsetStepChip(
                            label = "-0.5s",
                            description = "歌词提前 0.5 秒",
                            onClick = {
                                haptic(Haptic.TICK)
                                onAdjustLyricsOffset(-500L)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        OffsetStepChip(
                            label = offsetText,
                            description = if (lyricsOffsetDeltaMs == 0L) "当前无偏移" else "重置歌词偏移 $offsetText",
                            highlighted = lyricsOffsetDeltaMs != 0L,
                            enabled = lyricsOffsetDeltaMs != 0L,
                            onClick = {
                                haptic(Haptic.TICK)
                                onResetLyricsOffset?.invoke()
                            },
                            modifier = Modifier.weight(1f),
                        )
                        OffsetStepChip(
                            label = "+0.5s",
                            description = "歌词延后 0.5 秒",
                            onClick = {
                                haptic(Haptic.TICK)
                                onAdjustLyricsOffset(500L)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (onMatchLyrics != null || onShareLyrics != null) {
                    MenuDivider()
                }
                if (onMatchLyrics != null) {
                    MenuItem(
                        label = "匹配歌词",
                        onClick = {
                            onDismiss()
                            onMatchLyrics()
                        },
                        icon = Icons.Outlined.Lyrics,
                    )
                }
                if (onShareLyrics != null) {
                    MenuItem(
                        label = "分享歌词",
                        onClick = {
                            onDismiss()
                            onShareLyrics()
                        },
                        icon = Icons.Outlined.FormatQuote,
                    )
                }
            }
            MorePage.MAIN -> {
                // Keep "定时停止" first and "歌曲信息" last; online mode groups lyrics actions
                // into one inline "歌词" subpage so the main menu stays concise (<= 5 items).
                MenuItem(
                    label = "定时停止",
                    onClick = { onPage(MorePage.SLEEP) },
                    icon = Icons.Outlined.Timer,
                    supporting = shown.sleepStatus,
                    trailing = { MenuChevron() },
                )
                MenuDivider()
                if (onManagePlaylists != null) {
                    MenuItem(
                        label = "加入歌单",
                        onClick = {
                            onDismiss()
                            onManagePlaylists()
                        },
                        icon = Icons.AutoMirrored.Outlined.PlaylistAdd,
                    )
                }
                if (onFindSources != null) {
                    MenuItem(
                        label = "切换音源",
                        onClick = {
                            onDismiss()
                            onFindSources()
                        },
                        icon = Icons.Outlined.SwapHoriz,
                    )
                }
                if (!shown.local && (onMatchLyrics != null || onShareLyrics != null || onAdjustLyricsOffset != null)) {
                    val offsetSupporting = if (lyricsOffsetDeltaMs != 0L) {
                        String.format(Locale.US, "偏移 %+.1fs", lyricsOffsetDeltaMs / 1000.0)
                    } else null
                    MenuItem(
                        label = "歌词",
                        onClick = { onPage(MorePage.LYRICS) },
                        icon = Icons.Outlined.Lyrics,
                        supporting = offsetSupporting,
                        trailing = { MenuChevron() },
                    )
                } else {
                    if (onMatchLyrics != null) {
                        MenuItem(
                            label = "匹配歌词",
                            onClick = {
                                onDismiss()
                                onMatchLyrics()
                            },
                            icon = Icons.Outlined.Lyrics,
                        )
                    }
                    if (onShareLyrics != null) {
                        MenuItem(
                            label = "分享歌词",
                            onClick = {
                                onDismiss()
                                onShareLyrics()
                            },
                            icon = Icons.Outlined.FormatQuote,
                        )
                    }
                }
                if (shown.local) {
                    MenuItem(
                        "复制名称",
                        onClick = { onAction(MoreAction.COPY) },
                        icon = Icons.Outlined.ContentCopy,
                    )
                }
                MenuItem(
                    if (shown.local) "分享" else "分享歌曲",
                    onClick = { onAction(MoreAction.SHARE) },
                    icon = Icons.Outlined.Share,
                )
                MenuItem(
                    if (shown.local) "音频信息" else "歌曲信息",
                    onClick = { onAction(MoreAction.INFO) },
                    icon = Icons.Outlined.Info,
                )
            }
        }
    }
}

@Composable
private fun OffsetStepChip(
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.isDarkSurface()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .semantics { contentDescription = description }
            .background(
                when {
                    highlighted -> cs.primary.copy(alpha = if (dark) 0.18f else 0.12f)
                    else -> cs.onSurface.copy(alpha = if (dark) 0.08f else 0.05f)
                },
            )
            .border(
                1.dp,
                when {
                    highlighted -> cs.primary.copy(alpha = 0.45f)
                    else -> cs.onSurface.copy(alpha = if (dark) 0.14f else 0.10f)
                },
                CircleShape,
            )
            .graphicsLayer { alpha = if (pressed && enabled) 0.55f else 1f }
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabular.copy(
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (highlighted) cs.primary else cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

private data class SongInfoSnapshot(
    val title: String,
    val rows: List<Pair<String, String>>,
    val heading: String,
    val format: AudioFormatRows,
    val activeOutputDevice: String?,
    val outputInferred: Boolean,
    val coverUrl: String?,
    val coverSeed: String,
)

/**
 * The "歌曲信息" / "音频信息" sheet over the player (spec section 9). Information browsing belongs
 * in [MusxiSheet] rather than a centered confirmation dialog, so it samples the player as regular
 * glass, pulls down to close, and gives long metadata lines room to breathe.
 */
@Composable
internal fun SongInfoSheet(
    visible: Boolean,
    title: String,
    rows: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    heading: String = "歌曲信息",
    /** The "音频格式" group under the metadata; empty leaves the group out. */
    format: AudioFormatRows = AudioFormatRows(emptyList()),
    /** Currently selected system output route (e.g. Bluetooth / Speaker), appended to the signal path. */
    activeOutputDevice: String? = null,
    outputInferred: Boolean = false,
    coverUrl: String? = null,
    coverSeed: String = title,
    savingCover: Boolean = false,
    onSaveCover: (() -> Unit)? = null,
    onCopyRow: ((label: String, value: String) -> Unit)? = null,
) {
    val shown = tech.musxi.player.ui.components.rememberLastNonNull(
        if (visible) {
            SongInfoSnapshot(
                title, rows, heading, format, activeOutputDevice, outputInferred,
                coverUrl, coverSeed,
            )
        } else null,
    )
    MusxiSheet(visible = visible, onDismiss = onDismiss) {
        val snapshot = shown ?: return@MusxiSheet
        val cs = MaterialTheme.colorScheme
        val dark = cs.background.isDarkSurface()
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.page)
                .padding(top = 4.dp, bottom = Space.sibling),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!snapshot.coverUrl.isNullOrBlank()) {
                Cover(
                    seed = snapshot.coverSeed,
                    modifier = Modifier.size(56.dp),
                    shape = MaterialTheme.shapes.medium,
                    url = snapshot.coverUrl,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    snapshot.title.ifBlank { snapshot.heading },
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (snapshot.title.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        snapshot.heading,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (onSaveCover != null && !snapshot.coverUrl.isNullOrBlank()) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(cs.onSurface.copy(alpha = if (dark) 0.12f else 0.07f))
                        .clickable(enabled = !savingCover, role = Role.Button, onClick = onSaveCover)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (savingCover) "保存中…" else "保存原图",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurface,
                    )
                }
            }
        }
        val largeFont = isLargeFont()
        val labelWidth = 68.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page),
        ) {
            if (snapshot.rows.isNotEmpty()) {
                InfoGroup(snapshot.rows, largeFont, labelWidth, dark, onCopyRow)
            }
            // The format facts are their own signal-path group: they describe the observed audio
            // chain boundary without inventing physical DAC claims.
            val pathNodes = buildList {
                addAll(snapshot.format.rows)
                snapshot.activeOutputDevice?.takeIf { it.isNotBlank() }?.let {
                    add((if (snapshot.outputInferred) "可能的输出设备" else "输出路由") to it)
                }
            }
            if (pathNodes.isNotEmpty()) {
                Text(
                    "音频信号链路",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = Space.section, bottom = RowSpec.headingGap),
                )
                SignalPathGroup(nodes = pathNodes, dark = dark)
                Text(
                    AudioFormatNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(top = RowSpec.headingGap, start = Space.inner, end = Space.inner),
                )
            }
            Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(Space.inner))
        }
    }
}

/** Vertical timeline card connecting each observed stage of the audio signal path. */
@Composable
private fun SignalPathGroup(
    nodes: List<Pair<String, String>>,
    dark: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val accent = nowPlayingAccent()
    val railColor = cs.onSurface.copy(alpha = if (dark) 0.16f else 0.12f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(cs.onSurface.copy(alpha = if (dark) 0.07f else 0.045f))
            .padding(horizontal = Space.inner, vertical = Space.sibling),
    ) {
        nodes.forEachIndexed { index, (stage, detail) ->
            val first = index == 0
            val last = index == nodes.lastIndex
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    Modifier.width(14.dp).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier
                            .width(1.5.dp)
                            .height(8.dp)
                            .background(if (first) Color.Transparent else railColor),
                    )
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (first || last) accent else cs.onSurfaceVariant.copy(alpha = 0.65f)),
                    )
                    Box(
                        Modifier
                            .width(1.5.dp)
                            .weight(1f)
                            .background(if (last) Color.Transparent else railColor),
                    )
                }
                Column(
                    Modifier
                        .weight(1f)
                        .padding(bottom = if (last) 2.dp else 12.dp),
                ) {
                    Text(
                        stage,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = cs.onSurface,
                    )
                }
            }
        }
    }
}

/** One card of label / value rows; at large font sizes the value goes under its label. */
@Composable
private fun InfoGroup(
    rows: List<Pair<String, String>>,
    largeFont: Boolean,
    labelWidth: androidx.compose.ui.unit.Dp,
    dark: Boolean,
    onCopyRow: ((label: String, value: String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(cs.onSurface.copy(alpha = if (dark) 0.07f else 0.045f)),
    ) {
        rows.forEachIndexed { index, (label, value) ->
            if (index > 0) {
                RowDivider(start = Space.inner)
            }
            val clickMod = if (onCopyRow != null) {
                Modifier.clickable(
                    role = Role.Button,
                    onClickLabel = "复制$label",
                    onClick = { onCopyRow(label, value) },
                )
            } else {
                Modifier
            }
            if (largeFont) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(clickMod)
                        .padding(horizontal = Space.inner, vertical = Space.sibling),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(label, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface)
                }
            } else {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .then(clickMod)
                        .padding(horizontal = Space.inner, vertical = Space.sibling),
                    horizontalArrangement = Arrangement.spacedBy(RowSpec.leadGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.width(labelWidth),
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (onCopyRow != null) {
                        androidx.compose.material3.Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}
