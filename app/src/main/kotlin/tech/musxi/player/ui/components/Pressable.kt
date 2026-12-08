package tech.musxi.player.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.rememberReducedMotion

/**
 * The app's one press treatment for list rows.
 *
 * Material's default `clickable` paints a square-cornered ripple across the whole row, edge to edge.
 * Next to rounded cards and a pill tab bar that square read as unfinished. Here the press is a
 * rounded tile that reaches [bleed] past the row's own edges, so the content keeps its page margin
 * while the highlight sits just outside it, the way the reference apps do it.
 *
 * Compose padding cannot be negative, so the bleed is a layout step: the row is measured [bleed]
 * wider on each side and placed back by the same amount. Its footprint in the parent is unchanged;
 * only the clipped, pressable area grows.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.pressableRow(
    onClick: () -> Unit,
    enabled: Boolean = true,
    role: Role = Role.Button,
    bleed: Dp = 8.dp,
    corner: Dp = RowSpec.pressCorner,
    /** Long press, for a row that opens its menu that way. The caller plays the haptic. */
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    /** Drawn over the widened area, under the press tile: the row's [menuTarget] mark. */
    decoration: Modifier = Modifier,
): Modifier = this
    .layout { measurable, constraints ->
        val extra = bleed.roundToPx()
        val wide = if (constraints.hasBoundedWidth) {
            constraints.copy(
                minWidth = constraints.minWidth + extra * 2,
                maxWidth = constraints.maxWidth + extra * 2,
            )
        } else constraints
        val placeable = measurable.measure(wide)
        val width = (placeable.width - extra * 2).coerceAtLeast(0)
        layout(width, placeable.height) { placeable.place(-extra, 0) }
    }
    .then(decoration)
    .clip(ContinuousRoundedShape(corner))
    .then(
        if (onLongClick == null) Modifier.clickable(enabled = enabled, role = role, onClick = onClick)
        else Modifier.combinedClickable(
            enabled = enabled, role = role,
            // The long press plays Haptic.LONG_PRESS itself; the default buzz would double it.
            hapticFeedbackEnabled = false,
            onClick = onClick, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick,
        ),
    )
    .padding(horizontal = bleed)

/**
 * "Load more" for every paged list: a centred tonal pill rather than a full-width line of blue text.
 *
 * The text link pressed as a full-width square and sat left-aligned on some pages and centred on
 * others. One component fixes both. While [loading], the pill keeps its place and shows a small
 * ring with "正在读取…", so the list does not jump when the next page arrives.
 */
/**
 * Expands a compact square control's interactive hit target to at least [touchSize] while still
 * reporting [visualSize] to the parent layout so list row heights stay unchanged.
 */
fun Modifier.expandedTouchSlot(
    visualSize: Dp,
    touchSize: Dp = RowSpec.minTouchTarget,
): Modifier = layout { measurable, _ ->
    val visualPx = visualSize.roundToPx()
    val touchPx = maxOf(visualPx, touchSize.roundToPx())
    val placeable = measurable.measure(Constraints.fixed(touchPx, touchPx))
    layout(visualPx, visualPx) {
        val offset = (visualPx - touchPx) / 2
        placeable.placeRelative(offset, offset)
    }
}

/**
 * Expands a compact pill or chip's interactive touch height to at least [touchHeight] while
 * reporting [visualHeight] to parent layout spacing.
 */
fun Modifier.expandedTouchHeight(
    visualHeight: Dp,
    touchHeight: Dp = RowSpec.minTouchTarget,
): Modifier = layout { measurable, constraints ->
    val visualPx = visualHeight.roundToPx()
    val touchPx = maxOf(visualPx, touchHeight.roundToPx())
    val placeable = measurable.measure(
        constraints.copy(
            minHeight = maxOf(constraints.minHeight, touchPx),
            maxHeight = maxOf(constraints.maxHeight, touchPx),
        ),
    )
    layout(placeable.width, visualPx) {
        placeable.placeRelative(0, (visualPx - touchPx) / 2)
    }
}

/**
 * Tactile icon button without circular Material ripple: scales down cleanly via [Motion.Heart.press]
 * and dims via [Motion.Press] while held, preserving exact hit bounds set on [modifier].
 */
@Composable
fun TactileIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pressedScale: Float = Motion.Scale.IconPress,
    pressedAlpha: Float = 0.65f,
    content: @Composable () -> Unit,
) {
    val reduced = rememberReducedMotion()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reduced) pressedScale else 1f,
        animationSpec = Motion.Heart.press(),
        label = "tactileScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (pressed && enabled) pressedAlpha else 1f,
        animationSpec = if (pressed && enabled) Motion.Press.enter() else Motion.Press.exit(),
        label = "tactileAlpha",
    )
    Box(
        modifier
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            },
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

@Composable
fun LoadMorePill(
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().padding(vertical = RowSpec.loadMoreOuterVertical),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(min = RowSpec.minTouchTarget)
                .clip(CircleShape)
                .clickable(enabled = !loading, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .heightIn(min = RowSpec.pillHeight)
                    .clip(CircleShape)
                    .background(cs.surfaceContainerHigh)
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (loading) {
                    ProgressArc(color = cs.onSurfaceVariant, size = 14.dp, strokeWidth = 1.6.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    if (loading) "正在读取…" else "加载更多",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (loading) cs.onSurfaceVariant else cs.onSurface,
                )
            }
        }
    }
}
