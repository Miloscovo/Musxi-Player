package tech.musxi.player.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.musxi.core.account.Platform
import tech.musxi.player.ui.components.Cover
import tech.musxi.player.ui.components.LocalCoverStyle
import tech.musxi.player.ui.components.ProgressArc
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.TactileIconButton
import tech.musxi.player.ui.components.expandedTouchSlot
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.displayName
import tech.musxi.player.ui.theme.isDarkSurface
import tech.musxi.player.ui.theme.nowPlayingAccent
import tech.musxi.player.ui.theme.rememberReducedMotion

/**
 * Heights of the mini row's two text lines (sp, so they grow with the font size). Each Text is
 * centred in a box of exactly this height, so the pair reads as one tight block whatever the
 * font's own line metrics are. `lineHeight` cannot do this: a single line ignores it.
 */
private val MiniTitleBox = 17.sp
private val MiniSubtitleBox = 14.sp

/** CJK ink sits low in its line box; measured on the sheet, this lifts the block back to the cover's centre. */
private val MiniTextLift = 1.dp

/** The pill tag is no longer needed; kept internal test helper tag only if unused. */
private val RingStrokeWidth = 2.5.dp

/**
 * Everything the bar shows. `subtitle` is one line with a strict priority order, because the bar
 * is short and a second line would push the whole chrome around.
 */
data class MiniPlayerUi(
    val visible: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val playing: Boolean = false,
    val buffering: Boolean = false,
    /**
     * 0..1, already clamped; drives whichever progress style the bar uses. The live shell builds
     * this model from a state with the position taken out and hands the moving value to
     * [MiniPlayer] as a provider instead; the design sheets set it here.
     */
    val progress: Float = 0f,
    val coverUrl: String? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** Set only when the queue platform and the streaming platform differ, i.e. after a source swap. */
    val sourcePlatform: Platform? = null,
    val localCover: LocalCoverStyle? = null,
)

/**
 * Collapses the playback state into the bar.
 *
 * The subtitle answers "why is nothing happening" before it answers "who is this": an interruption
 * or a failure is the reason the play button does not look pressed. The artist name is the
 * fallback, and a cross-platform swap appends which platform is actually streaming.
 */
fun miniPlayerUi(
    state: tech.musxi.playback.PlaybackState,
    localFolderName: String? = null,
): MiniPlayerUi {
    val hasTrack = state.mediaId != null || state.title.isNotBlank()
    val progress = progressFraction(state.positionMs, state.durationMs)
    val local = isLocalPlayback(state)
    val localCover = if (local) {
        localCoverStyleOf(
            item = state.localAudio,
            title = state.title,
            folderName = localFolderName,
            trackNumber = (state.queueIndex + 1).takeIf { state.queueSize > 0 },
            trackTotal = state.queueSize.takeIf { it > 0 },
        )
    } else null
    return MiniPlayerUi(
        visible = hasTrack,
        title = state.title,
        subtitle = subtitleOf(state),
        playing = state.playing && !state.buffering,
        buffering = state.buffering,
        progress = progress,
        coverUrl = state.coverUrl,
        hasPrevious = state.hasPrevious,
        hasNext = state.hasNext,
        sourcePlatform = swappedSourceOf(state),
        localCover = localCover,
    )
}

/**
 * One line, and the reason beats the name.
 *
 * The title line above already says which song this is, so when something is wrong the subtitle
 * spends its whole width on the reason. Prefixing the artist (the first version did) pushed the
 * reason past the ellipsis — "周杰伦 · 被其他音频暂…" explained nothing. The artist only appears
 * when there is nothing to explain.
 */
internal fun subtitleOf(state: tech.musxi.playback.PlaybackState): String {
    val local = isLocalPlayback(state)
    // A recording without an author is not an unknown singer's song.
    val artist = state.artist.ifBlank { if (local) "本地音频" else "未知歌手" }
    val reason = when {
        state.suppression == tech.musxi.playback.PlaybackSuppression.AUDIO_FOCUS -> "被其他音频暂时打断"
        state.suppression == tech.musxi.playback.PlaybackSuppression.OUTPUT -> "没有可用的音频输出"
        state.suppression == tech.musxi.playback.PlaybackSuppression.OTHER -> "播放暂时被暂停"
        state.buffering -> "缓冲中"
        // Names the reason when the service reported one; "check the network" was wrong for most.
        // A local file says what is wrong with the file, never a platform or account reason.
        state.failure != null || state.error != null ->
            if (local) localAudioErrorText(state.localError, state.localRecovery) else playbackFailedText(state.failureReason?.reason)
        state.ended -> "已播完"
        else -> null
    }
    if (reason != null) return reason
    val source = swappedSourceOf(state)
    return if (source == null) artist else "$artist · ${source.displayName}音源"
}

/**
 * Only after a cross-platform swap are there two platforms to name; before that the note would
 * just repeat what the library already said. The track rows use the same "X 歌单 · Y 音源" wording.
 */
internal fun swappedSourceOf(state: tech.musxi.playback.PlaybackState): Platform? {
    val queue = state.queuePlatform ?: return null
    val source = state.sourcePlatform ?: return null
    return source.takeIf { it != queue }
}

/**
 * Target height of the mini player row, growing smoothly with system font scaling so large-font text
 * keeps top/bottom breathing room instead of clipping against the card.
 */
@Composable
internal fun miniRowHeight(): Dp {
    val text = with(LocalDensity.current) { MiniTitleBox.toDp() + MiniSubtitleBox.toDp() }
    val content = maxOf(MiniCoverSize, text)
    return maxOf(MiniRowHeight, content + 16.dp)
}

/**
 * Mini player. Sits above the tab bar and is the only playback feedback on the library, search and
 * account tabs, which is why it carries progress and can be tapped to open the player.
 */
@Composable
fun MiniPlayer(
    ui: MiniPlayerUi,
    onExpand: () -> Unit,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    shape: Shape = MaterialTheme.shapes.large,
    /**
     * Tonal, not solid accent. With a ring around the button, a solid accent fill put two accent
     * marks in the same spot and out-shouted the cover; the accent belongs to the ring alone.
     */
    tonalButton: Boolean = true,
    /** True when a dock already provides the container: no clip, no background, no radius. */
    embedded: Boolean = false,
    /**
     * Leaves the cover's place empty. The continuous player draws one cover for the mini row and the
     * full page, so it must not be drawn twice (see PlayerSurface).
     */
    hideCover: Boolean = false,
    /**
     * The live position as a 0..1 fraction, read only where the progress is drawn: a playback tick
     * then redraws the ring and recomposes nothing (spec section 12). Null uses [MiniPlayerUi.progress].
     */
    liveProgress: (() -> Float)? = null,
    /**
     * Test hook: runs after every composition of this row's own body (not of the progress leaf), so
     * a test can prove a playback tick leaves the row alone. Production passes null.
     */
    onRowRecompose: (() -> Unit)? = null,
    /** The folded dock's row: no previous and next, so the title keeps its room beside the tab. */
    compact: Boolean = false,
) {
    if (!ui.visible) return
    if (onRowRecompose != null) SideEffect(onRowRecompose)
    val progress: () -> Float = liveProgress ?: { ui.progress }
    val cs = MaterialTheme.colorScheme
    val minRowHeight = miniRowHeight()
    Box(
        Modifier.fillMaxWidth().heightIn(min = minRowHeight)
            .then(
                if (embedded) Modifier
                else Modifier.clip(shape).background(if (cs.background.isDarkSurface()) cs.surfaceContainerHigh else Color.White),
            )
            .clickable(onClickLabel = "展开播放页", onClick = onExpand),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = minRowHeight).padding(
                start = MiniCoverStart,
                end = 8.dp,
                top = 8.dp,
                bottom = 8.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 48dp in a 64dp card: the cover is the protagonist, so it gets the room, and the play
            // control gives some of its own up.
            if (hideCover) {
                Spacer(Modifier.size(MiniCoverSize))
            } else {
                Cover(
                    seed = ui.title,
                    modifier = Modifier.size(MiniCoverSize),
                    shape = MaterialTheme.shapes.medium,
                    url = ui.coverUrl,
                    localCover = ui.localCover,
                )
            }
            Spacer(Modifier.width(12.dp))
            // Title and artist are one block, centred on the cover's height: the distance from the
            // title's top to the cover's top edge equals the one from the artist's bottom to the
            // cover's bottom edge (MiniPlayerAlignmentTest measures the ink). The lines are packed
            // with no spacer between them; the theme's 20sp/16sp line boxes left a 7dp gap of ink.
            Column(
                Modifier.weight(1f).heightIn(min = MiniCoverSize).offset(y = -MiniTextLift),
                verticalArrangement = Arrangement.Center,
            ) {
                val titleBox = with(LocalDensity.current) { MiniTitleBox.toDp() }
                val subtitleBox = with(LocalDensity.current) { MiniSubtitleBox.toDp() }
                Text(
                    ui.title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(titleBox).wrapContentHeight(Alignment.CenterVertically, unbounded = true),
                )
                Text(
                    ui.subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.height(subtitleBox).wrapContentHeight(Alignment.CenterVertically, unbounded = true),
                )
            }
            Spacer(Modifier.width(4.dp))
            MiniControls(ui, progress, tonalButton, onPlayPause, onPrevious, onNext, compact)
        }
    }
}

@Composable
private fun MiniControls(
    ui: MiniPlayerUi,
    progress: () -> Float,
    tonalButton: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    // With a ring around it, a solid accent button would put two accent marks in the same spot and
    // out-shout the cover. The tonal variant leaves the accent to the ring alone.
    val buttonColor = if (tonalButton) cs.primaryContainer else cs.primary
    val iconColor = if (tonalButton) cs.onPrimaryContainer else cs.onPrimary
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!compact) TactileIconButton(
            onClick = onPrevious,
            contentDescription = "上一首",
            enabled = ui.hasPrevious,
            modifier = Modifier.expandedTouchSlot(RowSpec.miniSideButton),
        ) {
            Icon(
                Icons.Outlined.SkipPrevious, null,
                tint = if (ui.hasPrevious) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier.size(RowSpec.actionGlyph),
            )
        }
        val playLabel = if (ui.playing) "暂停" else "播放"
        val playState = if (ui.playing) "正在播放" else "已暂停"
        val reduced = rememberReducedMotion()
        val playSource = remember { MutableInteractionSource() }
        val playPressed by playSource.collectIsPressedAsState()
        val playScale by animateFloatAsState(
            targetValue = if (playPressed && !reduced) Motion.Scale.MiniPlayPress else 1f,
            animationSpec = Motion.Heart.press(),
            label = "miniPlayScale",
        )
        Box(
            Modifier.expandedTouchSlot(RowSpec.action)
                .clip(CircleShape)
                .clickable(
                    interactionSource = playSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onPlayPause,
                )
                .semantics {
                    contentDescription = playLabel
                    stateDescription = playState
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(RowSpec.action).graphicsLayer { scaleX = playScale; scaleY = playScale },
                contentAlignment = Alignment.Center,
            ) {
                RingProgress(progress)
                Box(
                    Modifier.size(RowSpec.pillHeight).clip(CircleShape).background(buttonColor),
                    contentAlignment = Alignment.Center,
                ) {
                    // A static arc, never a spinner: an indeterminate indicator never idles and hangs
                    // the screenshot tests (see ProgressArc's doc).
                    if (ui.buffering) {
                        ProgressArc(modifier = Modifier.size(15.dp), color = iconColor)
                    } else {
                        Icon(
                            if (ui.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            null, tint = iconColor, modifier = Modifier.size(RowSpec.actionGlyph),
                        )
                    }
                }
            }
        }
        if (!compact) TactileIconButton(
            onClick = onNext,
            contentDescription = "下一首",
            enabled = ui.hasNext,
            modifier = Modifier.expandedTouchSlot(RowSpec.miniSideButton),
        ) {
            Icon(
                Icons.Outlined.SkipNext, null,
                tint = if (ui.hasNext) cs.onSurfaceVariant else cs.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier.size(RowSpec.actionGlyph),
            )
        }
    }
}

/**
 * Progress as a ring around the play button: 2.5dp, starting at twelve o'clock, drawn in the gap
 * between the 36dp button and its 40dp slot. It costs no extra height and cannot be mistaken for a
 * divider — which is what the linear rule was being read as.
 *
 * The unplayed track sits at 20% onSurface. At 10% it measured 1.2:1 against the card, so the ring
 * looked like a stray arc with no track at all.
 */
@Composable
private fun RingProgress(progress: () -> Float) {
    val cs = MaterialTheme.colorScheme
    // Hoisted: a @Composable call is not allowed inside the draw scope below.
    val accent = nowPlayingAccent()
    Canvas(Modifier.size(40.dp)) {
        // Read here, in draw: a new position redraws the ring without recomposing anything.
        val fraction = progress().coerceIn(0f, 1f)
        val stroke = 2.5.dp.toPx()
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(
            color = cs.onSurface.copy(alpha = 0.20f),
            startAngle = -90f, sweepAngle = 360f, useCenter = false,
            topLeft = Offset(inset, inset), size = arcSize,
            style = Stroke(width = stroke),
        )
        if (fraction > 0f) {
            drawArc(
                color = accent,
                startAngle = -90f, sweepAngle = 360f * fraction, useCenter = false,
                topLeft = Offset(inset, inset), size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}
