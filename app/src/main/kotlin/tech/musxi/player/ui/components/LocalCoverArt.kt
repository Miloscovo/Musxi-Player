package tech.musxi.player.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.tabular

/**
 * Identity for a local audio's translucent acrylic sleeve and thumbnail.
 *
 * [groupSeed] (folder name or album) anchors the primary hue so all tracks in a folder or CUE
 * share one chromatic family, while [trackSeed] / [trackNumber] only apply a gentle ±10° drift.
 */
@Immutable
data class LocalCoverStyle(
    val groupSeed: String,
    val trackSeed: String,
    val trackNumber: Int? = null,
    val trackTotal: Int? = null,
    val formatBadge: String? = null,
    val video: Boolean = false,
)

/**
 * Computes the hue in `[0, 360)` for a local recording: anchored on [groupSeed] (or [trackSeed]
 * if unfiled), with a gentle `±10°` drift (`-10°, -5°, 0°, +5°, +10°`) per track.
 */
fun localAcrylicHue(groupSeed: String, trackSeed: String, trackNumber: Int? = null): Float {
    val anchor = groupSeed.ifBlank { trackSeed }
    val baseHue = ((anchor.hashCode() and 0x7fffffff) % 360).toFloat()
    val step = when {
        trackNumber != null && trackNumber > 0 -> ((trackNumber - 1) % 5) - 2
        groupSeed.isNotBlank() && trackSeed != groupSeed -> ((trackSeed.hashCode() and 0x7fffffff) % 5) - 2
        else -> 0
    }
    val drift = step * 5f
    return ((baseHue + drift) % 360f + 360f) % 360f
}

fun localAcrylicHue(style: LocalCoverStyle): Float =
    localAcrylicHue(style.groupSeed, style.trackSeed, style.trackNumber)

/** Harmonized accent color for the acrylic thumbnail's glyph and playing indicator. */
fun acrylicThumbAccent(style: LocalCoverStyle, dark: Boolean): Color {
    val hue = localAcrylicHue(style)
    return if (dark) Color.hsl(hue, 0.72f, 0.76f) else Color.hsl(hue, 0.58f, 0.36f)
}

@Composable
private fun dpAsSp(dp: Dp) = with(LocalDensity.current) { dp.toSp() }

/**
 * Full-screen translucent acrylic sleeve ("透光烟熏亚克力" in dark mode, "透光磨砂白亚克力" in
 * light mode). Never repeats song title or duration inside the artwork; only displays a restrained
 * format badge, track count/emblem, and a quiet hairline rule using fixed-dp typography so 200%
 * system font scaling cannot overflow the cover.
 *
 * When [cornerRadiusPx] is supplied (e.g. during PlayerCoverStack expand/collapse interpolation), the
 * inner specular highlight stroke tracks the exact same live G2 continuous-curvature boundary so no
 * corner spike or light leak can appear at any frame.
 */
@Composable
fun AcrylicLargeCover(
    style: LocalCoverStyle,
    dark: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.extraLarge,
    cornerRadiusPx: (() -> Float)? = null,
) {
    val hue = remember(style.groupSeed, style.trackSeed, style.trackNumber) {
        localAcrylicHue(style)
    }
    BoxWithConstraints(modifier) {
        if (maxWidth < 120.dp || maxHeight < 120.dp) {
            AcrylicThumbCover(
                style = style,
                dark = dark,
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                cornerRadiusPx = cornerRadiusPx,
            )
            return@BoxWithConstraints
        }

        val accentColor = remember(hue, dark) {
            if (dark) Color.hsl(hue, 0.72f, 0.76f) else Color.hsl(hue, 0.58f, 0.42f)
        }
        val mutedColor = remember(dark) {
            if (dark) Color.White.copy(alpha = 0.62f) else Color(0xFF15171E).copy(alpha = 0.56f)
        }
        val ruleColor = remember(dark) {
            if (dark) Color.White.copy(alpha = 0.15f) else Color(0xFF15171E).copy(alpha = 0.10f)
        }
        val badgeBg = remember(dark) {
            if (dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.68f)
        }
        val badgeBorder = remember(dark) {
            if (dark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.85f)
        }
        val badgeText = remember(hue, dark) {
            if (dark) Color.White.copy(alpha = 0.94f) else Color.hsl(hue, 0.56f, 0.34f)
        }

        val badgeLabel = style.formatBadge?.takeIf { it.isNotBlank() }
            ?: if (style.video) "视频" else "本地音频"
        val showMultiTrackNumber = style.trackNumber != null && (style.trackTotal == null || style.trackTotal > 1)
        val countLabel = if (showMultiTrackNumber && style.trackTotal != null) {
            String.format(Locale.US, "%02d / %02d", style.trackNumber, style.trackTotal)
        } else {
            null
        }

        val badgeFont = dpAsSp(11.dp)
        val countFont = dpAsSp(11.dp)
        val heroNumberFont = dpAsSp(68.dp)

        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .drawWithContent {
                    val m = size.minDimension
                    if (dark) {
                        drawRect(Color.hsl(hue, 0.36f, 0.16f).copy(alpha = 0.48f))
                        drawRect(
                            Brush.linearGradient(
                                0f to Color.White.copy(alpha = 0.14f),
                                0.48f to Color.White.copy(alpha = 0.04f),
                                1f to Color.Black.copy(alpha = 0.24f),
                            ),
                        )
                    } else {
                        drawRect(
                            Brush.linearGradient(
                                0f to Color.White.copy(alpha = 0.74f),
                                0.52f to Color.hsl(hue, 0.30f, 0.96f).copy(alpha = 0.48f),
                                1f to Color.White.copy(alpha = 0.56f),
                            ),
                        )
                    }
                    // Top-right delicate geometric concentric arcs
                    val arcOrigin = Offset(size.width * 0.96f, size.height * 0.04f)
                    val arcColor = if (dark) Color.White.copy(alpha = 0.13f) else Color.hsl(hue, 0.28f, 0.64f).copy(alpha = 0.28f)
                    drawCircle(
                        color = arcColor,
                        radius = m * 0.34f,
                        center = arcOrigin,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    drawCircle(
                        color = arcColor.copy(alpha = arcColor.alpha * 0.68f),
                        radius = m * 0.24f,
                        center = arcOrigin,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                    // Soft diagonal acrylic specular sheen
                    drawRect(
                        Brush.linearGradient(
                            0f to Color.White.copy(alpha = if (dark) 0.12f else 0.44f),
                            0.36f to Color.White.copy(alpha = if (dark) 0.02f else 0.08f),
                            0.58f to Color.Transparent,
                        ),
                    )

                    drawContent()

                    // Single-layer G2 continuous highlight border inset cleanly inside the boundary
                    val inset = 0.5.dp.toPx()
                    val strokeWidth = 1.dp.toPx()
                    val innerSize = Size(
                        (size.width - 2f * inset).coerceAtLeast(1f),
                        (size.height - 2f * inset).coerceAtLeast(1f),
                    )
                    val borderShape = cornerRadiusPx?.let { radiusProvider ->
                        ContinuousRoundedShape((radiusProvider() - inset).coerceAtLeast(0f))
                    } ?: shape
                    val outline = borderShape.createOutline(innerSize, layoutDirection, this)
                    val borderBrush = Brush.linearGradient(
                        0f to Color.White.copy(alpha = if (dark) 0.34f else 0.92f),
                        0.45f to Color.White.copy(alpha = if (dark) 0.10f else 0.38f),
                        1f to Color.White.copy(alpha = if (dark) 0.22f else 0.72f),
                    )
                    translate(left = inset, top = inset) {
                        drawOutline(outline = outline, brush = borderBrush, style = Stroke(width = strokeWidth))
                    }
                }
                .padding(20.dp),
        ) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .clip(AcrylicBadgeShape)
                            .background(badgeBg)
                            .border(0.75.dp, badgeBorder, AcrylicBadgeShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = badgeLabel,
                            fontFamily = FontFamily.Default,
                            fontWeight = FontWeight.Medium,
                            fontSize = badgeFont,
                            lineHeight = badgeFont * 1.2f,
                            color = badgeText,
                            maxLines = 1,
                        )
                    }
                    if (countLabel != null) {
                        Text(
                            text = countLabel,
                            style = MaterialTheme.typography.labelSmall.tabular.copy(
                                fontFamily = FontFamily.Default,
                                fontWeight = FontWeight.Normal,
                                fontSize = countFont,
                                lineHeight = countFont * 1.2f,
                            ),
                            color = mutedColor,
                            maxLines = 1,
                        )
                    }
                }

                Box(
                    Modifier.fillMaxWidth().weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (showMultiTrackNumber) {
                        Text(
                            text = String.format(Locale.US, "%02d", style.trackNumber),
                            style = MaterialTheme.typography.displayLarge.tabular.copy(
                                fontFamily = FontFamily.Default,
                                fontWeight = FontWeight.Normal,
                                fontSize = heroNumberFont,
                                lineHeight = heroNumberFont,
                            ),
                            color = accentColor.copy(alpha = 0.94f),
                            maxLines = 1,
                        )
                    } else {
                        Canvas(Modifier.size(72.dp)) {
                            val center = Offset(size.width * 0.5f, size.height * 0.5f)
                            val maxR = size.minDimension * 0.46f
                            val stroke = 1.5.dp.toPx()
                            drawCircle(
                                color = accentColor.copy(alpha = 0.24f),
                                radius = maxR,
                                center = center,
                                style = Stroke(width = stroke),
                            )
                            drawCircle(
                                color = accentColor.copy(alpha = 0.52f),
                                radius = maxR * 0.66f,
                                center = center,
                                style = Stroke(width = stroke),
                            )
                            drawCircle(
                                color = accentColor.copy(alpha = 0.90f),
                                radius = maxR * 0.22f,
                                center = center,
                            )
                        }
                    }
                }

                Spacer(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ruleColor),
                )
            }
        }
    }
}

/**
 * 40dp / 48dp thumbnail for local folders, queue rows, and MiniPlayer. Shares the exact same
 * folder hue (+ ±10° drift) and centered fixed-dp track number as [AcrylicLargeCover].
 */
@Composable
fun AcrylicThumbCover(
    style: LocalCoverStyle,
    dark: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    cornerRadiusPx: (() -> Float)? = null,
    hideGlyph: Boolean = false,
) {
    val hue = remember(style.groupSeed, style.trackSeed, style.trackNumber) {
        localAcrylicHue(style)
    }
    val textColor = remember(hue, dark) {
        acrylicThumbAccent(style, dark)
    }
    BoxWithConstraints(modifier) {
        val baseSide = minOf(maxWidth, maxHeight).coerceAtLeast(1.dp)
        val scaleFactor = (baseSide / 40.dp).coerceAtLeast(1f)
        val numFont = dpAsSp((13f * scaleFactor).dp)
        Box(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .drawWithContent {
                    if (dark) {
                        drawRect(
                            Brush.linearGradient(
                                listOf(
                                    Color.hsl(hue, 0.38f, 0.30f),
                                    Color.hsl((hue + 22f) % 360f, 0.34f, 0.17f),
                                ),
                            ),
                        )
                    } else {
                        drawRect(
                            Brush.linearGradient(
                                listOf(
                                    Color.hsl(hue, 0.55f, 0.92f),
                                    Color.hsl((hue + 24f) % 360f, 0.48f, 0.85f),
                                ),
                            ),
                        )
                    }
                    drawContent()
                    val borderScale = (size.minDimension / 40.dp.toPx()).coerceAtLeast(1f)
                    val inset = (0.5f * borderScale).dp.toPx()
                    val strokeWidth = (0.75f * borderScale).dp.toPx()
                    val innerSize = Size(
                        (size.width - 2f * inset).coerceAtLeast(1f),
                        (size.height - 2f * inset).coerceAtLeast(1f),
                    )
                    val borderShape = cornerRadiusPx?.let { radiusProvider ->
                        ContinuousRoundedShape((radiusProvider() - inset).coerceAtLeast(0f))
                    } ?: shape
                    val outline = borderShape.createOutline(innerSize, layoutDirection, this)
                    val borderBrush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = if (dark) 0.24f else 0.90f),
                            Color.White.copy(alpha = if (dark) 0.08f else 0.52f),
                        ),
                    )
                    translate(left = inset, top = inset) {
                        drawOutline(outline = outline, brush = borderBrush, style = Stroke(width = strokeWidth))
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (!hideGlyph) {
                val number = style.trackNumber
                if (number != null && number > 0) {
                    Text(
                        text = String.format(Locale.US, "%02d", number),
                        style = MaterialTheme.typography.labelMedium.tabular.copy(
                            fontFamily = FontFamily.Default,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = numFont,
                            lineHeight = numFont,
                        ),
                        color = textColor,
                        maxLines = 1,
                    )
                } else {
                    Canvas(Modifier.size((16f * scaleFactor).dp)) {
                        val center = Offset(size.width * 0.5f, size.height * 0.5f)
                        val r = size.minDimension * 0.44f
                        drawCircle(
                            color = textColor.copy(alpha = 0.55f),
                            radius = r,
                            center = center,
                            style = Stroke(width = (1.25f * scaleFactor).dp.toPx()),
                        )
                        drawCircle(
                            color = textColor.copy(alpha = 0.90f),
                            radius = r * 0.30f,
                            center = center,
                        )
                    }
                }
            }
        }
    }
}

private val AcrylicBadgeShape = ContinuousRoundedShape(6.dp)
