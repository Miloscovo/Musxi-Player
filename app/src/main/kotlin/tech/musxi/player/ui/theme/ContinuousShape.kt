package tech.musxi.player.ui.theme

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.RoundedRectangle
import com.kyant.shapes.UnevenRoundedRectangle

private val UnitDensity = Density(density = 1f)

/**
 * G2 continuous-curvature rounded rectangle backed by Kyant's `io.github.kyant0:shapes:1.2.0`
 * (Java 11 bytecode, Apache-2.0, already packaged via `backdrop`).
 *
 * Extending [CornerBasedShape] keeps full compatibility with Material 3 [androidx.compose.material3.Shapes],
 * [tech.musxi.player.ui.player.radiusPx], and `backdrop`'s AGSL lens & specular highlight shaders.
 */
class ContinuousRoundedShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart,
) {
    override fun createOutline(
        size: Size,
        topStart: Float,
        topEnd: Float,
        bottomEnd: Float,
        bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline = if (topStart == topEnd && topEnd == bottomEnd && bottomEnd == bottomStart) {
        RoundedRectangle(
            cornerRadius = topStart.dp,
            style = RoundedCornerStyle.Continuous,
        ).createOutline(size, layoutDirection, UnitDensity)
    } else {
        UnevenRoundedRectangle(
            topStart = topStart.dp,
            topEnd = topEnd.dp,
            bottomEnd = bottomEnd.dp,
            bottomStart = bottomStart.dp,
            style = RoundedCornerStyle.Continuous,
        ).createOutline(size, layoutDirection, UnitDensity)
    }

    override fun copy(
        topStart: CornerSize,
        topEnd: CornerSize,
        bottomEnd: CornerSize,
        bottomStart: CornerSize,
    ): ContinuousRoundedShape = ContinuousRoundedShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ContinuousRoundedShape) return false
        return topStart == other.topStart &&
            topEnd == other.topEnd &&
            bottomEnd == other.bottomEnd &&
            bottomStart == other.bottomStart
    }

    override fun hashCode(): Int {
        var result = topStart.hashCode()
        result = 31 * result + topEnd.hashCode()
        result = 31 * result + bottomEnd.hashCode()
        result = 31 * result + bottomStart.hashCode()
        return result
    }

    override fun toString(): String =
        "ContinuousRoundedShape(topStart=$topStart, topEnd=$topEnd, bottomEnd=$bottomEnd, bottomStart=$bottomStart)"
}

fun ContinuousRoundedShape(size: Dp): ContinuousRoundedShape {
    val corner = CornerSize(size)
    return ContinuousRoundedShape(corner, corner, corner, corner)
}

fun ContinuousRoundedShape(size: Float): ContinuousRoundedShape {
    val corner = CornerSize(size)
    return ContinuousRoundedShape(corner, corner, corner, corner)
}

fun ContinuousRoundedShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp,
): ContinuousRoundedShape = ContinuousRoundedShape(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)
