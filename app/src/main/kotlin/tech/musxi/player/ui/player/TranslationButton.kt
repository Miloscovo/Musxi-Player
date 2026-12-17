package tech.musxi.player.ui.player

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.rememberHaptics

private const val TranslationTapWindowMs = 1_000L

/**
 * The PC player's compact character badge, adapted to a 48dp Android touch target.
 *
 * Shares the physical spring language of [FavoriteButton] (no circular ripple: press compression,
 * spring pop + expanding rounded-rectangle halo on enable, gentle dip on disable, and sideways
 * shake on warning) while keeping its quiet rounded-square identity.
 */
@Composable
internal fun TranslationChipButton(
    translation: TranslationUi,
    onToggle: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    onActiveColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
    if (translation.chip == TranslationChip.HIDDEN) return
    val cs = MaterialTheme.colorScheme
    val haptic = rememberHaptics()
    val warning = translation.chip == TranslationChip.WARNING
    val retryOnly = warning && !translation.hasText
    val inert = translation.chip == TranslationChip.NONE
    val checked = translation.chip == TranslationChip.ON || (warning && translation.hasText)
    val enabled = !inert && (!retryOnly || translation.canRefresh)
    val description = when {
        inert -> "暂无可用译文"
        retryOnly -> "译文获取失败"
        warning -> "翻译已开启，译文更新失败"
        checked -> "翻译已开启"
        else -> "翻译已关闭"
    }
    val clickLabel = when {
        retryOnly -> "重试译文"
        checked -> "关闭翻译"
        else -> "打开翻译"
    }

    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && enabled) Motion.Scale.HeartPress else 1f,
        animationSpec = Motion.Heart.press(),
        label = "transPress",
    )
    val fillAlpha by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = Motion.enter(),
        label = "transFill",
    )
    val targetInk = when {
        inert -> cs.onSurfaceVariant.copy(alpha = 0.35f)
        checked -> onActiveColor
        else -> cs.onSurfaceVariant.copy(alpha = 0.9f)
    }
    val ink by animateColorAsState(
        targetValue = targetInk,
        animationSpec = Motion.enter(),
        label = "transInk",
    )

    val pop = remember { Animatable(1f) }
    val halo = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    var lastTapAt by remember { mutableLongStateOf(-1L) }
    var previousChecked by remember { mutableStateOf(checked) }
    var previousWarning by remember { mutableStateOf(warning) }

    LaunchedEffect(checked) {
        val was = previousChecked
        previousChecked = checked
        halo.snapTo(0f)
        pop.snapTo(1f)
        if (was == checked) return@LaunchedEffect
        val fromTap = lastTapAt >= 0 && SystemClock.elapsedRealtime() - lastTapAt <= TranslationTapWindowMs
        if (!fromTap) return@LaunchedEffect
        if (checked) {
            coroutineScope {
                launch { halo.animateTo(1f, Motion.Heart.burst()) }
                launch {
                    pop.animateTo(1.16f, Motion.Heart.popUp())
                    pop.animateTo(1f, Motion.pop())
                }
            }
            halo.snapTo(0f)
        } else {
            pop.animateTo(0.92f, Motion.Heart.dip())
            pop.animateTo(1f, Motion.exit())
        }
    }

    LaunchedEffect(warning) {
        val becameWarning = warning && !previousWarning
        previousWarning = warning
        shake.snapTo(0f)
        if (!becameWarning) return@LaunchedEffect
        val fromTap = lastTapAt >= 0 && SystemClock.elapsedRealtime() - lastTapAt <= TranslationTapWindowMs
        if (!fromTap) return@LaunchedEffect
        for (x in floatArrayOf(-4f, 4f, -2f, 2f, 0f)) {
            shake.animateTo(x, Motion.Heart.shakeStep())
        }
    }

    Box(
        modifier.size(48.dp)
            .graphicsLayer { translationX = shake.value.dp.toPx() }
            .drawBehind {
                val p = halo.value
                if (p > 0f) {
                    val eased = Motion.Heart.BurstTravel.transform(p)
                    val baseW = 24.dp.toPx()
                    val baseH = 21.dp.toPx()
                    val expand = lerp(0f, 7.dp.toPx(), eased)
                    val w = baseW + expand * 2f
                    val h = baseH + expand * 2f
                    val radius = 6.dp.toPx() + expand * 0.55f
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(radius),
                        alpha = 0.6f * (1f - p),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = if (retryOnly) Role.Button else Role.Switch,
                onClickLabel = clickLabel,
                onClick = {
                    lastTapAt = SystemClock.elapsedRealtime()
                    haptic(Haptic.TICK)
                    if (retryOnly) onRefresh() else onToggle()
                },
                onLongClickLabel = if (translation.canRefresh && !retryOnly) "刷新译文" else null,
                // One vocabulary (spec section 5): the long press plays Haptic.LONG_PRESS.
                hapticFeedbackEnabled = false,
                onLongClick = if (translation.canRefresh && !retryOnly) {
                    {
                        lastTapAt = SystemClock.elapsedRealtime()
                        haptic(Haptic.LONG_PRESS)
                        onRefresh()
                    }
                } else null,
            )
            .semantics {
                contentDescription = "翻译"
                stateDescription = description
                if (!retryOnly) {
                    toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val glyphPx = with(density) { 13.dp.toPx() }
        val glyph = remember(glyphPx) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                textSize = glyphPx
            }
            val path = Path()
            paint.getTextPath("译", 0, 1, 0f, 0f, path)
            val bounds = RectF()
            path.computeBounds(bounds, true)
            path.asComposePath() to bounds
        }
        val combinedScale = pressScale * pop.value
        Canvas(
            Modifier
                .size(width = 24.dp, height = 21.dp)
                .graphicsLayer { scaleX = combinedScale; scaleY = combinedScale },
        ) {
            val radius = 6.dp.toPx()
            if (fillAlpha > 0f) {
                drawRoundRect(
                    color = activeColor,
                    cornerRadius = CornerRadius(radius),
                    alpha = fillAlpha,
                )
            }
            if (fillAlpha < 1f) {
                // Inset the stroke so the outer contour matches the filled badge exactly.
                val stroke = 1.2.dp.toPx()
                val strokeInk = if (inert) cs.onSurfaceVariant.copy(alpha = 0.35f) else cs.onSurfaceVariant.copy(alpha = 0.9f)
                drawRoundRect(
                    color = strokeInk,
                    topLeft = Offset(stroke / 2f, stroke / 2f),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(radius - stroke / 2f),
                    alpha = 1f - fillAlpha,
                    style = Stroke(stroke),
                )
            }
            translate(
                left = size.width / 2f - glyph.second.centerX(),
                top = size.height / 2f - glyph.second.centerY(),
            ) {
                drawPath(glyph.first, ink)
            }
            if (warning) {
                drawCircle(
                    color = cs.error,
                    radius = 1.5.dp.toPx(),
                    center = Offset(size.width - 2.dp.toPx(), 2.dp.toPx()),
                )
            }
        }
    }
}
