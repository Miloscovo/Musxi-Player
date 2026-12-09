package tech.musxi.player.ui.components

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import tech.musxi.player.ui.theme.rememberReducedMotion

/** Full shimmer cycle: 800ms sweep + 250ms quiet rest pause (1050ms total). */
internal const val ShimmerCycleMillis = 1_050L
internal const val ShimmerSweepMillis = 800L

/**
 * Pure shimmer phase calculation for [elapsedMs]: returns `0f..1f` during the sweep and `-1f`
 * during the 250ms rest pause at the end of each 1050ms cycle.
 */
internal fun shimmerFractionForElapsed(elapsedMs: Long): Float {
    val pos = elapsedMs.coerceAtLeast(0L) % ShimmerCycleMillis
    return if (pos >= ShimmerSweepMillis) -1f else pos.toFloat() / ShimmerSweepMillis.toFloat()
}

/**
 * Shared clock owned by [ShimmerHost]. Advances only while at least one [ShimmerBox] is mounted,
 * [LocalLiveIndicators] is true, and reduced motion is off.
 */
@Stable
internal class ShimmerClock {
    var activeCount by mutableIntStateOf(0)
        internal set
    val phase = mutableFloatStateOf(-1f)
}

internal val LocalShimmerClock = staticCompositionLocalOf<ShimmerClock?> { null }

/** Scoped to a covered page subtree; the player above it can still animate. */
internal val LocalShimmerPaused = compositionLocalOf { false }

/**
 * Provides one shared shimmer timeline for all skeleton placeholders below it. Stops automatically
 * when no skeleton is visible, when reduced motion is enabled, or in tests/design sheets where
 * [LocalLiveIndicators] is false.
 */
@Composable
fun ShimmerHost(content: @Composable () -> Unit) {
    val clock = remember { ShimmerClock() }
    val live = LocalLiveIndicators.current
    val reduced = rememberReducedMotion()
    val running = live && !reduced && clock.activeCount > 0
    LaunchedEffect(clock, running) {
        if (!running) {
            clock.phase.floatValue = -1f
            return@LaunchedEffect
        }
        val start = withInfiniteAnimationFrameMillis { it }
        while (true) {
            withInfiniteAnimationFrameMillis { now ->
                clock.phase.floatValue = shimmerFractionForElapsed(now - start)
            }
        }
    }
    CompositionLocalProvider(LocalShimmerClock provides clock, content = content)
}

/**
 * Quiet skeleton placeholder box. Reads the shared [ShimmerClock] inside `drawBehind` so shimmer
 * ticks never trigger recomposition; renders flat [baseColor] when paused, in reduced motion, or
 * during screenshot tests.
 */
@Composable
fun ShimmerBox(
    modifier: Modifier = Modifier,
    baseColor: Color,
    shape: Shape = CircleShape,
    animated: Boolean = true,
) {
    val clock = LocalShimmerClock.current
    val animate = animated && !LocalShimmerPaused.current
    if (animate && clock != null) {
        DisposableEffect(clock) {
            clock.activeCount++
            onDispose { clock.activeCount = (clock.activeCount - 1).coerceAtLeast(0) }
        }
    }
    val sheenColor = baseColor.copy(alpha = (baseColor.alpha * 2.2f).coerceAtMost(0.22f))
    Box(
        modifier
            .clip(shape)
            .drawBehind {
                drawRect(baseColor)
                if (!animate || clock == null) return@drawBehind
                val progress = clock.phase.floatValue
                if (progress !in 0f..1f || size.width <= 0f) return@drawBehind
                val band = (size.width * 0.55f).coerceAtLeast(size.height * 1.2f)
                val startX = -band + (size.width + band * 2f) * progress
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, sheenColor, Color.Transparent),
                        start = Offset(startX, 0f),
                        end = Offset(startX + band, size.height * 0.35f),
                    ),
                )
            },
    )
}
