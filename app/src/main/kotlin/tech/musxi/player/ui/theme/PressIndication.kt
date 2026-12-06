package tech.musxi.player.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Unified iOS-style press indication (P3-1): fast press-in grey tint over content, soft fade-out on
 * release/cancel, without Material's expanding circular ripple.
 */
class MusxiPressIndication(
    private val color: Color,
    private val pressedAlpha: Float,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressIndicationNode(interactionSource, color, pressedAlpha)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MusxiPressIndication) return false
        return color == other.color && pressedAlpha == other.pressedAlpha
    }

    override fun hashCode(): Int = 31 * color.hashCode() + pressedAlpha.hashCode()
}

private class PressIndicationNode(
    private val interactionSource: InteractionSource,
    private val color: Color,
    private val pressedAlpha: Float,
) : Modifier.Node(), DrawModifierNode {
    private val alpha = Animatable(0f)
    private var collectorJob: Job? = null
    private var animJob: Job? = null
    private var activePresses = 0

    override fun onAttach() {
        collectorJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        activePresses++
                        if (activePresses == 1) animateOverlay(target = pressedAlpha, enter = true)
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        activePresses = (activePresses - 1).coerceAtLeast(0)
                        if (activePresses == 0) animateOverlay(target = 0f, enter = false)
                    }
                }
            }
        }
    }

    override fun onDetach() {
        collectorJob?.cancel()
        collectorJob = null
        animJob?.cancel()
        animJob = null
        activePresses = 0
    }

    private fun animateOverlay(target: Float, enter: Boolean) {
        animJob?.cancel()
        animJob = coroutineScope.launch {
            val spec = if (enter) Motion.Press.enter() else Motion.Press.exit()
            alpha.animateTo(target, spec) { invalidateDraw() }
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val overlayAlpha = alpha.value
        if (overlayAlpha > 0.001f) {
            drawRect(color = color.copy(alpha = overlayAlpha))
        }
    }
}
