package tech.musxi.player.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import tech.musxi.player.ui.theme.Motion

// Lift and tile share Motion.menu(), the spring of the card itself, so the item and the menu settle together.

/**
 * Marks the playlist or folder whose menu is open, so it is clear what the menu acts on: the item
 * lifts a little and a faint tile with a hairline rim appears behind it (values in [Motion.MenuTarget]).
 *
 * The tile is drawn [bleed] outside the item's bounds with [corner] rounding, so a grid cover gets
 * room around it instead of an outline on its own edge. Only the draw phase reads the animation.
 */
@Composable
fun Modifier.menuTarget(active: Boolean, corner: Dp, bleed: Dp = 0.dp, lift: Boolean = true): Modifier {
    val progress by animateFloatAsState(if (active) 1f else 0f, Motion.menu(), label = "menuTarget")
    val color = MaterialTheme.colorScheme.onSurface
    return this
        .then(if (lift) Modifier.liftLayer { progress } else Modifier)
        .drawBehind {
            // The spring overshoots a little on both ends; alpha must stay inside 0..1.
            val shown = progress.coerceIn(0f, 1f)
            if (shown == 0f) return@drawBehind
            val out = bleed.toPx()
            val stroke = Motion.MenuTarget.BorderWidth.toPx()
            val radius = corner.toPx()
            drawRoundRect(
                color.copy(alpha = Motion.MenuTarget.FillAlpha * shown),
                topLeft = Offset(-out, -out),
                size = Size(size.width + 2 * out, size.height + 2 * out),
                cornerRadius = CornerRadius(radius),
            )
            drawRoundRect(
                color.copy(alpha = Motion.MenuTarget.BorderAlpha * shown),
                topLeft = Offset(stroke / 2 - out, stroke / 2 - out),
                size = Size(size.width + 2 * out - stroke, size.height + 2 * out - stroke),
                cornerRadius = CornerRadius((radius - stroke / 2).coerceAtLeast(0f)),
                style = Stroke(stroke),
            )
        }
}

/**
 * The lift of [menuTarget] alone, for a parent that holds more than the marked item (a playlist
 * row and its drag handle), so everything in it grows together. Pair it with `lift = false` below.
 */
@Composable
fun Modifier.menuLift(active: Boolean): Modifier {
    val progress by animateFloatAsState(if (active) 1f else 0f, Motion.menu(), label = "menuLift")
    return liftLayer { progress }
}

private fun Modifier.liftLayer(progress: () -> Float): Modifier = graphicsLayer {
    val scale = 1f + (Motion.MenuTarget.Scale - 1f) * progress()
    scaleX = scale
    scaleY = scale
}
