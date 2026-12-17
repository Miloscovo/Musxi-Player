package tech.musxi.player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import tech.musxi.player.ui.theme.isDarkSurface

/**
 * Seeds the two colours of a placeholder cover. Kept separate because the player page derives its
 * whole palette from these, so the cover and the room it sits in always agree.
 *
 * Saturation is low on purpose (about two thirds of the first version): a screen of placeholders is
 * the most colourful thing on a page whose colour is meant to come from real artwork. The hue still
 * spans the whole wheel, so neighbouring covers stay apart.
 */
fun coverColors(seed: String): Pair<Color, Color> {
    val h = ((seed.hashCode() and 0x7fffffff) % 360).toFloat()
    return Color.hsl(h, 0.20f, 0.64f) to Color.hsl((h + 38f) % 360f, 0.22f, 0.38f)
}

/** Soft cover-derived tint for the now-playing backdrop; heavily blended toward the base. */
fun coverTint(seed: String, base: Color, dark: Boolean): Color =
    lerp(base, coverColors(seed).first, if (dark) 0.30f else 0.38f)

/**
 * Artwork cover with graceful fallback:
 * - For online tracks without artwork, draws the two-tone placeholder gradient.
 * - For local recordings with [localCover] and no image [url], draws the translucent acrylic sleeve
 *   (when [largeAcrylic]) or same-hue numbered thumbnail ([AcrylicThumbCover]).
 * - When [url] is set, the real artwork renders over the fallback while loading or on failure.
 */
@Composable
fun Cover(
    seed: String,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    url: String? = null,
    localCover: LocalCoverStyle? = null,
    largeAcrylic: Boolean = false,
    dark: Boolean = MaterialTheme.colorScheme.background.isDarkSurface(),
) {
    val platformContext = LocalPlatformContext.current
    val request = remember(platformContext, url) {
        url?.takeIf { it.isNotBlank() }?.let { ImageRequest.Builder(platformContext).data(it).build() }
    }
    if (localCover != null) {
        Box(modifier.clip(shape)) {
            if (largeAcrylic) {
                AcrylicLargeCover(
                    style = localCover,
                    dark = dark,
                    modifier = Modifier.matchParentSize(),
                    shape = shape,
                )
            } else {
                AcrylicThumbCover(
                    style = localCover,
                    dark = dark,
                    modifier = Modifier.matchParentSize(),
                    shape = shape,
                )
            }
            if (request != null) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        return
    }
    val (a, b) = remember(seed) { coverColors(seed) }
    Box(
        modifier
            .clip(shape)
            .drawWithCache {
                val gradient = Brush.linearGradient(listOf(a, b))
                val bloomLight = Color.White.copy(alpha = 0.12f)
                val bloomDark = Color.Black.copy(alpha = 0.10f)
                onDrawBehind {
                    drawRect(gradient)
                    val m = size.minDimension
                    drawCircle(
                        color = bloomLight,
                        radius = m * 0.36f,
                        center = Offset(size.width * 0.74f, size.height * 0.28f),
                    )
                    drawCircle(
                        color = bloomDark,
                        radius = m * 0.62f,
                        center = Offset(size.width * 0.12f, size.height * 1.02f),
                    )
                }
            },
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/**
 * The empty version of the same shape: one rounded-rectangle outline with a short rule inside, so
 * "nothing here" still reads as "a cover would go here" without pretending to be artwork.
 */
@Composable
fun CoverOutline(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f),
    cornerRadius: Dp = 20.dp,
) {
    Canvas(modifier) {
        val inset = 0.8.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx()),
            style = Stroke(width = 1.2.dp.toPx()),
        )
        drawLine(
            color = color.copy(alpha = 0.6f),
            start = Offset(size.width * 0.30f, size.height * 0.52f),
            end = Offset(size.width * 0.70f, size.height * 0.52f),
            strokeWidth = 1.2.dp.toPx(),
        )
    }
}
